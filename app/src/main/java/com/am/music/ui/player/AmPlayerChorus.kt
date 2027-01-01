package com.am.music.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.am.music.data.model.ChorusSpan
import com.am.music.data.model.SongChorus
import com.am.music.ui.theme.Motion
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.isActive

/*
 * 播放进度条上的歌曲高潮段（副歌）呈现。
 *
 * 移植自 NeriPlayer 的 ChorusSwell / ChorusInk / ChorusAccent / SeekTrackDrawing（flat 样式）：
 * 轨道在副歌区间自然隆起、播放头进入时带着律动，点按隆起会跳到副歌第一拍；
 * 没有识别到高潮时保持 Nova 原来的细胶囊轨道，不增加任何记号。
 */

/** 高潮段两侧用来过渡的宽度，和 NeriPlayer 的 ChorusShoulder 保持一致。 */
internal val ChorusShoulder = 9.dp

/** 扁平轨道在高潮最高处增加的半高。 */
private val FlatSwellHalfHeight = 3.2.dp

/** 隆起轮廓采样间距。 */
private val SwellSampleSpacing = 1.dp

private const val REVEAL_MS = 900
private const val TWO_PI = 2f * PI.toFloat()

/**
 * 情绪的起势轮廓。Nova 的接口暂不返回情绪标签，统一用最中性的 Bloom（匀称饱满、轻快），
 * 其余几档保留下来，后续服务端带情绪数据时可直接切换。
 */
internal enum class SwellCharacter(
    val rise: Float,
    val crest: Float,
    val height: Float,
    val ripple: Float,
    val cycles: Int,
) {
    Surge(0.22f, 2.4f, 1.00f, 0.17f, 2),
    Bloom(0.42f, 1.7f, 0.90f, 0.13f, 2),
    Drift(0.50f, 1.2f, 0.70f, 0.10f, 1),
    Ebb(0.28f, 1.0f, 0.84f, 0.09f, 1);

    /** 轮廓在 [position]（0..1）处的高度，[peak] 是最高点的位置。 */
    fun liftAt(position: Float, peak: Float = rise): Float {
        if (position <= 0f || position >= 1f) return 0f
        val slope = if (position < peak) position / peak else (1f - position) / (1f - peak)
        val eased = smoothStep(slope.coerceIn(0f, 1f))
        return (1f - (1f - eased).pow(crest)) * height
    }
}

internal fun smoothStep(value: Float): Float = value * value * (3f - 2f * value)

/**
 * 一处高潮，位置都是 0..1 的比例。
 *
 * @property prominence 隆起与着色相对主高潮的分量，主高潮为 1；其余或粗略估计的高潮矮一些、淡一些
 */
internal data class ChorusMark(
    val start: Float,
    val end: Float,
    val peak: Float,
    val prominence: Float = 1f,
) {
    val span: Float get() = end - start
    val isSecondary: Boolean get() = prominence < 1f

    operator fun contains(fraction: Float): Boolean = fraction in start..end

    /** 播放位置离这一处有多近：段内为 1，段外在 [shoulder] 内淡到 0。 */
    fun presenceAt(progress: Float, shoulder: Float): Float {
        val distance = maxOf(start - progress, progress - end, 0f)
        return if (shoulder <= 0f) {
            if (distance == 0f) 1f else 0f
        } else {
            1f - smoothStep((distance / shoulder).coerceIn(0f, 1f))
        }
    }

    /** 起伏沿轨道向前传，一段里只容得下一个多波长，窄段也不会碎。 */
    fun rippleAt(fraction: Float, phase: Float, character: SwellCharacter): Float {
        val travel = (fraction - start) / span * RIPPLES_PER_SPAN * TWO_PI
        return 1f + character.ripple * sin(phase * character.cycles - travel)
    }

    private companion object {
        const val RIPPLES_PER_SPAN = 1.2f
    }
}

