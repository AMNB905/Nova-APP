package com.am.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackPositionAnchorTest {
    @Test
    fun extrapolatesWhilePlaying() {
        val anchor = PlaybackPositionAnchor()
        anchor.record(positionMs = 10_000L, playing = true, speed = 1f, nowMs = 1_000L)
        assertEquals(10_250L, anchor.positionAt(1_250L))
        assertEquals(10_750L, anchor.positionAt(1_750L))
    }

    @Test
    fun extrapolationCompensatesDispatchDelayAfterSample() {
        val anchor = PlaybackPositionAnchor()
        // 采样发生在 1_000ms，真机主线程 300ms 后歌词视图才来读：仍应拿到真实播放进度 10_300ms。
        anchor.record(positionMs = 10_000L, playing = true, speed = 1f, nowMs = 1_000L)
        assertEquals(10_300L, anchor.positionAt(1_300L))
    }

    @Test
    fun usesPlaybackSpeed() {
        val anchor = PlaybackPositionAnchor()
        anchor.record(positionMs = 2_000L, playing = true, speed = 1.5f, nowMs = 100L)
        assertEquals(2_750L, anchor.positionAt(600L))
    }

    @Test
    fun holdsPositionWhilePausedOrBuffering() {
        val anchor = PlaybackPositionAnchor()
        anchor.record(positionMs = 3_000L, playing = false, speed = 1.25f, nowMs = 100L)
        assertEquals(3_000L, anchor.positionAt(9_999L))
    }

    @Test
    fun ignoresNegativeElapsedTime() {
        val anchor = PlaybackPositionAnchor()
        anchor.record(positionMs = 4_000L, playing = true, speed = 1f, nowMs = 5_000L)
        assertTrue(anchor.positionAt(4_900L) >= 4_000L)
    }
}