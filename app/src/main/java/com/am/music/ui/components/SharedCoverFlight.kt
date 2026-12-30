package com.am.music.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import com.am.music.data.cover.CustomCover
import com.am.music.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private const val TARGET_LAYOUT_WAIT_MS = 420L
private const val OPEN_DAMPING = 0.86f
private const val OPEN_STIFFNESS = 300f
private const val CLOSE_DAMPING = 0.92f
private const val CLOSE_STIFFNESS = 420f
// 与 NeriMotion.spring 的 Float 静止阈值一致，避免最后一帧跳几个像素
private const val FlightFloatRestThreshold = 0.0005f

private fun flightSpring(dampingRatio: Float, stiffness: Float) =
    spring<Float>(dampingRatio = dampingRatio, stiffness = stiffness, visibilityThreshold = FlightFloatRestThreshold)

/**
 * 直接移植自 NeriPlayer 的 SharedCoverFlightState。
 *
 * Continuous cover hand-off between the mini player and Now Playing.
 *
 * Both endpoints report window bounds without recomposing; while a flight is active the
 * real covers are hidden and the morph draws a single bitmap, lerping from the source to
 * wherever the target currently is (it may still be sliding in).
 */
@Stable
class SharedCoverFlightState {
    private data class VisualTarget(
        val token: Any,
        val coordinates: LayoutCoordinates,
        val frame: () -> CoverFlightFrame?
    )

    private var sourceBounds: Rect? by mutableStateOf(null)
    private var sourceCornerPx = 0f
    private var sourceCornerSmoothing = 1f
    private var sourceBitmap: ImageBitmap? by mutableStateOf(null)
    private var targetBounds: Rect? = null
    private var targetCornerPx = 0f
    private var targetTurn: (() -> Float)? = null
    private var targetAttached = false
    private var visualTarget by mutableStateOf<VisualTarget?>(null)
    private var job: Job? = null
    private var followsMiniPlayerGeometry = false
    private var latestSourceBounds: Rect? = null
    private var latestContainerBounds: Rect? = null
    private var sourceBoundsCorrection: Rect? = null
    private var containerBoundsCorrection: Rect? = null
    private var correctionStartProgress = 0f
    private var containerBounds: Rect? by mutableStateOf(null)

    internal val progress = Animatable(0f)

    /** Window bounds of the whole mini player capsule; the clean style morphs Now Playing from it. */
    val miniPlayerContainerBounds: Rect?
        get() = correctedMiniBounds(containerBounds, containerBoundsCorrection)

    val miniCoverBounds: Rect?
        get() = correctedMiniBounds(sourceBounds, sourceBoundsCorrection)

    internal val miniCoverCornerPx: Float
        get() = sourceCornerPx

    internal val miniCoverCornerSmoothing: Float
        get() = sourceCornerSmoothing

    /**
     * 迷你播放器随页面滚动收起。收纳动画裁剪出的坐标不能当作播放页展开的起点，要沿用收起前的位置；
     * 之后可能换过好几首歌，收起前的封面也不能再拿来飞行
     */
    internal var miniPlayerStowed: Boolean = false
        set(value) {
            if (value && !field) sourceBitmap = null
            field = value
        }

    fun reportMiniPlayerContainer(bounds: Rect) {
        if (miniPlayerStowed || bounds.isEmpty) return
        latestContainerBounds = bounds
        if ((!linked && !flying) || (linked && followsMiniPlayerGeometry) || containerBounds == null) {
            containerBounds = bounds
        }
    }

    internal var flightBitmap: ImageBitmap? by mutableStateOf(null)
        private set
    var flying: Boolean by mutableStateOf(false)
        private set

    internal fun reportSource(
        bounds: Rect,
        cornerPx: Float,
        bitmap: ImageBitmap?,
        continuousCorners: Boolean = true
    ) {
        if (miniPlayerStowed) return
        sourceBitmap = bitmap
        if (bounds.isEmpty) return
        latestSourceBounds = bounds
        // 展开保留静止起点，关闭时跟随重新入场的 Mini，避免交还时跳到另一个位置
        if ((!linked && !flying) || (linked && followsMiniPlayerGeometry) || sourceBounds == null) {
            sourceBounds = bounds
            sourceCornerPx = cornerPx
            sourceCornerSmoothing = if (continuousCorners) 1f else 0f
        }
    }

    internal fun clearArtwork() {
        sourceBitmap = null
        linkedBitmap = null
        flightBitmap = null
    }

