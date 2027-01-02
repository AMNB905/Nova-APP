package com.am.music.data.stats

import android.os.SystemClock
import com.am.music.data.model.Song
import com.am.music.playback.PlaybackManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 听歌统计采集器：进程级常驻，只在真正出声播放时按秒采样。
 *
 * 口径与「听歌时长」上报一致——只有播放器确实在播（isPlaying && playWhenReady）才记，
 * 暂停、缓冲、未登录被拦截都不计；按本机真实经过的墙钟累加，seek 和一起听对齐进度
 * 都不会丢账。上一拍还在播时，这一拍先把经过的时间记到上一首（上一首可能刚好切走/暂停），
 * 再更新状态，所以切歌和暂停不会记错歌。
 *
 * 暂停/停止时不轮询、不唤醒，直接挂起等播放状态回来；播放中若卡住超过
 * [MAX_STEP_MS] 说明进程被挂起过，不补记。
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
        var countedKey: String? = null
        while (currentCoroutineContext().isActive) {
            // 没在播就挂起，别再每秒醒一次空转耗电
            val started = playbackManager.state.first { state ->
                state.isPlaying && state.playWhenReady && state.currentSong != null
            }
            var song = started.currentSong ?: continue
            var lastAtElapsed = SystemClock.elapsedRealtime()
            var lastPositionMs = started.positionMs
            // 回忆坐标：换到一首新歌才计一次播放；暂停后继续同一首不重复计。
            if (song.key != countedKey) {
                countedKey = song.key
                runCatching { repository.recordPlay(song) }
            }

            while (currentCoroutineContext().isActive) {
                // 等下一个 1 秒采样点，或者更早点被切歌/暂停叫醒
                val changed = withTimeoutOrNull(TICK_MS) {
                    playbackManager.state.first { state ->
                        val nowSong = state.currentSong
                        val stillPlaying = state.isPlaying && state.playWhenReady && nowSong != null
                        !stillPlaying || nowSong?.key != song.key
                    }
                }
                val nowElapsed = SystemClock.elapsedRealtime()
                val wall = nowElapsed - lastAtElapsed
                lastAtElapsed = nowElapsed

                if (wall in 1L..MAX_STEP_MS) {
                    runCatching { repository.record(song, wall, forceFlush = false) }
                }

                if (changed == null) {
                    // 单曲循环 / 手动拖回开头：同一首歌从头再播一遍，再记一次播放。
                    val now = playbackManager.state.value
                    val position = now.positionMs
                    if (now.currentSong?.key == song.key && now.isPlaying && now.playWhenReady &&
                        lastPositionMs - position > 3_000L && position < 3_000L
                    ) {
                        runCatching { repository.recordPlay(song) }
                    }
                    lastPositionMs = position
                    continue
                }

                runCatching { repository.flush() }
                val nextSong = changed.currentSong
                if (!changed.isPlaying || !changed.playWhenReady || nextSong == null) {
                    if (nextSong == null) countedKey = null
                    break
                }
                song = nextSong
                lastPositionMs = changed.positionMs
                if (nextSong.key != countedKey) {
                    countedKey = nextSong.key
                    runCatching { repository.recordPlay(nextSong) }
                }
            }
        }
    }

    private companion object {
        const val TICK_MS = 1_000L
        const val MAX_STEP_MS = 2_000L
    }
}