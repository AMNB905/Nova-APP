package com.am.music.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.am.music.ui.player.CoverReflectionGap
import com.am.music.ui.player.CoverReflectionHeightRatio
import com.am.music.ui.player.coverReflectionAlpha
import kotlin.math.max
import kotlin.math.roundToInt

// 以下参数与结构直接对齐 NeriPlayer 的 NowPlayingContainerMorph.kt。
private const val MorphOpenDamping = 0.9f
private const val MorphOpenStiffness = 260f
// 再往前收手，整屏大小的卡片会在最后一帧跳几个像素
private const val MorphSettled = 0.9995f
private const val MorphCloseDurationMillis = 250
/** On close the card dissolves into the returning mini player instead of covering it. */
private const val CloseCardFadeSpan = 0.2f
/** On open the card fades in over the capsule so the mini player content cross-fades away. */
private const val OpenCardFadeSpan = 0.14f
/** The card keeps the capsule's own color at first and only takes the page tint as it grows. */
private const val CardColorSpan = 0.5f
private const val MorphScrimAlpha = 0.16f
/** Page content fades in over this slice of the morph; the card and artwork lead. */
private const val ContentFadeStart = 0.06f
private const val ContentFadeEnd = 0.42f
private val MorphCardColor = Color(0xFF19191C)
private const val CornerTaperStart = 0.8f

@Stable
internal class NeriMorphState(initiallyVisible: Boolean) {
    val progress = Animatable(if (initiallyVisible) 1f else 0f)
    var mounted by mutableStateOf(initiallyVisible)
        internal set
    var closing by mutableStateOf(false)
        internal set
}

/**
 * 完整移植自 NeriPlayer 的 NowPlayingContainerMorph：
 * - 悬浮播放器胶囊位置长出整页卡片，页面内容按卡片宽度整体缩放并裁剪，顶部对齐卡片；
 * - 形变进度由这里持有并写回 [SharedCoverFlightState]，封面、卡片、隐藏判断读同一帧；
 * - 封面本体在这层的 Canvas 上绘制：从小播放器封面位置，连续飞到页面内容缩放后的
 *   大封面实时落点，落位后交还播放页自己的封面（以及倒影）；
 * - 关闭时整页卡片缩回胶囊，封面同步飞回小播放器封面位置。
 */