    internal fun reportTarget(bounds: Rect, cornerPx: Float, turn: (() -> Float)? = null) {
        if (bounds.isEmpty) return
        targetTurn = turn
        targetBounds = bounds
        targetCornerPx = cornerPx
        targetAttached = true
    }

    internal fun detachTarget() {
        targetAttached = false
        targetCoordinates = null
    }

    internal fun reportVisualTarget(
        token: Any,
        coordinates: LayoutCoordinates,
        frame: () -> CoverFlightFrame?
    ) {
        if (coordinates.isAttached) visualTarget = VisualTarget(token, coordinates, frame)
    }

    internal fun detachVisualTarget(token: Any) {
        if (visualTarget?.token === token) visualTarget = null
    }

    private fun hasVisualTarget(): Boolean = visualTarget?.let {
        it.coordinates.isAttached && it.frame()?.bounds?.isFiniteBounds() == true
    } == true

    internal fun targetFrameIn(coordinates: LayoutCoordinates): CoverFlightFrame? {
        visualTargetFrame(coordinates)?.let { return it }
        val target = targetCoordinates ?: return null
        if (!coordinates.isAttached || !target.isAttached ||
            coordinates.findRootCoordinates() !== target.findRootCoordinates()
        ) return null
        val bounds = coordinates.localBoundingBoxOf(target, clipBounds = false)
        return bounds.takeIf(Rect::isFiniteBounds)?.let(::targetFrame)
    }

    private fun targetFrame(bounds: Rect): CoverFlightFrame {
        val turn = targetTurn ?: return CoverFlightFrame(bounds, targetCornerPx)
        return CoverFlightFrame(bounds, bounds.minDimension / 2f, continuousCorners = false, turn = turn())
    }

    private fun visualTargetFrame(destination: LayoutCoordinates? = null): CoverFlightFrame? {
        val target = visualTarget ?: return null
        val owner = target.coordinates
        if (!owner.isAttached) return null
        if (destination != null && (!destination.isAttached ||
                destination.findRootCoordinates() !== owner.findRootCoordinates())
        ) return null
        val frame = target.frame() ?: return null
        if (!frame.bounds.isFiniteBounds()) return null
        fun map(point: Offset): Offset = if (destination == null) owner.localToWindow(point)
            else destination.localPositionOf(owner, point)
        val a = map(frame.bounds.topLeft)
        val b = map(frame.bounds.topRight)
        val c = map(frame.bounds.bottomLeft)
        val d = map(frame.bounds.bottomRight)
        val bounds = Rect(
            minOf(a.x, b.x, c.x, d.x), minOf(a.y, b.y, c.y, d.y),
            maxOf(a.x, b.x, c.x, d.x), maxOf(a.y, b.y, c.y, d.y)
        )
        if (!bounds.isFiniteBounds()) return null
        val scale = min(bounds.width / frame.bounds.width, bounds.height / frame.bounds.height)
        return frame.copy(bounds = bounds, cornerPx = frame.cornerPx * scale)
    }

    /** Live layout coordinates of the Now Playing artwork, for transforms that move it. */
    var targetCoordinates: LayoutCoordinates? by mutableStateOf(null)
        internal set

    val miniCoverBitmap: ImageBitmap?
        get() = sourceBitmap

    /**
     * Hands progress to an external driver (the clean container morph): covers stay hidden
     * and the driver draws the artwork itself until [endLinked].
     */
    /** Upward drag on the mini player, 0..1; non-null while the finger is down. */
    var dragOpenProgress: Float? by mutableStateOf(null)

    /** Resting fill of the mini player capsule, so the morph card can start from the same color. */
    var miniPlayerContainerColor: Color by mutableStateOf(Color.Unspecified)

    // 底层缩放、遮挡判断和封面都读同一帧，异步复制进度会让底层慢一拍
    internal var nowPlayingMorphProgressState: State<Float>? by mutableStateOf(null)
    val nowPlayingMorphProgress: Float
        get() = nowPlayingMorphProgressState?.value ?: 0f

    /** Set while the clean container morph draws the artwork itself. */
    var linked: Boolean by mutableStateOf(false)
        private set

    internal var linkedBitmap: ImageBitmap? by mutableStateOf(null)
        private set

    /** 替代封面的位图和两端坐标齐备后才隐藏真实封面 */
    val hidesCovers: Boolean
        get() = (flying && flightBitmap != null) || (linked && linkedBitmap != null && sourceBounds != null &&
            (hasVisualTarget() || targetCoordinates?.isAttached == true))

