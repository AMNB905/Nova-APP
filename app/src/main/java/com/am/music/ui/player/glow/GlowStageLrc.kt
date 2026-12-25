package com.am.music.ui.player.glow

import com.am.music.data.model.LyricLine
import com.am.music.data.model.LyricWord
import java.util.Locale

/**
 * 把 Nova 的歌词行序列化成 GlowMusic 歌词舞台能吃的「增强 LRC」。
 *
 * 舞台（从 GlowMusic 的 WebGL2 歌词引擎离线打包而来）只认三种歌词格式：
 * TTML / YRC / LRC。其中 LRC 支持两类行：
 *
 * - 整句行：`[mm:ss.mmm]歌词文本`（没有逐字时间，舞台会自己按字均分扫光）；
 * - 增强行：`[mm:ss.mmm]<mm:ss.mmm>逐<mm:ss.mmm>字<mm:ss.mmm>时<mm:ss.mmm>间`
 *   （每个 `<时间>` 标记后面跟着的文本从该时刻开始点亮）。
 *
 * Nova 的歌词模型 [LyricLine] 正好有两级时间轴：能扫光的行看 [LyricLine.timeline]
 * （逐字优先、合并前的分段其次），两条时间都是歌词源给的原始时间，不是猜的。
 * 所以这里：
 *
 * - 有 [LyricLine.timeline] 的行写成增强行；
 * - 只有整句时间的行写成整句行；
 * - 纯空白单元（英文单词之间的空格在逐字数据里常常单独成段）并进前一个单元的文本里，
 *   因为舞台解析 `<时间>` 后面的文本时会 trim，单独的空格会被吞掉、英文单词就粘在一起了。
 *
 * 时间统一写成 `mm:ss.mmm`（三位毫秒）：舞台的标签正则按小数位数补零换算，
 * 三位毫秒没有歧义，分钟允许 1-2 位、整首歌不超过 99 分钟。
 */
internal object GlowStageLrc {

    fun serialize(lines: List<LyricLine>): String {
        val out = StringBuilder()
        for (line in lines) {
            if (line.text.isBlank()) continue
            out.append('[').append(tag(line.timeMs)).append(']')
            val enhanced = enhancedBody(line.timeline)
            if (enhanced != null) {
                out.append(enhanced)
            } else {
                out.append(sanitize(line.text))
            }
            out.append('\n')
        }
        return out.toString()
    }

    /** 有可用的逐字/分段时间就拼成 `<mm:ss.mmm>文本…` 的增强体；否则返回 null。 */
    private fun enhancedBody(units: List<LyricWord>): String? {
        if (units.isEmpty()) return null
        val merged = ArrayList<LyricWord>(units.size)
        for (unit in units) {
            val text = sanitize(unit.text)
            if (text.isEmpty()) continue
            if (text.isBlank()) {
                // 空格并进前一个单元；行首的孤空格直接丢掉
                val last = merged.lastOrNull() ?: continue
                merged[merged.size - 1] = last.copy(text = last.text + " ")
            } else {
                merged.add(unit.copy(text = text))
            }
        }
        if (merged.isEmpty()) return null
        val sb = StringBuilder()
        for (unit in merged) {
            sb.append('<').append(tag(unit.timeMs)).append('>').append(unit.text)
        }
        return sb.toString()
    }

    /**
     * 舞台按 `<...>`、`[...]` 切行切字，正文里出现这些符号会把时间轴切坏；
     * 换行/制表符会把一行拆成两行。统一清掉，保证一行歌词永远是「一行」。
     */
    private fun sanitize(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                '<', '>' -> Unit
                '\n', '\r', '\t', '\u2028', '\u2029' -> sb.append(' ')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /** 毫秒 → `mm:ss.mmm`（分钟可以超过 59，最多两位；舞台的正则限 1-2 位分钟）。 */
    internal fun tag(timeMs: Long): String {
        val clamped = timeMs.coerceAtLeast(0L)
        val minutes = clamped / 60_000L
        val seconds = (clamped % 60_000L) / 1000L
        val millis = clamped % 1000L
        return String.format(Locale.US, "%02d:%02d.%03d", minutes.coerceAtMost(99L), seconds, millis)
    }
}