@Composable
internal fun NeriNowPlayingMorph(
    visible: Boolean,
    animateIn: Boolean,
    flight: SharedCoverFlightState?,
    artwork: () -> ImageBitmap?,
    showReflection: Boolean,
    onOpenSettled: () -> Unit = {},
    onClosed: () -> Unit = {},
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val state = remember { NeriMorphState(initiallyVisible = visible && !animateIn) }
    val latestArtwork by rememberUpdatedState(artwork)
    val latestOnOpenSettled by rememberUpdatedState(onOpenSettled)
    val latestOnClosed by rememberUpdatedState(onClosed)
    val latestShowReflection by rememberUpdatedState(showReflection)
    val dragging by remember(flight) {
        derivedStateOf { flight?.dragOpenProgress != null }
    }
    LaunchedEffect(visible, dragging) {
        val linked = flight
        if (dragging && !visible && linked != null) {
            // 手指按住上滑时由手势驱动形变进度
            state.closing = false
            state.mounted = true
            linked.beginLinked(latestArtwork())
            snapshotFlow { linked.dragOpenProgress }.collect { dragProgress ->
                if (dragProgress != null) state.progress.snapTo(dragProgress.coerceIn(0f, 1f))
            }
        } else if (visible) {
            state.closing = false
            state.mounted = true
            if (state.progress.value < 1f) {
                linked?.beginLinked(latestArtwork())
                // 先让播放器完成首次布局，animateTo 自己还会等待一帧才启动弹簧
                if (state.progress.value <= 0f) withFrameNanos { }
                state.progress.animateTo(1f, spring(MorphOpenDamping, MorphOpenStiffness))
            }
            linked?.endLinked()
            latestOnOpenSettled()
        } else if (state.mounted) {
            state.closing = true
            linked?.beginLinked(latestArtwork(), followMiniPlayerGeometry = true)
            state.progress.animateTo(0f, tween(MorphCloseDurationMillis, easing = FastOutSlowInEasing))
            state.mounted = false
            linked?.endLinked()
            latestOnClosed()
        }
    }
    DisposableEffect(flight) {
        onDispose { flight?.endLinked() }
    }

    val progress = state.progress
    val progressState = remember(progress) { progress.asState() }
    DisposableEffect(flight, progressState) {
        val owner = flight
        owner?.nowPlayingMorphProgressState = progressState
        onDispose {
            if (owner != null && owner.nowPlayingMorphProgressState === progressState) {
                owner.nowPlayingMorphProgressState = null
            }
        }
    }
    if (!state.mounted) return

    val density = LocalDensity.current
    val capsuleCornerPx = with(density) { 22.dp.toPx() }
    val cardCornerPx = with(density) { 40.dp.toPx() }
    val reflectionGapBasePx = with(density) { CoverReflectionGap.toPx() }
    val geometry = remember { MorphGeometry() }
    val coverPath = remember { Path() }
    val reflectionPath = remember { Path() }
    val capsuleInWindow = { flight?.miniPlayerContainerBounds }
    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { geometry.origin = it.positionInWindow() }
            // 卡片和飞行封面逐帧更新，单独录制以免连带重绘外层场景
            .graphicsLayer()
            .drawBehind {
                val p = progress.value.coerceIn(0f, 1f)
                if (p >= MorphSettled) return@drawBehind
                val scrim = MorphScrimAlpha * p
                if (scrim > 0f) drawRect(Color.Black.copy(alpha = scrim))
                val card = geometry.card(p, size, capsuleInWindow())
                val corner = morphCorner(p, capsuleCornerPx, cardCornerPx)
                val fadeSpan = if (state.closing) CloseCardFadeSpan else OpenCardFadeSpan
                val cardAlpha = smoothStep(p / fadeSpan)
                val startColor = flight?.miniPlayerContainerColor ?: Color.Unspecified
                val color = if (startColor.isSpecified) {
                    androidx.compose.ui.graphics.lerp(
                        startColor.copy(alpha = 1f),
                        MorphCardColor,
                        smoothStep(p / CardColorSpan),
                    )
                } else {
                    MorphCardColor
                }
                drawRoundRect(
                    color = color.copy(alpha = cardAlpha),
                    topLeft = card.topLeft,
                    size = card.size,
                    cornerRadius = CornerRadius(corner),
                )
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = progress.value.coerceIn(0f, 1f)
                    if (p >= MorphSettled) {
                        geometry.scale = 1f
                        geometry.translation = Offset.Zero
                        scaleX = 1f
                        scaleY = 1f
                        translationX = 0f
                        translationY = 0f
                        alpha = 1f
                        clip = false
                        return@graphicsLayer
                    }
                    val card = geometry.card(p, size, capsuleInWindow())
                    val scale = (card.width / size.width).coerceAtLeast(0.01f)
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                    translationX = card.left
                    translationY = card.top
                    alpha = ((p - ContentFadeStart) / (ContentFadeEnd - ContentFadeStart)).coerceIn(0f, 1f)
                    shape = MorphCardShape(
                        bottom = card.height / scale,
                        cornerPx = morphCorner(p, capsuleCornerPx, cardCornerPx) / scale,
                    )
                    clip = true
                    geometry.scale = scale
                    geometry.translation = Offset(card.left, card.top)
                }
                .onPlaced { geometry.content = it }
        ) {
            content()
        }
        Canvas(Modifier.fillMaxSize()) {
            if (flight?.linked != true || !flight.hidesCovers) return@Canvas
            val p = progress.value.coerceIn(0f, 1f)
            val bitmap = flight.linkedBitmap ?: return@Canvas
            val from = flight.miniCoverBounds?.translate(-geometry.origin.x, -geometry.origin.y) ?: return@Canvas
            val to = geometry.pageCover(flight) ?: return@Canvas
            val rect = lerp(from, to.bounds, p)
            if (rect.width <= 1f || rect.height <= 1f) return@Canvas
            val corner = lerpFloat(flight.miniCoverCornerPx, to.cornerPx, p)
            val reflectionAlpha = if (latestShowReflection) coverReflectionAlpha(p) else 0f
            val gapPx = reflectionGapBasePx * (rect.width / to.bounds.width.coerceAtLeast(1f))
            drawFlightArtwork(
                bitmap = bitmap,
                rect = rect,
                cornerPx = corner,
                gapPx = gapPx,
                reflectionAlpha = reflectionAlpha,
                coverPath = coverPath,
                reflectionPath = reflectionPath,
            )
        }
    }
}

