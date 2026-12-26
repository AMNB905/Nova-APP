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
}