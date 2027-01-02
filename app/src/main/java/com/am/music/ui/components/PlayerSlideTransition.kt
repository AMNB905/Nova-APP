package com.am.music.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.am.music.ui.player.CoverReflectionGap
import com.am.music.ui.player.CoverReflectionHeightRatio
import com.am.music.ui.player.FlyingCoverBitmapReflection
import com.am.music.ui.player.coverReflectionAlpha
import com.am.music.ui.theme.Motion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// 恢复 0.8.93 之前的播放页过渡节奏：页面纵向滑入/滑出，封面独立用慢弹簧飞行，
// 上滑手势时两者一起实时跟随手指。
private const val CoverOpenDamping = 0.90f
private const val CoverOpenStiffness = 110f
private const val CoverCloseDamping = 0.94f
private const val CoverCloseStiffness = 160f
private const val TargetLayoutWaitMillis = 300L

@Stable
internal class PlayerSlideTransitionState(initiallyVisible: Boolean) {
    val pageProgress = Animatable(if (initiallyVisible) 1f else 0f)
    val pageAlpha = Animatable(if (initiallyVisible) 1f else 0f)
    val flightProgress = Animatable(if (initiallyVisible) 1f else 0f)
    var mounted by mutableStateOf(initiallyVisible)
        internal set
    var closing by mutableStateOf(false)
        internal set
}

/**
 * 播放页保留到收起动画结束；页面从下方向上升起/落回，
 * 共享封面沿旧版 0.8.92 的 spring 飞到播放页大封面，倒影随进度同步。
 */
@Composable
internal fun rememberPlayerSlideTransitionState(
    visible: Boolean,
    flight: SharedCoverFlightState?,
    artwork: () -> ImageBitmap? = { null },
): PlayerSlideTransitionState {
    val state = remember { PlayerSlideTransitionState(initiallyVisible = visible) }
    val latestArtwork by rememberUpdatedState(artwork)
    val dragging by remember(flight) {
        derivedStateOf { flight?.dragOpenProgress != null }
    }
    LaunchedEffect(visible, dragging, flight) {
        val shared = flight
        if (shared == null) {
            if (visible) {
                state.mounted = true
                state.pageProgress.snapTo(1f)
                state.pageAlpha.snapTo(1f)
                state.flightProgress.snapTo(1f)
            }
            return@LaunchedEffect
        }
        if (dragging && !visible) {
            // 手指拖动期间：播放页从下方向上跟随手指，封面与倒影同步起势
            state.closing = false
            state.mounted = true
            shared.beginLinked(latestArtwork())
            snapshotFlow { shared.dragOpenProgress }.collect { drag ->
                if (drag != null) {
                    val p = drag.coerceIn(0f, 1f)
                    state.pageProgress.snapTo(p)
                    state.flightProgress.snapTo(p)
                    state.pageAlpha.snapTo(dragPageAlpha(p))
                }
            }
        } else if (visible) {
            state.closing = false
            state.mounted = true
            if (state.pageProgress.value < 1f) {
                shared.beginLinked(latestArtwork())
                // 等播放页首次布局拿到大封面目标；拿不到就按超时继续，不阻塞打开
                withTimeoutOrNull(TargetLayoutWaitMillis) {
                    if (shared.linkedBitmap != null) {
                        while (!shared.hidesCovers) withFrameNanos { }
                    } else {
                        withFrameNanos { }
                    }
                }
                coroutineScope {
                    launch {
                        state.pageProgress.animateTo(
                            1f,
                            tween(Motion.ENTER, easing = Motion.EmphasizedDecel)
                        )
                    }
                    launch {
                        state.pageAlpha.animateTo(
                            1f,
                            tween(Motion.SWAP, delayMillis = 40)
                        )
                    }
                    launch {
                        state.flightProgress.animateTo(
                            1f,
                            spring(dampingRatio = CoverOpenDamping, stiffness = CoverOpenStiffness)
                        )
                    }
                }
            } else {
                state.pageAlpha.snapTo(1f)
                state.flightProgress.snapTo(1f)
            }
            shared.endLinked()
        } else if (state.mounted) {
            state.closing = true
            shared.beginLinked(latestArtwork(), followMiniPlayerGeometry = true)
            coroutineScope {
                launch {
                    state.pageProgress.animateTo(
                        0f,
                        tween(Motion.LIST_ENTER, easing = Motion.EmphasizedAccel)
                    )
                }
                launch {
                    state.pageAlpha.animateTo(0f, tween(Motion.EXIT))
                }
                launch {
                    state.flightProgress.animateTo(
                        0f,
                        spring(dampingRatio = CoverCloseDamping, stiffness = CoverCloseStiffness)
                    )
                }
            }
            state.mounted = false
            shared.endLinked()
        }
    }
    DisposableEffect(flight) {
        onDispose { flight?.endLinked() }
    }
    return state
}