/** 进度条上的全部高潮：[main] 隆起最高，[others] 是矮一些的小丘。 */
internal data class ChorusSwell(
    val main: ChorusMark,
    val character: SwellCharacter,
    val others: List<ChorusMark> = emptyList(),
) {
    val marks: List<ChorusMark> = others + main

    fun markAt(fraction: Float): ChorusMark? = marks.lastOrNull { fraction in it }

    /**
     * 轨道在 [fraction] 处的隆起程度，0..1。
     * [shoulder] 是段外过渡的宽度，轨道由此平滑离开和回到原粗细，没有折角。
     */
    fun liftAt(fraction: Float, shoulder: Float): Float {
        var lift = 0f
        for (mark in marks) lift = maxOf(lift, liftOf(mark, fraction, shoulder))
        return lift
    }

    fun liftOf(mark: ChorusMark, fraction: Float, shoulder: Float): Float {
        val left = mark.start - shoulder
        val right = mark.end + shoulder
        if (fraction <= left || fraction >= right) return 0f
        val width = right - left
        return character.liftAt((fraction - left) / width, (mark.peak - left) / width) *
            edgeFade(fraction, shoulder) * mark.prominence
    }

    /** 高潮贴着进度条两端时，隆起在端点前收住，保住轨道的圆头。 */
    private fun edgeFade(fraction: Float, shoulder: Float): Float {
        if (shoulder <= 0f) return 1f
        return smoothStep((minOf(fraction, 1f - fraction) / shoulder).coerceIn(0f, 1f))
    }

    companion object {
        private const val MIN_SPAN = 0.01f
        private const val OTHER_PROMINENCE = 0.5f
        private const val PEAK_INSET = 0.15f

        /** 起止颠倒、超出曲长或占了大半首歌的结果没有指示意义，不画。 */
        private const val MAX_SPAN = 0.6f

        fun from(chorus: SongChorus?, durationMs: Long): ChorusSwell? {
            if (chorus == null || durationMs <= 0L) return null
            val character = SwellCharacter.Bloom
            val mainSpan = chorus.main
            val main = mainSpan.toMark(
                durationMs = durationMs,
                character = character,
                prominence = if (mainSpan.tentative) OTHER_PROMINENCE else 1f,
            ) ?: return null
            val others = chorus.others
                .mapNotNull { it.toMark(durationMs, character, OTHER_PROMINENCE)?.clearOf(main) }
                .sortedBy { it.start }
                .fold(emptyList<ChorusMark>()) { placed, mark ->
                    placed + listOfNotNull(mark.after(placed.lastOrNull()?.end ?: 0f))
                }
            return ChorusSwell(main, character, others)
        }

        private fun ChorusMark.clearOf(main: ChorusMark): ChorusMark? = when {
            start < main.start -> trimmed(start, minOf(end, main.start))
            else -> after(main.end)
        }

        private fun ChorusMark.after(bound: Float): ChorusMark? = trimmed(maxOf(start, bound), end)

        private fun ChorusMark.trimmed(from: Float, to: Float): ChorusMark? {
            if (from == start && to == end) return this
            if (to - from < MIN_SPAN) return null
            val inset = (to - from) * PEAK_INSET
            return copy(start = from, end = to, peak = peak.coerceIn(from + inset, to - inset))
        }

        private fun ChorusSpan.toMark(
            durationMs: Long,
            character: SwellCharacter,
            prominence: Float,
        ): ChorusMark? {
            if (startMs <= 0L) return null
            // 汽水只有起唱点：估一个保守区间画出来，仍然以 tentative 降低存在感；跳转起点保持精确
            val effectiveEndMs = if (endMs > startMs) {
                endMs
            } else {
                minOf(startMs + ChorusSpan.START_ONLY_ESTIMATE_MS, durationMs)
            }
            val start = (startMs.toFloat() / durationMs).coerceIn(0f, 1f)
            val end = (effectiveEndMs.toFloat() / durationMs).coerceIn(0f, 1f)
            val span = end - start
            if (span < MIN_SPAN || span > MAX_SPAN) return null
            val peak = (start + span * character.rise)
                .coerceIn(start + span * PEAK_INSET, end - span * PEAK_INSET)
            return ChorusMark(start, end, peak, prominence)
        }
    }
}

