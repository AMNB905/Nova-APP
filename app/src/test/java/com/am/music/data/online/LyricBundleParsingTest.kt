package com.am.music.data.online

import com.am.music.data.lyrics.LrcParser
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

    /**
     * 网易云 yrc 括号里的字时间是绝对毫秒（与行头同基准），不能再加上行首。
     * 样本来自真实接口 1367452194：音频 time=284096ms，末行结束于 284090ms。
     */
    @Test
    fun neteaseYrcWordTimesAreAbsolute() {
        val body = """
            {"code":0,"data":{
              "has_word":true,
              "lrc":"[00:26.210]那年长街春意正浓\n[00:31.050]策马同游 烟雨如梦\n[00:38.510]檐下躲雨\n[00:41.000]第四句",
              "yrc":"{\"t\":0,\"c\":[{\"tx\":\"作词: \"},{\"tx\":\"某人\"}]}\n[26380,4210](26380,350,0)那(26730,300,0)年(27030,360,0)长(27390,510,0)街\n[30990,5110](30990,470,0)策(31460,320,0)马(31780,290,0)同(32070,1200,0)游\n[38740,1470](38740,270,0)檐(39010,390,0)下(39400,390,0)躲(39790,420,0)雨\n[41000,1000](41000,300,0)第(41300,300,0)四(41600,300,0)句"
            }}
        """.trimIndent()
        val converted = MusicParsing.yrcToWordLrc(
            "[26380,4210](26380,350,0)那(26730,300,0)年\n[30990,5110](30990,470,0)策(31460,320,0)马",
        )
        assertEquals("[00:26.380]那[00:26.730]年\n[00:30.990]策[00:31.460]马", converted)

        val bundle = MusicParsing.neteaseLyricBundle(body)!!
        val lines = LrcParser.parseOnline(bundle)
        assertEquals(4, lines.size)
        assertEquals(26_380L, lines[0].timeMs)
        assertEquals("那年长街", lines[0].text)
        assertEquals(listOf(26_380L, 26_730L, 27_030L, 27_390L), lines[0].words.map { it.timeMs })
        assertEquals(41_000L, lines[3].timeMs)
    }

    @Test
    fun neteaseYrcStillAcceptsRelativeWordTimes() {
        assertEquals(
            "[00:01.000]故[00:01.300]事",
            MusicParsing.yrcToWordLrc("[1000,1000](0,300,0)故(300,300,0)事"),
        )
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

    @Test
    fun qishuiKeepsTranslationAndRomanization() {
        val body = """
            {"code":0,"data":{
              "content":"[00:01.60]夢ならば",
              "translationLrc":"[00:01.60]如果只是一场梦",
              "romanLrc":"[00:01.60]yume naraba"
            }}
        """.trimIndent()
        val bundle = MusicParsing.qishuiLyricBundle(body)!!
        assertEquals("[00:01.60]夢ならば", bundle.lrc)
        assertEquals("[00:01.60]如果只是一场梦", bundle.translationLrc)
        assertEquals("[00:01.60]yume naraba", bundle.romanLrc)
        val lines = LrcParser.parseOnline(bundle)
        assertEquals(1, lines.size)
        assertEquals("如果只是一场梦", lines[0].translation)
    }

    @Test
    fun qishuiParsesRawTranslationsWhenBackendOnlyReturnsOriginalField() {
        val body = """
            {"code":0,"data":{
              "content":"[00:01.60]夢ならば",
              "translations":"{\"cn\":\"[00:01.60]如果只是一场梦\"}"
            }}
        """.trimIndent()
        val bundle = MusicParsing.qishuiLyricBundle(body)!!
        assertEquals("[00:01.60]如果只是一场梦", bundle.translationLrc)
    }
}
