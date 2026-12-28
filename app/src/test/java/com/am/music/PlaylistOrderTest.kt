package com.am.music.data.playlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistOrderTest {

    @Test
    fun decodeIgnoresBlankAndInvalidLines() {
        assertEquals(listOf(3L, 7L, 12L), PlaylistOrder.decode("3\n\nabc\n 7 \n12"))
        assertTrue(PlaylistOrder.decode(null).isEmpty())
    }

    @Test
    fun encodeRoundTrips() {
        val ids = listOf(9L, 2L, 5L)
        assertEquals(ids, PlaylistOrder.decode(PlaylistOrder.encode(ids)))
    }

    @Test
    fun applyPutsUnplacedFirstAndKeepsStoredOrderForTheRest() {
        val entries = listOf(1L, 2L, 3L, 4L)
        // 3、4 是新建的（不在已保存顺序里），按默认顺序排最前；剩下的按 2、1 的保存顺序。
        val result = PlaylistOrder.apply(listOf(2L, 1L), entries) { it }
        assertEquals(listOf(3L, 4L, 2L, 1L), result)
    }

    @Test
    fun applyWithoutStoredOrderKeepsDefaultOrder() {
        val entries = listOf(5L, 3L, 8L)
        assertEquals(entries, PlaylistOrder.apply(emptyList(), entries) { it })
    }

    @Test
    fun applyIgnoresDeletedIdsInStoredOrder() {
        val entries = listOf(1L, 2L)
        // 99 已删除：忽略它，剩下按 2、1。
        assertEquals(listOf(2L, 1L), PlaylistOrder.apply(listOf(99L, 2L, 1L), entries) { it })
    }
}