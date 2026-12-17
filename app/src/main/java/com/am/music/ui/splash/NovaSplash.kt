package com.am.music.ui.splash

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.withClip
import com.am.music.ui.theme.Motion
import kotlinx.coroutines.launch

/** 冷启动只播放一次：进程活着时 Activity 重建不再重播。 */
internal object NovaSplashGate {
    private var consumed = false

    fun consume(): Boolean {
        if (consumed) return false
        consumed = true
        return true
    }
}

private const val WORD = "Nova"
private val SLOGAN_GROUPS = listOf("随心", "随听", "随行")

// 时间轴：约 3 秒（含退场淡出）
private const val PLAY_MS = 2_650L
private const val EXIT_MS = 350
private const val STROKE_START_MS = 60L
private const val STROKE_LETTER_MS = 350L
private const val FILL_START_MS = 1_460L
private const val FILL_MS = 380L
private const val HIGHLIGHT_START_MS = 1_770L
private const val HIGHLIGHT_MS = 600L
private const val SLOGAN_START_MS = 1_460L
private const val SLOGAN_STAGGER_MS = 140L

private class WordMetrics(
    val totalWidth: Float,
    val lefts: FloatArray,
    val widths: FloatArray,
)

/**
 * 冷启动动画：依次描出 Nova 四个字母的边框，接着从左到右填充并扫过一道高光，
 * 三组宣传词错峰从下方弹入，最后整体淡出露出已经加载好的推荐页。
 * 播放期间点一下任意位置可跳过。
 */
