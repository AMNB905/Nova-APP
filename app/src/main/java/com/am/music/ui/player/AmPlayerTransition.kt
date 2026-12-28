package com.am.music.ui.player

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateRect
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.am.music.data.cover.CustomCover
import com.am.music.data.model.Song
import com.am.music.ui.components.rememberCoverArtRequest
import com.am.music.ui.components.rememberUriModel
import java.io.File
import kotlin.math.roundToInt

/**
 * 「一镜到底」的封面转场，结构直接对齐 NeriPlayer 的 NowPlayingLyricsCoverFlight：
 *
 * - 位置/尺寸交给 Transition.animateRect 的临界阻尼 spring（StiffnessMediumLow），
 *   圆角单独一条 spring，不再用单一进度把整套几何硬插值；
 * - 整段转场只布局一次封面内容，每帧只在 placeWithLayer 里改放置位置和图层缩放，
 *   不在中间尺寸上反复测量图片；
 * - 圆角裁切放在图层根坐标系的 drawWithContent 里，用屏幕空间圆角路径裁切，
 *   避免 graphicsLayer 里逐帧新建 RoundedCornerShape 和动态阴影；
 * - 反转/重复点击时由同一个 Transition 连续反向减速，不会重建第二颗飞行封面；
 * - 飞行层常驻组合、和封面页共用同一份 Coil 内存缓存请求，真正开始飞时图片已经就绪。
 */
private val CoverBoundsSpring = spring<Rect>(
    stiffness = Spring.StiffnessMediumLow,
    visibilityThreshold = Rect.VisibilityThreshold,
)
private val CoverCornerSpring = spring<Float>(
    stiffness = Spring.StiffnessMediumLow,
    visibilityThreshold = 0.01f,
)

private class CoverFlightAnimationSpecs(
    val bounds: FiniteAnimationSpec<Rect>,
    val cornerProgress: FiniteAnimationSpec<Float>,
)

private val CoverIdleSpecs = CoverFlightAnimationSpecs(snap(), snap())
private val CoverOrdinarySpecs = CoverFlightAnimationSpecs(CoverBoundsSpring, CoverCornerSpring)

