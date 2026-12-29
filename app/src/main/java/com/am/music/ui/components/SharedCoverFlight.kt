package com.am.music.ui.components

import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp as lerpFloat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.am.music.data.cover.CustomCover
import com.am.music.data.model.Song
import com.am.music.playback.PlaybackState
import com.am.music.ui.player.CoverReflectionGap
import com.am.music.ui.player.CoverReflectionHeightRatio
import com.am.music.ui.player.FlyingCoverReflectionArt
import com.am.music.ui.player.coverReflectionAlpha
import com.am.music.ui.player.resolveAmArtworkUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.roundToInt

// 共享封面飞行节奏：比 NeriPlayer 原值更慢，避免整屏跨页飞行一闪而过。
// 打开约 0.55s 落位，关闭约 0.5s 落位；阻尼保持接近临界，稳住后只留很轻的收尾。
private const val OPEN_FLIGHT_DAMPING = 0.90f
private const val OPEN_FLIGHT_STIFFNESS = 110f
private const val CLOSE_FLIGHT_DAMPING = 0.94f
private const val CLOSE_FLIGHT_STIFFNESS = 160f

/**
 * 悬浮播放器小封面 ↔ 播放页大封面的跨页面「一镜到底」。
 *
 * 结构对齐 NeriPlayer 的 SharedCoverFlightState：
 * - 全局单层飞行封面常驻在根布局最上层，两端页面只上报位置并在飞行期间隐藏自己的封面；
 * - 打开时小播放器先冻结起点，等播放页大封面落位且同一份封面请求就绪后，
 *   用一条 spring 从 0 飞到 1；关闭时从大封面当前位置飞回小播放器落点；
 * - 位置每帧读取目标 LayoutCoordinates，页面同时滑入/滑出时也能贴着目标走；
 * - 圆角与纵向弹簧参数沿用 Neri：打开 damping 0.86 / stiffness 300，关闭 damping 0.92 / stiffness 420。
 */
val LocalSharedCoverFlight = compositionLocalOf<SharedCoverFlightState?> { null }

private enum class SharedCoverDirection { Open, Close }

internal data class SharedCoverFrame(
    val bounds: Rect,
    val cornerPx: Float,
)

@Stable
class SharedCoverFlightState {
    var flying by mutableStateOf(false)
        private set
    var artworkReady by mutableStateOf(false)
        private set
    var artSession by mutableIntStateOf(0)
        private set

    private var direction: SharedCoverDirection? = null
    private val progress = Animatable(0f)
    private var dragOverride by mutableStateOf<Float?>(null)
    /** 悬浮播放器整颗胶囊的窗口位置，供 NeriPlayer 容器形变使用。 */
    var miniContainerBounds by mutableStateOf<Rect?>(null)
        private set
    /** 形变起始时的小播放器底色，来自 NeriMiniPlayerBar 的玻璃容器色。 */
    var miniPlayerContainerColor by mutableStateOf(Color.Unspecified)
    val morphProgress: Float
        get() = (dragOverride ?: progress.value).coerceIn(0f, 1f)
    val draggingOpen: Boolean
        get() = dragOverride != null
    val isClosingMorph: Boolean
        get() = direction == SharedCoverDirection.Close

    private var hostScope: CoroutineScope? = null
    private var job: Job? = null
    // 只对「从悬浮播放器进入、并且会回到主 tab」的这一趟播放页行程开放返回飞行。
    private var miniCloseAllowed = false

    // 小播放器 40dp 封面最近一次上报的稳定落点；打开时冻结，关闭时飞回这里。
    private var miniCoordinates: LayoutCoordinates? = null
    private var miniBoundsReported: Rect? = null
    private var miniCornerPx = 0f
    private var frozenMiniBounds: Rect? = null
    private var frozenMiniCornerPx = 0f

    // 播放页大封面：页面在组合期间持续上报实时坐标与 bounds。
    private var playerCoordinates: LayoutCoordinates? = null
    var playerBoundsReported by mutableStateOf<Rect?>(null)
        private set
    private var playerBaseSidePx by mutableIntStateOf(0)
    private var playerCornerPx = 0f
    var playerTargetReady by mutableStateOf(false)
        private set

    private var closeSourceBounds: Rect? = null
    private var closeSourceCornerPx = 0f
    private var closeSourceFrozen = false

    private var artworkKey: Any? = null

