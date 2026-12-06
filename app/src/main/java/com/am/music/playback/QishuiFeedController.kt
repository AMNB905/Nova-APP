package com.am.music.playback

import android.util.Log
import com.am.music.data.model.Song
import com.am.music.data.online.OnlineMusicRepository
import com.am.music.data.online.QishuiFeedPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 汽水推荐流的进程级续载控制器。
 *
 * 之前续载逻辑放在 OnlineMusicViewModel 里：ViewModel 随导航出栈被销毁后 feedActive 一并丢失，
 * 表现为「切完 6 首就不再加载新歌」。挪到 AppContainer 常驻后与页面生命周期解耦——
 * 用户切 tab、进播放页、杀掉界面，只要进程活着就续载。
 *
 * 触发口径：
 * - 播放状态每次变化都检查一次（队尾剩 ≤ [PREFETCH_THRESHOLD] 首就拉下一批）；
 * - 另加一条周期兜底 tick：快进快切时 state 变化很密，但万一卡在阈值边界没触发，
 *   每 [TICK_MS] 也会补一次检查；
 * - 队列上下文被换掉（当前歌不在推荐流集合里）就自动退出，不污染正常播放。
 *
 * 0.7.45 两个修复：
 * 1. **session 改成显式计数器**。以前靠 `fed.size / 6 + 1` 推——服务端那一轮返回的全是
 *    已听过的歌（fresh 为空）时 `fed` 不增长，session 永远是同一个值，于是每次都拿回
 *    同样 6 首：用户看到的就是「只有 6 首，切完再也不补」。现在每发一次请求就 +1，
 *    这一轮全是重复就立刻换下一轮再要，连续几轮都不行才退避一会儿。
 * 2. **新歌接到队尾**（[PlaybackManager.appendToQueue]），不再插到当前歌后面。
 */
class QishuiFeedController(
    private val playbackManager: PlaybackManager,
    private val repository: OnlineMusicRepository,
    private val scope: CoroutineScope,
) {
    private var active = false

    /** 已喂进队列的推荐流歌曲。collect/tick/主线程多方读写，用 COW 列表避免并发修改。 */
    private val fed = java.util.concurrent.CopyOnWriteArrayList<Song>()
    private var inFlight = false

    /** 推荐流会话轮次：每次请求都自增，不再从 fed 大小反推。 */
    private var session = 1

    /** 连续几轮都拿不到新歌时先歇一会儿，别每 8 秒打一趟接口。 */
    private var cooldownUntil = 0L
    private var emptyRounds = 0

    init {
        scope.launch {
            playbackManager.state.collect { check(it) }
        }
        // 兜底 tick：常驻但 inactive 时 check 直接返回，零请求零开销
        scope.launch {
            while (true) {
                delay(TICK_MS)
                check(playbackManager.state.value)
            }
        }
    }

    /**
     * 汽水推荐入口：拉第一批 → 整条入队起播 → 回调打开播放页。
     *
     * 取数留在 IO；但 [playbackManager.playContext]（里面有 MediaController 调用）和
     * [onReady]（页面导航）必须回主线程——0.7.28 把这段整个搬进 IO 协程后，
     * 跨线程调导航会让导航栈进入未定义状态，表现就是「点完推荐流整个 App 点不动」。
     */
    fun start(onError: (String) -> Unit, onReady: () -> Unit) {
        if (inFlight) return
        inFlight = true
        scope.launch {
            try {
                session = 1
                emptyRounds = 0
                cooldownUntil = 0L
                val page = fetch(emptyList(), session)
                val songs = page?.songs
                // 每次只取一小批（6 首），靠预加载接力；session 用它给的下一轮值
                page?.let { session = it.nextSession }
                if (songs.isNullOrEmpty()) {
                    withContext(Dispatchers.Main) { onError("推荐流暂时取不到，检查网络") }
                    return@launch
                }
                active = true
                fed.clear()
                fed.addAll(songs)
                Log.d(TAG, "start: batch=${songs.size} nextSession=$session")
                withContext(Dispatchers.Main) {
                    playbackManager.playContext(songs, 0)
                    onReady()
                }
            } finally {
                inFlight = false
            }
        }
    }

    private fun check(state: PlaybackState) {
        if (!active) return
        if (inFlight) return
        if (System.currentTimeMillis() < cooldownUntil) return
        val current = state.currentSong
        // 用户去播别的歌（队列里已经没有推荐流成员）→ 退出续载，别把推荐混进正常队列
        if (current != null && fed.none { it.key == current.key }) {
            Log.d(TAG, "context changed (${current.key} not in feed), stop preload")
            stop()
            return
        }
        val remaining = state.queue.size - state.currentIndex - 1
        if (remaining > PREFETCH_THRESHOLD) return
        // 队列是否已经见底（当前就是最后一首）：见底且停播时，追加完要把新一批接上继续放
        val atEnd = state.queue.isNotEmpty() && state.currentIndex >= state.queue.size - 1
        Log.d(TAG, "prefetch trigger: remaining=$remaining atEnd=$atEnd fed=${fed.size} session=$session")
        inFlight = true
        scope.launch {
            try {
                val known = fed.mapTo(HashSet()) { it.key }
                var fresh = emptyList<Song>()
                var round = 0
                // 一批 6 首；万一这一批全是听过的或请求失败，就顺着 nextSession 换一批，
                // 最多 [MAX_ROUNDS] 轮，轮与轮之间稍作退避，别无限打接口
                while (round < MAX_ROUNDS) {
                    round += 1
                    val page = fetch(fed.map { it.id }, session)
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
                    return@launch
                }
                emptyRounds = 0
                // appendToQueue / next() 里有 MediaController 调用，必须回主线程
                // （0.7.55 修复：appScope 跑在 Default 上，直接调会崩
                //   IllegalStateException: MediaController method is called from a wrong thread）
                withContext(Dispatchers.Main) {
                    fed.addAll(fresh)
                    playbackManager.appendToQueue(fresh)
                    PlaybackNotice.brief("已续载 ${fresh.size} 首推荐")
                    Log.d(TAG, "appended ${fresh.size}, queue=${playbackManager.state.value.queue.size}")
                    // 队列见底已经停播的场景：把刚追加的第一首接上，避免「切完了就哑火」
                    if (atEnd && !playbackManager.state.value.isPlaying) {
                        Log.d(TAG, "queue was dry, resume playback with appended songs")
                        playbackManager.next()
                    }
                }
            } finally {
                inFlight = false
            }
        }
    }

    private fun stop() {
        active = false
        fed.clear()
    }

    private suspend fun fetch(played: List<String>, session: Int): QishuiFeedPage? {
        var result: QishuiFeedPage? = null
        // 注意必须用 for+break：repeat 里的 return@repeat 是「继续下一轮」，
        // 之前写法在成功后还会再打两次同参请求，被限流返回 null 时会把好结果覆盖掉
        for (attempt in 0 until INITIAL_ATTEMPTS) {
            result = runCatching { repository.feedSongs(played, session) }.getOrNull()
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

        const val TAG = "NovaFeed"
    }
}

