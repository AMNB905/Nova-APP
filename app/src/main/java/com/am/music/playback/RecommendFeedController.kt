package com.am.music.playback

import android.content.Context
import android.util.Log
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.data.online.FeedPage
import com.am.music.data.online.OnlineMusicRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 刷歌推荐流的进程级续载控制器（全音源）。
 *
 * 0.8.54 起从「只有汽水」扩成五个音源通用：入口出现在每个音源页签下，点一下按当前页签的
 * 音源取第一批（每批 6 首）整条入队起播；续载时继续向同一音源要下一批（网易云私人FM /
 * QQ 无限推荐流 / 酷狗发现+风格推荐 / 波点 recommendList / 汽水 luna feed），并把这一轮
 * 已喂过的歌曲 id 用 played 带回，避免重复。整条链路仍走进程级常驻，与页面生命周期解耦——
 * 用户切 tab、进播放页、杀掉界面，只要进程活着就续载。
 *
 * 触发口径：
 * - 播放状态每次变化都检查一次（队尾剩 ≤ [PREFETCH_THRESHOLD] 首就拉下一批）；
 * - 另加一条周期兜底 tick：快进快切时 state 变化很密，但万一卡在阈值边界没触发，
 *   每 [TICK_MS] 也会补一次检查；
 * - 队列上下文被换掉（当前歌不在推荐流集合里）就自动退出，不污染正常播放。
 *
 * 0.7.59 三个加固（修「死活不追加」）：
 * 1. **推荐上下文落盘**。以前 `active` 只活在内存里：App 进程被杀后队列由播放快照原样恢复，
 *    控制器却回到了「未激活」，恢复出来的 6 首推荐永远等不到续载——用户看到的就是
 *    「每次都只有 6 首」。现在 fed/session/active 持久化，冷启动直接接上；
 *    用户之后去播别的歌，上下文检查会自动停掉并清盘，不会污染正常播放。
 *    多音源后把音源（platform）也一并落盘，冷启动续载继续找原来的那家要歌。
 * 2. **检查永不失联**。collect 和 tick 两个循环以前对异常零防护，check 里任何一次抛错
 *    都会把循环整个打死且不再复活（tick 每 8 秒的兜底也随之消失）。现在每次检查都兜异常。
 * 3. **并发闸改原子**。`inFlight` 布尔在「状态流检查」和「周期 tick」两条路上竞争，
 *    以前可能双双放行（重复拉批）或卡死在 true。现在用 CAS 保证同一时刻只有一次拉批。
 * 4. **空队列守卫**（冷启动自启播修复）。restoreLastSession 要等 MediaController 连上才恢复队列，
 *    而本控制器一订阅就收到「队列还是空的」的第一帧——以前会带着持久化上下文直接拉批，
 *    appendToQueue 退化成 playContext，一打开 App 就自己放歌、还冲掉恢复中的队列。
 *    现在空队列绝不触发拉批，拉批期间队列被清空也丢弃批次等下次触发。
 *
 * 另外两处体验修正：
 * - 「队列见底自动接播」只在本进程真的播过时才触发——恢复出来的队列没播过就绝不自己出声；
 * - 见底却续载失败时给一句提示，不再无声无息。
 */
