package com.am.music.ui.components

import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedCoverFlightPortTest {
    @Test
    fun dragOpenThresholdsMatchNeriPlayer() {
        assertFalse(shouldOpenNowPlayingFromDrag(0.2f, 0f))
        assertTrue(shouldOpenNowPlayingFromDrag(0.31f, 0f))
        assertTrue(shouldOpenNowPlayingFromDrag(0.05f, -901f))
        assertFalse(shouldOpenNowPlayingFromDrag(0.04f, -1000f))
        assertFalse(shouldOpenNowPlayingFromDrag(0.8f, 601f))
    }

    @Test
    fun uprightTurnPicksTheShortestDirection() {
        assertEquals(0f, uprightTurn(0f), 0f)
        assertEquals(0f, uprightTurn(360f), 0f)
        assertEquals(30f, uprightTurn(390f), 0f)
        assertEquals(-30f, uprightTurn(330f), 0f)
        assertEquals(-180f, uprightTurn(180f), 0f)
    }

    @Test
    fun turnedCoverScaleOnlyGrowsForSquareCovers() {
        assertEquals(1f, turnedCoverScale(0f, 24f, 200f), 0f)
        assertEquals(1f, turnedCoverScale(45f, 100f, 200f), 0.001f)
        assertEquals(1.4142f, turnedCoverScale(45f, 0f, 200f), 0.01f)
        assertFalse(turnedCoverScale(45f, 0f, 200f) < 1f)
    }

    @Test
    fun sharedFlightLerpsBoundsCornersAndTurn() = runBlocking {
        val state = SharedCoverFlightState()
        state.reportSource(Rect(10f, 20f, 50f, 60f), 8f, null)
        state.reportTarget(Rect(100f, 100f, 300f, 300f), 20f)
        state.beginLinked()
        state.progress.snapTo(0.5f)

        val frame = state.currentFrame()!!
        assertEquals(Rect(55f, 60f, 175f, 180f), frame.bounds)
        assertEquals(14f, frame.cornerPx, 0f)
        assertEquals(0f, frame.turn, 0f)
        assertFalse(state.hidesCovers)
    }

    @Test
    fun stowedMiniPlayerKeepsRestingBoundsAndIgnoresClippedReports() {
        val state = SharedCoverFlightState()
        val cover = Rect(112f, 700f, 160f, 748f)
        val capsule = Rect(96f, 688f, 1200f, 768f)
        state.reportSource(cover, 10f, null)
        state.reportMiniPlayerContainer(capsule)

        state.miniPlayerStowed = true
        state.reportSource(Rect(112f, 766f, 160f, 768f), 10f, null)
        state.reportMiniPlayerContainer(Rect(96f, 766f, 1200f, 768f))
        assertEquals(cover, state.miniCoverBounds)
        assertEquals(capsule, state.miniPlayerContainerBounds)

        state.miniPlayerStowed = false
        val next = Rect(20f, 500f, 68f, 548f)
        state.reportSource(next, 10f, null)
        assertEquals(next, state.miniCoverBounds)
    }

    @Test
    fun linkedMorphKeepsItsSourceWhileMiniPlayerExits() = runBlocking {
        val state = SharedCoverFlightState()
        val cover = Rect(112f, 700f, 160f, 748f)
        val capsule = Rect(96f, 688f, 1200f, 768f)
        state.reportSource(cover, 10f, null)
        state.reportMiniPlayerContainer(capsule)
        state.beginLinked()

        state.reportSource(Rect(120f, 730f, 164f, 768f), 9f, null)
        state.reportMiniPlayerContainer(Rect(110f, 720f, 1180f, 768f))
        assertEquals(cover, state.miniCoverBounds)
        assertEquals(capsule, state.miniPlayerContainerBounds)

        state.endLinked()
        val next = Rect(20f, 500f, 68f, 548f)
        state.reportSource(next, 10f, null)
        assertEquals(next, state.miniCoverBounds)
    }
}