private fun dragPageAlpha(progress: Float): Float {
    val t = (progress / 0.35f).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

@Composable
internal fun PlayerSlideTransition(
    transition: PlayerSlideTransitionState,
    flight: SharedCoverFlightState?,
    showReflection: Boolean = false,
    content: @Composable () -> Unit
) {
    val pageProgress = transition.pageProgress
    val pageAlpha = transition.pageAlpha
    val flightProgress = transition.flightProgress
    val density = LocalDensity.current
    val reflectionGapBasePx = with(density) { CoverReflectionGap.toPx() }
    val geometry = remember { SlideGeometry() }
    val coverPath = remember { Path() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { geometry.origin = it.positionInWindow() }
            // 页面位移和封面飞行逐帧更新，单独录制以免连带重绘外层场景
            .graphicsLayer()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = pageProgress.value.coerceIn(0f, 1f)
                    translationY = (1f - p) * size.height
                    alpha = pageAlpha.value.coerceIn(0f, 1f)
                }
                .onPlaced { geometry.content = it }
        ) {
            content()
        }
        // 飞行倒影用和封面页倒影完全相同的 Compose 绘制阶段翻转，避免 Canvas 负缩放带来的方向差异。
        // 放在封面飞行 Canvas 之前，保证倒影垫在封面主体下面。
        if (showReflection) {
            val shared = flight
            if (shared != null) {
                val bitmap = shared.linkedBitmap
                val targetSidePx = shared.targetCoordinates
                    ?.takeIf { it.isAttached }
                    ?.size?.width
                    ?.coerceAtLeast(1)
                    ?: bitmap?.width?.coerceAtLeast(1)
                    ?: 0
                if (bitmap != null && targetSidePx > 0) {
                    val baseSideDp = with(density) { targetSidePx.toDp() }
                    Box(
                        modifier = Modifier
                            .width(baseSideDp)
                            .height(baseSideDp * CoverReflectionHeightRatio)
                            .graphicsLayer {
                                val from = shared.miniCoverBounds?.translate(-geometry.origin)
                                val to = geometry.pageCover(shared, pageProgress.value)
                                val p = flightProgress.value.coerceIn(0f, 1f)
                                if (from == null || to == null || !shared.linked || !shared.hidesCovers) {
                                    alpha = 0f
                                    return@graphicsLayer
                                }
                                val rect = lerp(from, to.bounds, p)
                                val targetWidth = to.bounds.width.coerceAtLeast(1f)
                                val scale = rect.width / targetSidePx.toFloat()
                                transformOrigin = TransformOrigin(0f, 0f)
                                scaleX = scale
                                scaleY = scale
                                translationX = rect.left
                                translationY = rect.bottom +
                                    reflectionGapBasePx * (rect.width / targetWidth)
                                alpha = coverReflectionAlpha(p)
                            }
                    ) {
                        FlyingCoverBitmapReflection(
                            bitmap = bitmap,
                            baseSidePx = targetSidePx,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            if (flight?.linked != true || !flight.hidesCovers) return@Canvas
            val p = flightProgress.value.coerceIn(0f, 1f)
            val bitmap = flight.linkedBitmap ?: return@Canvas
            val from = flight.miniCoverBounds?.translate(-geometry.origin) ?: return@Canvas
            val to = geometry.pageCover(flight, pageProgress.value) ?: return@Canvas
            val rect = lerp(from, to.bounds, p)
            if (rect.width <= 1f || rect.height <= 1f) return@Canvas
            val corner = lerp(flight.miniCoverCornerPx, to.cornerPx, p)
            val smoothing = lerp(flight.miniCoverCornerSmoothing, to.cornerSmoothing, p)
            drawFlightArtwork(
                bitmap = bitmap,
                rect = rect,
                cornerPx = corner,
                smoothing = smoothing,
                turn = to.turn * p,
                coverPath = coverPath,
            )
        }
    }
}

private class SlideGeometry {
    var origin: Offset = Offset.Zero
    var content: LayoutCoordinates? = null

    /** 大封面在页面里的局部坐标 + 页面当前的纵向位移，得到飞行终点。 */
    fun pageCover(flight: SharedCoverFlightState, pageProgress: Float): CoverFlightFrame? {
        val host = content ?: return null
        if (!host.isAttached) return null
        val frame = flight.targetFrameIn(host) ?: return null
        val p = pageProgress.coerceIn(0f, 1f)
        val offsetY = (1f - p) * host.size.height
        return frame.copy(bounds = frame.bounds.translate(Offset(0f, offsetY)))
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
    turn: Float,
    coverPath: Path,
) {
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