    fun beginLinked(
        preferredBitmap: ImageBitmap? = null,
        followMiniPlayerGeometry: Boolean = false
    ) {
        updateMiniPlayerGeometryMode(followMiniPlayerGeometry)
        if (linked) return
        // a Material flight must not keep painting its bitmap under the morph
        job?.cancel()
        flying = false
        // 固定本轮接管条件，避免图片回调在动画中途切换真实封面与替代封面
        linkedBitmap = preferredBitmap ?: sourceBitmap
        linked = true
    }

    fun endLinked() {
        linked = false
        linkedBitmap = null
        followsMiniPlayerGeometry = false
        clearMiniBoundsCorrection()
    }

    private fun updateMiniPlayerGeometryMode(follow: Boolean) {
        if (followsMiniPlayerGeometry == follow) return
        if (linked) {
            if (follow) followLatestMiniBounds() else freezeEffectiveMiniBounds()
        }
        followsMiniPlayerGeometry = follow
    }

    private fun followLatestMiniBounds() {
        clearMiniBoundsCorrection()
        val p = nowPlayingMorphProgress
        if (p > 0f && p < 1f) {
            correctionStartProgress = p
            sourceBoundsCorrection = miniBoundsDifference(sourceBounds, latestSourceBounds)
            containerBoundsCorrection = miniBoundsDifference(containerBounds, latestContainerBounds)
        }
        sourceBounds = latestSourceBounds ?: sourceBounds
        containerBounds = latestContainerBounds ?: containerBounds
    }

    private fun freezeEffectiveMiniBounds() {
        sourceBounds = miniCoverBounds
        containerBounds = miniPlayerContainerBounds
        clearMiniBoundsCorrection()
    }

    private fun clearMiniBoundsCorrection() {
        sourceBoundsCorrection = null
        containerBoundsCorrection = null
        correctionStartProgress = 0f
    }

    private fun miniBoundsDifference(frozen: Rect?, live: Rect?): Rect? {
        if (frozen == null || live == null || frozen == live) return null
        return Rect(
            frozen.left - live.left, frozen.top - live.top,
            frozen.right - live.right, frozen.bottom - live.bottom
        )
    }

    private fun correctedMiniBounds(bounds: Rect?, correction: Rect?): Rect? {
        if (bounds == null || correction == null) return bounds
        // 反向先保留已画出的端点，再随剩余关闭进度交还实时 Mini 几何
        val p = nowPlayingMorphProgress
        val remaining = (p / correctionStartProgress).coerceIn(0f, 1f)
        if (remaining == 0f) return bounds
        return Rect(
            bounds.left + correction.left * remaining, bounds.top + correction.top * remaining,
            bounds.right + correction.right * remaining, bounds.bottom + correction.bottom * remaining
        )
    }

    fun open(scope: CoroutineScope, preferredBitmap: ImageBitmap? = null) {
        val bitmap = preferredBitmap ?: sourceBitmap ?: return
        if (sourceBounds == null) return
        job?.cancel()
        flightBitmap = bitmap
        flying = true
        targetAttached = false
        job = scope.launch {
            try {
                progress.snapTo(0f)
                val ready = withTimeoutOrNull(TARGET_LAYOUT_WAIT_MS) {
                    while (!targetAttached && !hasVisualTarget()) withFrameNanos { }
                    true
                } == true
                if (!ready) return@launch
                progress.animateTo(1f, flightSpring(OPEN_DAMPING, OPEN_STIFFNESS))
            } finally {
                flying = false
            }
        }
    }

    fun close(scope: CoroutineScope, preferredBitmap: ImageBitmap? = null) {
        if ((!targetAttached && !hasVisualTarget()) || sourceBounds == null) return
        val bitmap = preferredBitmap ?: sourceBitmap ?: return
        job?.cancel()
        flightBitmap = bitmap
        flying = true
        job = scope.launch {
            try {
                if (progress.value < 0.5f) progress.snapTo(1f)
                progress.animateTo(0f, flightSpring(CLOSE_DAMPING, CLOSE_STIFFNESS))
            } finally {
                flying = false
            }
        }
    }

    fun cancel() {
        job?.cancel()
        flying = false
    }