@Stable
internal class PlayerCoverFlight internal constructor(
    private val transition: Transition<Boolean>,
    private val coverBoundsState: State<Rect?>,
    private val headerBoundsState: State<Rect?>,
    private val coverCornerPx: Float,
    private val lyricsCornerPx: Float,
) {
    private data class Registration(val token: Any, val coordinates: LayoutCoordinates)
    private data class Measurement(val token: Any, val bounds: Rect?)
    private data class BoundsAnimation(
        val bounds: State<Rect>,
        val cornerProgress: State<Float>,
        val navigating: Boolean,
    )

    private var root by mutableStateOf<Registration?>(null)
    private var measurement by mutableStateOf<Measurement?>(null)
    private var boundsAnimation by mutableStateOf<BoundsAnimation?>(null)
    private var artworkKey: Any? = null
    var artworkReady by mutableStateOf(false)
        private set

    private val active: Boolean
        get() = transition.currentState != transition.targetState

    private val coverCornerProgress: Float
        get() = if (active) {
            boundsAnimation?.takeIf { it.navigating }?.cornerProgress?.value
                ?.coerceIn(0f, 1f) ?: if (transition.currentState) 0f else 1f
        } else if (transition.currentState) {
            0f
        } else {
            1f
        }

    internal val cornerPx: Float
        get() = lyricsCornerPx + (coverCornerPx - lyricsCornerPx) * coverCornerProgress

    /**
     * 飞行倒影透明度：大封面端为 1，歌词页头部小封面端为 0。
     * 去歌词页时倒影跟着封面一起缩小并淡出，回封面页时一起放大并淡入。
     */
    internal val reflectionAlpha: Float
        get() = coverReflectionAlpha(coverCornerProgress)

    internal val hasGeometry: Boolean
        get() = coverBoundsState.value?.isUsable() == true ||
            headerBoundsState.value?.isUsable() == true

    internal val bounds: Rect?
        get() {
            val settled = settledBounds()
            if (!active) return settled
            val animation = boundsAnimation ?: return settled
            if (!animation.navigating) return settled
            val animated = animation.bounds.value
            return if (animated.isUsable()) animated else settled
        }

    private fun settledBounds(): Rect? =
        targetBounds(transition.currentState)?.takeIf { it.isUsable() }

    private fun targetBounds(lyrics: Boolean): Rect? {
        val cover = coverBoundsState.value?.takeIf { it.isUsable() }
        val header = headerBoundsState.value?.takeIf { it.isUsable() }
        return if (lyrics) header ?: cover else cover ?: header
    }

    internal fun measuredBounds(): Rect? {
        val owner = root ?: return null
        val current = measurement ?: return null
        return if (current.token === owner.token) current.bounds else null
    }

    internal fun bindAnimation(
        bounds: State<Rect>,
        cornerProgress: State<Float>,
        navigating: Boolean,
    ) {
        boundsAnimation = BoundsAnimation(bounds, cornerProgress, navigating)
    }

    internal fun reportMeasurement(token: Any, bounds: Rect?) {
        measurement = Measurement(token, bounds)
    }

    internal fun reportRoot(token: Any, coordinates: LayoutCoordinates) {
        if (!coordinates.isAttached) return
        root = Registration(token, coordinates)
    }

    internal fun detachRoot(token: Any) {
        if (root?.token === token) root = null
    }

    internal fun prepareArtwork(key: Any) {
        if (artworkKey == key) return
        artworkKey = key
        artworkReady = false
    }

    internal fun markArtworkReady(key: Any) {
        if (artworkKey != null && artworkKey != key) return
        artworkKey = key
        artworkReady = true
    }

    internal val shouldDraw: Boolean
        get() {
            if (!active) return false
            if (!artworkReady) return false
            val owner = root ?: return false
            if (!owner.coordinates.isAttached) return false
            val measured = measuredBounds() ?: return false
            return measured.isUsable()
        }

    internal val hidesEndpoints: Boolean
        get() = shouldDraw

    internal fun sourceBoundsForLayout(): Rect? =
        coverBoundsState.value?.takeIf { it.isUsable() }
            ?: headerBoundsState.value?.takeIf { it.isUsable() }

    internal fun currentScale(): Float {
        val base = sourceBoundsForLayout()?.width?.takeIf { it > 0f } ?: return 1f
        val current = bounds?.width ?: base
        return (current / base).coerceAtLeast(0.01f)
    }
}

@Composable
internal fun rememberPlayerCoverFlight(
    transition: Transition<Boolean>,
    coverBounds: Rect?,
    headerBounds: Rect?,
    coverCornerPx: Float,
    lyricsCornerPx: Float,
): PlayerCoverFlight {
    val coverState = rememberUpdatedState(coverBounds)
    val headerState = rememberUpdatedState(headerBounds)
    val flight = remember(transition, coverCornerPx, lyricsCornerPx) {
        PlayerCoverFlight(transition, coverState, headerState, coverCornerPx, lyricsCornerPx)
    }
    if (flight.hasGeometry) {
        BindPlayerCoverFlightAnimations(transition, flight, coverBounds, headerBounds)
    }
    return flight
}