    internal fun attachScope(scope: CoroutineScope) {
        hostScope = scope
    }

    internal fun detachScope(scope: CoroutineScope) {
        if (hostScope === scope) hostScope = null
    }

    internal fun reportMiniContainer(bounds: Rect) {
        if (bounds.isUsable()) miniContainerBounds = bounds
    }

    internal fun reportMiniCover(coordinates: LayoutCoordinates, cornerPx: Float) {
        if (!coordinates.isAttached) return
        miniCoordinates = coordinates
        miniCornerPx = cornerPx
        val bounds = coordinates.boundsInRoot()
        if (bounds.isUsable()) miniBoundsReported = bounds
    }

    internal fun reportPlayer(
        coordinates: LayoutCoordinates,
        cornerPx: Float,
    ) {
        if (!coordinates.isAttached) return
        playerCoordinates = coordinates
        playerBaseSidePx = coordinates.size.width.coerceAtLeast(0)
        playerCornerPx = cornerPx
        val bounds = coordinates.boundsInRoot()
        if (bounds.isUsable()) playerBoundsReported = bounds
        playerTargetReady = true
    }

    internal fun detachPlayer() {
        playerCoordinates = null
        playerTargetReady = false
    }

    internal fun prepareArtwork(key: Any, session: Int) {
        if (session != artSession) return
        if (artworkKey == key && artworkReady) return
        artworkKey = key
        artworkReady = false
    }

    internal fun markArtworkReady(key: Any, session: Int) {
        if (session != artSession) return
        artworkKey = key
        artworkReady = true
    }