/** 进度条本来的两种颜色（Nova 胶囊没有独立滑块，所以不需要 thumb）。 */
internal data class SeekTrackInk(val active: Color, val inactive: Color)

/**
 * 高潮段怎样给轨道上色。
 * 强调色落在最高点，颜色在段外的肩部回到轨道本色，看不到边界。
 */
internal class ChorusInk(
    val swell: ChorusSwell,
    private val ink: SeekTrackInk,
    private val moodColors: List<Color>,
    width: Float,
    shoulderWidth: Float,
    private val reveal: Float,
) {
    private val shoulder = if (width > 0f) shoulderWidth / width else 0f
    private val activeStops = stops(ink.active, 1f)
    private val inactiveStops = stops(ink.inactive, INACTIVE_STRENGTH)

    val activeBrush: Brush = activeStops.toBrush(width)
    val inactiveBrush: Brush = inactiveStops.toBrush(width)

    /** 轨道在 [fraction] 处的隆起；只有播放头所在的那一处带着律动。 */
    fun liftAt(fraction: Float, progress: Float, phase: Float): Float {
        var lift = 0f
        for (mark in swell.marks) {
            val still = swell.liftOf(mark, fraction, shoulder)
            if (still <= lift) continue
            val presence = mark.presenceAt(progress, shoulder)
            val ripple = if (presence > 0f) mark.rippleAt(fraction, phase, swell.character) - 1f else 0f
            lift = maxOf(lift, still * (1f + ripple * presence))
        }
        return lift * reveal
    }

    /** 播放头不在任何一处高潮附近，轮廓静止不动。 */
    fun isStillAt(progress: Float): Boolean = swell.marks.all { it.presenceAt(progress, shoulder) == 0f }

    /** 各处隆起的范围，从左到右、互不相交；范围之外轨道是两条直线，不必逐点采样。 */
    val liftRanges: List<ClosedFloatingPointRange<Float>> = buildList {
        for (mark in swell.marks.sortedBy { it.start }) {
            val from = (mark.start - shoulder).coerceAtLeast(0f)
            val to = (mark.end + shoulder).coerceAtMost(1f)
            val last = lastOrNull()
            if (last != null && from <= last.endInclusive) {
                set(lastIndex, last.start..maxOf(last.endInclusive, to))
            } else {
                add(from..to)
            }
        }
    }

    private fun stops(base: Color, strength: Float): List<Pair<Float, Color>> {
        fun tint(color: Color, amount: Float) =
            lerp(base, color.copy(alpha = color.alpha * strength), amount * reveal)

        val apex = moodColors.firstOrNull() ?: base
        val entry = moodColors.getOrElse(1) { apex }
        val exit = moodColors.getOrElse(2) { apex }
        val echo = tint(apex, ECHO_STRENGTH)
        val main = swell.main
        val mainStrength = if (main.isSecondary) ECHO_STRENGTH else 1f
        val inset = main.span * COLOR_INSET
        // 实测峰值可能紧挨着开头，颜色仍在中段过渡，否则次要情绪会被挤成一条窄边
        val heart = main.peak.coerceIn(main.start + main.span * 0.42f, main.end - main.span * 0.42f)
        val sections = swell.others.map { mark ->
            val soft = minOf(shoulder, mark.span / 2f)
            listOf(mark.start + soft to echo, mark.end - soft to echo)
        } + listOf(
            listOf(
                main.start + inset to tint(entry, mainStrength),
                heart to tint(apex, mainStrength),
                main.end - inset to tint(exit, mainStrength),
            ),
        )
        val ordered = sections.sortedBy { it.first().first }
        val fade = shoulder + inset
        return buildList {
            add(0f to base)
            add(ordered.first().first().first - fade to base)
            ordered.forEachIndexed { index, section ->
                addAll(section)
                addAll(between(section.last(), ordered.getOrNull(index + 1)?.first(), fade, base))
            }
            add(1f to base)
        }.ascending()
    }

    /** 两处之间褪回轨道本色；靠得太近来不及褪尽时，只在中点淡下去一些，不留硬边。 */
    private fun between(
        from: Pair<Float, Color>,
        to: Pair<Float, Color>?,
        fade: Float,
        base: Color,
    ): List<Pair<Float, Color>> {
        if (to == null) return listOf(from.first + fade to base)
        val gap = to.first - from.first
        if (gap >= fade * 2f) return listOf(from.first + fade to base, to.first - fade to base)
        val faded = (gap / (fade * 2f)).coerceIn(0f, 1f)
        return listOf(from.first + gap / 2f to lerp(lerp(from.second, to.second, 0.5f), base, faded))
    }

    private companion object {
        /** 未播放段的着色强度，低到仍然读作「还没播到」 */
        const val INACTIVE_STRENGTH = 0.56f

        /** 主高潮之外的各处着色减半，一眼分得出主次 */
        const val ECHO_STRENGTH = 0.55f
        const val COLOR_INSET = 0.14f

        fun List<Pair<Float, Color>>.ascending(): List<Pair<Float, Color>> {
            var last = 0f
            return map { (position, color) ->
                last = position.coerceIn(last, 1f)
                last to color
            }
        }

        fun List<Pair<Float, Color>>.toBrush(width: Float): Brush =
            if (width <= 0f) {
                SolidColor(first().second)
            } else {
                Brush.linearGradient(
                    *toTypedArray(),
                    start = Offset.Zero,
                    end = Offset(width, 0f),
                )
            }
    }
}