@Composable
private fun BindPlayerCoverFlightAnimations(
    transition: Transition<Boolean>,
    flight: PlayerCoverFlight,
    coverBounds: Rect?,
    headerBounds: Rect?,
) {
    val navigating = transition.currentState != transition.targetState
    val cover = coverBounds?.takeIf { it.isUsable() } ?: headerBounds?.takeIf { it.isUsable() }
    val header = headerBounds?.takeIf { it.isUsable() } ?: cover
    if (cover == null || header == null) return
    // 静止宿主用 snap，下一轮从当前布局重新起步；同轮反向保持同一个 navigating key，
    // 让已有的两条 spring 从当前速度继续反向，而不是重建出第二颗封面。
    key(navigating) {
        val specs = if (navigating) CoverOrdinarySpecs else CoverIdleSpecs
        val bounds = transition.animateRect(
            transitionSpec = { specs.bounds },
            label = "cover_flight_bounds",
        ) { lyrics -> if (lyrics) header else cover }
        val cornerProgress = transition.animateFloat(
            transitionSpec = { specs.cornerProgress },
            label = "cover_flight_corner_progress",
        ) { lyrics -> if (lyrics) 0f else 1f }
        flight.bindAnimation(bounds, cornerProgress, navigating)
    }
}

/**
 * 封面页 ↔ 歌词页一镜到底的倒影层：跟封面共用同一份飞行几何（bounds / 进度），
 * 始终贴在封面下方 30% 高度处一起移动、缩放；去歌词页时淡出，回封面页时淡入。
 * 必须放在 [PlayerCoverFlightLayer] 之前组合，保证倒影在封面主体下面。
 */
@Composable
internal fun PlayerCoverReflectionLayer(
    flight: PlayerCoverFlight,
    song: Song,
    customCover: CustomCover?,
    gapPx: Float,
    modifier: Modifier = Modifier,
) {
    val baseSidePx = flight.sourceBoundsForLayout()?.width
        ?.roundToInt()?.coerceAtLeast(1) ?: 0
    if (baseSidePx <= 0) return
    val reflectionHeightPx = (baseSidePx * CoverReflectionHeightRatio)
        .roundToInt().coerceAtLeast(1)
    val origin = remember(flight) { floatArrayOf(0f, 0f) }
    Layout(
        content = {
            FlyingCoverReflectionArt(
                song = song,
                customCover = customCover,
                baseSidePx = baseSidePx,
                modifier = Modifier.fillMaxSize(),
            )
        },
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val pos = coords.positionInRoot()
                origin[0] = pos.x
                origin[1] = pos.y
            }
            .clearAndSetSemantics { }
            .graphicsLayer { alpha = flight.reflectionAlpha },
    ) { measurables, constraints ->
        val imageConstraints = Constraints.fixed(baseSidePx, reflectionHeightPx)
        val placeables = measurables.map { it.measure(imageConstraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (!flight.shouldDraw) return@layout
            val bounds = flight.bounds ?: return@layout
            val scale = bounds.width / baseSidePx.toFloat()
            if (scale <= 0f) return@layout
            val left = bounds.left - origin[0]
            val top = bounds.bottom + gapPx * scale - origin[1]
            placeables.forEach { child ->
                child.placeWithLayer(left.roundToInt(), top.roundToInt()) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                }
            }
        }
    }
}