    internal fun currentFrame(): CoverFlightFrame? {
        val source = sourceBounds ?: return null
        val targetFrame = visualTargetFrame()
            ?: targetBounds?.let(::targetFrame) ?: return null
        val fraction = progress.value
        return CoverFlightFrame(
            bounds = lerp(source, targetFrame.bounds, fraction),
            cornerPx = sourceCornerPx + (targetFrame.cornerPx - sourceCornerPx) * fraction,
            continuousCorners = targetFrame.continuousCorners,
            cornerSmoothing = sourceCornerSmoothing +
                (targetFrame.cornerSmoothing - sourceCornerSmoothing) * fraction,
            turn = targetFrame.turn * fraction
        )
    }

    // ---- Nova compatibility aliases used by legacy mini bars ----

    val hidesMiniCover: Boolean
        get() = hidesCovers

    fun setMiniCoverBitmap(bitmap: ImageBitmap?) {
        sourceBitmap = bitmap
    }

    internal fun reportMiniCover(coordinates: LayoutCoordinates, cornerPx: Float) {
        if (!coordinates.isAttached) return
        reportSource(coordinates.boundsInWindow(), cornerPx, sourceBitmap)
    }

    internal fun reportPlayer(coordinates: LayoutCoordinates, cornerPx: Float) {
        if (!coordinates.isAttached) return
        targetCoordinates = coordinates
        reportTarget(coordinates.boundsInWindow(), cornerPx)
    }
}

internal data class CoverFlightFrame(
    val bounds: Rect,
    val cornerPx: Float,
    val continuousCorners: Boolean = true,
    val cornerSmoothing: Float = if (continuousCorners) 1f else 0f,
    /** 封面在圆形里转过的角度，方形封面永远是 0 */
    val turn: Float = 0f
)

/** 往近的那边转回正的，最多半圈 */
internal fun uprightTurn(degrees: Float): Float = ((degrees % 360f) + 540f) % 360f - 180f

/**
 * 边长 [sidePx] 的方图转过 [turn] 度以后，放大多少才盖得满圆角 [cornerPx] 的框
 *
 * 圆形的框怎么转都盖得住，角越方、转得越多，要放大得越多
 */
internal fun turnedCoverScale(turn: Float, cornerPx: Float, sidePx: Float): Float {
    if (turn == 0f || sidePx <= 0f) return 1f
    val angle = turn * PI.toFloat() / 180f
    val square = abs(cos(angle)) + abs(sin(angle))
    val round = (2f * cornerPx / sidePx).coerceIn(0f, 1f)
    val farthest = SQRT_2 - (SQRT_2 - 1f) * round
    return min(square, farthest)
}

private const val SQRT_2 = 1.41421356f

private fun Rect.isFiniteBounds(): Boolean = isFinite && !isEmpty

val LocalSharedCoverFlight = staticCompositionLocalOf<SharedCoverFlightState?> { null }


private const val DragOpenProgressThreshold = 0.3f
private const val DragOpenFlingVelocity = -900f
private const val DragCancelFlingVelocity = 600f

/** 松手速度使用 dp/s，避免相同手势随屏幕密度改变展开判定 */
fun shouldOpenNowPlayingFromDrag(progress: Float, velocityY: Float): Boolean = when {
    velocityY > DragCancelFlingVelocity -> false
    velocityY < DragOpenFlingVelocity && progress > 0.04f -> true
    else -> progress > DragOpenProgressThreshold
}

private fun lerp(start: Rect, stop: Rect, fraction: Float): Rect = Rect(
    offset = lerp(start.topLeft, stop.topLeft, fraction),
    size = Size(
        width = start.width + (stop.width - start.width) * fraction,
        height = start.height + (stop.height - start.height) * fraction
    )
)

/** Marks the mini player cover as the flight origin and hides it while a flight runs. */
fun Modifier.sharedCoverSource(
    cornerRadius: Dp,
    bitmap: ImageBitmap?,
    continuousCorners: Boolean = true
): Modifier = composed {
    val state = LocalSharedCoverFlight.current ?: return@composed this
    val cornerPx = with(LocalDensity.current) { cornerRadius.toPx() }
    this
        .onGloballyPositioned { coordinates ->
            state.reportSource(coordinates.boundsInWindow(), cornerPx, bitmap, continuousCorners)
        }
        .graphicsLayer { alpha = if (state.hidesCovers) 0f else 1f }
}

/** Marks the Now Playing cover as the flight destination and hides it while a flight runs. */
fun Modifier.sharedCoverTarget(cornerRadius: Dp, turn: (() -> Float)? = null): Modifier = composed {
    val state = LocalSharedCoverFlight.current ?: return@composed this
    val cornerPx = with(LocalDensity.current) { cornerRadius.toPx() }
    DisposableEffect(state) {
        onDispose { state.detachTarget() }
    }
    this
        .onGloballyPositioned { coordinates ->
            state.targetCoordinates = coordinates
            state.reportTarget(coordinates.boundsInWindow(), cornerPx, turn)
        }
        .graphicsLayer { alpha = if (state.hidesCovers) 0f else 1f }
}

