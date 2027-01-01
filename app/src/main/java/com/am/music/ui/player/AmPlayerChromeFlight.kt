package com.am.music.ui.player

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateRect
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * 封面页 ↔ 歌词页之间的共享控件：转场期间从两页的原位接管，
 * 沿着和大封面同一套 spring 几何在两端之间连续移动 / 变形，落位后再交还给目标页。
 */
internal enum class PlayerChromeElement {
    Title,
    Favorite,
    More,
    Queue,
    Progress,
    Transport,
}

/** 一页上共享控件的布局包围盒（根布局坐标）。 */
internal data class PlayerChromeBounds(
    val title: Rect? = null,
    val favorite: Rect? = null,
    val more: Rect? = null,
    val queue: Rect? = null,
    val progress: Rect? = null,
    val transport: Rect? = null,
) {
    operator fun get(element: PlayerChromeElement): Rect? = when (element) {
        PlayerChromeElement.Title -> title
        PlayerChromeElement.Favorite -> favorite
        PlayerChromeElement.More -> more
        PlayerChromeElement.Queue -> queue
        PlayerChromeElement.Progress -> progress
        PlayerChromeElement.Transport -> transport
    }

    fun updated(element: PlayerChromeElement, rect: Rect): PlayerChromeBounds = when (element) {
        PlayerChromeElement.Title -> if (title == rect) this else copy(title = rect)
        PlayerChromeElement.Favorite -> if (favorite == rect) this else copy(favorite = rect)
        PlayerChromeElement.More -> if (more == rect) this else copy(more = rect)
        PlayerChromeElement.Queue -> if (queue == rect) this else copy(queue = rect)
        PlayerChromeElement.Progress -> if (progress == rect) this else copy(progress = rect)
        PlayerChromeElement.Transport -> if (transport == rect) this else copy(transport = rect)
    }
}

private val ChromeBoundsSpring = spring<Rect>(
    stiffness = Spring.StiffnessMediumLow,
    visibilityThreshold = Rect.VisibilityThreshold,
)

private class ChromeFlightSpecs(
    val bounds: FiniteAnimationSpec<Rect>,
)

private val ChromeIdleSpecs = ChromeFlightSpecs(snap())
private val ChromeOrdinarySpecs = ChromeFlightSpecs(ChromeBoundsSpring)

@Stable
internal class PlayerChromeFlight internal constructor(
    private val transition: Transition<Boolean>,
) {
    private var animations by mutableStateOf<Map<PlayerChromeElement, State<Rect>>>(emptyMap())
    private var progressState by mutableStateOf<State<Float>?>(null)

    private val active: Boolean
        get() = transition.currentState != transition.targetState

    internal fun bind(
        next: Map<PlayerChromeElement, State<Rect>>,
        progress: State<Float>,
    ) {
        if (animations != next) animations = next
        if (progressState !== progress) progressState = progress
    }

    internal fun bounds(element: PlayerChromeElement): Rect? =
        animations[element]?.value?.takeIf { it.isChromeUsable() }

    internal fun isVisible(element: PlayerChromeElement): Boolean =
        active && bounds(element) != null

    /** 该控件已由飞行层接管时，原位隐藏，避免两处重复绘制。 */
    internal fun hidesElement(element: PlayerChromeElement): Boolean =
        isVisible(element)

    internal val progress: Float
        get() = (progressState?.value ?: if (transition.currentState) 1f else 0f).coerceIn(0f, 1f)
}

@Composable
internal fun rememberPlayerChromeFlight(
    transition: Transition<Boolean>,
    coverBounds: PlayerChromeBounds,
    headerBounds: PlayerChromeBounds,
): PlayerChromeFlight {
    val coverState = rememberUpdatedState(coverBounds)
    val headerState = rememberUpdatedState(headerBounds)
    val flight = remember(transition) { PlayerChromeFlight(transition) }
    val navigating = transition.currentState != transition.targetState
    val available = PlayerChromeElement.entries.filter { element ->
        coverBounds[element]?.isChromeUsable() == true &&
            headerBounds[element]?.isChromeUsable() == true
    }
    if (available.isNotEmpty()) {
        key(navigating) {
            val specs = if (navigating) ChromeOrdinarySpecs else ChromeIdleSpecs
            val map = linkedMapOf<PlayerChromeElement, State<Rect>>()
            available.forEach { element ->
                key(element) {
                    map[element] = transition.animateRect(
                        transitionSpec = { specs.bounds },
                        label = "player_chrome_${element.name}",
                    ) { lyrics ->
                        val cover = coverState.value[element]
                        val header = headerState.value[element]
                        if (lyrics) header ?: cover ?: Rect.Zero else cover ?: header ?: Rect.Zero
                    }
                }
            }
            val progress = transition.animateFloat(
                transitionSpec = { if (navigating) tween(300) else snap() },
                label = "player_chrome_progress",
            ) { lyrics -> if (lyrics) 1f else 0f }
            flight.bind(map, progress)
        }
    }
    return flight
}

