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
import androidx.compose.ui.geometry.toRect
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
import androidx.compose.ui.graphics.drawscope.withTransform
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
import kotlin.math.min
import kotlin.math.roundToInt

// 以下内容直接移植自 NeriPlayer 的 NowPlayingContainerMorph.kt。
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
/** How far a back gesture previews the close morph before the user commits. */
private const val MorphBackPreviewDepth = 0.4f
// NeriMotion.spring 的 Float 静止阈值
private const val MorphFloatRestThreshold = 0.0005f

@Stable
internal class NowPlayingMorphState(initiallyVisible: Boolean) {
    val progress = Animatable(if (initiallyVisible) 1f else 0f)
    var mounted by mutableStateOf(initiallyVisible)
        internal set
    var closing by mutableStateOf(false)
        internal set
}

/**
 * 直接移植自 NeriPlayer：播放页保留到收起动画结束，过渡中由 [NowPlayingContainerMorph] 接管共享封面
 */
@Composable
internal fun rememberNowPlayingMorphState(
    visible: Boolean,
    flight: SharedCoverFlightState?,
    artwork: () -> ImageBitmap? = { null },
    backProgress: () -> Float = { 0f }
): NowPlayingMorphState {
    val state = remember { NowPlayingMorphState(initiallyVisible = visible) }
    val latestArtwork by rememberUpdatedState(artwork)
    val dragging by remember(flight) {
        derivedStateOf { flight?.dragOpenProgress != null }
    }
    LaunchedEffect(visible, dragging) {
        val linked = flight
        if (dragging && !visible && linked != null) {
            // the finger owns the morph; release hands over to the open or close branch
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
                state.progress.animateTo(
                    1f,
                    spring<Float>(MorphOpenDamping, MorphOpenStiffness, MorphFloatRestThreshold)
                )
            }
            linked?.endLinked()
            // a back gesture scrubs the close morph; commit continues it, cancel springs back
            snapshotFlow { backProgress().coerceIn(0f, 1f) }.collect { back ->
                if (back > 0f) {
                    linked?.beginLinked(latestArtwork(), followMiniPlayerGeometry = true)
                } else linked?.endLinked()
                state.progress.snapTo(1f - back * MorphBackPreviewDepth)
            }
        } else if (state.mounted) {
            state.closing = true
            linked?.beginLinked(latestArtwork(), followMiniPlayerGeometry = true)
            state.progress.animateTo(0f, tween(MorphCloseDurationMillis, easing = FastOutSlowInEasing))
            state.mounted = false
            linked?.endLinked()
        }
    }
    DisposableEffect(flight) {
        onDispose { flight?.endLinked() }
    }
    return state
}

/**
 * 直接移植自 NeriPlayer 的 NowPlayingContainerMorph：
 * Container transform from the mini player capsule to the full page, after the reference
 * motion: an opaque card grows out of the capsule, the page rides inside it scaled to the
 * card width and top-aligned, and the artwork flies on its own from the mini cover to the
 * page cover's live position so it stays crisp and continuous the whole way.
 *
 * Nova 额外保留封面倒影与封面同步飞行（showReflection），其余参数、几何、时序与原版一致。
 */
