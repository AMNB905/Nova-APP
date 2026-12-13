package com.am.music.playback

import com.am.music.data.model.Song

data class PlaybackState(
    val currentSong: Song? = null,
    val isPlaying: Boolean = false,
    /**
     * 「要放」的意图（Media3 的 playWhenReady）。
     *
     * 和 [isPlaying] 的区别很关键：缓冲、换源、切歌的那几百毫秒到几秒里，isPlaying 是 false，
     * 但用户的意图没变。一起听同步必须按意图比，否则每次缓冲都会被当成「用户按了暂停」。
     */
    val playWhenReady: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    /** 整条队列（歌单全量），包含还没签出直链的曲目——队列页据此显示全部，而不是只显示「已解析的几首」。 */
    val queue: List<Song> = emptyList(),
    val currentIndex: Int = -1,
    val playMode: PlayMode = PlayMode.LIST_LOOP,
    /** 倍速：0.75 / 1.0 / 1.25 / 1.5 / 2.0，跟着播放器一起存，回来还是这个速度。 */
    val speed: Float = 1f,
)
