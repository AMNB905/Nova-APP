package com.am.music.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class AmPlayerControlsTest {

    @Test
    fun remainingTimeUsesMinusSign() {
        assertEquals("-1:26", formatRemaining(durationMs = 180_000L, positionMs = 94_000L))
        assertEquals("-3:00", formatRemaining(durationMs = 180_000L, positionMs = 0L))
    }

    @Test
    fun remainingTimeNeverGoesNegative() {
        assertEquals("-0:00", formatRemaining(durationMs = 1_000L, positionMs = 20_000L))
        assertEquals("-0:00", formatRemaining(durationMs = 0L, positionMs = 0L))
    }

    @Test
    fun volumeFractionMapsToLevelAndBack() {
        assertEquals(0, volumeLevelFor(0f, 0, 15))
        assertEquals(8, volumeLevelFor(0.5f, 0, 15))
        assertEquals(15, volumeLevelFor(1f, 0, 15))
        assertEquals(4, volumeLevelFor(0.2f, 2, 10))
        assertEquals(8f / 15f, volumeFraction(8, 0, 15), 1e-4f)
    }

    @Test
    fun volumeFractionClampsAndHandlesUnavailableStream() {
        assertEquals(0f, volumeFraction(-1, 0, 15), 0f)
        assertEquals(0f, volumeFraction(5, 5, 5), 0f)
        assertEquals(5, volumeLevelFor(0.5f, 5, 5))
        assertEquals(15, volumeLevelFor(2f, 0, 15))
    }
}