package com.am.music.data.listen

import android.content.Context
import android.os.SystemClock
import com.am.music.data.account.AccountManager
import com.am.music.data.account.ListenRoom
import com.am.music.playback.PlaybackManager
import com.am.music.playback.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * 一起听同步内核（0.7.76 重写）。
 *
 * 口径（比之前简单得多，也只有一个口径）：
 * - **房主是唯一的曲目与播放态来源**：房主播什么、停在哪、是不是暂停，全房就是什么；
 * - **成员无条件跟随**：没有「跟听」开关，也没有「强制跟听」；本地对不齐就直接对齐，
 *   进度差 10 秒以内视为同步（不 seek），超过就 seek 到房主进度；
 * - **成员不上行**：进度只由房主推，成员推上去服务端也不会采信，只会把 listen.json 写爆；
 * - 房主除了「本地队列真的放完了」之外不 adopt，避免和房间状态互相拽。
 *
 * 0.7.75 之前「房主切歌后房员不切」的根因：成员在房间页点过一次暂停，就会把
 * `follow_<房间码>` 写成 false 并持久化，`tick()` 里 `_follow || forceFollow` 直接为 false，
 * `adopt()` 整段被跳过——之后房主怎么切，这个成员都不再跟。0.7.76 彻底删掉这个开关。
 *
 * 另外两处 0.7.76 的硬伤修复：
 * 1. 进度外推不再用「本机墙上时钟 - 服务端时间戳」，改用服务端给的 serverNowMs + 本机
 *    elapsedRealtime，两台手机时钟差几十秒也不会再互相拽进度；
 * 2. 看到房间状态变了之后的 8 秒内改成 1.2 秒一次快轮询，房主切歌基本 1~2 秒内传导完，
 *    不用干等一个 5 秒周期。
 */