@Composable
internal fun NowPlayingContainerMorph(
    morph: NowPlayingMorphState,
    flight: SharedCoverFlightState?,
    capsuleInWindow: () -> Rect?,
    cardColor: Color = MorphCardColor,
    showReflection: Boolean = false,
    content: @Composable () -> Unit
) {
    val progress = morph.progress
    val progressState = remember(progress) { progress.asState() }
    val startColor = { flight?.miniPlayerContainerColor ?: Color.Unspecified }
    DisposableEffect(flight, progressState) {
        val owner = flight
        owner?.nowPlayingMorphProgressState = progressState
        onDispose {
            if (owner != null && owner.nowPlayingMorphProgressState === progressState) {
                owner.nowPlayingMorphProgressState = null
            }
        }
    }
    val density = LocalDensity.current
    val capsuleCornerPx = with(density) { 22.dp.toPx() }
    val cardCornerPx = with(density) { 40.dp.toPx() }
    val reflectionGapBasePx = with(density) { CoverReflectionGap.toPx() }
    val geometry = remember { MorphGeometry() }
    val coverPath = remember { Path() }
    val reflectionPath = remember { Path() }
    val latestShowReflection by rememberUpdatedState(showReflection)
    Box(
        modifier = Modifier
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
                val fadeSpan = if (morph.closing) CloseCardFadeSpan else OpenCardFadeSpan
                val cardAlpha = smoothStep(p / fadeSpan)
                val color = startColor().let { start ->
                    if (start.isSpecified) {
                        androidx.compose.ui.graphics.lerp(
                            start.copy(alpha = 1f),
                            cardColor,
                            smoothStep(p / CardColorSpan)
                        )
                    } else {
                        cardColor
                    }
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
                    val p = progress.value.coerceIn(0f, 1f)
                    if (p >= MorphSettled) {
                        geometry.scale = 1f
                        geometry.translation = Offset.Zero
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
                        cornerPx = morphCorner(p, capsuleCornerPx, cardCornerPx) / scale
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
            val from = flight.miniCoverBounds?.translate(-geometry.origin) ?: return@Canvas
            val to = geometry.pageCover(flight) ?: return@Canvas
            val rect = lerp(from, to.bounds, p)
            if (rect.width <= 1f || rect.height <= 1f) return@Canvas
            val corner = lerp(flight.miniCoverCornerPx, to.cornerPx, p)
            val smoothing = lerp(flight.miniCoverCornerSmoothing, to.cornerSmoothing, p)
            drawFlightArtwork(
                bitmap = bitmap,
                rect = rect,
                cornerPx = corner,
                smoothing = smoothing,
                showReflection = latestShowReflection,
                progress = p,
                gapBasePx = reflectionGapBasePx,
                targetWidth = to.bounds.width.coerceAtLeast(1f),
                turn = to.turn * p,
                coverPath = coverPath,
                reflectionPath = reflectionPath,
            )
        }
    }
}

private const val CornerTaperStart = 0.8f

private fun smoothStep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * 3f - 2f * x * x * x
}

/** Grows from the capsule radius, then tapers to square so the hand-off to the page is seamless. */
private fun morphCorner(p: Float, capsulePx: Float, cardPx: Float): Float =
    if (p < CornerTaperStart) {
        lerp(capsulePx, cardPx, p / CornerTaperStart)
    } else {
        lerp(cardPx, 0f, (p - CornerTaperStart) / (1f - CornerTaperStart))
    }

/** Card tint from the cover seed, kept dark so white chrome and text read on it immediately. */
internal fun nowPlayingMorphCardColor(seedHex: String?): Color {
    val seed = seedHex?.removePrefix("#")?.toLongOrNull(16) ?: return MorphCardColor
    val hsl = FloatArray(3)
    androidx.core.graphics.ColorUtils.colorToHSL((0xFF000000 or seed).toInt(), hsl)
    hsl[1] = hsl[1].coerceAtMost(0.42f)
    hsl[2] = 0.16f
    return Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
}

/** Shared per-frame geometry; plain fields because only draw and layer blocks read them. */
private class MorphGeometry {
    var origin: Offset = Offset.Zero
    var content: LayoutCoordinates? = null
    var scale: Float = 1f
    var translation: Offset = Offset.Zero

    fun card(p: Float, size: Size, capsuleInWindow: Rect?): Rect {
        val capsule = capsuleInWindow?.translate(-origin)
            // a recreated player has no capsule in this viewport, so fade without inventing one
            ?: Rect(Offset.Zero, size)
        return Rect(
            left = lerp(capsule.left, 0f, p),
            top = lerp(capsule.top, 0f, p),
            right = lerp(capsule.right, size.width, p),
            bottom = lerp(capsule.bottom, size.height, p)
        )
    }