private const val CoverFlightBitmapMaxDimension = 512

/**
 * 当前歌曲用于跨页飞行的封面位图：与 NeriPlayer 一致，解码成不超过 512px 的普通位图，
 * 关闭硬件位图并保留独立副本，避免转场途中临时读显存或拿到被回收的 Drawable。
 */
@Composable
internal fun rememberMiniCoverBitmap(song: Song?): ImageBitmap? {
    if (song == null) return null
    val custom = rememberCustomCover(song.key)?.takeIf { it.songKey == song.key && it.fileExists() }
    if (custom != null) {
        val key = remember(song.key, custom.path, custom.transform) {
            Triple(song.key, custom.path, custom.transform)
        }
        var frame by remember(key) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(key) {
            frame = withContext(Dispatchers.IO) {
                runCatching { loadCustomCoverBitmap(custom) }.getOrNull()
            }
        }
        return frame
    }
    val context = LocalContext.current
    val model = rememberUriModel(song.artworkUri, prefetch = false)
    val key = remember(song.key, song.artworkUri, model) { Triple(song.key, song.artworkUri, model) }
    var frame by remember(key) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(key) {
        if (model == null) {
            frame = null
            return@LaunchedEffect
        }
        val request = ImageRequest.Builder(context)
            .data(model)
            .size(CoverFlightBitmapMaxDimension, CoverFlightBitmapMaxDimension)
            .allowHardware(false)
            .crossfade(false)
            .memoryCacheKey(coverArtMemoryCacheKey(model, CoverFlightBitmapMaxDimension))
            .build()
        val result = runCatching { context.imageLoader.execute(request) }.getOrNull()
        frame = result?.drawable?.let(::resolveMiniCoverBitmap)
    }
    return frame
}

/** 自定义封面按播放页相同的居中裁切 + 用户缩放/偏移渲染成方形位图，供共享封面飞行。 */
private fun loadCustomCoverBitmap(custom: CustomCover): ImageBitmap? {
    if (!custom.fileExists()) return null
    val max = CoverFlightBitmapMaxDimension
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(custom.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    val minSide = min(bounds.outWidth, bounds.outHeight)
    while (minSide / (sample * 2) >= max) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val source = runCatching { BitmapFactory.decodeFile(custom.path, options) }.getOrNull() ?: return null
    return try {
        val side = min(source.width, source.height).coerceAtLeast(1)
        val cropLeft = (source.width - side) / 2
        val cropTop = (source.height - side) / 2
        val out = Bitmap.createBitmap(max, max, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(android.graphics.Color.BLACK)
        val srcRect = android.graphics.Rect(cropLeft, cropTop, cropLeft + side, cropTop + side)
        val dstRect = RectF(0f, 0f, max.toFloat(), max.toFloat())
        val transform = custom.transform
        val matrix = Matrix()
        matrix.postScale(transform.scale, transform.scale, max / 2f, max / 2f)
        matrix.postTranslate(transform.offsetX * max, transform.offsetY * max)
        canvas.save()
        canvas.concat(matrix)
        canvas.drawBitmap(source, srcRect, dstRect, Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.restore()
        out.asImageBitmap()
    } catch (_: Throwable) {
        null
    } finally {
        runCatching { if (!source.isRecycled) source.recycle() }
    }
}

private fun resolveMiniCoverBitmap(drawable: Drawable): ImageBitmap? = runCatching {
    val maxDimension = CoverFlightBitmapMaxDimension
    if (drawable is BitmapDrawable) {
        val source = drawable.bitmap
        val scale = min(
            maxDimension.toFloat() / source.width.coerceAtLeast(1),
            maxDimension.toFloat() / source.height.coerceAtLeast(1)
        ).coerceAtMost(1f)
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).roundToInt().coerceAtLeast(1),
                (source.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
        } else {
            source
        }
        if (scaled.isRecycled) null else scaled.copy(Bitmap.Config.ARGB_8888, false)?.asImageBitmap()
    } else {
        drawable.toBitmap(
            width = maxDimension,
            height = maxDimension,
            config = Bitmap.Config.ARGB_8888
        ).asImageBitmap()
    }
}.getOrNull()