/** 进度条当前要呈现的高潮段，以及它涌现的进度。 */
internal class ChorusAccent(
    val swell: ChorusSwell,
    private val moodColors: List<Color>,
    private val reveal: () -> Float,
) {
    fun ink(size: Size, density: Density, ink: SeekTrackInk): ChorusInk? {
        if (size.width <= 0f) return null
        return ChorusInk(
            swell = swell,
            ink = ink,
            moodColors = moodColors,
            width = size.width,
            shoulderWidth = with(density) { ChorusShoulder.toPx() },
            reveal = reveal(),
        )
    }

    /**
     * 点在任何一处隆起上，就从那一处的第一拍开始。
     * 已经在这一处里时不吸附，这时点按是想在段内微调。
     */
    fun resolveTap(fraction: Float, progress: Float): Float {
        val mark = swell.markAt(fraction) ?: return fraction
        return if (progress in mark) fraction else mark.start
    }
}

@Composable
internal fun rememberChorusAccent(
    trackKey: String?,
    durationMs: Long,
    accents: List<Color>,
    chorus: SongChorus?,
    enabled: Boolean,
): ChorusAccent? {
    val swell = remember(chorus, durationMs) { ChorusSwell.from(chorus, durationMs) }
    // 打开播放页已有结论就直接呈现；播放途中才拿到或切到新歌时，从轨道里涌起
    val reveal = remember(trackKey) { Animatable(if (swell != null) 1f else 0f) }
    LaunchedEffect(reveal, swell != null) {
        if (swell != null) {
            reveal.animateTo(1f, tween(REVEAL_MS, easing = Motion.EmphasizedDecel))
        } else {
            reveal.snapTo(0f)
        }
    }
    val colors = remember(accents, enabled) {
        val list = accents.take(3).ifEmpty { listOf(Color.White) }
        if (enabled) list else list.map { it.copy(alpha = it.alpha * DISABLED_ALPHA) }
    }
    return remember(swell, colors, reveal) {
        swell?.let { ChorusAccent(it, colors, reveal::value) }
    }
}

private const val DISABLED_ALPHA = 0.38f

/**
 * 给播放中的高潮轮廓提供连续相位（2 秒一圈）。
 * 状态只在绘制阶段通过返回的 lambda 读取，不会带着整行进度条逐帧重组；
 * 暂停或没有高潮时循环直接停住，轮廓停在最后一个相位上。
 */