@Composable
internal fun PlayerCoverFlightLayer(
    flight: PlayerCoverFlight,
    modifier: Modifier = Modifier,
    content: @Composable (Modifier) -> Unit,
) {
    val token = remember(flight) { Any() }
    val coverClip = remember(flight) { Path() }
    DisposableEffect(flight, token) {
        onDispose { flight.detachRoot(token) }
    }
    Layout(
        content = { content(Modifier.fillMaxSize()) },
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { flight.reportRoot(token, it) }
            .clearAndSetSemantics { }
            .drawWithContent {
                if (!flight.shouldDraw) return@drawWithContent
                val bounds = flight.measuredBounds() ?: return@drawWithContent
                val width = bounds.width.roundToInt().coerceAtLeast(1).toFloat()
                val height = bounds.height.roundToInt().coerceAtLeast(1).toFloat()
                val radius = flight.cornerPx.coerceIn(0f, minOf(width, height) * 0.5f)
                coverClip.reset()
                coverClip.addRoundRect(
                    RoundRect(
                        rect = Rect(0f, 0f, width, height),
                        cornerRadius = CornerRadius(radius),
                    ),
                )
                coverClip.translate(Offset(bounds.left.roundToInt().toFloat(), bounds.top.roundToInt().toFloat()))
                clipPath(coverClip) { this@drawWithContent.drawContent() }
            },
    ) { measurables, constraints ->
        // 图片按大封面尺寸测量一次，飞行过程中只改放置位置与图层缩放，绝不逐帧重测图片。
        val cover = flight.sourceBoundsForLayout()
        val imageConstraints = if (cover != null) {
            Constraints.fixed(
                cover.width.roundToInt().coerceAtLeast(1),
                cover.height.roundToInt().coerceAtLeast(1),
            )
        } else {
            constraints
        }
        val placeables = measurables.map { it.measure(imageConstraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val bounds = flight.bounds
            flight.reportMeasurement(token, bounds)
            if (bounds == null) return@layout
            val width = bounds.width.roundToInt().coerceAtLeast(1)
            val height = bounds.height.roundToInt().coerceAtLeast(1)
            placeables.forEach { child ->
                child.placeWithLayer(bounds.left.roundToInt(), bounds.top.roundToInt()) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = width.toFloat() / child.width.coerceAtLeast(1)
                    scaleY = height.toFloat() / child.height.coerceAtLeast(1)
                }
            }
        }
    }
}

/** 飞行层里只画封面本体（不带倒影/光晕），与封面页使用同一份内存缓存请求。 */
@Composable
internal fun PlayerCoverFlightArt(
    song: Song,
    customCover: CustomCover?,
    flight: PlayerCoverFlight,
    modifier: Modifier = Modifier,
) {
    val custom = customCover?.takeIf { it.songKey == song.key && it.fileExists() }
    val artUri = remember(song.key, song.artworkUri, custom?.path) {
        resolveAmArtworkUri(song, customCover)
    }
    val model = rememberUriModel(artUri)
    val artKey = remember(song.key, song.artworkUri, custom?.path) {
        "${song.key}|${song.artworkUri}|${custom?.path}"
    }
    val baseSidePx = flight.sourceBoundsForLayout()?.width
        ?.roundToInt()?.coerceAtLeast(1) ?: 1
    val flightPx = (baseSidePx * 2).coerceAtLeast(1)
    val request = rememberCoverArtRequest(
        model = model.takeIf { custom == null },
        px = flightPx,
        crossfade = false,
    )
    var failed by remember(artKey) { mutableStateOf(false) }
    val placeholderTint = MaterialTheme.colorScheme.secondary

    LaunchedEffect(artKey) {
        flight.prepareArtwork(artKey)
        if (custom == null && model == null) {
            flight.markArtworkReady(artKey)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        when {
            custom != null && !failed -> {
                val transform = custom.transform
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                ) {
                    AsyncImage(
                        model = File(custom.path),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        onSuccess = { flight.markArtworkReady(artKey) },
                        onError = {
                            failed = true
                            flight.markArtworkReady(artKey)
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = transform.scale
                                scaleY = transform.scale
                                translationX = transform.offsetX * baseSidePx
                                translationY = transform.offsetY * baseSidePx
                            },
                    )
                }
            }

            request != null && !failed -> {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onSuccess = { flight.markArtworkReady(artKey) },
                    onError = {
                        failed = true
                        flight.markArtworkReady(artKey)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            else -> {
                // 没有封面时音符保持屏幕上的固定大小，不跟着封面框一起缩成一个点。
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = placeholderTint,
                    modifier = Modifier
                        .size(24.dp)
                        .graphicsLayer {
                            val s = flight.currentScale()
                            scaleX = 1f / s
                            scaleY = 1f / s
                        },
                )
            }
        }
    }
}

private fun Rect.isUsable(): Boolean = isFinite && !isEmpty
