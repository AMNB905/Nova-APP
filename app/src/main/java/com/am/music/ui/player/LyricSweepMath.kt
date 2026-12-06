package com.am.music.ui.player

import com.am.music.data.model.LyricLine
import kotlin.math.floor

/**
 * 卡拉OK扫光的纯计算部分：输入只有数据，不碰 Compose / TextLayoutResult，
 * 所以 JVM 单元测试可以直接覆盖（验收脚本见 app/src/test/.../LyricSweepMathTest）。
 */

/** 预排好的文本：`text` 是最终渲染串，`source` 记录每个字符在原句里的下标（插入的换行/省略号记 -1）。 */
internal class WrappedText(val text: String, val source: IntArray)

/**
 * 已经「唱过去」的字数：逐字行按每个字的时间走，拼句行按每段的时间走。
 * 返回小数（正在唱的那个字唱了多少），全部唱完返回 [Float.MAX_VALUE]。
 */
internal fun litChars(line: LyricLine, positionMs: Long): Float {
    val units = line.timeline
    if (units.isEmpty()) return Float.MAX_VALUE
    var chars = 0f
    for (i in units.indices) {
        val unit = units[i]
        val end = units.getOrNull(i + 1)?.timeMs ?: (unit.timeMs + 500L)
        when {
            positionMs >= end -> chars += unit.text.length
            positionMs <= unit.timeMs -> return chars
            else -> {
                val span = (end - unit.timeMs).coerceAtLeast(1L)
                return chars + unit.text.length * ((positionMs - unit.timeMs).toFloat() / span)
            }
        }
    }
    return Float.MAX_VALUE
}

/**
 * 已唱进度 → 扫光裁切边界：返回 (wrapped 文本里的下标, 这个字唱到的小数)。
 *
 * 唱到排版时被裁掉的字符（换行处行尾的空格、结尾省略号）时，按「前一个可见字符
 * 已唱完」亮到它末尾——直接跳到整段末尾会把最后一行整个点亮（0.7.62 之前的
 * 「第二行扫光前整行闪亮」就是这么来的），落到开头则会把扫光重放一遍。
 */
internal fun sweepBoundary(wrapped: WrappedText, lit: Float): Pair<Int, Float> {
    val total = wrapped.text.length
    if (lit <= 0f) return 0 to 0f
    if (lit >= total) return total to 1f
    val sourceIndex = floor(lit).toInt()
    var wrappedIndex = wrapped.source.indexOfFirst { it == sourceIndex }
    var frac = (lit - sourceIndex).coerceIn(0f, 1f)
    if (wrappedIndex < 0) {
        val prev = wrapped.source.indexOfLast { it in 0 until sourceIndex }
        if (prev >= 0) {
            wrappedIndex = prev
            frac = 1f
        }
    }
    if (wrappedIndex < 0) return total to 1f
    return wrappedIndex to frac
}