@Composable
internal fun rememberChorusPhase(isPlaying: Boolean, active: Boolean): () -> Float {
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isPlaying, active) {
        if (!isPlaying || !active) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (isActive) {
            withFrameNanos { now ->
                val elapsedSec = (now - last) / 1_000_000_000f
                last = now
                phase.floatValue = (phase.floatValue + elapsedSec * TWO_PI / 2f) % TWO_PI
            }
        }
    }
    return remember(phase) { { phase.floatValue } }
}

/**
 * NeriPlayer flat 轨道的圆头隆起版：按半高函数逐点生成胶囊路径。
 * 没有高潮时调用方仍走原来的 drawRoundRect，保持视觉完全一致。
 */
internal fun DrawScope.drawFlatChorusTrack(
    progress: Float,
    phase: Float,
    half: Float,
    chorus: ChorusInk,
    basePath: Path,
    activePath: Path,
) {
    if (size.width <= 0f) return
    val centerY = size.height / 2f
    val progressPx = progress.coerceIn(0f, 1f) * size.width
    val lift = FlatSwellHalfHeight.toPx()
    val width = size.width
    val halfAt: (Float) -> Float = { x ->
        half + lift * chorus.liftAt((x / width).coerceIn(0f, 1f), progress, phase)
    }
    buildSlab(basePath, 0f, width, chorus, halfAt)
    drawPath(basePath, chorus.inactiveBrush)
    if (progressPx > 0f) {
        // 和 NeriPlayer 一致：极短进度也保留一个完整圆头，窄屏过渡时不画成细线
        val end = progressPx.coerceAtLeast(half * 2f).coerceAtMost(width)
        if (end > 0f) {
            buildSlab(activePath, 0f, end, chorus, halfAt)
            drawPath(activePath, chorus.activeBrush)
        }
    }
}

private fun DrawScope.buildSlab(
    path: Path,
    start: Float,
    end: Float,
    chorus: ChorusInk,
    halfAt: (Float) -> Float,
) {
    val centerY = size.height / 2f
    val longest = (end - start) / 2f
    val startHalf = capRadius(longest) { radius -> halfAt(start + radius) }
    val endHalf = capRadius(longest) { radius -> halfAt(end - radius) }
    val from = start + startHalf
    val to = end - endHalf
    val swells = chorus.liftRanges.mapNotNull { range ->
        val left = maxOf(range.start * size.width, from)
        val right = minOf(range.endInclusive * size.width, to)
        (left..right).takeIf { right > left }
    }
    path.rewind()
    path.arcTo(Rect(Offset(from, centerY), startHalf), 90f, 180f, forceMoveTo = true)
    for (swell in swells) sampleAlong(swell) { x -> path.lineTo(x, centerY - halfAt(x)) }
    path.arcTo(Rect(Offset(to, centerY), endHalf), 270f, 180f, forceMoveTo = false)
    for (swell in swells.asReversed()) {
        sampleAlong(swell, backwards = true) { x -> path.lineTo(x, centerY + halfAt(x)) }
    }
    path.close()
}

private inline fun DrawScope.sampleAlong(
    range: ClosedFloatingPointRange<Float>,
    backwards: Boolean = false,
    visit: (Float) -> Unit,
) {
    val width = range.endInclusive - range.start
    if (width <= 0f) return
    val samples = ceil(width / SwellSampleSpacing.toPx()).toInt().coerceAtLeast(1)
    for (index in 0..samples) {
        val travelled = width * index / samples
        visit(if (backwards) range.endInclusive - travelled else range.start + travelled)
    }
}

/** 圆头半径要等于它与轨道相接处的半高；隆起段里两者互相牵动，迭代几次即收敛。 */
private inline fun capRadius(longest: Float, halfAtJoint: (Float) -> Float): Float {
    var radius = 0f
    repeat(4) { radius = halfAtJoint(radius).coerceAtMost(longest) }
    return radius
}
