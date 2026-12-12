package com.am.music.data.account

import android.os.SystemClock
import com.am.music.data.lyrics.LyricsRepository
import com.am.music.data.model.LyricLine
import com.am.music.data.model.Song
import com.am.music.playback.PlaybackManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 播放侧的三件上报（0.7.37）：
 *
 * 1. **当前在听**：播放中每 2 秒看一次「歌 + 当前歌词行」，变了才往服务端推一条
 *    （`action=status`），他人主页 / 好友列表的「正在听」就是它。没在播就什么都不发，
 *    保留最后一条状态——和参考端的口径一致。
 * 2. **在线心跳**：登录态下每 60 秒 `action=heartbeat`，服务端刷新 `last_active`，
 *    别人看到的是「x 分钟前在线」。
 * 3. **听歌时长 / 播放次数**：按「一首歌一次会话」记账——同一首只累计真实播放的
 *    时间（按本机 elapsedRealtime 的 1 秒节拍累加，暂停不计；seek 和一起听里的
 *    进度对齐都不再丢账），累计满 20 秒才算听过，
 *    之后每多 30 秒落一次库（`listenSec` 累到「听歌时长」上），整首播完再发一条
 *    `type=complete` 让播放次数 +1。
 *
 * 为什么单独一个类：播放内核不该知道「账户」这回事，账户层也不该伸手到播放器里；
 * 这里只做「读播放状态 → 攒数 → 调账户接口」，两边都不需要为它改动。
 */
