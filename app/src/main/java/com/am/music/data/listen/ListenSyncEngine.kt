package com.am.music.data.listen

import android.content.Context
import com.am.music.data.account.AccountManager
import com.am.music.data.account.ListenRoom
import com.am.music.playback.PlaybackManager
import com.am.music.playback.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * 一起听同步内核（0.7.72）。
 *
 * 之前同步逻辑写在 `ListenTogetherScreen` 里：只有那个页面在屏幕上才轮询、才有上行推送。
 * 这带来三个连锁问题：
 * 1. 进页时读到的房间是「上一次离开页面时的旧快照」，第一帧和第一轮网络回来之间必然跳一下；
 * 2. `follow` 是 `remember`，每次进页都重置成 true，上一次关掉的跟听白关了；
 * 3. 同一轮里先 adopt 再 push，adopt 刚切歌、播放器还没把状态改完，push 把旧歌/旧播放态又顶回
 *    服务端，另一端下一轮再改正 —— 两端互相顶，表现就是歌在乱跳、播放状态来回切。
 *
 * 现在的口径（房主是唯一「曲目来源」和「播放态权威」，成员只跟）：
 * - 引擎跟着进程活，只要有房间就一直轮询，进页时缓存本来就是新的，不会闪；
 * - 房主可以换歌（房主本地自动播到下一首，也会同步给全房）；
 * - 成员**永远不改房间的歌**（上行只带进度和播放态，song 传 null），只管跟；
 * - 一轮里 adopt 改过东西就不 push，避免「刚对齐又推旧值」；
 * - 房间这首已经唱完时不做回拽，等房主切下一首，避免「唱完→拽回→再唱完」的来回跳。
 *
 * 0.7.74 补的两条（「总是莫名其妙暂停」的根因）：
 * 1. 播放态一律按 playWhenReady（意图）比，不按 isPlaying：缓冲/换源的几秒里 isPlaying 是 false，
 *    照它比就会把「正在缓冲」当成「用户按了暂停」，房主一侧还会把这个 false 推给全房；
 * 2. 房主的播放键只由房主自己动：adopt 只负责「对齐到房间这首」，绝不再替房主暂停/播放。
 *    之前房间的 playing 初值是 false，房主一进房就被自己暂停，再按播放 5 秒后又被按回去。
 */
