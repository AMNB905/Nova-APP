package com.am.music.data.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricBundleParsingTest {

    @Test
    fun kugouKeepsOriginalAndTranslationSeparate() {
        val body = """
            {"code":0,"data":{
              "originalLrc":"[00:01.00]Hello\n[00:02.00]World",
              "wordTimedLyrics":"",
              "translationLrc":"[00:01.00]你好\n[00:02.00]世界"
            }}
        """.trimIndent()
        val bundle = MusicParsing.kugouLyricBundle(body)!!
        assertEquals("[00:01.00]Hello\n[00:02.00]World", bundle.lrc)
        assertEquals("[00:01.00]你好\n[00:02.00]世界", bundle.translationLrc)
        assertNull(bundle.romanLrc)
    }

    @Test
    fun neteaseFullKeepsTranslationAndRomanization() {
        val body = """
            {"code":0,"data":{
              "lrc":"[00:01.00]Hello",
              "yrc":"",
              "has_word":false,
              "tlyric":"[00:01.00]你好",
              "romalrc":"[00:01.00]hello roma"
            }}
        """.trimIndent()
        val bundle = MusicParsing.neteaseLyricBundle(body)!!
        assertEquals("[00:01.00]Hello", bundle.lrc)
        assertEquals("[00:01.00]你好", bundle.translationLrc)
        assertEquals("[00:01.00]hello roma", bundle.romanLrc)
    }

    @Test
    fun bodianKeepsTranslationWhenBackendProvidesIt() {
        val body = """
            {"code":200,"data":{
              "originalLrc":"[00:01.00]Hello",
              "wordTimedLyrics":"",
              "translationLrc":"[00:01.00]你好"
            }}
        """.trimIndent()
        val bundle = MusicParsing.bodianLyricBundle(body)!!
        assertEquals("[00:01.00]Hello", bundle.lrc)
        assertEquals("[00:01.00]你好", bundle.translationLrc)
    }
}
