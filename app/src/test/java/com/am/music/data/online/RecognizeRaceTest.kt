package com.am.music.data.online

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 听歌识曲双接口并发（[raceFirstNonNull]）的取舍规则。 */
class RecognizeRaceTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Test
    fun firstHitWinsWithoutWaitingForSlowOther() = runBlocking {
        val startedAt = System.nanoTime()
        val result = raceFirstNonNull(
            scope = scope,
            first = { delay(30); "qq" },
            second = { delay(2_000); "kugou" },
        )
        val costMs = (System.nanoTime() - startedAt) / 1_000_000
        assertEquals("qq", result)
        assertTrue("先出结果应立刻返回，不等待慢的一路（实际 ${costMs}ms）", costMs < 1_000)
    }

    @Test
    fun slowHitWinsWhenFastOtherMisses() = runBlocking {
        val result = raceFirstNonNull(
            scope = scope,
            first = { null },
            second = { delay(120); "kugou" },
        )
        assertEquals("kugou", result)
    }

    @Test
    fun fastMissWaitsForSecondHit() = runBlocking {
        val result = raceFirstNonNull(
            scope = scope,
            first = { delay(20); null },
            second = { delay(120); "kugou" },
        )
        assertEquals("kugou", result)
    }

    @Test
    fun slowFirstStillWinsWhenSecondMissesEarly() = runBlocking {
        val result = raceFirstNonNull(
            scope = scope,
            first = { delay(120); "qq" },
            second = { delay(20); null },
        )
        assertEquals("qq", result)
    }

    @Test
    fun bothMissReturnsNull() = runBlocking {
        val result = raceFirstNonNull<String>(
            scope = scope,
            first = { delay(20); null },
            second = { delay(60); null },
        )
        assertNull(result)
    }

    @Test
    fun failureOnOnePathFallsBackToOther() = runBlocking {
        val result = raceFirstNonNull(
            scope = scope,
            first = { throw IllegalStateException("qq 识曲挂了") },
            second = { delay(60); "kugou" },
        )
        assertEquals("kugou", result)
    }

    @Test
    fun bothFailReturnsNull() = runBlocking {
        val result = raceFirstNonNull<String>(
            scope = scope,
            first = { throw IllegalStateException("qq 识曲挂了") },
            second = { throw IllegalStateException("酷狗识曲挂了") },
        )
        assertNull(result)
    }
}