@Composable
fun NovaSplashOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val background = MaterialTheme.colorScheme.surface
    val accent = MaterialTheme.colorScheme.primary
    val accentArgb = accent.toArgb()
    val highlightArgb = Color.White.copy(alpha = 0.82f).toArgb()
    val density = LocalDensity.current
    val typeface = remember { Typeface.create("sans-serif-medium", Typeface.NORMAL) }

    var elapsedMs by remember { mutableLongStateOf(0L) }
    var exiting by remember { mutableStateOf(false) }
    var completed by remember { mutableStateOf(false) }
    val exitAlpha = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()

    fun finish() {
        if (exiting) return
        exiting = true
        scope.launch {
            exitAlpha.animateTo(0f, tween(EXIT_MS, easing = Motion.EmphasizedAccel))
            if (!completed) {
                completed = true
                onFinished()
            }
        }
    }

    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (!exiting) {
            val now = withFrameNanos { it }
            elapsedMs = ((now - start) / 1_000_000L).coerceAtMost(PLAY_MS)
            if (elapsedMs >= PLAY_MS) break
        }
        if (!exiting) finish()
    }

    BackHandler(enabled = !exiting) { finish() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(background)
            .graphicsLayer { alpha = exitAlpha.value }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { finish() })
            },
    ) {
        val widthPx = with(density) { maxWidth.toPx() }
        val maxFontPx = with(density) { 124.dp.toPx() }
        val fontSizePx = remember(widthPx, typeface, maxFontPx) {
            val probe = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.typeface = typeface
                textSize = 120f
            }
            val natural = probe.measureText(WORD).coerceAtLeast(1f)
            (120f * (widthPx * 0.64f) / natural).coerceAtMost(maxFontPx)
        }
        val strokeWidthPx = fontSizePx * 0.024f
        val metrics = remember(fontSizePx, typeface) {
            val probe = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.typeface = typeface
                textSize = fontSizePx
            }
            val total = probe.measureText(WORD)
            val lefts = FloatArray(WORD.length)
            val widths = FloatArray(WORD.length)
            for (i in WORD.indices) {
                lefts[i] = probe.measureText(WORD, 0, i)
                widths[i] = probe.measureText(WORD, 0, i + 1) - lefts[i]
            }
            WordMetrics(total, lefts, widths)
        }
        val strokePaint = remember(fontSizePx, strokeWidthPx, accentArgb, typeface) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.typeface = typeface
                textSize = fontSizePx
                style = Paint.Style.STROKE
                strokeWidth = strokeWidthPx
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                color = accentArgb
            }
        }
        val fillPaint = remember(fontSizePx, accentArgb, typeface) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.typeface = typeface
                textSize = fontSizePx
                style = Paint.Style.FILL
                color = accentArgb
            }
        }
        val highlightPaint = remember(fontSizePx, typeface) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.typeface = typeface
                textSize = fontSizePx
                style = Paint.Style.FILL
            }
        }
        val fontMetrics = remember(strokePaint) { strokePaint.fontMetrics }
        val wordCanvasHeight = with(density) { (fontSizePx * 1.35f).toDp() }
        val sloganRisePx = with(density) { 26.dp.toPx() }

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(wordCanvasHeight),
            ) {
                if (size.width <= 0f || size.height <= 0f) return@Canvas
                val elapsed = elapsedMs.toFloat()
                val baseline = size.height / 2f - (fontMetrics.ascent + fontMetrics.descent) / 2f
                val wordLeft = (size.width - metrics.totalWidth) / 2f

                drawIntoCanvas { canvas ->
                    val native = canvas.nativeCanvas

                    // 1) 四字母依次从左到右描边
                    for (i in WORD.indices) {
                        val letterStart = STROKE_START_MS + i * STROKE_LETTER_MS
                        val raw = ((elapsed - letterStart) / STROKE_LETTER_MS).coerceIn(0f, 1f)
                        if (raw <= 0f) continue
                        val eased = 1f - (1f - raw) * (1f - raw) * (1f - raw)
                        val x = wordLeft + metrics.lefts[i]
                        val clipLeft = x - strokeWidthPx * 1.6f
                        val clipRight = x + metrics.widths[i] * eased + strokeWidthPx * 1.2f
                        native.withClip(clipLeft, 0f, clipRight, size.height) {
                            drawText(WORD, i, i + 1, x, baseline, strokePaint)
                        }
                    }

                    // 2) 描边走完后从左到右填充
                    val fillRaw = ((elapsed - FILL_START_MS) / FILL_MS).coerceIn(0f, 1f)
                    if (fillRaw > 0f) {
                        val eased = 1f - (1f - fillRaw) * (1f - fillRaw)
                        native.withClip(
                            wordLeft - strokeWidthPx * 2f,
                            0f,
                            wordLeft + metrics.totalWidth * eased + strokeWidthPx * 2f,
                            size.height,
                        ) {
                            drawText(WORD, wordLeft, baseline, fillPaint)
                        }
                    }

                    // 3) 填充后一道高光从左扫到右
                    val highlightEnd = HIGHLIGHT_START_MS + HIGHLIGHT_MS
                    if (elapsed >= HIGHLIGHT_START_MS && elapsed <= highlightEnd) {
                        val progress = (elapsed - HIGHLIGHT_START_MS) / HIGHLIGHT_MS
                        val band = metrics.totalWidth * 0.22f
                        val sweepX = wordLeft - band +
                            (metrics.totalWidth + band * 2f) * progress
                        highlightPaint.shader = LinearGradient(
                            sweepX - band,
                            0f,
                            sweepX + band,
                            0f,
                            intArrayOf(0x00FFFFFF, highlightArgb, 0x00FFFFFF),
                            floatArrayOf(0f, 0.5f, 1f),
                            Shader.TileMode.CLAMP,
                        )
                        native.drawText(WORD, wordLeft, baseline, highlightPaint)
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SLOGAN_GROUPS.forEachIndexed { index, group ->
                    val startAt = SLOGAN_START_MS + index * SLOGAN_STAGGER_MS
                    val pop by animateFloatAsState(
                        targetValue = if (elapsedMs >= startAt) 1f else 0f,
                        animationSpec = spring(dampingRatio = 0.58f, stiffness = 520f),
                        label = "sloganPop$index",
                    )
                    Text(
                        text = group,
                        color = accent,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 1.5.sp,
                        ),
                        modifier = Modifier
                            .padding(horizontal = 14.dp)
                            .graphicsLayer {
                                translationY = (1f - pop) * sloganRisePx
                                alpha = pop.coerceIn(0f, 1f)
                                val scale = 0.86f + 0.14f * pop
                                scaleX = scale
                                scaleY = scale
                            },
                    )
                }
            }
        }
    }
}