package com.am.music.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.am.music.ui.theme.pressFeedback
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 歌词打开态（AM++ 风格播放页）用到的图标与按压控件。
 *
 * 这些图标全部用 Canvas 直接画：播放/暂停/切歌用利落的实心三角与圆角竖条，
 * 和 AM++ 播放页的 SF 风格一致；不依赖额外的图标库资源。
 */
@Composable
internal fun AmTapBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    haptic: Boolean = false,
    scale: Float = 0.88f,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .pressFeedback(scale = scale, haptic = haptic)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = contentAlignment,
        content = content,
    )
}

/** 圆形半透明底按钮（收藏 / 更多）。 */
@Composable
internal fun AmRoundButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    haptic: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    AmTapBox(
        onClick = onClick,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.16f)),
        haptic = haptic,
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/** 上一首 / 下一首：两枚相向排列的实心三角。 */
@Composable
internal fun AmSkipGlyph(
    forward: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        withTransform({
            if (!forward) scale(-1f, 1f, pivot = center)
        }) {
            drawTriangle(Offset(w * 0.02f, h * 0.06f), Offset(w * 0.48f, h * 0.5f), Offset(w * 0.02f, h * 0.94f), tint)
            drawTriangle(Offset(w * 0.52f, h * 0.06f), Offset(w * 0.98f, h * 0.5f), Offset(w * 0.52f, h * 0.94f), tint)
        }
    }
}

/** 播放 / 暂停：播放是实心三角，暂停是两根圆角粗竖条。 */
@Composable
internal fun AmPlayPauseGlyph(
    playing: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (!playing) {
            drawTriangle(Offset(w * 0.26f, h * 0.08f), Offset(w * 0.90f, h * 0.5f), Offset(w * 0.26f, h * 0.92f), tint)
        } else {
            val barW = w * 0.25f
            val radius = CornerRadius(barW * 0.22f, barW * 0.22f)
            drawRoundRect(tint, Offset(w * 0.20f, h * 0.08f), Size(barW, h * 0.84f), radius)
            drawRoundRect(tint, Offset(w * 0.55f, h * 0.08f), Size(barW, h * 0.84f), radius)
        }
    }
}