    /** Page artwork bounds in this layer's space, following the content scale and translation. */
    fun pageCover(flight: SharedCoverFlightState): CoverFlightFrame? {
        val host = content ?: return null
        if (!host.isAttached) return null
        val frame = flight.targetFrameIn(host) ?: return null
        val local = frame.bounds
        val bounds = Rect(
            left = translation.x + local.left * scale,
            top = translation.y + local.top * scale,
            right = translation.x + local.right * scale,
            bottom = translation.y + local.bottom * scale
        )
        return frame.copy(bounds = bounds, cornerPx = frame.cornerPx * scale)
    }
}

private class MorphCardShape(
    private val bottom: Float,
    private val cornerPx: Float
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val rect = Rect(0f, 0f, size.width, bottom.coerceIn(1f, size.height))
        val corner = cornerPx.coerceAtMost(minOf(rect.width, rect.height) / 2f)
        return Outline.Rounded(RoundRect(rect, CornerRadius(corner)))
    }
}

private fun centerCrop(bitmap: ImageBitmap, dst: Size): Pair<IntOffset, IntSize> {
    val scale = max(dst.width / bitmap.width, dst.height / bitmap.height)
    val srcWidth = (dst.width / scale).roundToInt().coerceIn(1, bitmap.width)
    val srcHeight = (dst.height / scale).roundToInt().coerceIn(1, bitmap.height)
    return IntOffset((bitmap.width - srcWidth) / 2, (bitmap.height - srcHeight) / 2) to
        IntSize(srcWidth, srcHeight)
}

private fun lerp(start: Rect, stop: Rect, fraction: Float): Rect = Rect(
    left = lerp(start.left, stop.left, fraction),
    top = lerp(start.top, stop.top, fraction),
    right = lerp(start.right, stop.right, fraction),
    bottom = lerp(start.bottom, stop.bottom, fraction)
)

private fun lerp(start: Float, stop: Float, fraction: Float): Float = start + (stop - start) * fraction

// ---- Nova: 飞行封面与倒影同帧绘制，倒影几何和 PlayerCoverStage.Reflection 保持一致 ----

private fun DrawScope.drawFlightArtwork(
    bitmap: ImageBitmap,
    rect: Rect,
    cornerPx: Float,
    smoothing: Float,
    showReflection: Boolean,
    progress: Float,
    gapBasePx: Float,
    targetWidth: Float,
    turn: Float,
    coverPath: Path,
    reflectionPath: Path,
) {
    if (showReflection) {
        val alpha = coverReflectionAlpha(progress)
        if (alpha > 0f) {
            val side = minOf(rect.width, rect.height)
            val reflectionHeight = side * CoverReflectionHeightRatio
            val reflectionTop = rect.bottom + gapBasePx * (rect.width / targetWidth)
            if (reflectionHeight > 1f && reflectionTop < size.height) {
                val corner = cornerPx.coerceIn(0f, reflectionHeight * 0.5f)
                reflectionPath.reset()
                reflectionPath.addRoundRect(
                    RoundRect(
                        rect = Rect(0f, 0f, rect.width, reflectionHeight),
                        topLeft = CornerRadius(corner),
                        topRight = CornerRadius(corner),
                    )
                )
                val canvas = drawContext.canvas
                canvas.saveLayer(
                    Rect(rect.left, reflectionTop, rect.right, reflectionTop + reflectionHeight),
                    Paint()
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
                        0f to Color.Black.copy(alpha = 0.30f * alpha),
                        0.40f to Color.Black.copy(alpha = 0.10f * alpha),
                        1f to Color.Transparent,
                    ),
                    topLeft = Offset(rect.left, reflectionTop),
                    size = Size(rect.width, reflectionHeight),
                    blendMode = BlendMode.DstIn,
                )
                canvas.restore()
            }
        }
    }
    coverPath.reset()
    coverPath.addSmoothedRoundRect(rect.width, rect.height, cornerPx, smoothing)
    translate(rect.left, rect.top) {
        clipPath(coverPath) {
            val drawCover = {
                val (srcOffset, srcSize) = centerCrop(bitmap, rect.size)
                drawImage(
                    image = bitmap,
                    srcOffset = srcOffset,
                    srcSize = srcSize,
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(rect.width.roundToInt(), rect.height.roundToInt())
                )
            }
            if (turn != 0f) {
                val center = Offset(rect.width / 2f, rect.height / 2f)
                withTransform({
                    scale(
                        scale = turnedCoverScale(turn, cornerPx, rect.minDimension),
                        pivot = center
                    )
                    rotate(degrees = turn, pivot = center)
                }) { drawCover() }
            } else {
                drawCover()
            }
        }
    }
}