    internal fun startOpen() {
        val scope = hostScope ?: return
        val mini = miniBoundsReported?.takeIf { it.isUsable() } ?: return
        miniCloseAllowed = true
        job?.cancel()
        direction = SharedCoverDirection.Open
        frozenMiniBounds = mini
        frozenMiniCornerPx = miniCornerPx
        closeSourceBounds = null
        closeSourceFrozen = false
        artSession += 1
        artworkKey = null
        artworkReady = false
        dragOverride = null
        flying = true
        job = scope.launch {
            progress.snapTo(0f)
            val ready = withTimeoutOrNull(650L) {
                while (!(playerTargetReady && artworkReady)) withFrameNanos { }
                true
            } == true
            if (ready) {
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = OPEN_FLIGHT_DAMPING,
                        stiffness = OPEN_FLIGHT_STIFFNESS,
                    ),
                )
            } else if (direction == SharedCoverDirection.Open) {
                // 封面或目标位置没在超时内就绪时也必须落到完整播放页，
                // 否则页面会停在透明态并一直盖住底部浮层，导致整屏点击失效。
                progress.snapTo(1f)
            }
            if (direction == SharedCoverDirection.Open) {
                flying = false
                direction = null
            }
        }
    }

    /** 上滑悬浮播放器时先从手指按下开始接管：冻结小播放器起点并等待播放页布局，不自行播放动画。 */
    internal fun beginDragOpen(): Boolean {
        val scope = hostScope ?: return false
        val mini = miniBoundsReported?.takeIf { it.isUsable() } ?: return false
        miniCloseAllowed = true
        job?.cancel()
        direction = SharedCoverDirection.Open
        frozenMiniBounds = mini
        frozenMiniCornerPx = miniCornerPx
        closeSourceBounds = null
        closeSourceFrozen = false
        artSession += 1
        artworkKey = null
        artworkReady = false
        flying = true
        dragOverride = 0f
        scope.launch { progress.snapTo(0f) }
        return true
    }

    internal fun setDragProgress(value: Float) {
        if (direction == SharedCoverDirection.Open && flying) {
            dragOverride = value.coerceIn(0f, 1f)
        }
    }

    /** 松手：open=true 时从手指位置继续弹到整页，否则弹回小播放器并结束飞行。 */
    internal fun finishDragOpen(open: Boolean) {
        val scope = hostScope ?: return
        val from = (dragOverride ?: progress.value).coerceIn(0f, 1f)
        job?.cancel()
        job = scope.launch {
            progress.snapTo(from)
            dragOverride = null
            if (open) {
                val ready = withTimeoutOrNull(650L) {
                    while (!(playerTargetReady && artworkReady)) withFrameNanos { }
                    true
                } == true
                if (ready) {
                    progress.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(dampingRatio = 0.90f, stiffness = 260f),
                    )
                } else {
                    progress.animateTo(1f, androidx.compose.animation.core.tween(180))
                }
            } else {
                progress.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.92f, stiffness = 260f),
                )
            }
            if (direction == SharedCoverDirection.Open) {
                flying = false
                direction = null
                dragOverride = null
                if (open) runCatching { progress.snapTo(1f) }
            }
        }
    }

    /** 从其他入口（通知、队列、岛、列表页）进入播放页时调用：不接管当前行程的返回动画。 */
    internal fun disarmMiniClose() {
        miniCloseAllowed = false
    }

    /** 播放页直接收起时终止未完成的飞行，避免封面停在半空挡住后续点击/绘制。 */
    internal fun cancelFlight() {
        job?.cancel()
        job = null
        flying = false
        direction = null
        dragOverride = null
        closeSourceFrozen = false
        miniCloseAllowed = false
        artworkReady = false
    }

    /** 从播放页返回：只有从悬浮播放器打开过、且拿得到两端位置时才接管。 */
    internal fun startClose(): Boolean {
        if (!miniCloseAllowed) return false
        val scope = hostScope ?: return false
        val mini = frozenMiniBounds?.takeIf { it.isUsable() } ?: return false
        val source = currentPlayerBounds()
            ?: playerBoundsReported?.takeIf { it.isUsable() }
            ?: return false
        job?.cancel()
        direction = SharedCoverDirection.Close
        frozenMiniBounds = mini
        closeSourceBounds = source
        closeSourceCornerPx = if (playerCornerPx > 0f) playerCornerPx else frozenMiniCornerPx
        closeSourceFrozen = false
        artSession += 1
        artworkKey = null
        artworkReady = false
        dragOverride = null
        flying = true
        job = scope.launch {
            progress.snapTo(1f)
            val ready = withTimeoutOrNull(500L) {
                while (!artworkReady) withFrameNanos { }
                true
            } == true
            if (ready) {
                // 等同一个封面请求命中内存缓存时页面可能已经滑走了几帧，起点取接管瞬间的实时位置。
                val latest = currentPlayerBounds()
                if (latest?.isUsable() == true) closeSourceBounds = latest
                closeSourceFrozen = true
                progress.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = CLOSE_FLIGHT_DAMPING,
                        stiffness = CLOSE_FLIGHT_STIFFNESS,
                    ),
                )
            }
            if (direction == SharedCoverDirection.Close) {
                flying = false
                direction = null
                closeSourceFrozen = false
                miniCloseAllowed = false
            }
        }
        return true
    }

    private fun currentPlayerBounds(): Rect? =
        playerCoordinates
            ?.takeIf { it.isAttached }
            ?.boundsInRoot()
            ?.takeIf { it.isUsable() }
            ?: playerBoundsReported?.takeIf { it.isUsable() }

    private val geometryReady: Boolean
        get() = when (direction) {
            SharedCoverDirection.Open ->
                playerTargetReady && frozenMiniBounds?.isUsable() == true &&
                    playerBoundsReported?.isUsable() == true
            SharedCoverDirection.Close ->
                frozenMiniBounds?.isUsable() == true && closeSourceBounds?.isUsable() == true
            null -> false
        }

    /** 两端原位封面都该藏起来，由根层飞行封面接管。 */
    val hidesCovers: Boolean
        get() = flying && artworkReady && geometryReady

    /** 打开时播放页大封面从一开始就交给飞行层，避免大封面先在页面上闪一下。 */
    val hidesPlayerCover: Boolean
        get() = flying && direction == SharedCoverDirection.Open || hidesCovers

    /** 播放页进入时用来关掉旧的封面缩放入场，避免和共享飞行叠成两段动画。 */
    val isOpeningFromMini: Boolean
        get() = flying && direction == SharedCoverDirection.Open

    val hidesMiniCover: Boolean
        get() = hidesCovers

    internal fun playerBaseBoundsForLayout(): Rect? {
        val rect = when (direction) {
            SharedCoverDirection.Close -> closeSourceBounds ?: playerBoundsReported
            else -> playerBoundsReported
        }
        return rect?.takeIf { it.isUsable() }
    }

    internal fun playerBaseSidePxForLayout(): Int {
        if (playerBaseSidePx > 0) return playerBaseSidePx
        return playerBaseBoundsForLayout()?.width?.roundToInt()?.coerceAtLeast(0) ?: 0
    }

    internal fun currentScale(): Float {
        val base = playerBaseSidePxForLayout().takeIf { it > 0 }?.toFloat() ?: return 1f
        val current = currentFrame()?.bounds?.width ?: base
        return (current / base).coerceAtLeast(0.01f)
    }

    internal fun currentFrame(): SharedCoverFrame? {
        val isClose = direction == SharedCoverDirection.Close
        // 返回时小播放器会从底部滑入，目标跟着它的实时位置走，落点才和刚出现的封面重合。
        val liveMini = if (isClose) {
            miniCoordinates
                ?.takeIf { it.isAttached }
                ?.boundsInRoot()
                ?.takeIf { it.isUsable() }
        } else {
            null
        }
        val mini = (liveMini ?: frozenMiniBounds)?.takeIf { it.isUsable() } ?: return null
        val player = if (isClose) {
            if (closeSourceFrozen) closeSourceBounds
            else currentPlayerBounds() ?: closeSourceBounds
        } else {
            currentPlayerBounds() ?: playerBoundsReported
        }?.takeIf { it.isUsable() } ?: return null
        val p = morphProgress
        val playerCorner = if (isClose) closeSourceCornerPx else playerCornerPx
        return SharedCoverFrame(
            bounds = lerp(mini, player, p),
            cornerPx = lerpFloat(frozenMiniCornerPx, playerCorner, p),
        )
    }

    internal val shouldDraw: Boolean
        get() = flying && artworkReady && geometryReady

    /**
     * 倒影随飞行进度淡入/淡出：小播放器端 p=0 没有倒影，落位播放页 p=1 时
     * 倒影完全显出来，和封面页自己的倒影无缝衔接；返回时反向淡出。
     * 在 graphicsLayer 里读取，只重绘不重组。
     */
    internal val reflectionAlpha: Float
        get() = coverReflectionAlpha(morphProgress)
}

