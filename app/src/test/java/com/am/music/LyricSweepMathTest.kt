package com.am.music

import com.am.music.data.model.LyricLine
import com.am.music.data.model.LyricWord
import com.am.music.ui.player.WrappedText
import com.am.music.ui.player.litChars
import com.am.music.ui.player.sweepBoundary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 卡拉OK扫光验收：0.7.63 修「第二行扫光前整行闪亮」时暴露的边界问题在这里钉死。
 * 纯 JVM 测试，不依赖 Android/Compose，`gradle :app:testReleaseUnitTest` 直接跑。
 */
class LyricSweepMathTest {

    private fun line(
        timeMs: Long,
        text: String,
        words: List<LyricWord> = emptyList(),
        parts: List<LyricWord> = emptyList(),
    ) = LyricLine(timeMs = timeMs, text = text, words = words, parts = parts)

    private fun word(text: String, timeMs: Long) = LyricWord(timeMs = timeMs, text = text)

    /** 单字逐字轴：每个字 200ms 一个。 */
    private fun perChar(text: String, startMs: Long = 0L, stepMs: Long = 200L) =
        text.mapIndexed { i, c -> word(c.toString(), startMs + i * stepMs) }

    // ---------------------------------------------------------------- litChars

    @Test
    fun `litChars 开口前不点亮`() {
        val l = line(0L, "晴天", perChar("晴天"))
        assertEquals(0f, litChars(l, -1L), 1e-4f)
        assertEquals(0f, litChars(l, 0L), 1e-4f)
    }

    @Test
    fun `litChars 随时间单调不减`() {
        val text = "一二三四五"
        val l = line(0L, text, perChar(text))
        var prev = -1f
        for (ms in 0L..1400L step 50L) {
            val lit = litChars(l, ms)
            assertTrue("lit 在 ${ms}ms 回退：$prev -> $lit", lit >= prev)
            prev = lit
        }
        // 最后一个字 800ms 开口、1300ms 唱完；唱完按约定返回 MAX_VALUE（整行全亮）
        assertEquals(Float.MAX_VALUE, litChars(l, 1400L), 0f)
    }

    @Test
    fun `litChars 全部唱完返回 MAX 且 lit 不越过当前字`() {
        val text = "abc"
        val l = line(0L, text, perChar(text, stepMs = 100L))
        assertEquals(Float.MAX_VALUE, litChars(l, 10_000L), 0f)
        // 350ms 时第三个字唱到一半：lit 在 [2,3) 区间，不会把还没唱的字算进去
        val mid = litChars(l, 350L)
        assertTrue("mid=$mid", mid >= 2f && mid < 3f)
    }

    @Test
    fun `litChars 分段轴与逐字轴等价`() {
        val text = "我们重复沉默 这样子单方面的守候"
        // 拼句：两段时间，各占一半文本
        val parts = listOf(
            word("我们重复沉默 ", 0L),
            word("这样子单方面的守候", 1500L),
        )
        val l = line(0L, text, parts = parts)
        // 第一段还没开口
        assertEquals(0f, litChars(l, -100L), 1e-4f)
        // 第二段开口前只亮第一段（第一段含行尾空格共 7 个字符，未唱满）
        val before = litChars(l, 1400L)
        assertTrue(before in 6f..7f)
        // 唱完
        assertEquals(Float.MAX_VALUE, litChars(l, 9999L), 0f)
    }

    // ---------------------------------------------------------- sweepBoundary

    /** 模拟 rememberWrappedText：长句折行时在行尾插入 "\n"，被插入的字符记 -1。 */
    private fun wrappedOf(text: String, breakAt: Int): WrappedText {
        val sb = StringBuilder()
        val source = mutableListOf<Int>()
        text.forEachIndexed { i, c ->
            if (i == breakAt) {
                sb.append('\n')
                source.add(-1)
            }
            sb.append(c)
            source.add(i)
        }
        return WrappedText(sb.toString(), source.toIntArray())
    }

    @Test
    fun `边界始终落在当前字上`() {
        val text = "我们重复沉默这样子单方面的守候"
        val w = wrappedOf(text, breakAt = 7)
        // lit=7.5：原句第 7 个字唱到一半，wrapped 里它前面插了一个换行，所以排版下标是 8
        val (idx, frac) = sweepBoundary(w, lit = 7.5f)
        assertEquals(8, idx)
        assertEquals(text[7], w.text[8])
        assertEquals(0.5f, frac, 1e-4f)
    }

    @Test
    fun `唱到被裁字符回退到前一个可见字符且亮满`() {
        val text = "长句第一行  第二行开始"
        // 行尾那个空格被排版裁掉（不在 wrapped 里）
        val sb = StringBuilder()
        val source = mutableListOf<Int>()
        text.forEachIndexed { i, c ->
            if (c != ' ') {
                sb.append(c)
                source.add(i)
            }
        }
        val w = WrappedText(sb.toString(), source.toIntArray())
        // lit=6 正好是被裁掉的空格（原句下标 5、6 都是空格，排版里都没有）
        val (idx, frac) = sweepBoundary(w, lit = 6f)
        // 应回退到前一个可见字符「行」（原句下标 4，wrapped 下标也是 4）并亮满
        assertEquals(4, idx)
        assertEquals(text[4], w.text[4])
        assertEquals("回退时亮满", 1f, frac, 1e-4f)
    }

    @Test
    fun `边界不跳到整段末尾`() {
        val text = "一二三四五六七八九十"
        val w = wrappedOf(text, breakAt = 5)
        // 逐点验证：每个整数 lit 的 wrapped 下标必须等于自身（都可见）；
        // lit>=breakAt 时前面多了个换行符，wrapped 下标整体 +1
        for (lit in 1 until text.length) {
            val (idx, _) = sweepBoundary(w, lit.toFloat())
            val expected = if (lit < 5) lit else lit + 1
            assertTrue("lit=$lit 边界跳到 $idx（整段末尾=${w.text.length}）", idx < w.text.length)
            assertEquals(expected, idx)
        }
    }

    @Test
    fun `扫光区域随 lit 单调不减`() {
        val text = "我们重复沉默这样子单方面的守候"
        val w = wrappedOf(text, breakAt = 7)
        // 以 (wrappedIndex + frac) 作为扫光宽度的代理量，逐点检查不减
        var prev = -1f
        for (i in 0..text.length) {
            val lit = i.toFloat()
            val (idx, frac) = sweepBoundary(w, lit)
            val width = idx + frac
            assertTrue("宽度在 lit=$lit 回退：$prev -> $width", width >= prev - 1e-4f)
            prev = width
        }
    }

    @Test
    fun `起点和终点`() {
        val w = wrappedOf("abc", breakAt = 3)
        assertEquals(0 to 0f, sweepBoundary(w, 0f))
        assertEquals(0 to 0f, sweepBoundary(w, -5f))
        assertEquals(3 to 1f, sweepBoundary(w, 3f))
        assertEquals(3 to 1f, sweepBoundary(w, 100f))
    }

    @Test
    fun `行尾空格场景 boundary 不落整段末尾`() {
        // 0.7.62 的回归场景：wrapped 含折行空格，唱到空格前一个字唱满时
        // boundary 必须停在空格前的可见字符，不能整行点亮
        val text = "我们重复沉默 这样子单方面的守候"
        val w = wrappedOf(text, breakAt = 6) // 行尾留空格
        val (idx, frac) = sweepBoundary(w, lit = 6.2f)
        assertTrue("idx=$idx", idx < w.text.length)
        assertTrue(frac <= 1f)
    }
}
