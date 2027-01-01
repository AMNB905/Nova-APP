package com.am.music.ui.player

import androidx.compose.ui.graphics.Color
import com.am.music.data.model.ChorusSpan
import com.am.music.data.model.SongChorus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChorusSwellTest {

    private fun chorus(start: Long, end: Long, tentative: Boolean = false) =
        SongChorus(ChorusSpan(start, end, tentative))

    @Test
    fun mapsSpanToTrackFractionWithBloomPeak() {
        val swell = ChorusSwell.from(chorus(60_000, 110_000), durationMs = 200_000)!!
        assertEquals(0.3f, swell.main.start, 1e-4f)
        assertEquals(0.55f, swell.main.end, 1e-4f)
        assertEquals(0.3f + 0.25f * 0.42f, swell.main.peak, 1e-4f)
        assertEquals(1f, swell.main.prominence, 0f)
        assertTrue(swell.liftAt(0.425f, shoulder = 0.05f) > 0f)
        assertEquals(0f, swell.liftAt(0.05f, shoulder = 0.05f), 0f)
    }

    @Test
    fun rejectsInvalidOrOverlongSpans() {
        assertNull(ChorusSwell.from(null, 200_000))
        assertNull(ChorusSwell.from(chorus(10_000, 20_000), durationMs = 0))
        assertNull(ChorusSwell.from(chorus(0, 20_000), 200_000))
        assertNull(ChorusSwell.from(chorus(10_000, 150_000), 200_000)) // 70% of track
        assertNull(ChorusSwell.from(chorus(10_000, 10_500), 200_000)) // too narrow
    }

    @Test
    fun startOnlyUsesTentativeConservativeSpan() {
        val swell = ChorusSwell.from(chorus(100_000, 0, tentative = true), durationMs = 200_000)!!
        assertEquals(0.5f, swell.main.start, 1e-4f)
        assertEquals(0.6f, swell.main.end, 1e-4f)
        assertEquals(0.5f, swell.main.prominence, 0f)
        assertTrue(swell.main.isSecondary)
    }

    @Test
    fun startOnlySpanClampsToTrackEnd() {
        val swell = ChorusSwell.from(chorus(190_000, 0, tentative = true), durationMs = 200_000)!!
        assertEquals(0.95f, swell.main.start, 1e-4f)
        assertEquals(1f, swell.main.end, 1e-4f)
    }

    @Test
    fun tapInsideChorusSnapsToStartWhenPlaybackOutside() {
        val swell = ChorusSwell.from(chorus(60_000, 110_000), 200_000)!!
        val accent = ChorusAccent(swell, listOf(Color.White)) { 1f }
        // 播放头在副歌前，点副歌段中后部 → 跳到副歌起点
        assertEquals(0.3f, accent.resolveTap(0.42f, progress = 0.1f), 1e-4f)
        // 播放头已经在副歌里 → 不吸附，允许段内微调
        assertEquals(0.45f, accent.resolveTap(0.45f, progress = 0.35f), 1e-4f)
        // 点在副歌外 → 正常跳转
        assertEquals(0.8f, accent.resolveTap(0.8f, progress = 0.1f), 1e-4f)
    }

    @Test
    fun accentIsAbsentWithoutChorusAndRevealOnlyAfterSwell() {
        assertNull(ChorusSwell.from(null, durationMs = 200_000))
        assertNotNull(ChorusSwell.from(chorus(60_000, 110_000), 200_000))
    }
}
