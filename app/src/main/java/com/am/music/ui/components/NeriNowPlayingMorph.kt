package com.am.music.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

// 数值直接取自 NeriPlayer NowPlayingContainerMorph.kt。
private const val MorphSettled = 0.9995f
private const val CloseCardFadeSpan = 0.2f
private const val OpenCardFadeSpan = 0.14f
private const val CardColorSpan = 0.5f
private const val MorphScrimAlpha = 0.16f
private const val ContentFadeStart = 0.06f
private const val ContentFadeEnd = 0.42f
private val MorphCardColor = Color(0xFF19191C)

/**
 * 完整移植自 NeriPlayer 的 NowPlayingContainerMorph：
 * 播放页从悬浮播放器胶囊的位置与圆角长出，页面内容按卡片宽度整体缩放并裁剪，
 * 顶部对齐卡片；关闭时再由整页卡片缩回小播放器胶囊。
 * 封面本身由根层 SharedCoverFlightOverlay 连续飞行，二者共用同一份 morphProgress。
 */
@Composable
internal fun NeriNowPlayingMorph(
    flight: SharedCoverFlightState,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val capsuleCornerPx = with(density) { 22.dp.toPx() }
    val cardCornerPx = with(density) { 40.dp.toPx() }
    val geometry = remember { MorphGeometry() }
    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { geometry.origin = it.positionInWindow() }
            .graphicsLayer()
            .drawBehind {
                val p = flight.morphProgress
                if (p >= MorphSettled) return@drawBehind
                val scrim = MorphScrimAlpha * p
                if (scrim > 0f) drawRect(Color.Black.copy(alpha = scrim))
                val capsule = flight.miniContainerBounds?.translate(-geometry.origin.x, -geometry.origin.y)
                val card = geometry.card(p, size, capsule)
                val corner = morphCorner(p, capsuleCornerPx, cardCornerPx)
                val fadeSpan = if (flight.isClosingMorph) CloseCardFadeSpan else OpenCardFadeSpan
                val cardAlpha = smoothStep(p / fadeSpan)
                val start = flight.miniPlayerContainerColor
                val color = if (start.isSpecified) {
                    lerp(start.copy(alpha = 1f), MorphCardColor, smoothStep(p / CardColorSpan))
                } else {
                    MorphCardColor
                }
                drawRoundRect(
                    color = color.copy(alpha = cardAlpha),
                    topLeft = card.topLeft,
                    size = card.size,
                    cornerRadius = CornerRadius(corner)
                )
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = flight.morphProgress
                    if (p >= MorphSettled) {
                        geometry.scale = 1f
                        geometry.translation = Offset.Zero
                        return@graphicsLayer
                    }
                    val capsule = flight.miniContainerBounds?.translate(-geometry.origin.x, -geometry.origin.y)
                    val card = geometry.card(p, size, capsule)
                    val scale = (card.width / size.width).coerceAtLeast(0.01f)
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                    translationX = card.left
                    translationY = card.top
                    alpha = ((p - ContentFadeStart) / (ContentFadeEnd - ContentFadeStart)).coerceIn(0f, 1f)
                    shape = MorphCardShape(
                        bottom = card.height / scale,
                        cornerPx = morphCorner(p, capsuleCornerPx, cardCornerPx) / scale
                    )
                    clip = true
                    geometry.scale = scale
                    geometry.translation = Offset(card.left, card.top)
                }
        ) {
            content()
        }
    }
}

private fun smoothStep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

private fun morphCorner(p: Float, capsulePx: Float, cardPx: Float): Float =
    if (p < 0.8f) {
        lerpFloat(capsulePx, cardPx, p / 0.8f)
    } else {
        lerpFloat(cardPx, 0f, (p - 0.8f) / 0.2f)
    }

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

private class MorphGeometry {
    var origin: Offset = Offset.Zero
    var scale: Float = 1f
    var translation: Offset = Offset.Zero

    fun card(p: Float, size: androidx.compose.ui.geometry.Size, capsuleInWindow: Rect?): Rect {
        val capsule = capsuleInWindow ?: Rect(Offset.Zero, size)
        return Rect(
            left = lerpFloat(capsule.left, 0f, p),
            top = lerpFloat(capsule.top, 0f, p),
            right = lerpFloat(capsule.right, size.width, p),
            bottom = lerpFloat(capsule.bottom, size.height, p)
        )
    }
}

private class MorphCardShape(
    private val bottom: Float,
    private val cornerPx: Float
) : Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val rect = Rect(0f, 0f, size.width, bottom.coerceIn(1f, size.height))
        val corner = cornerPx.coerceAtMost(minOf(rect.width, rect.height) / 2f)
        return Outline.Rounded(RoundRect(rect, CornerRadius(corner)))
    }
}

private fun Rect.translate(dx: Float, dy: Float): Rect =
    Rect(left + dx, top + dy, right + dx, bottom + dy)
