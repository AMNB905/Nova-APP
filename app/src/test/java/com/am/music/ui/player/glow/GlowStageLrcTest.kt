package com.am.music.ui.player.glow

import com.am.music.data.model.LyricLine
import com.am.music.data.model.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Test

class GlowStageLrcTest {

    @Test
    fun `整句行写成普通 lrc`() {
        val lines = listOf(
            LyricLine(timeMs = 1_500, text = "故事的小黄花"),
            LyricLine(timeMs = 61_234, text = "从出生那年就飘着"),
        )
        assertEquals(
            "[00:01.500]故事的小黄花\n[01:01.234]从出生那年就飘着\n",
            GlowStageLrc.serialize(lines),
        )
    }

    @Test
    fun `逐字时间写成增强 lrc`() {
        val lines = listOf(
            LyricLine(
                timeMs = 28_950,
                text = "故事",
                words = listOf(
                    LyricWord(28_950, "故"),
                    LyricWord(29_200, "事"),
                ),
            ),
        )
        assertEquals(
            "[00:28.950]<00:28.950>故<00:29.200>事\n",
            GlowStageLrc.serialize(lines),
        )
    }

    @Test
    fun `英文单词之间的空格并进前一个词`() {
        val line = LyricLine(
            timeMs = 10_000,
            text = "Hello world",
            words = listOf(
                LyricWord(10_000, "Hello"),
                LyricWord(10_400, " "),
                LyricWord(10_700, "world"),
            ),
        )
        // 单独成段的空格如果写成 `<10.400> `，舞台会 trim 掉，英文单词就粘在一起了
        assertEquals(
            "[00:10.000]<00:10.000>Hello <00:10.700>world\n",
            GlowStageLrc.serialize(listOf(line)),
        )
    }

    @Test
    fun `只有分段时间的行用分段作为增强单元`() {
        val line = LyricLine(
            timeMs = 34_570,
            text = "我们重复沉默 这样子单方面的守候",
            parts = listOf(
                LyricWord(34_570, "我们重复沉默 "),
                LyricWord(37_640, "这样子单方面的守候"),
            ),
        )
        assertEquals(
            "[00:34.570]<00:34.570>我们重复沉默 <00:37.640>这样子单方面的守候\n",
            GlowStageLrc.serialize(listOf(line)),
        )
    }

    @Test
    fun `逐字优先于分段且单个词不算逐字`() {
        val withWords = LyricLine(
            timeMs = 1_000,
            text = "ab",
            words = listOf(LyricWord(1_000, "a"), LyricWord(1_200, "b")),
            parts = listOf(LyricWord(900, "ab")),
        )
        val singleWord = LyricLine(
            timeMs = 2_000,
            text = "整句",
            words = listOf(LyricWord(2_000, "整句")),
        )
        assertEquals(
            "[00:01.000]<00:01.000>a<00:01.200>b\n[00:02.000]整句\n",
            GlowStageLrc.serialize(listOf(withWords, singleWord)),
        )
    }

    @Test
    fun `尖括号和换行会破坏时间轴所以被清掉`() {
        val line = LyricLine(
            timeMs = 5_000,
            text = "<副歌>\n第二行",
            words = listOf(
                LyricWord(5_000, "<"),
                LyricWord(5_100, "副"),
                LyricWord(5_300, "歌\n>"),
            ),
        )
        assertEquals(
            "[00:05.000]<00:05.100>副<00:05.300>歌 \n",
            GlowStageLrc.serialize(listOf(line)),
        )
    }

    @Test
    fun `空白行跳过、时间戳补零且分钟最多两位`() {
        val lines = listOf(
            LyricLine(timeMs = 0, text = "   "),
            LyricLine(timeMs = 0, text = "开始"),
            LyricLine(timeMs = 5_999_000, text = "结尾"),
        )
        assertEquals(
            "[00:00.000]开始\n[99:59.000]结尾\n",
            GlowStageLrc.serialize(lines),
        )
    }

    @Test
    fun `时间戳格式化`() {
        assertEquals("00:00.000", GlowStageLrc.tag(0))
        assertEquals("00:01.005", GlowStageLrc.tag(1_005))
        assertEquals("01:01.234", GlowStageLrc.tag(61_234))
        assertEquals("00:00.000", GlowStageLrc.tag(-5))
    }
}