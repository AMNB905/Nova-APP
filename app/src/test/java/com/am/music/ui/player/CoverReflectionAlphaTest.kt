package com.am.music.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverReflectionAlphaTest {

    @Test
    fun endpointsAreHiddenAndFull() {
        assertEquals(0f, coverReflectionAlpha(0f), 0.0001f)
        assertEquals(1f, coverReflectionAlpha(1f), 0.0001f)
    }

    @Test
    fun midpointIsSmoothstepHalf() {
        assertEquals(0.5f, coverReflectionAlpha(0.5f), 0.0001f)
    }

    @Test
    fun alphaIsClampedAndMonotonic() {
        assertEquals(0f, coverReflectionAlpha(-0.4f), 0.0001f)
        assertEquals(1f, coverReflectionAlpha(1.3f), 0.0001f)
        var last = -1f
        for (step in 0..20) {
            val value = coverReflectionAlpha(step / 20f)
            assertTrue("alpha must not decrease", value >= last)
            assertTrue("alpha stays in 0..1", value in 0f..1f)
            last = value
        }
    }

    @Test
    fun fadeInAndOutAreComplementary() {
        for (step in 0..10) {
            val p = step / 10f
            assertEquals(1f, coverReflectionAlpha(p) + coverReflectionAlpha(1f - p), 0.0001f)
        }
    }
}