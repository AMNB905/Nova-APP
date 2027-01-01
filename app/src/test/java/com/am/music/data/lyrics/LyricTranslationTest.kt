package com.am.music.data.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricTranslationTest {

    @Test
    fun attachesTranslationByTimestampAndSerializesRoundTrip() {
        val lines = LrcParser.parse("[00:01.00]Hello\n[00:05.00]World")
        val translated = LrcParser.attachTranslations(
            lines,
            "[00:01.00]你好\n[00:05.00]世界",
        )
        assertEquals(listOf("你好", "世界"), translated.map { it.translation })

        val serialized = LrcParser.serializeTranslations(translated)
        val restored = LrcParser.parse("[00:01.00]Hello\n[00:05.00]World")
        val roundTrip = LrcParser.attachTranslations(restored, serialized)
        assertEquals(listOf("你好", "世界"), roundTrip.map { it.translation })
    }

    @Test
    fun fallsBackToRomanizationOnlyWhenTranslationMissing() {
        val lines = LrcParser.parse("[00:02.00]夜空")
        val romanOnly = LrcParser.attachTranslations(lines, "[00:02.00]", "[00:02.00]yozora")
        assertEquals("yozora", romanOnly.single().translation)

        val translated = LrcParser.attachTranslations(
            lines,
            "[00:02.00]夜空之下",
            "[00:02.00]yozora",
        )
        assertEquals("夜空之下", translated.single().translation)
    }

    @Test
    fun joinsTranslationsForMergedLongLines() {
        val lines = LrcParser.parse(
            "[00:10.00]我们重复沉默\n[00:12.00]这样子单方面的守候",
        )
        assertEquals(1, lines.size)
        val translated = LrcParser.attachTranslations(
            lines,
            "[00:10.00]We repeat in silence\n[00:12.00]Waiting one-sidedly like this",
        )
        assertEquals("We repeat in silence Waiting one-sidedly like this", translated.single().translation)
    }

    @Test
    fun noTranslationKeepsLinesUntouched() {
        val lines = LrcParser.parse("[00:01.00]Hello")
        val result = LrcParser.attachTranslations(lines, "[ti:only]\n[00:01.00]")
        assertTrue(result.single().translation.isEmpty())
    }
}