private class OriginHolder {
    var value: Offset = Offset.Zero
}

/**
 * 根布局最上层的共享封面飞行层。只有 [SharedCoverFlightState.flying] 为 true 时才组合封面内容，
 * 平时不占用任何解码和绘制；打开与关闭共用同一份 Coil 内存缓存 key，保证交接瞬间不闪图。
 */
@Composable
fun SharedCoverFlightOverlay(
    flight: SharedCoverFlightState,
    stateFlow: kotlinx.coroutines.flow.StateFlow<PlaybackState>,
    modifier: Modifier = Modifier,
    showReflection: Boolean = true,
) {
    if (!flight.flying) return
    val playbackState by stateFlow.collectAsStateWithLifecycle()
    val song = playbackState.currentSong ?: return
    val customCover = rememberCustomCover(song.key)
    val baseSidePx = flight.playerBaseSidePxForLayout()
    if (baseSidePx <= 0) return
    val gapBasePx = with(LocalDensity.current) { CoverReflectionGap.toPx() }
    Box(modifier = modifier.fillMaxSize()) {
        if (showReflection) {
            // 倒影先组合、先布局，永远垫在封面主体下面；与封面共用同一份 frame。
            SharedCoverFlightReflectionLayer(
                flight = flight,
                song = song,
                customCover = customCover,
                baseSidePx = baseSidePx,
                gapBasePx = gapBasePx,
                modifier = Modifier.matchParentSize(),
            )
        }
        SharedCoverFlightLayer(
            flight = flight,
            song = song,
            customCover = customCover,
            baseSidePx = baseSidePx,
            modifier = Modifier.matchParentSize(),
        )
    }
}

/**
 * 跨页面飞行封面的倒影层：高度固定为封面边长的 30%，间距按当前缩放同步缩放，
 * 始终贴在飞行封面的正下方，随封面一起从小播放器飞到大封面、再一起飞回去。
 */
