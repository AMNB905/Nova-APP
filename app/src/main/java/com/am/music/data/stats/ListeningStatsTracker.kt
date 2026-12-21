package com.am.music.data.stats

import android.os.SystemClock
import com.am.music.data.model.Song
import com.am.music.playback.PlaybackManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 听歌统计采集器：进程级常驻，每秒读一次真实播放状态。
 *
 * 口径与「听歌时长」上报一致——只有播放器确实在播（isPlaying && playWhenReady）才记，
 * 暂停、缓冲、未登录被拦截都不计；按本机真实经过的墙钟累加，seek 和一起听对齐进度
 * 都不会丢账。上一拍还在播时，这一拍先把经过的时间记到上一首（上一首可能刚好切走/暂停），
 * 再更新状态，所以切歌和暂停不会记错歌。
 */
class ListeningStatsTracker(
    private val playbackManager: PlaybackManager,
    private val repository: ListeningStatsRepository,
    private val scope: CoroutineScope,
) {
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch { runLoop() }
    }

    private suspend fun runLoop() {
        var lastAtElapsed = SystemClock.elapsedRealtime()
        var lastSong: Song? = null
        var lastPlaying = false

        while (currentCoroutineContext().isActive) {
            delay(TICK_MS)
            val nowElapsed = SystemClock.elapsedRealtime()
            val wall = nowElapsed - lastAtElapsed
            lastAtElapsed = nowElapsed

            val state = playbackManager.state.value
            val song = state.currentSong
            val playing = state.isPlaying && state.playWhenReady && song != null

            val previousSong = lastSong
            if (lastPlaying && previousSong != null) {
                // 超过上限说明进程被挂起过，这一拍不是真实连续收听，不补记。
                if (wall in 1L..MAX_STEP_MS) {
                    runCatching { repository.record(previousSong, wall, forceFlush = false) }
                }
                val sessionEnded = !playing || previousSong.key != song?.key
                if (sessionEnded) {
                    runCatching { repository.flush() }
                }
            }

            lastPlaying = playing
            lastSong = song
        }
    }

    private companion object {
        const val TICK_MS = 1_000L
        const val MAX_STEP_MS = 2_000L
    }
}