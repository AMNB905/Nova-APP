package com.am.music.playback

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 播放状态快照与落盘。
 *
 * 从 [PlaybackManager] 拆出来：把「播放器现在怎么样」抄成 [PlaybackState]、
 * 回填 ExoPlayer 实测时长、按节流节奏写「上次听到哪」、播放中的 500ms 位置轮询，
 * 都是只读状的同步工作，不参与切歌 / 队列编辑。
 */
internal class PlaybackStateSync(
    private val scope: CoroutineScope,
    private val queue: PlaybackQueue,
    private val stateFlow: MutableStateFlow<PlaybackState>,
    private val snapshotter: PlaybackSnapshotter,
    private val controller: () -> MediaController?,
    private val playMode: () -> PlayMode,
    private val speed: () -> Float,
) {
    private var positionJob: Job? = null

    /**
     * 只更新队列/下标，不去问播放器（isPlaying / currentPosition / duration 都是同步 binder 调用）。
     * 拖动排序每秒要重排十几次，用这个才不会把主线程拖住。
     */
    fun publishQueueOnly() {
        val last = stateFlow.value
        stateFlow.value = last.copy(queue = queue.virtual, currentIndex = queue.index)
    }

    fun sync() {
        val connected = controller() ?: return
        val realDuration = connected.duration
            .takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L
        // 播放器真正解码出长度后回填到曲目：一起听房间、歌词对齐都靠 Song.durationMs，
        // 而在线搜索接口给的时长经常是 0（尤其是汽水/波点）。
        if (realDuration > 0L && connected.playbackState == Player.STATE_READY) {
            patchCurrentDuration(connected, realDuration)
        }
        val virtual = queue.virtual
        val currentSong = if (queue.index in virtual.indices) {
            virtual[queue.index]
        } else {
            queue.win.getOrNull(connected.currentMediaItemIndex)?.song
        }
        stateFlow.value = PlaybackState(
            currentSong = currentSong,
            isPlaying = connected.isPlaying,
            playWhenReady = connected.playWhenReady,
            positionMs = connected.currentPosition.coerceAtLeast(0L),
            durationMs = realDuration,
            queue = virtual,
            currentIndex = queue.index,
            playMode = playMode(),
            speed = speed(),
        )
        persist()
    }

    /**
     * 把 ExoPlayer 实测时长补进当前曲目（只补元数据为 0 的）。
     *
     * 只在 STATE_READY 且「窗口里这一项就是虚拟队列当前项」时写，切歌瞬间不会把
     * 上一首的长度挂到新歌上；已经有非 0 时长的曲目保持原样。
     */
    private fun patchCurrentDuration(connected: MediaController, durationMs: Long) {
        val index = queue.index
        val virtual = queue.virtual
        if (index !in virtual.indices) return
        val song = virtual[index]
        if (song.durationMs > 0L) return
        val winIndex = queue.win.indexOfFirst { it.vIndex == index }
        if (winIndex < 0 || connected.currentMediaItemIndex != winIndex) return
        if (queue.win[winIndex].song.key != song.key) return
        val fixed = song.copy(durationMs = durationMs)
        queue.virtual = virtual.toMutableList().also { it[index] = fixed }
        queue.win[winIndex] = queue.win[winIndex].copy(song = fixed)
    }

    fun persist() = snapshotter.save(stateFlow.value)

    fun updatePositionPolling() {
        positionJob?.cancel()
        val connected = controller() ?: return
        if (!connected.isPlaying) return
        positionJob = scope.launch {
            while (isActive) {
                stateFlow.update { it.copy(positionMs = connected.currentPosition.coerceAtLeast(0L)) }
                persist()
                delay(500)
            }
        }
    }
}