class ListenSyncEngine(
    context: Context,
    private val playback: PlaybackManager,
    private val accounts: AccountManager,
    private val scope: CoroutineScope,
) {
    private val prefs = context.applicationContext.getSharedPreferences("listen_sync", Context.MODE_PRIVATE)

    private val _follow = MutableStateFlow(true)

    /** 当前房间的「跟听」开关（按房间码本地持久化，进页不再被重置成开）。 */
    val follow: StateFlow<Boolean> = _follow.asStateFlow()

    private var job: Job? = null
    private var runningCode: String? = null

    /** 触发一次立即同步（自己按了上一首/下一首/加歌之后，不用干等 5 秒）。 */
    private val poke = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    /** 同一个目标连续 adopt 失败（签不出地址）时退避，别每轮都打一次接口。 */
    private var lastAdoptKey: String? = null
    private var lastAdoptAt = 0L
    private var lastPushAt = 0L
    private var lastPushedSame: Boolean? = null
    private var lastPushedPlaying: Boolean? = null
    private var lastAutoAdvanceAt = 0L

    init {
        scope.launch {
            accounts.listenRoom
                .map { it?.code.orEmpty() }
                .distinctUntilChanged()
                .collect { code -> if (code.isBlank()) stop() else start(code) }
        }
        // 用户按了播放/暂停、或者播放器从「想放」变成「不放了」：立刻同步一轮，
        // 别干等 5 秒——那 5 秒里房间还挂着旧状态，另一端就会被拽回去。
        scope.launch {
            playback.state
                .map { it.playWhenReady }
                .distinctUntilChanged()
                .collect { if (runningCode != null) pokeNow() }
        }
    }

    fun setFollow(roomCode: String, enabled: Boolean) {
        _follow.value = enabled
        prefs.edit().putBoolean(key(roomCode), enabled).apply()
        if (enabled) pokeNow()
    }

    /** 「加入当前歌」：本地直接播房间正在放的这首（不推服务端，别把全房进度清零）。 */
    fun joinCurrent() {
        val room = accounts.listenRoom.value ?: return
        // 播放器（MediaController）有线程断言：必须在主线程调，网络自己会切到 IO
        scope.launch(Dispatchers.Main.immediate) { adopt(room, force = true) }
    }

    fun pokeNow() {
        poke.tryEmit(Unit)
    }

    private fun key(code: String) = "follow_$code"

    private fun start(code: String) {
        if (job?.isActive == true && runningCode == code) return
        job?.cancel()
        runningCode = code
        _follow.value = prefs.getBoolean(key(code), true)
        lastAdoptKey = null
        lastPushAt = 0L
        lastPushedSame = null
        lastPushedPlaying = null
        lastAutoAdvanceAt = 0L
        job = scope.launch(Dispatchers.Main.immediate) {
            while (isActive) {
                runCatching { tick(code) }
                withTimeoutOrNull(POLL_MS) { poke.first() }
            }
        }
    }

    private fun stop() {
        job?.cancel()
        job = null
        runningCode = null
        lastAdoptKey = null
    }

    private suspend fun tick(code: String) {
        val room = accounts.listenState(code).getOrNull()?.room ?: return
        val target = room.currentSong ?: return
        // 房主的本地队列真的放完了（歌是后来加的，本地窗口里没有）→ 往下走一步
        if (isHost(room) && room.playing && advanceIfLocalRanOut(room)) return
        // 房主开了强制跟听，成员的本地开关视为开
        val effectiveFollow = _follow.value || room.forceFollow
        val changed = if (effectiveFollow) adopt(room) else false
        if (!changed) push(code, room)
    }

    /**
     * 房主：本地播放器已经停在队列末尾，而房间里还有下一首 —— 这时才替房间往下走一步。
     *
     * 这里刻意只认「播放器真的放完了」（STATE_ENDED / 位置到真实时长），
     * 不拿服务端外推的进度去猜：元数据时长常常比真实音频短，一猜就会「歌还没唱完就跳/停」。
     */
    private suspend fun advanceIfLocalRanOut(room: ListenRoom): Boolean {
        val state = playback.state.value
        if (!atQueueEnd(state)) return false
        if (state.currentSong?.key != room.currentSong?.key) return false
        val next = room.currentIndex + 1
        if (next > room.queue.lastIndex) return false      // 房间也到头了：让 push 报「已暂停」
        val now = System.currentTimeMillis()
        if (now - lastAutoAdvanceAt < AUTO_ADVANCE_GAP_MS) return true
        lastAutoAdvanceAt = now
        runCatching { accounts.listenSkip(room.code, next) }
        return true
    }

    /**
     * 把本地播放器对齐到房间：歌不同就整条切过去，歌相同只纠偏（>10 秒才 seek，避免细碎跳动）。
     * 返回 true 表示这一轮真的动过播放器 —— 那这一轮就别再上行，等下一轮拿新状态再说。
     */
    private suspend fun adopt(room: ListenRoom, force: Boolean = false): Boolean {
        val target = room.currentSong ?: return false
        val index = room.currentIndex
        val state = playback.state.value
        val local = state.currentSong
        val duration = target.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
        val projected = room.projectedPositionMs().coerceIn(0L, duration)
        val host = isHost(room)

        // 房间这首按外推已经放完了：等房主切下一首，别把本地拽回「已经唱完的那首」，
        // 否则本地唱完→被拽回→又唱完，来回就是歌在乱跳。
        if (room.playing && target.durationMs > 0 && local?.key == target.key &&
            projected >= target.durationMs - END_EPSILON_MS
        ) {
            return false
        }

        if (local?.key != target.key) {
            val now = System.currentTimeMillis()
            if (!force && lastAdoptKey == target.key && now - lastAdoptAt < RETRY_BACKOFF_MS) return false
            lastAdoptKey = target.key
            lastAdoptAt = now
            // 整条房间队列都交给播放器：唱完自然接下一首，房主那份会同步给全房
            playback.playContext(room.queue.ifEmpty { listOf(target) }, index)
            delay(SEEK_SETTLE_MS)
            runCatching { playback.seekTo(projected) }
            return true
        }

        // 同一首已经放到末尾（成员单曲队列会停在这），别再用「播放态不一致」把它从 0 重开
        if (room.playing && atQueueEnd(state)) return false

        var changed = false
        if (abs(state.positionMs - projected) > DRIFT_MS) {
            runCatching { playback.seekTo(projected) }
            changed = true
        }
        // 播放态：房主是权威，引擎绝不替他按暂停/播放（他按什么就推什么）；
        // 成员才跟房间。比较用 playWhenReady 而不是 isPlaying —— 缓冲不等于暂停。
        if (!host && room.playing != state.playWhenReady) {
            playback.togglePlayPause()
            changed = true
        }
        return changed
    }

    /** 本地播放器真的停在队尾（放完了），不是「缓冲中」，也不是「元数据说该完了」。 */
    private fun atQueueEnd(state: PlaybackState): Boolean =
        !state.isPlaying &&
            state.durationMs > 0 &&
            state.queue.isNotEmpty() &&
            state.currentIndex >= state.queue.lastIndex &&
            state.positionMs >= state.durationMs - END_EPSILON_MS

    /**
     * 上行：只有房主能改房间的歌；成员只在「本地正在放的就是房间这首」时上报进度和播放态。
     * 播放态一律按**意图**报（playWhenReady）：缓冲、切歌的瞬间 isPlaying 会短暂变 false，
     * 照它报就会让全房跟着「莫名暂停」。
     */
    private suspend fun push(code: String, room: ListenRoom) {
        val state = playback.state.value
        val local = state.currentSong ?: return
        val roomSong = room.currentSong
        val same = roomSong != null && roomSong.key == local.key
        if (!same) {
            val host = isHost(room)
            if (!host || room.queue.none { it.key == local.key }) return
        }
        val playing = state.playWhenReady && !atQueueEnd(state)
        val now = System.currentTimeMillis()
        // 播放态/曲目变了就别干等 2.5 秒（用户刚按了播放，房间该马上亮起来）；
        // 但也不能无限刷，留 600ms 地板。
        val changed = lastPushedSame != same || lastPushedPlaying != playing
        if (now - lastPushAt < (if (changed) PUSH_MIN_GAP_MS else PUSH_GAP_MS)) return
        lastPushAt = now
        lastPushedSame = same
        lastPushedPlaying = playing
        runCatching {
            accounts.listenPush(
                code = code,
                // 同一首只同步进度/播放态；换歌只有房主会走到这里
                song = if (same) null else local,
                positionMs = state.positionMs,
                playing = playing,
            )
        }
    }

    private fun isHost(room: ListenRoom): Boolean {
        val me = accounts.session.value?.id ?: return false
        // 老房间可能没落 hostUid：退回「第一个成员」当房主，别让房间没人能切歌
        val host = room.hostUid.ifBlank { room.members.firstOrNull()?.id.orEmpty() }
        return host.isNotBlank() && me == host
    }

    private companion object {
        const val POLL_MS = 5_000L
        const val DRIFT_MS = 10_000L
        const val END_EPSILON_MS = 700L
        const val SEEK_SETTLE_MS = 220L
        const val PUSH_GAP_MS = 2_500L
        const val PUSH_MIN_GAP_MS = 600L
        const val RETRY_BACKOFF_MS = 20_000L
        const val AUTO_ADVANCE_GAP_MS = 12_000L
    }
}