class RecommendFeedController(
    private val playbackManager: PlaybackManager,
    private val repository: OnlineMusicRepository,
    private val scope: CoroutineScope,
    context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private var active = false

    /** 当前推荐流所属音源（持久化，冷启动续载继续找同一家要歌）。 */
    @Volatile
    private var platform: OnlinePlatform = OnlinePlatform.QISHUI

    /** 已喂进队列的推荐流歌曲 key（"<platform>:<id>"）。collect/tick/主线程多方读写，用 COW 列表。 */
    private val fed = CopyOnWriteArrayList<String>()

    /** 同一时刻只允许一次拉批：start / check 两条路都走 CAS。 */
    private val inFlight = AtomicBoolean(false)

    /** 推荐流会话轮次：每次请求都自增，不从 fed 大小反推。 */
    private var session = 1

    /** 连续几轮都拿不到新歌时先歇一会儿，别每 8 秒打一趟接口。 */
    private var cooldownUntil = 0L
    private var emptyRounds = 0

    /** 本进程是否真的播出过声。恢复出来的队列在用户按下播放前绝不自动出声。 */
    private var everPlayed = false

    init {
        restore()
        scope.launch {
            playbackManager.state.collect { state ->
                runCatching { check(state) }
                    .onFailure { Log.w(TAG, "check crashed", it) }
            }
        }
        // 兜底 tick：常驻但 inactive 时 check 直接返回，零请求零开销
        scope.launch {
            while (true) {
                delay(TICK_MS)
                runCatching { check(playbackManager.state.value) }
                    .onFailure { Log.w(TAG, "tick check crashed", it) }
            }
        }
    }

    /**
     * 刷歌推荐入口：按当前页签音源拉第一批 → 整条入队起播 → 回调打开播放页。
     *
     * 取数留在 IO；但 [playbackManager.playContext]（里面有 MediaController 调用）和
     * [onReady]（页面导航）必须回主线程——0.7.28 把这段整个搬进 IO 协程后，
     * 跨线程调导航会让导航栈进入未定义状态，表现就是「点完推荐流整个 App 点不动」。
     */
    fun start(source: OnlinePlatform, onError: (String) -> Unit, onReady: () -> Unit) {
        if (!inFlight.compareAndSet(false, true)) return
        platform = source
        scope.launch {
            try {
                session = 1
                emptyRounds = 0
                cooldownUntil = 0L
                val page = fetch(platform, emptyList(), session)
                val songs = page?.songs
                // 每次只取一小批（6 首），靠预加载接力；session 用它给的下一轮值
                page?.let { session = it.nextSession }
                if (songs.isNullOrEmpty()) {
                    withContext(Dispatchers.Main) { onError("推荐流暂时取不到，检查网络") }
                    return@launch
                }
                active = true
                fed.clear()
                fed.addAll(songs.map { it.key })
                persist()
                Log.d(TAG, "start: platform=${platform.key} batch=${songs.size} nextSession=$session")
                withContext(Dispatchers.Main) {
                    playbackManager.playContext(songs, 0)
                    onReady()
                }
            } finally {
                inFlight.set(false)
            }
        }
    }

    private fun check(state: PlaybackState) {
        if (state.isPlaying) everPlayed = true
        if (!active) return
        // 冷启动窗口守卫：进程刚起、播放队列还没从快照恢复时 state.queue 是空的，
        // 此时带着持久化的推荐上下文去拉批，appendToQueue 会走 playContext 自动出声、
        // 还把恢复中的队列整个冲掉——表现为「一打开 App 就自己放歌」。空队列绝不续载。
        if (state.queue.isEmpty()) return
        if (inFlight.get()) return
        if (System.currentTimeMillis() < cooldownUntil) return
        val current = state.currentSong
        // 用户去播别的歌（队列里已经没有推荐流成员）→ 退出续载，别把推荐混进正常队列
        if (current != null && !fed.contains(current.key)) {
            Log.d(TAG, "context changed (${current.key} not in feed), stop preload")
            stop()
            return
        }
        val remaining = state.queue.size - state.currentIndex - 1
        if (remaining > PREFETCH_THRESHOLD) return
        // 队列是否已经见底（当前就是最后一首）：见底且停播时，追加完要把新一批接上继续放
        val atEnd = state.queue.isNotEmpty() && state.currentIndex >= state.queue.size - 1
        Log.d(TAG, "prefetch trigger: remaining=$remaining atEnd=$atEnd fed=${fed.size} session=$session")
        if (!inFlight.compareAndSet(false, true)) return
        scope.launch {
            try {
                val known = fed.toHashSet()
                // played 只带最近一段，队列续得再长 URL 也不会无限膨胀
                val playedIds = fed.map { it.substringAfter(':') }.takeLast(MAX_PLAYED_IDS)
                var fresh = emptyList<Song>()
                var round = 0
                // 一批 6 首；万一这一批全是听过的或请求失败，就顺着 nextSession 换一批，
                // 最多 [MAX_ROUNDS] 轮，轮与轮之间稍作退避，别无限打接口
                while (round < MAX_ROUNDS) {
                    round += 1
                    val page = fetch(platform, playedIds, session)
                    if (page == null) {
                        Log.d(TAG, "round $round: request failed, retry")
                        delay(RETRY_DELAY_MS)
                        continue
                    }
                    session = page.nextSession
                    if (page.songs.isEmpty()) {
                        Log.d(TAG, "round $round: empty page, next session")
                        delay(RETRY_DELAY_MS)
                        continue
                    }
                    fresh = page.songs.filter { it.key !in known }
                    Log.d(TAG, "round $round: got ${page.songs.size}, fresh=${fresh.size}")
                    if (fresh.isNotEmpty()) break
                }
                if (fresh.isEmpty()) {
                    emptyRounds += 1
                    Log.d(TAG, "no fresh after $round rounds, emptyRounds=$emptyRounds")
                    // 连续 3 次都补不到：退避 60 秒，避免空转打接口；之后 tick 会自然重试
                    if (emptyRounds >= 3) {
                        cooldownUntil = System.currentTimeMillis() + COOLDOWN_MS
                        emptyRounds = 0
                    }
                    // 队列已经见底还补不上：给用户一句话，别让人对着「切完了就哑火」猜原因
                    if (atEnd && !playbackManager.state.value.isPlaying) {
                        PlaybackNotice.brief("推荐续载失败，稍后再试")
                    }
                    return@launch
                }
                emptyRounds = 0
                // appendToQueue / next() 里有 MediaController 调用，必须回主线程
                // （0.7.55 修复：appScope 跑在 Default 上，直接调会崩
                //   IllegalStateException: MediaController method is called from a wrong thread）
                withContext(Dispatchers.Main) {
                    // 拉批期间队列可能被清掉（clearQueue / 服务重连窗口）：此时不追加也不起播，
                    // 等队列恢复后 tick 会带着非空队列重新触发，批次不会丢
                    if (playbackManager.state.value.queue.isEmpty()) {
                        Log.d(TAG, "queue cleared while fetching, drop batch")
                        return@withContext
                    }
                    fed.addAll(fresh.map { it.key })
                    persist()
                    playbackManager.appendToQueue(fresh)
                    PlaybackNotice.brief("已续载 ${fresh.size} 首推荐")
                    Log.d(TAG, "appended ${fresh.size}, queue=${playbackManager.state.value.queue.size}")
                    // 队列见底已经停播的场景：把刚追加的第一首接上，避免「切完了就哑火」。
                    // 但恢复出来的队列本进程还没播出过声时绝不自作主张——用户还没按播放呢
                    if (atEnd && !playbackManager.state.value.isPlaying && everPlayed) {
                        Log.d(TAG, "queue was dry, resume playback with appended songs")
                        playbackManager.next()
                    }
                }
            } finally {
                inFlight.set(false)
            }
        }
    }

    private fun stop() {
        active = false
        fed.clear()
        persist()
    }

    private fun persist() {
        prefs.edit()
            .putBoolean(KEY_ACTIVE, active)
            .putInt(KEY_SESSION, session)
            .putString(KEY_FED, fed.joinToString(","))
            .putString(KEY_PLATFORM, platform.key)
            .putLong(KEY_SAVED_AT, System.currentTimeMillis())
            .apply()
    }

    /** 进程冷启动：把上次的推荐上下文接回来，恢复出的队列才等得到续载。 */
    private fun restore() {
        val savedAt = prefs.getLong(KEY_SAVED_AT, 0L)
        if (savedAt <= 0L || System.currentTimeMillis() - savedAt > STALE_MS) {
            prefs.edit().clear().apply()
            return
        }
        active = prefs.getBoolean(KEY_ACTIVE, false)
        session = prefs.getInt(KEY_SESSION, 1)
        // 老版本没有 platform 字段：当年只有汽水推荐流，缺省就是汽水
        platform = OnlinePlatform.fromKey(prefs.getString(KEY_PLATFORM, null)) ?: OnlinePlatform.QISHUI
        fed.clear()
        fed.addAll(
            (prefs.getString(KEY_FED, "") ?: "")
                .split(',')
                .map { it.trim() }
                .filter { it.contains(':') }
        )
        if (active && fed.isEmpty()) active = false
        if (active) Log.d(TAG, "restored feed context: platform=${platform.key} session=$session fed=${fed.size}")
    }

    private suspend fun fetch(source: OnlinePlatform, played: List<String>, session: Int): FeedPage? {
        var result: FeedPage? = null
        // 注意必须用 for+break：repeat 里的 return@repeat 是「继续下一轮」，
        // 之前写法在成功后还会再打两次同参请求，被限流返回 null 时会把好结果覆盖掉
        for (attempt in 0 until INITIAL_ATTEMPTS) {
            result = runCatching { repository.feedSongs(source, played, session) }.getOrNull()
            if (result != null) break
            if (attempt < INITIAL_ATTEMPTS - 1) delay(RETRY_DELAY_MS * (attempt + 1))
        }
        return result
    }

    private companion object {
        /** 队尾剩 ≤3 首（即本批 6 首里播到 3/6）后，下一次切歌检查就会立即并行拉下一批，
         *  追加到队尾；检查挂在播放状态流上，切歌动作本身不被请求阻塞。 */
        const val PREFETCH_THRESHOLD = 3
        const val INITIAL_ATTEMPTS = 3
        const val RETRY_DELAY_MS = 1200L

        /** 一轮全是重复/失败时最多连着换几轮 session。 */
        const val MAX_ROUNDS = 4

        /** 连续多轮补不到新歌后的冷却时间。 */
        const val COOLDOWN_MS = 60_000L

        /** 兜底 tick 周期：比轮询阈值松，只为补漏，不制造额外请求。 */
        const val TICK_MS = 8_000L

        /** played 参数最多带多少个 id：防 URL 无限膨胀。 */
        const val MAX_PLAYED_IDS = 60

        /** 落盘上下文的保质期：超过一天不认（用户早就换上下文了）。 */
        const val STALE_MS = 24 * 60 * 60 * 1000L

        const val PREFS = "nova_feed"
        const val KEY_ACTIVE = "active"
        const val KEY_SESSION = "session"
        const val KEY_FED = "fed"
        const val KEY_PLATFORM = "platform"
        const val KEY_SAVED_AT = "savedAt"

        const val TAG = "NovaFeed"
    }
}