@Composable
private fun SharedCoverFlightReflectionLayer(
    flight: SharedCoverFlightState,
    song: Song,
    customCover: CustomCover?,
    baseSidePx: Int,
    gapBasePx: Float,
    modifier: Modifier = Modifier,
) {
    val origin = remember(flight) { floatArrayOf(0f, 0f) }
    val reflectionHeightPx = (baseSidePx * CoverReflectionHeightRatio)
        .roundToInt().coerceAtLeast(1)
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
            val frame = flight.currentFrame() ?: return@layout
            val scale = frame.bounds.width / baseSidePx.toFloat()
            if (scale <= 0f) return@layout
            val left = frame.bounds.left - origin[0]
            val top = frame.bounds.bottom + gapBasePx * scale - origin[1]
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
private fun SharedCoverFlightLayer(
    flight: SharedCoverFlightState,
    song: Song,
    customCover: CustomCover?,
    baseSidePx: Int,
    modifier: Modifier = Modifier,
) {
    val coverClip = remember(flight) { Path() }
    val origin = remember(flight) { OriginHolder() }
    val session = flight.artSession
    Layout(
        content = {
            key(session) {
                SharedCoverFlightArt(
                    song = song,
                    customCover = customCover,
                    flight = flight,
                    baseSidePx = baseSidePx,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        },
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { origin.value = it.positionInRoot() }
            .clearAndSetSemantics { }
            .drawWithContent {
                if (!flight.shouldDraw) return@drawWithContent
                val frame = flight.currentFrame() ?: return@drawWithContent
                val bounds = frame.bounds.translate(-origin.value.x, -origin.value.y)
                val width = bounds.width.roundToInt().coerceAtLeast(1).toFloat()
                val height = bounds.height.roundToInt().coerceAtLeast(1).toFloat()
                val radius = frame.cornerPx.coerceIn(0f, minOf(width, height) * 0.5f)
                coverClip.reset()
                coverClip.addRoundRect(
                    RoundRect(
                        rect = Rect(0f, 0f, width, height),
                        cornerRadius = CornerRadius(radius),
                    ),
                )
                coverClip.translate(
                    Offset(bounds.left.roundToInt().toFloat(), bounds.top.roundToInt().toFloat()),
                )
                clipPath(coverClip) { this@drawWithContent.drawContent() }
            },
    ) { measurables, constraints ->
        // 封面按播放页大封面的尺寸只测量一次，飞行过程只改放置位置和图层缩放。
        val imageConstraints = Constraints.fixed(baseSidePx, baseSidePx)
        val placeables = measurables.map { it.measure(imageConstraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val frame = flight.currentFrame() ?: return@layout
            if (!flight.shouldDraw) return@layout
            val bounds = frame.bounds.translate(-origin.value.x, -origin.value.y)
            val left = bounds.left.roundToInt()
            val top = bounds.top.roundToInt()
            val width = bounds.width.roundToInt().coerceAtLeast(1)
            val height = bounds.height.roundToInt().coerceAtLeast(1)
            placeables.forEach { child ->
                child.placeWithLayer(left, top) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = width.toFloat() / child.width.coerceAtLeast(1)
                    scaleY = height.toFloat() / child.height.coerceAtLeast(1)
                }
            }
        }
    }
}

@Composable
private fun SharedCoverFlightArt(
    song: Song,
    customCover: CustomCover?,
    flight: SharedCoverFlightState,
    baseSidePx: Int,
    modifier: Modifier = Modifier,
) {
    val custom = customCover?.takeIf { it.songKey == song.key && it.fileExists() }
    val artUri = remember(song.key, song.artworkUri, custom?.path) {
        resolveAmArtworkUri(song, customCover)
    }
    val model = rememberUriModel(artUri)
    val artKey = remember(song.key, song.artworkUri, custom?.path, baseSidePx) {
        "${song.key}|${song.artworkUri}|${custom?.path}|$baseSidePx"
    }
    val flightPx = (baseSidePx * 2).coerceAtLeast(1)
    val request = rememberCoverArtRequest(
        model = model.takeIf { custom == null },
        px = flightPx,
        crossfade = false,
    )
    var failed by remember(artKey) { mutableStateOf(false) }
    val placeholderTint = MaterialTheme.colorScheme.secondary
    val session = flight.artSession

    LaunchedEffect(artKey, session) {
        flight.prepareArtwork(artKey, session)
        if (custom == null && model == null) {
            flight.markArtworkReady(artKey, session)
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
                        onSuccess = { flight.markArtworkReady(artKey, session) },
                        onError = {
                            failed = true
                            flight.markArtworkReady(artKey, session)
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
                    onSuccess = { flight.markArtworkReady(artKey, session) },
                    onError = {
                        failed = true
                        flight.markArtworkReady(artKey, session)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            else -> {
                // 没有封面时音符保持屏幕上的固定大小，不跟着封面框缩成一个点。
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