class ListeningReporter(
    private val playbackManager: PlaybackManager,
    private val accounts: AccountManager,
    private val lyricsRepository: LyricsRepository,
    private val scope: CoroutineScope,
) {

    private companion object {
        /** 主循环节拍：攒秒数、看进度都按这个粒度。 */
        const val TICK_MS = 1_000L

        /** 在听状态最多 2 秒推一次（歌词滚动就是这个节奏）。 */
        const val STATUS_TICK_MS = 2_000L

        /** 心跳间隔。 */
        const val HEARTBEAT_MS = 60_000L

        /** 一次会话累计听满这么久才算「听过」（不记流水账）。 */
        const val MIN_LISTEN_MS = 20_000L

        /** 累计满这么多就落一次库，App 被杀也不至于把时长全丢了。 */
        const val FLUSH_STEP_MS = 30_000L

        /** 单个节拍超过这个值说明进程被挂起过（不是真的在听），不算收听。 */
        const val MAX_STEP_MS = 1_500L

        /** 离结尾这么近就当整首播完（播放器尾部的 seek 抖动不进 complete 判定）。 */
        const val COMPLETE_TAIL_MS = 1_200L
    }

    // ── 会话账本（按歌曲会话，一切以 key 判断换没换歌） ──────
    private var sessionSong: Song? = null
    private var sessionListenedMs = 0L
    private var reportedSec = 0L
    private var lastPositionMs = 0L
    private var completeSent = false
    /** 上一次结算的本机时刻（elapsedRealtime），用来按「真实过了多久」记账。 */
    private var lastTickElapsedMs = 0L

    // ── 在听状态的缓存 ──────────────────────────────────────
    private var lyricSongKey: String? = null
    private var lyricLines: List<LyricLine> = emptyList()
    private var lastStatusSignature: String = ""

    private var started = false

    fun start() {
        if (started) return
        started = true
        // 上次没送出去的听歌记录先补上（后台被杀 / 断网时落过盘）
        scope.launch { runCatching { accounts.flushPendingHistory() } }
        scope.launch { heartbeatLoop() }
        scope.launch { playbackLoop() }
    }

    private suspend fun heartbeatLoop() {
        while (currentCoroutineContext().isActive) {
            if (accounts.isLoggedIn) {
                runCatching { accounts.heartbeat() }
            }
            delay(HEARTBEAT_MS)
        }
    }

    private suspend fun playbackLoop() {
        var lastStatusAt = 0L
        while (currentCoroutineContext().isActive) {
            val state = playbackManager.state.value
            trackSession()
            maybePushStatus(state.currentSong, state.positionMs, lastStatusAt)?.let { lastStatusAt = it }
            delay(TICK_MS)
        }
    }

    // ── 时长 / 次数 ────────────────────────────────────────

    /** 每秒结算一次会话：换歌先结旧账，再按真实经过的时间记账；到尾发 complete。 */
    private fun trackSession() {
        val state = playbackManager.state.value
        val song = state.currentSong
        val nowElapsed = SystemClock.elapsedRealtime()
        if (song?.key != sessionSong?.key) {
            finishSession(completed = false)
            sessionSong = song
            sessionListenedMs = 0L
            reportedSec = 0L
            completeSent = false
            lastPositionMs = state.positionMs
            lastTickElapsedMs = nowElapsed
            return
        }
        if (song == null) {
            lastTickElapsedMs = nowElapsed
            return
        }

        // 记账按「本机真实过了多久」，不再按进度条的差值：
        // 一起听里成员会被对齐房主进度（seek），拖动进度、码流重连也会让进度前后跳，
        // 按位置差算就会把这一整段当成「seek」丢掉——听了一整张歌单，时长和记录一条都没有。
        // 只要这一秒播放器确实在放，就算真的听了一秒。
        val wall = if (lastTickElapsedMs > 0L) nowElapsed - lastTickElapsedMs else 0L
        lastTickElapsedMs = nowElapsed
        val delta = state.positionMs - lastPositionMs
        lastPositionMs = state.positionMs
        // 单曲循环 / 手动拖回开头：新的一遍算新的 complete
        if (delta < -3_000L && state.positionMs < 3_000L) completeSent = false
        // 心跳节拍本身很稳（1 秒一次），超过 1.5 秒说明进程被挂起过，这一段不算收听
        if (state.isPlaying && state.playWhenReady && wall in 1..MAX_STEP_MS) {
            sessionListenedMs += wall
        }

        val duration = state.durationMs
        if (!completeSent && duration > 0 && state.positionMs >= duration - COMPLETE_TAIL_MS) {
            completeSent = true
            report(completed = true)
            return
        }
        // 长曲目中途落账：听满 20 秒之后，每多 30 秒推一段，别等切歌才记
        if (sessionListenedMs >= MIN_LISTEN_MS &&
            sessionListenedMs - reportedSec * 1000L >= FLUSH_STEP_MS
        ) {
            report(completed = false)
        }
    }

    /** 结一段会话：听够 20 秒就把还没上报的增量补一条 listen。 */
    private fun finishSession(completed: Boolean) {
        val song = sessionSong
        if (song == null || (completed && completeSent && reportedSec * 1000L >= sessionListenedMs)) {
            return
        }
        if (!completed && sessionListenedMs < MIN_LISTEN_MS) return
        report(completed = completed)
    }

    private fun report(completed: Boolean) {
        val song = sessionSong ?: return
        val totalSec = sessionListenedMs / 1000L
        val delta = (totalSec - reportedSec).coerceAtLeast(0L)
        if (!completed && delta <= 0L) return
        reportedSec = totalSec
        scope.launch { runCatching { accounts.recordHistory(song, delta, completed) } }
    }

    // ── 当前在听 ───────────────────────────────────────────

    /**
     * 只有在「歌换了」或「歌词行换了」时才真的发请求，返回下次允许发送的时间点。
     * 未登录、没在播都不发（保留服务端最后一条状态）。
     */
    private suspend fun maybePushStatus(song: Song?, positionMs: Long, lastStatusAt: Long): Long? {
        if (song == null || !accounts.isLoggedIn) return null
        val now = SystemClock.elapsedRealtime()
        if (now - lastStatusAt < STATUS_TICK_MS) return null

        val line = currentLyricLine(song, positionMs)
        val signature = song.key + "|" + line
        if (signature == lastStatusSignature) return null
        lastStatusSignature = signature

        val text = "正在听《${song.title}》- ${song.artist}".take(40)
        val cover = song.coverUrl ?: ""
        val songJson = CloudLibraryCodec.songToJson(song)
        runCatching { accounts.pushListeningStatus(text, cover, songJson, line) }
        return now
    }

    /** 当前高亮那一行歌词；没歌词、还没开口、或纯音乐占位行都当空串。 */
    private suspend fun currentLyricLine(song: Song, positionMs: Long): String {
        if (lyricSongKey != song.key) {
            lyricSongKey = song.key
            lyricLines = runCatching { lyricsRepository.readCache(song.key) }.getOrNull().orEmpty()
        }
        if (lyricLines.isEmpty()) return ""
        var text = ""
        for (line in lyricLines) {
            if (line.timeMs > positionMs) break
            text = line.text
        }
        return text.trim()
    }
}
