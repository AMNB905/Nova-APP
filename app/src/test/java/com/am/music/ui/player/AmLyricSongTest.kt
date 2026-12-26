package com.am.music.ui.player

import com.am.music.data.model.LyricLine
import com.am.music.data.model.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AmLyricSongTest {

    @Test
    fun lineOnlyLyricsBecomeLineTimedSong() {
        val song = toLyricSong(
            listOf(
                LyricLine(timeMs = 1_000L, text = "第一句"),
                LyricLine(timeMs = 4_500L, text = "第二句"),
            ),
            durationMs = 30_000L,
        )

        assertEquals("Line", song.timing)
        assertEquals(30_000L, song.duration)
        assertEquals(2, song.lines.size)
        assertEquals(1_000L, song.lines[0].begin)
        assertEquals(4_500L, song.lines[0].end)
        assertEquals("第一句", song.lines[0].main.text)
        assertTrue(song.lines[0].main.tokens.isEmpty())
        assertEquals(4_500L, song.lines[1].begin)
        assertEquals(30_000L, song.lines[1].end)
    }

    @Test
    fun wordTimedLyricsKeepPerWordTimes() {
        val song = toLyricSong(
            listOf(
                LyricLine(
                    timeMs = 1_000L,
                    text = "晴天",
                    words = listOf(LyricWord(1_000L, "晴"), LyricWord(1_300L, "天")),
                ),
                LyricLine(timeMs = 3_000L, text = "下一句"),
            ),
            durationMs = 10_000L,
        )

        assertEquals("Word", song.timing)
        val first = song.lines[0]
        assertEquals(2, first.main.tokens.size)
        assertEquals(1_000L, first.main.tokens[0].begin)
        assertEquals(1_300L, first.main.tokens[0].end)
        assertEquals("晴", first.main.tokens[0].text)
        assertEquals(1_300L, first.main.tokens[1].begin)
        assertEquals(3_000L, first.main.tokens[1].end)
        assertEquals("天", first.main.tokens[1].text)
        // 第二句没有逐字时间，只保留整句
        assertTrue(song.lines[1].main.tokens.isEmpty())
        assertEquals("下一句", song.lines[1].main.text)
    }

    @Test
    fun mergedPartsWithTimesBecomeTokens() {
        val song = toLyricSong(
            listOf(
                LyricLine(
                    timeMs = 0L,
                    text = "我们重复沉默这样子",
                    parts = listOf(LyricWord(0L, "我们重复沉默"), LyricWord(1_200L, "这样子")),
                ),
            ),
            durationMs = 5_000L,
        )

        assertEquals("Word", song.timing)
        val tokens = song.lines[0].main.tokens
        assertEquals(2, tokens.size)
        assertEquals(0L, tokens[0].begin)
        assertEquals(1_200L, tokens[0].end)
        assertEquals("我们重复沉默", tokens[0].text)
        assertEquals(1_200L, tokens[1].begin)
        assertEquals(5_000L, tokens[1].end)
    }

    @Test
    fun whitespaceOnlyWordFoldsIntoSpaceAfter() {
        val song = toLyricSong(
            listOf(
                LyricLine(
                    timeMs = 0L,
                    text = "Hello world",
                    words = listOf(
                        LyricWord(0L, "Hello"),
                        LyricWord(300L, " "),
                        LyricWord(500L, "world"),
                    ),
                ),
            ),
            durationMs = 2_000L,
        )

        val tokens = song.lines[0].main.tokens
        assertEquals(2, tokens.size)
        assertTrue(tokens[0].spaceAfter)
        assertFalse(tokens[1].spaceAfter)
        assertEquals("world", tokens[1].text)
    }

    @Test
    fun engineAcceptsConvertedSongs() {
        val lineSong = toLyricSong(
            listOf(
                LyricLine(timeMs = 1_000L, text = "第一句"),
                LyricLine(timeMs = 4_500L, text = "第二句"),
            ),
            durationMs = 30_000L,
        )
        val wordSong = toLyricSong(
            listOf(
                LyricLine(
                    timeMs = 1_000L,
                    text = "晴天",
                    words = listOf(LyricWord(1_000L, "晴"), LyricWord(1_300L, "天")),
                ),
                LyricLine(timeMs = 3_000L, text = "整句"),
                LyricLine(timeMs = 12_000L, text = "间奏之后"),
            ),
            durationMs = 20_000L,
        )

        assertNotNull(io.github.zennmn.lyrickt.NativeLyricsView.prepareSong(lineSong))
        assertNotNull(io.github.zennmn.lyrickt.NativeLyricsView.prepareSong(wordSong))
    }

    @Test
    fun linesAreSortedAndEmptyLinesDropped() {
        val song = toLyricSong(
            listOf(
                LyricLine(timeMs = 2_000L, text = "后面"),
                LyricLine(timeMs = 500L, text = "前面"),
                LyricLine(timeMs = 900L, text = "   "),
            ),
            durationMs = 0L,
        )

        assertEquals(2, song.lines.size)
        assertEquals(500L, song.lines[0].begin)
        assertEquals(2_000L, song.lines[0].end)
        assertEquals(2_000L, song.lines[1].begin)
        assertEquals(2_001L, song.lines[1].end)
        assertEquals("后面", song.lines[1].main.text)
    }
}