@Composable
internal fun PlayerChromeFlightLayer(
    flight: PlayerChromeFlight,
    title: String,
    artist: String,
    isPlaying: Boolean,
    isFavorite: Boolean,
    positionMs: Long,
    durationMs: Long,
    chorus: com.am.music.data.model.SongChorus? = null,
    songKey: String? = null,
    chorusColors: List<Color> = emptyList(),
    modifier: Modifier = Modifier,
) {
    // 过渡期间盖住整页，避免飞行中的控件或下页控件误触。
    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(flight) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        // 各槽位自行读取动画状态并按需测量/绘制，外层不做逐帧重组。
        ChromeReflowSlot(flight, PlayerChromeElement.Progress) {
            AmProgressRow(
                positionMs = positionMs,
                durationMs = durationMs,
                isPlaying = isPlaying,
                onSeek = {},
                modifier = Modifier.fillMaxSize(),
                chorus = chorus,
                songKey = songKey,
                chorusColors = chorusColors,
            )
        }
        ChromeReflowSlot(flight, PlayerChromeElement.Transport) {
            AmTransportRow(
                isPlaying = isPlaying,
                onTogglePlayPause = {},
                onPrevious = {},
                onNext = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        ChromeTitleSlot(flight, title, artist)
        ChromeReflowSlot(flight, PlayerChromeElement.Favorite) {
            AmRoundButton(
                onClick = {},
                modifier = Modifier.fillMaxSize(),
                size = 36.dp,
            ) {
                AmStarGlyph(
                    filled = isFavorite,
                    modifier = Modifier.size(20.dp),
                    tint = Color.White.copy(alpha = if (isFavorite) 1f else 0.88f),
                )
            }
        }
        ChromeReflowSlot(flight, PlayerChromeElement.More) {
            AmRoundButton(
                onClick = {},
                modifier = Modifier.fillMaxSize(),
                size = 36.dp,
            ) {
                AmMoreGlyph(modifier = Modifier.size(20.dp))
            }
        }
        ChromeQueueSlot(flight)
    }
}

/** 按当前动画矩形逐帧重排的共享控件容器：文字和图标始终按真实尺寸绘制，不做位图拉伸。 */
@Composable
private fun ChromeReflowSlot(
    flight: PlayerChromeFlight,
    element: PlayerChromeElement,
    content: @Composable () -> Unit,
) {
    val origin = remember { floatArrayOf(0f, 0f) }
    Layout(
        content = content,
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val pos = coords.positionInRoot()
                origin[0] = pos.x
                origin[1] = pos.y
            },
    ) { measurables, constraints ->
        val bounds = flight.bounds(element)
        val visible = flight.isVisible(element)
        val placeables = if (bounds != null && visible) {
            val w = bounds.width.roundToInt().coerceAtLeast(1)
            val h = bounds.height.roundToInt().coerceAtLeast(1)
            measurables.map { it.measure(Constraints.fixed(w, h)) }
        } else {
            emptyList()
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val current = flight.bounds(element)
            if (current == null || !flight.isVisible(element)) return@layout
            val left = (current.left - origin[0]).roundToInt()
            val top = (current.top - origin[1]).roundToInt()
            placeables.forEach { it.place(left, top) }
        }
    }
}

/** 歌名行：封面页底部大标题 ↔ 歌词页头部小标题，字号与间距随飞行进度连续收拢。 */
@Composable
private fun ChromeTitleSlot(
    flight: PlayerChromeFlight,
    title: String,
    artist: String,
) {
    val p = flight.progress
    val titleSize = (17f + (15f - 17f) * p).sp
    val artistSize = (13f + (12f - 13f) * p).sp
    ChromeReflowSlot(flight, PlayerChromeElement.Title) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = titleSize,
                lineHeight = (22f + (18f - 22f) * p).sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (artist.isNotBlank()) {
                Spacer(Modifier.height((1f + (2f - 1f) * p).dp))
                Text(
                    text = artist,
                    color = Color.White.copy(alpha = 0.68f + (0.72f - 0.68f) * p),
                    fontSize = artistSize,
                    lineHeight = (17f + (14f - 17f) * p).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 队列入口：封面页底部工具栏是独立图标（22dp，无底圆），歌词页头部是 36dp 圆形按钮。
 * 飞行期间图标保持 22dp 轮廓移动，圆形底随进度从 22dp 长到 36dp 并从透明淡入。
 */
@Composable
private fun ChromeQueueSlot(flight: PlayerChromeFlight) {
    val origin = remember { floatArrayOf(0f, 0f) }
    val density = LocalDensity.current
    val glyphPx = with(density) { 22.dp.toPx() }
    Layout(
        content = {
            AmQueueGlyph(
                modifier = Modifier.size(22.dp),
                tint = Color.White.copy(alpha = 0.65f),
            )
        },
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val pos = coords.positionInRoot()
                origin[0] = pos.x
                origin[1] = pos.y
            }
            .drawBehind {
                val bounds = flight.bounds(PlayerChromeElement.Queue) ?: return@drawBehind
                if (!flight.isVisible(PlayerChromeElement.Queue)) return@drawBehind
                val cx = bounds.center.x - origin[0]
                val cy = bounds.center.y - origin[1]
                val radius = minOf(bounds.width, bounds.height) / 2f
                drawCircle(
                    color = Color.White.copy(alpha = 0.16f * flight.progress),
                    radius = radius,
                    center = Offset(cx, cy),
                )
            },
    ) { measurables, constraints ->
        val bounds = flight.bounds(PlayerChromeElement.Queue)
        val visible = flight.isVisible(PlayerChromeElement.Queue)
        val placeables = if (bounds != null && visible) {
            val side = glyphPx.roundToInt().coerceAtLeast(1)
            measurables.map { it.measure(Constraints.fixed(side, side)) }
        } else {
            emptyList()
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val current = flight.bounds(PlayerChromeElement.Queue)
            if (current == null || !flight.isVisible(PlayerChromeElement.Queue)) return@layout
            val cx = current.center.x - origin[0]
            val cy = current.center.y - origin[1]
            val left = (cx - glyphPx / 2f).roundToInt()
            val top = (cy - glyphPx / 2f).roundToInt()
            placeables.forEach { it.place(left, top) }
        }
    }
}

private fun Rect.isChromeUsable(): Boolean = isFinite && !isEmpty