private fun DrawScope.drawBitmapCropped(bitmap: ImageBitmap, dst: Rect) {
    if (dst.width <= 1f || dst.height <= 1f) return
    val (srcOffset, srcSize) = centerCrop(bitmap, dst.size)
    drawImage(
        image = bitmap,
        srcOffset = srcOffset,
        srcSize = srcSize,
        dstOffset = IntOffset(dst.left.roundToInt(), dst.top.roundToInt()),
        dstSize = IntSize(
            dst.width.roundToInt().coerceAtLeast(1),
            dst.height.roundToInt().coerceAtLeast(1)
        ),
    )
}

// ---- 改自 NeriPlayer ContinuousRoundedCornerShape.kt，供 Canvas 飞行封面画连续圆角 ----

private const val CONTINUOUS_CORNER_EXTENSION = 1.1f
private const val CONTINUOUS_CORNER_CONTROL = 0.643f
private const val CIRCULAR_CORNER_CONTROL = 0.55228475f

private fun Path.addContinuousRoundRect(
    width: Float,
    height: Float,
    topLeft: Float,
    topRight: Float,
    bottomRight: Float,
    bottomLeft: Float,
    extension: Float = CONTINUOUS_CORNER_EXTENSION,
    control: Float = CONTINUOUS_CORNER_CONTROL
) {
    if (width <= 0f || height <= 0f) return
    val halfMin = min(width, height) * 0.5f
    val ext = extension.coerceIn(1f, 2f)
    fun tile(radius: Float) = max(0f, radius * ext).coerceAtMost(halfMin)
    val tl = tile(topLeft)
    val tr = tile(topRight)
    val br = tile(bottomRight)
    val bl = tile(bottomLeft)
    val handle = 1f - control
    moveTo(tl, 0f)
    lineTo(width - tr, 0f)
    cubicTo(width - tr * handle, 0f, width, tr * handle, width, tr)
    lineTo(width, height - br)
    cubicTo(width, height - br * handle, width - br * handle, height, width - br, height)
    lineTo(bl, height)
    cubicTo(bl * handle, height, 0f, height - bl * handle, 0f, height - bl)
    lineTo(0f, tl)
    cubicTo(0f, tl * handle, tl * handle, 0f, tl, 0f)
    close()
}

private fun Path.addSmoothedRoundRect(
    width: Float,
    height: Float,
    cornerPx: Float,
    smoothing: Float
) {
    val fraction = smoothing.coerceIn(0f, 1f)
    when (fraction) {
        0f -> addRoundRect(RoundRect(Size(width, height).toRect(), CornerRadius(cornerPx)))
        1f -> addContinuousRoundRect(width, height, cornerPx, cornerPx, cornerPx, cornerPx)
        else -> addContinuousRoundRect(
            width, height, cornerPx, cornerPx, cornerPx, cornerPx,
            extension = 1f + (CONTINUOUS_CORNER_EXTENSION - 1f) * fraction,
            control = CIRCULAR_CORNER_CONTROL +
                (CONTINUOUS_CORNER_CONTROL - CIRCULAR_CORNER_CONTROL) * fraction
        )
    }
}