class ListenSyncEngine(
    @Suppress("UNUSED_PARAMETER") context: Context,
    private val playback: PlaybackManager,
    private val accounts: AccountManager,
    private val scope: CoroutineScope,
) {
    private var job: Job? = null
    private var runningCode: String? = null

    /** 触发一次立即同步（自己按了上一首/下一首/加歌、或者回到房间页之后，不用干等一个周期）。 */
    private val poke = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    private var fastUntil = 0L
    private var lastSyncKey: String? = null
    /** 房间状态最近一次变化 / 本地曲目最近一次变化，用来判断「谁更新」。 */
    private var lastRoomChangeAt = 0L
    private var lastLocalChangeAt = 0L
    private var lastLocalKey: String? = null
    private var lastPushAt = 0L
    private var lastPushedKey: String? = null
    private var lastPushedPlaying: Boolean? = null
    private var lastAutoAdvanceAt = 0L
    private var lastAdoptKey: String? = null
    private var lastAdoptAt = 0L
    private var lastSeekAt = 0L
    private var lastHeartbeatTickAt = 0L
    private var lastHeartbeatSentAt = 0L
    private var pendingListenMs = 0L
    /** 本地刚拖完队列：这段时间内不拿服务端旧快照把本地顺序盖回去。 */
    private var queueOrderHoldUntil = 0L

    init {
        scope.launch {
            accounts.listenRoom
                .map { it?.code.orEmpty() }
                .distinctUntilChanged()
                .collect { code -> if (code.isBlank()) stop() else start(code) }
        }
        // 房主按了播放/暂停：立刻同步一轮，别干等周期。成员这个值会被 adopt 改来改去，
        // 也会触发一轮（正好用来确认对齐结果，代价只是一次 poke）。
        scope.launch {
            playback.state
                .map { it.playWhenReady }
                .distinctUntilChanged()
                .collect { if (runningCode != null) pokeNow() }
        }
    }

    /** 「加入当前歌」：本地直接对齐到房间正在放的地方（不推服务端，别把全房进度清零）。 */
    fun joinCurrent() {
        val room = accounts.listenRoom.value ?: return
        // 播放器（MediaController）有线程断言：必须在主线程调，网络自己会切到 IO
        scope.launch(Dispatchers.Main.immediate) { adopt(room, force = true) }
    }

    fun pokeNow() {
        poke.tryEmit(Unit)
        fastUntil = System.currentTimeMillis() + FAST_WINDOW_MS
    }

    /**
     * 房主刚拖完队列：请求还没落地时，轮询拿回来的还是旧顺序。
     * 这段时间内先按本地新顺序放，别被旧快照盖回去（超时兜底，防止请求挂了永远不放行）。
     */
    fun holdLocalQueue(ms: Long = QUEUE_HOLD_MS) {
        queueOrderHoldUntil = System.currentTimeMillis() + ms
    }

    /** 重排请求已回来（成功或失败）：放行，下一轮以服务端为准。 */
    fun releaseLocalQueue() {
        queueOrderHoldUntil = 0L
        pokeNow()
    }

    private fun start(code: String) {
        if (job?.isActive == true && runningCode == code) return
        job?.cancel()
        runningCode = code
        lastSyncKey = null
        lastPushAt = 0L
        lastPushedKey = null
        lastPushedPlaying = null
        lastAutoAdvanceAt = 0L
        lastAdoptKey = null
        lastAdoptAt = 0L
        lastSeekAt = 0L
        lastHeartbeatTickAt = 0L
        lastHeartbeatSentAt = 0L
        pendingListenMs = 0L
        fastUntil = System.currentTimeMillis() + FAST_WINDOW_MS
        job = scope.launch(Dispatchers.Main.immediate) {
            while (isActive) {
                runCatching { tick(code) }
                val now = System.currentTimeMillis()
                val wait = if (now < fastUntil) FAST_POLL_MS else POLL_MS
                withTimeoutOrNull(wait) { poke.first() }
            }
        }
    }

    /**
     * 收听心跳：只统计「播放器真的在放」的时间（playWhenReady && isPlaying），
     * 攒够 [HEARTBEAT_MS] 报一次，秒数上限交给服务端（单次最多 15 秒）。
     * 心跳失败完全静默——统计丢了无所谓，不能影响同步。
     */
    private suspend fun heartbeat(code: String) {
        val now = SystemClock.elapsedRealtime()
        val state = playback.state.value
        val listening = state.playWhenReady && state.isPlaying && state.currentSong != null
        if (lastHeartbeatTickAt > 0L && listening) {
            pendingListenMs += (now - lastHeartbeatTickAt).coerceIn(0L, 15_000L)
        }
        lastHeartbeatTickAt = now
        if (now - lastHeartbeatSentAt < HEARTBEAT_MS) return
        val incr = (pendingListenMs / 1000L).toInt()
        lastHeartbeatSentAt = now
        pendingListenMs = 0L
        if (incr > 0) runCatching { accounts.listenHeartbeat(code, incr) }
    }

    private fun stop() {
        job?.cancel()
        job = null
        runningCode = null
        lastSyncKey = null
        lastLocalKey = null
        lastRoomChangeAt = 0L
        lastLocalChangeAt = 0L
    }

    private suspend fun tick(code: String) {
        val room = accounts.listenState(code).getOrNull()?.room ?: return
        // 0.7.77：每轮都算一段「真的在听」的时长，攒够 8 秒报一次心跳（在线状态/本房累计时长）。
        heartbeat(code)
        room.currentSong ?: return
        // 房间的歌/队列下标变了 → 开一段快轮询窗口，让「切歌」这一下尽快传导到全房
        if (room.syncKey != lastSyncKey) {
            lastSyncKey = room.syncKey
            lastRoomChangeAt = System.currentTimeMillis()
            fastUntil = System.currentTimeMillis() + FAST_WINDOW_MS
        }
        val localKeyNow = playback.state.value.currentSong?.key
        if (localKeyNow != lastLocalKey) {
            lastLocalKey = localKeyNow
            lastLocalChangeAt = System.currentTimeMillis()
        }
        // 队列对齐：房间的队列是唯一口径（谁加的、谁删的、谁拖的都以服务端为准）。
        // 只换当前这首不换队列的话，播放器里永远只有进房那一首，唱完就原地循环同一首。
        syncPlaybackQueue(room)
        if (isHost(room)) {
            // 房主冷启动（本地播放器空着，比如刚重启 App）先对齐一次，之后房主就是权威
            if (playback.state.value.currentSong == null) {
                adopt(room, force = true)
                return
            }
            // 房间和本地不是同一首：谁更新听谁的。
            //   房间更新 → 是「别处」把歌换走了（界面点下一首、通知栏、另一台设备），跟上；
            //   本地更新 → 自己播完接的下一首，交给 push 上报这次换歌。
            // 0.7.77 以前房主这里什么都不做，于是下一轮 push 又把全房推回上一首。
            val localNow = playback.state.value.currentSong
            if (localNow != null && localNow.key != room.currentSong?.key) {
                if (lastRoomChangeAt > lastLocalChangeAt) adopt(room, force = true)
                else push(code, room)
                return
            }
            // 房主的本地队列真的放完了（歌是后来加的，本地窗口里没有）→ 替房间往下走一步
            if (room.playing && advanceIfLocalRanOut(room)) return
            push(code, room)
            return
        }
        // 成员：无条件跟随房主，对齐过东西的这一轮不再上行
        if (!adopt(room)) push(code, room)
    }

    /**
     * 房主：本地播放器已经停在队列末尾，而房间里还有下一首 —— 这时才替房间往下走一步。
     *
     * 这里刻意只认「播放器真的放完了」（位置到真实时长），不拿服务端外推的进度去猜：
     * 元数据时长常常比真实音频短，一猜就会「歌还没唱完就跳/停」。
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
        fastUntil = now + FAST_WINDOW_MS
        return true
    }

    /**
     * 把本地播放器对齐到房间：歌不同就整条切过去，歌相同只纠偏（>10 秒才 seek）。
     * 返回 true 表示这一轮真的动过播放器。
     */
    private suspend fun adopt(room: ListenRoom, force: Boolean = false): Boolean {
        val target = room.currentSong ?: return false
        val state = playback.state.value
        val local = state.currentSong
        val sameSong = local != null && local.key == target.key
        val duration = target.durationMs.takeIf { it > 0L }
        val projected = duration
            ?.let { room.projectedPositionMs().coerceIn(0L, it) }
            ?: room.projectedPositionMs().coerceAtLeast(0L)
        val host = isHost(room)

        if (!sameSong) {
            // 房间这首已经唱到尾了：本地多半已经自然接到下一首，别把它拽回来又跳一次，
            // 等房主往前一步（最多一个周期）就对齐了。
            if (room.playing && duration != null && projected >= duration - TAIL_MS &&
                local != null && room.queue.any { it.key == local.key }
            ) {
                return false
            }
            val now = System.currentTimeMillis()
            // 同一个目标刚切过又没成（比如地址还没签出来）：短暂退避，别每轮都重启播放器
            if (!force && lastAdoptKey == target.key && now - lastAdoptAt < ADOPT_RETRY_MS) return false
            lastAdoptKey = target.key
            lastAdoptAt = now
            lastSeekAt = now
            // 整条房间队列都交给播放器：唱完自然接下一首，房主那份会同步给全房
            playback.playContext(room.queue.ifEmpty { listOf(target) }, room.currentIndex.coerceAtLeast(0))
            delay(SEEK_SETTLE_MS)
            runCatching { playback.seekTo(projected) }
            // playContext 一定会 play()：房间是暂停态就按回去，别让成员自己先放起来
            if (!room.playing) runCatching { playback.togglePlayPause() }
            return true
        }

        // 同一首已经放到末尾（成员跟着队列自然会停在这），等房主切歌，别从 0 重开
        if (room.playing && atQueueEnd(state)) return false

        var changed = false
        val now = System.currentTimeMillis()
        if (!host && abs(state.positionMs - projected) > DRIFT_MS && now - lastSeekAt > SEEK_GAP_MS) {
            lastSeekAt = now
            runCatching { playback.seekTo(projected) }
            changed = true
        }
        // 播放态：房主是权威，引擎绝不替他按暂停/播放；成员才跟房间。
        // 比较用 playWhenReady 而不是 isPlaying —— 缓冲不等于暂停。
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
     * 上行：只有房主（或老房间里的控制者）能改房间状态。
     *
     * 带的永远是「本地正在放的这首」：服务端同一首只更新进度，换歌才折算成切歌，
     * 所以房主自然播到下一首、手动点下一首，走的是同一条路。
     * 播放态一律按**意图**报（playWhenReady）：缓冲、切歌的瞬间 isPlaying 会短暂变 false，
     * 照它报就会让全房跟着「莫名暂停」。
     */
    private suspend fun push(code: String, room: ListenRoom) {
        val me = accounts.session.value?.id ?: return
        val controller = room.controllerUid.ifBlank { room.hostUid }
        if (controller.isNotBlank() && me != controller) return
        val state = playback.state.value
        val local = state.currentSong ?: return
        val target = room.currentSong
        val songToPush = if (target != null && local.key != target.key) {
            // 只有「本地比房间新」才允许替全房换歌（房主自己播完接下一首）。
            // 房间比本地新时说明刚对齐过，再推就是把全房拽回上一首。
            if (lastLocalChangeAt <= lastRoomChangeAt) return
            if (room.queue.none { it.key == local.key }) return
            local
        } else {
            null
        }
        val playing = state.playWhenReady && !atQueueEnd(state)
        val now = System.currentTimeMillis()
        // 播放态/曲目变了就别干等 2.5 秒（用户刚按了播放，房间该马上亮起来）；
        // 但也不能无限刷，留 600ms 地板。
        val changed = lastPushedKey != local.key || lastPushedPlaying != playing
        if (now - lastPushAt < (if (changed) PUSH_MIN_GAP_MS else PUSH_GAP_MS)) return
        lastPushAt = now
        lastPushedKey = local.key
        lastPushedPlaying = playing
        runCatching {
            accounts.listenPush(code, songToPush, state.positionMs, playing, state.durationMs)
        }
    }

    /**
     * 让本地播放器的队列跟房间队列一致。
     *
     * 只在「当前这首还是房间这首」时原位换队列——正在播的音频不受影响；
     * 换歌的情况交给 [adopt]（它会把整条房间队列一次性交给播放器）。
     */
    private fun syncPlaybackQueue(room: ListenRoom) {
        val queue = room.queue
        if (queue.isEmpty()) return
        // 本地刚拖完排序、服务端还没确认：先别用旧顺序盖回去
        if (System.currentTimeMillis() < queueOrderHoldUntil) return
        val state = playback.state.value
        val current = state.currentSong ?: return
        if (room.currentSong?.key != current.key) return
        val sameQueue = state.queue.size == queue.size &&
            state.queue.indices.all { state.queue[it].key == queue[it].key }
        if (sameQueue && state.currentIndex == room.currentIndex) return
        playback.syncQueue(queue, room.currentIndex.coerceIn(0, queue.lastIndex))
    }

    private fun isHost(room: ListenRoom): Boolean {
        val me = accounts.session.value?.id ?: return false
        // 老房间可能没落 hostUid：退回「第一个成员」当房主，别让房间没人能切歌
        val host = room.hostUid.ifBlank { room.members.firstOrNull()?.id.orEmpty() }
        return host.isNotBlank() && me == host
    }

    private companion object {
        /** 常态轮询间隔。 */
        const val POLL_MS = 4_000L
        /** 刚看到状态变化 / 自己刚操作完时的快轮询间隔。 */
        const val FAST_POLL_MS = 1_200L
        /** 快轮询持续多久。 */
        const val FAST_WINDOW_MS = 8_000L
        /** 进度差在这个范围内算同步，不 seek。 */
        const val DRIFT_MS = 10_000L
        /** 房间这首离结尾不到这个距离时不做「往回拽」。 */
        const val TAIL_MS = 5_000L
        const val END_EPSILON_MS = 700L
        const val SEEK_SETTLE_MS = 200L
        /** 连续纠偏的最短间隔，避免 seek 打摆子。 */
        const val SEEK_GAP_MS = 3_000L
        const val PUSH_GAP_MS = 2_500L
        const val PUSH_MIN_GAP_MS = 600L
        /** 同一次切歌失败后的重试间隔。 */
        const val ADOPT_RETRY_MS = 3_000L
        const val AUTO_ADVANCE_GAP_MS = 12_000L
        /** 收听心跳上报间隔（攒够这么久报一次）。 */
        const val HEARTBEAT_MS = 8_000L
        /** 拖完排序后最多按住本地顺序多久（请求回来会提前放行）。 */
        const val QUEUE_HOLD_MS = 15_000L
    }
}
