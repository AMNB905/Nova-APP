package com.am.music.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AmCoverFlowTest {

    @Test
    fun paletteHasFiveOpaqueRoles() {
        val pixels = IntArray(64) { i ->
            when (i % 4) {
                0 -> 0xFFE24438.toInt()
                1 -> 0xFF2D4F9E.toInt()
                2 -> 0xFFF2C14E.toInt()
                else -> 0xFF1C1C22.toInt()
            }
        }
        val palette = extractCoverFlowPalette(pixels)
        assertEquals(5, palette.size)
        assertTrue(palette.all { ((it ushr 24) and 0xFF) == 0xFF })
    }

    @Test
    fun paletteTurnsWarmCoverIntoWarmAccent() {
        val pixels = IntArray(32) { 0xFFD94A36.toInt() }
        val palette = extractCoverFlowPalette(pixels)
        val accent = palette[1]
        val red = (accent ushr 16) and 0xFF
        val green = (accent ushr 8) and 0xFF
        val blue = accent and 0xFF
        assertTrue("accent should stay red-dominant", red > green && red > blue)
    }

    @Test
    fun transparentPixelsFallBackToDefaultPalette() {
        val palette = extractCoverFlowPalette(IntArray(16))
        assertEquals(5, palette.size)
        assertEquals(palette, extractCoverFlowPalette(IntArray(16)))
    }

    @Test
    fun blendingColorsMovesTowardsTarget() {
        assertEquals(0xFF000000.toInt(), blendCoverColors(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0f))
        assertEquals(0xFFFFFFFF.toInt(), blendCoverColors(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 1f))
        assertEquals(0xFF808080.toInt(), blendCoverColors(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0.5f))
    }
}