/** 收藏星标：实心 = 已收藏，描边 = 未收藏。 */
@Composable
internal fun AmStarGlyph(
    filled: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f + h * 0.02f
        val outer = min(w, h) * 0.48f
        val inner = outer * 0.44f
        val path = Path()
        for (i in 0 until 10) {
            val angle = -PI / 2 + i * PI / 5
            val r = if (i % 2 == 0) outer else inner
            val x = cx + cos(angle).toFloat() * r
            val y = cy + sin(angle).toFloat() * r
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        if (filled) {
            drawPath(path, tint)
        } else {
            drawPath(
                path = path,
                color = tint,
                style = Stroke(
                    width = maxOf(1.4.dp.toPx(), w * 0.085f),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}

/** 更多：三个横向圆点。 */
@Composable
internal fun AmMoreGlyph(
    modifier: Modifier = Modifier,
    tint: Color = Color.White.copy(alpha = 0.86f),
) {
    Canvas(modifier) {
        val r = size.minDimension * 0.095f
        val cy = size.height / 2f
        val cx = size.width / 2f
        val gap = size.width * 0.30f
        for (i in -1..1) {
            drawCircle(tint, radius = r, center = Offset(cx + i * gap, cy))
        }
    }
}

/**
 * 底栏「歌词」页签：选中态是白色圆底 + 镂空的对话气泡与引号。
 * 圆底与气泡镂空用离屏图层 + DstOut/Clear 混合，半透明时也能透出后方的模糊封面。
 */
@Composable
internal fun AmLyricsBubbleBadge(
    modifier: Modifier = Modifier,
    alpha: Float = 0.6f,
) {
    Canvas(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val w = size.width
        val h = size.height
        val circleColor = Color.White.copy(alpha = alpha)
        drawCircle(circleColor, radius = min(w, h) / 2f, center = center)
        // 气泡主体与左下小尾巴：从圆底里镂空
        val body = Path().apply {
            addRoundRect(
                RoundRect(
                    rect = Rect(w * 0.14f, h * 0.18f, w * 0.86f, h * 0.68f),
                    cornerRadius = CornerRadius(w * 0.15f, w * 0.15f),
                )
            )
        }
        drawPath(body, Color.Black, blendMode = BlendMode.Clear)
        val tail = Path().apply {
            moveTo(w * 0.30f, h * 0.64f)
            lineTo(w * 0.26f, h * 0.86f)
            lineTo(w * 0.46f, h * 0.66f)
            close()
        }
        drawPath(tail, Color.Black, blendMode = BlendMode.Clear)
        // 气泡里两枚小引号
        val quoteColor = Color.White.copy(alpha = alpha)
        val qr = CornerRadius(w * 0.045f, w * 0.045f)
        drawRoundRect(quoteColor, Offset(w * 0.31f, h * 0.35f), Size(w * 0.11f, h * 0.13f), qr)
        drawRoundRect(quoteColor, Offset(w * 0.56f, h * 0.35f), Size(w * 0.11f, h * 0.13f), qr)
    }
}

/** 队列图标：三行「小圆点 + 横线」。 */
@Composable
internal fun AmQueueGlyph(
    modifier: Modifier = Modifier,
    tint: Color = Color.White.copy(alpha = 0.62f),
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = h * 0.09f
        listOf(0.20f, 0.50f, 0.80f).forEach { row ->
            val y = h * row
            drawCircle(tint, radius = h * 0.075f, center = Offset(w * 0.13f, y))
            drawLine(tint, Offset(w * 0.34f, y), Offset(w * 0.92f, y), strokeWidth = stroke, cap = StrokeCap.Round)
        }
    }
}

/** 音量喇叭：小喇叭不带声波，右侧大喇叭带两道声波。 */
@Composable
internal fun AmSpeakerGlyph(
    withWaves: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = Color.White.copy(alpha = 0.78f),
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val bodyLeft = w * 0.04f
        val coneX = bodyLeft + w * 0.40f
        val body = Path().apply {
            moveTo(bodyLeft, h * 0.36f)
            lineTo(bodyLeft + w * 0.16f, h * 0.36f)
            lineTo(coneX, h * 0.14f)
            lineTo(coneX, h * 0.86f)
            lineTo(bodyLeft + w * 0.16f, h * 0.64f)
            lineTo(bodyLeft, h * 0.64f)
            close()
        }
        drawPath(body, tint)
        if (withWaves) {
            val cx = coneX
            val cy = h * 0.5f
            val stroke = w * 0.075f
            listOf(0.24f, 0.42f).forEach { frac ->
                val r = w * frac
                drawArc(
                    color = tint,
                    startAngle = -46f,
                    sweepAngle = 92f,
                    useCenter = false,
                    topLeft = Offset(cx - r, cy - r),
                    size = Size(r * 2f, r * 2f),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
    }
}

/** 封面页底部工具栏的歌词气泡：未选中态用描边轮廓，和 AM++ 底栏一致。 */
@Composable
internal fun AmLyricsGlyph(
    modifier: Modifier = Modifier,
    tint: Color = Color.White.copy(alpha = 0.72f),
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = maxOf(1.4.dp.toPx(), h * 0.085f)
        val bubble = Path().apply {
            addRoundRect(
                RoundRect(
                    rect = Rect(w * 0.13f, h * 0.16f, w * 0.87f, h * 0.68f),
                    cornerRadius = CornerRadius(w * 0.17f, w * 0.17f),
                )
            )
            moveTo(w * 0.30f, h * 0.64f)
            lineTo(w * 0.24f, h * 0.86f)
            lineTo(w * 0.49f, h * 0.67f)
        }
        drawPath(
            path = bubble,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        val top = h * 0.32f
        val bottom = h * 0.50f
        listOf(0.40f, 0.60f).forEach { x ->
            drawLine(
                color = tint,
                start = Offset(w * x, top),
                end = Offset(w * x, bottom),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

private fun DrawScope.drawTriangle(a: Offset, b: Offset, c: Offset, color: Color) {
    val path = Path().apply {
        moveTo(a.x, a.y)
        lineTo(b.x, b.y)
        lineTo(c.x, c.y)
        close()
    }
    drawPath(path, color)
}