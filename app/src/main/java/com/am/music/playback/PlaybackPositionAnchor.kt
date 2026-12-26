package com.am.music.playback

/**
 * 播放器位置采样锚点：记录「这一刻读到的播放位置」，之后按经过的时间与倍速往前推。
 *
 * 播放器位置每 500ms 才轮询一次，而歌词渲染是逐帧的。直接把轮询值当歌词进度会慢半拍，
 * 等状态分发到歌词视图再重设锚点还会再多一层主线程延迟。这里保留采样时刻，让歌词
 * 每帧读取时自己补上这段经过时间，和音频真实进度对齐。
 */
internal class PlaybackPositionAnchor {
    @Volatile private var positionMs: Long = 0L
    @Volatile private var sampledAtMs: Long = 0L
    @Volatile private var playing: Boolean = false
    @Volatile private var speed: Float = 1f
    @Volatile private var hasSample: Boolean = false

    fun record(positionMs: Long, playing: Boolean, speed: Float, nowMs: Long) {
        this.positionMs = positionMs.coerceAtLeast(0L)
        this.playing = playing
        this.speed = speed.coerceAtLeast(0.1f)
        this.sampledAtMs = nowMs
        this.hasSample = true
    }

    fun positionAt(nowMs: Long): Long {
        if (!hasSample) return 0L
        if (!playing) return positionMs
        val elapsed = (nowMs - sampledAtMs).coerceAtLeast(0L)
        return positionMs + (elapsed * speed).toLong()
    }
}