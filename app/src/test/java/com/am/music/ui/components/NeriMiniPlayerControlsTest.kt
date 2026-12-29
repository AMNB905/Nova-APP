package com.am.music.ui.components

import android.content.res.Configuration
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NeriMiniPlayerControlsTest {
    @Test
    fun phoneMiniPlayerKeepsSkipControls() {
        assertTrue(
            shouldShowMiniPlayerSkipControls(
                smallestScreenWidthDp = 360,
                availableSurfaceWidth = 328.dp,
                uiMode = Configuration.UI_MODE_TYPE_NORMAL,
            )
        )
    }

    @Test
    fun ultraNarrowSurfaceCanDropSkipControls() {
        assertFalse(
            shouldShowMiniPlayerSkipControls(
                smallestScreenWidthDp = 360,
                availableSurfaceWidth = 180.dp,
                uiMode = Configuration.UI_MODE_TYPE_NORMAL,
            )
        )
    }
}