private fun DrawScope.drawFlightArtwork(
    bitmap: ImageBitmap,
    rect: Rect,
    cornerPx: Float,
    gapPx: Float,
    reflectionAlpha: Float,
    coverPath: Path,
    reflectionPath: Path,
) {
    val corner = cornerPx.coerceIn(0f, minOf(rect.width, rect.height) * 0.5f)
    if (reflectionAlpha > 0f) {
        val side = minOf(rect.width, rect.height)
        val reflectionHeight = side * CoverReflectionHeightRatio
        val reflectionTop = rect.bottom + gapPx
        if (reflectionHeight > 1f && reflectionTop < size.height) {
            reflectionPath.reset()
            reflectionPath.addRoundRect(
                RoundRect(
                    rect = Rect(0f, 0f, rect.width, reflectionHeight),
                    cornerRadius = CornerRadius(corner.coerceAtMost(reflectionHeight * 0.5f)),
                ),
            )
            val canvas = drawContext.canvas
            canvas.saveLayer(
                Rect(rect.left, reflectionTop, rect.right, reflectionTop + reflectionHeight),
                Paint(),
            )
            translate(rect.left, reflectionTop) {
                clipPath(reflectionPath) {
                    scale(scaleX = 1f, scaleY = -1f, pivot = Offset(rect.width / 2f, side / 2f)) {
                        drawBitmapCropped(bitmap, Rect(0f, 0f, rect.width, side))
                    }
                }
            }
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.30f * reflectionAlpha),
                    0.40f to Color.Black.copy(alpha = 0.10f * reflectionAlpha),
                    1f to Color.Transparent,
                ),
                topLeft = Offset(rect.left, reflectionTop),
                size = Size(rect.width, reflectionHeight),
                blendMode = BlendMode.DstIn,
            )
            canvas.restore()
        }
    }
    coverPath.reset()
    coverPath.addRoundRect(
        RoundRect(
            rect = Rect(0f, 0f, rect.width, rect.height),
            cornerRadius = CornerRadius(corner),
        ),
    )
    translate(rect.left, rect.top) {
        clipPath(coverPath) {
            drawBitmapCropped(bitmap, Rect(0f, 0f, rect.width, rect.height))
        }
    }
}

private fun DrawScope.drawBitmapCropped(bitmap: ImageBitmap, dst: Rect) {
    if (dst.width <= 1f || dst.height <= 1f) return
    val scale = max(dst.width / bitmap.width, dst.height / bitmap.height)
    val srcWidth = (dst.width / scale).roundToInt().coerceIn(1, bitmap.width)
    val srcHeight = (dst.height / scale).roundToInt().coerceIn(1, bitmap.height)
    drawImage(
        image = bitmap,
        srcOffset = IntOffset((bitmap.width - srcWidth) / 2, (bitmap.height - srcHeight) / 2),
        srcSize = IntSize(srcWidth, srcHeight),
        dstOffset = IntOffset(dst.left.roundToInt(), dst.top.roundToInt()),
        dstSize = IntSize(
            dst.width.roundToInt().coerceAtLeast(1),
            dst.height.roundToInt().coerceAtLeast(1),
        ),
    )
}

private fun smoothStep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

/** Grows from the capsule radius, then tapers to square so the hand-off to the page is seamless. */
private fun morphCorner(p: Float, capsulePx: Float, cardPx: Float): Float =
    if (p < CornerTaperStart) {
        lerpFloat(capsulePx, cardPx, p / CornerTaperStart)
    } else {
        lerpFloat(cardPx, 0f, (p - CornerTaperStart) / (1f - CornerTaperStart))
    }

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

private fun lerp(start: Rect, stop: Rect, fraction: Float): Rect = Rect(
    left = lerpFloat(start.left, stop.left, fraction),
    top = lerpFloat(start.top, stop.top, fraction),
    right = lerpFloat(start.right, stop.right, fraction),
    bottom = lerpFloat(start.bottom, stop.bottom, fraction),
)

/** Shared per-frame geometry; plain fields because only draw and layer blocks read them. */
private class MorphGeometry {
    var origin: Offset = Offset.Zero
    var content: LayoutCoordinates? = null
    var scale: Float = 1f
    var translation: Offset = Offset.Zero

    fun card(p: Float, size: Size, capsuleInWindow: Rect?): Rect {
        val capsule = capsuleInWindow?.translate(-origin.x, -origin.y)
            // a recreated player has no capsule in this viewport, so fade without inventing one
            ?: Rect(Offset.Zero, size)
        return Rect(
            left = lerpFloat(capsule.left, 0f, p),
            top = lerpFloat(capsule.top, 0f, p),
            right = lerpFloat(capsule.right, size.width, p),
            bottom = lerpFloat(capsule.bottom, size.height, p),
        )
    }

    /** Page artwork bounds in this layer's space, following the content scale and translation. */
    fun pageCover(flight: SharedCoverFlightState): SharedCoverFrame? {
        val host = content ?: return null
        if (!host.isAttached) return null
        val frame = flight.targetFrameIn(host) ?: return null
        val local = frame.bounds
        val bounds = Rect(
            left = translation.x + local.left * scale,
            top = translation.y + local.top * scale,
            right = translation.x + local.right * scale,
            bottom = translation.y + local.bottom * scale,
        )
        return frame.copy(bounds = bounds, cornerPx = frame.cornerPx * scale)
    }
}

private class MorphCardShape(
    private val bottom: Float,
    private val cornerPx: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val rect = Rect(0f, 0f, size.width, bottom.coerceIn(1f, size.height))
        val corner = cornerPx.coerceAtMost(minOf(rect.width, rect.height) / 2f)
        return Outline.Rounded(RoundRect(rect, CornerRadius(corner)))
    }
}

private fun Rect.translate(dx: Float, dy: Float): Rect =
    Rect(left + dx, top + dy, right + dx, bottom + dy)
