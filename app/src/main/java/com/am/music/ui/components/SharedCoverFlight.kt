package com.am.music.ui.components

import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import coil.request.ImageRequest
import com.am.music.data.model.Song

/**
 * 悬浮播放器与播放页之间的一镜到底转场状态。
 *
 * 结构与 NeriPlayer 的 `SharedCoverFlightState` 对齐：
 * - 小播放器上报整颗胶囊与封面的窗口坐标，并保留一份解码好的封面位图；
 * - 播放页上报大封面的布局坐标，形变过程中由 `NeriNowPlayingMorph` 自己绘制同一张位图，
 *   从胶囊封面位置连续飞到页面内容缩放后的封面落点；
 * - 位图与两端坐标都齐备后才把两端真实封面隐藏，避免转场中闪图或出现两张封面；
 * - 容器形变进度由 `NeriNowPlayingMorph` 持有并写回，转场中的几何计算都读取同一帧进度。
 */
val LocalSharedCoverFlight = compositionLocalOf<SharedCoverFlightState?> { null }

internal data class SharedCoverFrame(
    val bounds: Rect,
    val cornerPx: Float,
)

@Stable
class SharedCoverFlightState {
    private var sourceBounds: Rect? by mutableStateOf(null)
    private var sourceCornerPx = 0f
    private var sourceBitmap: ImageBitmap? by mutableStateOf(null)
    private var targetCornerPx = 0f
    private var targetAttached = false
    private var containerBounds: Rect? by mutableStateOf(null)
    private var latestSourceBounds: Rect? = null
    private var latestContainerBounds: Rect? = null
    private var sourceBoundsCorrection: Rect? = null
    private var containerBoundsCorrection: Rect? = null
    private var correctionStartProgress = 0f

    /** 播放页大封面的布局坐标；容器形变每帧把它的位置换算到卡片内容坐标系。 */
    var targetCoordinates: LayoutCoordinates? by mutableStateOf(null)
        internal set

    /** 由容器形变持有的进度 State，保证卡片、封面和隐藏判断读取同一帧进度。 */
    var nowPlayingMorphProgressState: State<Float>? by mutableStateOf(null)

    val nowPlayingMorphProgress: Float
        get() = nowPlayingMorphProgressState?.value ?: 0f

    /** 上滑悬浮播放器时跟随手指的形变进度；非 null 表示手指正在拖动。 */
    var dragOpenProgress: Float? by mutableStateOf(null)

    /** 胶囊底色，容器形变起点使用同一颜色，避免起飞时闪色。 */
    var miniPlayerContainerColor: Color by mutableStateOf(Color.Unspecified)

    /** 是否由容器形变接管共享封面位图的绘制。 */
    var linked: Boolean by mutableStateOf(false)
        private set

    internal var linkedBitmap: ImageBitmap? by mutableStateOf(null)
        private set

    private var followsMiniPlayerGeometry = false

    val miniPlayerContainerBounds: Rect?
        get() = correctedMiniBounds(containerBounds, containerBoundsCorrection)

    val miniCoverBounds: Rect?
        get() = correctedMiniBounds(sourceBounds, sourceBoundsCorrection)

    internal val miniCoverCornerPx: Float
        get() = sourceCornerPx

    val miniCoverBitmap: ImageBitmap?
        get() = sourceBitmap

    /** 替代封面的位图与两端坐标齐备后才隐藏真实封面。 */
    val hidesCovers: Boolean
        get() = linked && linkedBitmap != null && sourceBounds != null &&
            (targetAttached || targetCoordinates?.isAttached == true)

    val hidesMiniCover: Boolean
        get() = hidesCovers

    val hidesPlayerCover: Boolean
        get() = hidesCovers

    fun setMiniCoverBitmap(bitmap: ImageBitmap?) {
        if (sourceBitmap !== bitmap) sourceBitmap = bitmap
    }

    fun reportMiniPlayerContainer(bounds: Rect) {
        if (bounds.isEmpty) return
        latestContainerBounds = bounds
        if ((!linked && dragOpenProgress == null) ||
            (linked && followsMiniPlayerGeometry) ||
            containerBounds == null
        ) {
            containerBounds = bounds
        }
    }

    internal fun reportMiniCover(coordinates: LayoutCoordinates, cornerPx: Float) {
        if (!coordinates.isAttached) return
        val bounds = coordinates.boundsInWindow()
        if (bounds.isEmpty) return
        latestSourceBounds = bounds
        if ((!linked && dragOpenProgress == null) ||
            (linked && followsMiniPlayerGeometry) ||
            sourceBounds == null
        ) {
            sourceBounds = bounds
            sourceCornerPx = cornerPx
        }
    }

    internal fun reportPlayer(coordinates: LayoutCoordinates, cornerPx: Float) {
        if (!coordinates.isAttached) return
        targetCoordinates = coordinates
        targetCornerPx = cornerPx
        targetAttached = true
    }

    internal fun detachPlayer() {
        targetAttached = false
        targetCoordinates = null
    }

    internal fun targetFrameIn(coordinates: LayoutCoordinates): SharedCoverFrame? {
        val target = targetCoordinates ?: return null
        if (!coordinates.isAttached || !target.isAttached ||
            coordinates.findRootCoordinates() !== target.findRootCoordinates()
        ) {
            return null
        }
        val bounds = coordinates.localBoundingBoxOf(target, clipBounds = false)
        if (!bounds.isFinite || bounds.isEmpty) return null
        return SharedCoverFrame(bounds, targetCornerPx)
    }

    fun beginLinked(
        preferredBitmap: ImageBitmap? = null,
        followMiniPlayerGeometry: Boolean = false,
    ) {
        updateMiniPlayerGeometryMode(followMiniPlayerGeometry)
        if (linked) return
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
            frozen.left - live.left,
            frozen.top - live.top,
            frozen.right - live.right,
            frozen.bottom - live.bottom,
        )
    }

    private fun correctedMiniBounds(bounds: Rect?, correction: Rect?): Rect? {
        if (bounds == null || correction == null) return bounds
        val p = nowPlayingMorphProgress
        val remaining = (p / correctionStartProgress).coerceIn(0f, 1f)
        if (remaining == 0f) return bounds
        return Rect(
            bounds.left + correction.left * remaining,
            bounds.top + correction.top * remaining,
            bounds.right + correction.right * remaining,
            bounds.bottom + correction.bottom * remaining,
        )
    }
}

private const val CoverFlightBitmapMaxDimension = 768

/**
 * 当前歌曲用于跨页飞行的封面位图。小播放器常驻在底部，切歌后提前解码好，
 * 点击或上滑时容器形变可直接拿这张位图绘制，不会在起飞瞬间临时加载。
 * 自定义封面带用户裁剪变换，交给页面自身封面随内容缩放，保持原样。
 */
@Composable
internal fun rememberMiniCoverBitmap(song: Song?): ImageBitmap? {
    if (song == null) return null
    val custom = rememberCustomCover(song.key)?.takeIf { it.songKey == song.key && it.fileExists() }
    if (custom != null) return null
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
        frame = (result?.drawable as? BitmapDrawable)?.bitmap?.asImageBitmap()
    }
    return frame
}
