package com.am.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.playback.PlaybackState
import com.am.music.ui.theme.pressFeedback
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Coda 底部浮层尺寸（对应 Coda Theme.Layout.FloatingChrome）：
 * - 导航胶囊总高 64dp（56dp 内容 + 上下各 4dp 内边距）
 * - 悬浮播放器高 52dp（40dp 封面 + 上下各 6dp）
 * - 两颗胶囊间距 8dp，离屏幕底 6dp，左右各留 12dp。
 */
val CodaTabBarHeight = 64.dp
val CodaMiniPlayerHeight = 52.dp
val CodaChromeSpacing = 8.dp
val CodaChromeBottomMargin = 6.dp
val CodaChromeHorizontalMargin = 12.dp

/** Coda GlassTabBar.Item 的 Compose 版本。 */
data class CodaTabItem(
    val icon: ImageVector,
    val label: String,
)

/**
 * Coda DesignSystem/GlassSurface.swift 中 FloatingGlassSurface 的 Android 回退版：
 * 半透明材质底 + 对角高光渐变 + 1dp 渐变描边 + 轻投影，完整保留 Coda 旧系统
 * glass 的明暗配方（浅色白面 / 深色黑面、白边高光、黑色柔影）。
 */
@Composable
fun CodaGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    content: @Composable BoxScope.() -> Unit,
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val face = if (dark) {
        Color(0xFF111113).copy(alpha = 0.64f)
    } else {
        Color.White.copy(alpha = 0.76f)
    }
    val glossColors = if (dark) {
        listOf(
            Color.White.copy(alpha = 0.07f),
            Color.White.copy(alpha = 0.01f),
            Color.Black.copy(alpha = 0.06f),
        )
    } else {
        listOf(
            Color.White.copy(alpha = 0.18f),
            Color.White.copy(alpha = 0.01f),
            Color.Black.copy(alpha = 0.02f),
        )
    }
    val edgeColors = if (dark) {
        listOf(
            Color.White.copy(alpha = 0.28f),
            Color.White.copy(alpha = 0.04f),
            Color.White.copy(alpha = 0.14f),
        )
    } else {
        listOf(
            Color.White.copy(alpha = 0.58f),
            Color.White.copy(alpha = 0.10f),
            Color.White.copy(alpha = 0.30f),
        )
    }
    val shadowAlpha = if (dark) 0.22f else 0.09f
    Box(
        modifier = modifier
            .shadow(
                elevation = 12.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = shadowAlpha),
                spotColor = Color.Black.copy(alpha = shadowAlpha),
            )
            .clip(shape),
    ) {
        Box(Modifier.matchParentSize().background(face))
        Box(Modifier.matchParentSize().background(Brush.linearGradient(glossColors)))
        Box(Modifier.matchParentSize().border(1.dp, Brush.linearGradient(edgeColors), shape))
        // 对应 Coda blocksTouchPassThrough(in: Capsule())：胶囊空白处也吃掉触摸，避免点到底下页面。
        Box(Modifier.matchParentSize().codaTouchBarrier())
        content()
    }
}

/**
 * 直接移植 Coda Features/GlassTabBar.swift 的 GlassTabBar：
 * - 胶囊总高 64dp，内容区高 56dp、左右内边距 4dp
 * - 选中格背后是一枚宽 = cellWidth - 8dp、高 = 56dp 的胶囊滑块；
 *   浅色 black 7.5% / 深色 white 10%，不染色
 * - 图标在上、文字在下（图标 23dp、文字 10sp semibold、间距 3dp）
 * - 选中用主题强调色，未选中主文字色 80%
 * - 点按与左右拖动都更新选中格；拖动时滑块跟手并限制在胶囊内，
 *   松手时用 Coda 的 spring(response: 0.35, dampingFraction: 0.82) 回弹落位
 */
@Composable
fun CodaGlassTabBar(
    items: List<CodaTabItem>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onTabReselected: (Int) -> Unit = {},
) {
    if (items.isEmpty()) return
    val count = items.size
    val selected = selectedIndex.coerceIn(0, count - 1)
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val pillColor = if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.075f)

    CodaGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .height(CodaTabBarHeight),
        shape = CircleShape,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp),
        ) {
            val density = LocalDensity.current
            val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val cellWidthDp = maxWidth / count
            val cellWidthPx = widthPx / count
            val pillWidthDp = (cellWidthDp - 8.dp).coerceAtLeast(0.dp)
            val pillWidthPx = with(density) { pillWidthDp.toPx() }

            var pillTarget by remember { mutableIntStateOf(selected) }
            var previewIndex by remember { mutableIntStateOf(selected) }
            var isDragging by remember { mutableStateOf(false) }
            var dragX by remember { mutableFloatStateOf(cellWidthPx * (selected + 0.5f)) }
            // 拖动松手时的像素落点：交给 LaunchedEffect 里的可挂起动画先 snapTo 再弹簧落位，
            // pointerInput 的受限挂起作用域里不能直接调 Animatable.snapTo。
            var dragReleaseX by remember { mutableStateOf<Float?>(null) }
            val pillCenter = remember {
                Animatable(cellWidthPx * (selected + 0.5f))
            }
            val latestSelected by rememberUpdatedState(selected)
            val latestOnTabSelected by rememberUpdatedState(onTabSelected)
            val latestOnTabReselected by rememberUpdatedState(onTabReselected)

            // 外部路由/tab 变化（返回键、抽屉跳转等）时同步滑块目标。
            LaunchedEffect(selected) {
                if (!isDragging && pillTarget != selected) pillTarget = selected
            }
            // 停驻/点按换格：Coda settle 弹簧（response 0.35 ≈ stiffness 322，damping 0.82）。
            LaunchedEffect(pillTarget, widthPx, count, isDragging) {
                if (!isDragging) {
                    val target = widthPx / count * (pillTarget.coerceIn(0, count - 1) + 0.5f)
                    // 拖动松手：先把起点接在手指当前落点上，再用弹簧滑到目标格，
                    // 避免松手瞬间滑块跳回旧格再开始动画。
                    dragReleaseX?.let { from ->
                        pillCenter.snapTo(from)
                        dragReleaseX = null
                    }
                    pillCenter.animateTo(
                        targetValue = target,
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = 322f),
                    )
                }
            }

            val displaySelected = (if (isDragging) previewIndex else pillTarget).coerceIn(0, count - 1)
            val settledPillX = pillCenter.value
            val draggingPillX = dragX.coerceIn(cellWidthPx / 2f, widthPx - cellWidthPx / 2f)
            val pillX = if (isDragging) draggingPillX else settledPillX

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(count, widthPx) {
                        val slop = maxOf(viewConfiguration.touchSlop, 8.dp.toPx())
                        fun tabIndexAt(x: Float): Int =
                            (x / cellWidthPx).toInt().coerceIn(0, count - 1)

                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val pointerId = down.id
                            var active = false
                            var lastX = down.position.x
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                if (!change.pressed) {
                                    if (active) {
                                        val landed = tabIndexAt(lastX)
                                        val clamped = lastX.coerceIn(
                                            cellWidthPx / 2f,
                                            widthPx - cellWidthPx / 2f,
                                        )
                                        // 先让动画起点接在手指当前落点上，再交给 settle 弹簧落位，
                                        // 避免松手瞬间滑块跳回旧格再开始动画。
                                        dragReleaseX = clamped
                                        dragX = clamped
                                        isDragging = false
                                        previewIndex = landed
                                        pillTarget = landed
                                        if (landed != latestSelected) latestOnTabSelected(landed)
                                    }
                                    break
                                }
                                val dx = change.position.x - down.position.x
                                val dy = change.position.y - down.position.y
                                if (!active) {
                                    // Coda：先确认是横向手势，再「拿起」滑块；
                                    // 普通点按不触发拖动，留给格子自己的 click。
                                    if (abs(dx) > slop && abs(dx) > abs(dy)) {
                                        active = true
                                        isDragging = true
                                        lastX = change.position.x
                                        dragX = lastX
                                        previewIndex = tabIndexAt(lastX)
                                        change.consume()
                                    }
                                } else {
                                    lastX = change.position.x
                                    dragX = lastX
                                    previewIndex = tabIndexAt(lastX)
                                    change.consume()
                                }
                            }
                        }
                    },
            ) {
                // 选中格背后的胶囊滑块（Coda TabSelectionPill）。
                Box(
                    modifier = Modifier
                        .offset { IntOffset((pillX - pillWidthPx / 2f).roundToInt(), 0) }
                        .width(pillWidthDp)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(pillColor),
                )

                Row(Modifier.fillMaxSize()) {
                    items.forEachIndexed { index, item ->
                        CodaTabCell(
                            item = item,
                            selected = index == displaySelected,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            onClick = {
                                if (index == latestSelected) {
                                    latestOnTabReselected(index)
                                } else {
                                    previewIndex = index
                                    pillTarget = index
                                    latestOnTabSelected(index)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CodaTabCell(
    item: CodaTabItem,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val idleColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
    val color by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else idleColor,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 322f),
        label = "codaTabColor",
    )
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(23.dp),
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = item.label,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 直接移植 Coda Features/GlassTabBar.swift 的 IOSMiniPlayerBar（legacyOverlay 形态）：
 * - 独立胶囊，高 52dp，左右 12dp 内边距，内容水平间距 10dp
 * - 40dp 封面（6dp 圆角 + 轻投影）+ 歌名 15sp semibold / 歌手 12sp secondary
 * - 右侧上一首 / 播放暂停 / 下一首，热区 36dp，图标 20dp，主文字色
 * - 点按封面或文字打开播放页；在胶囊任意位置向上拖超过 24dp（或快甩预测超过 60dp）
 *   同样打开播放页（对应 Coda expandGesture）
 */
@Composable
fun CodaMiniPlayerBar(
    stateFlow: StateFlow<PlaybackState>,
    onOpenPlayer: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    /** 一起听房间里的快捷加歌入口；不在房间时为 null，保持 Coda 原版三键布局。 */
    onAddToRoom: (() -> Unit)? = null,
) {
    val state by stateFlow.collectAsStateWithLifecycle()
    val song = state.currentSong
    val hasSong = song != null
    val latestOpen by rememberUpdatedState(onOpenPlayer)
    val latestPrevious by rememberUpdatedState(onPrevious)
    val latestToggle by rememberUpdatedState(onTogglePlayPause)
    val latestNext by rememberUpdatedState(onNext)
    val summaryInteraction = remember { MutableInteractionSource() }
    val sharedCoverFlight = LocalSharedCoverFlight.current
    val coverCornerPx = with(LocalDensity.current) { 6.dp.toPx() }

    CodaGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .height(CodaMiniPlayerHeight),
        shape = CircleShape,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(hasSong) {
                    if (!hasSong) return@pointerInput
                    val translationThreshold = -24.dp.toPx()
                    val predictedThreshold = -60.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val pointerId = down.id
                        var active = false
                        var totalDy = 0f
                        var lastY = down.position.y
                        var lastTime = down.uptimeMillis
                        var velocityY = 0f
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) {
                                val predicted = totalDy + velocityY * 0.08f
                                if (active && (totalDy <= translationThreshold || predicted <= predictedThreshold)) {
                                    latestOpen()
                                }
                                break
                            }
                            val dx = change.position.x - down.position.x
                            val dy = change.position.y - down.position.y
                            if (!active &&
                                abs(dy) > viewConfiguration.touchSlop &&
                                abs(dy) > abs(dx)
                            ) {
                                active = true
                            }
                            if (active) {
                                val dt = (change.uptimeMillis - lastTime).coerceAtLeast(1L)
                                velocityY = (change.position.y - lastY) / dt * 1000f
                                lastY = change.position.y
                                lastTime = change.uptimeMillis
                                totalDy = dy
                                change.consume()
                            }
                        }
                    }
                }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(
                        enabled = hasSong,
                        interactionSource = summaryInteraction,
                        indication = null,
                        onClick = { latestOpen() },
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val artworkShape = RoundedCornerShape(6.dp)
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .onGloballyPositioned { coords ->
                            sharedCoverFlight?.reportMiniCover(coords, coverCornerPx)
                        }
                        .then(
                            if (sharedCoverFlight != null) {
                                Modifier.graphicsLayer {
                                    alpha = if (sharedCoverFlight.hidesMiniCover) 0f else 1f
                                }
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    AlbumArt(
                        uri = song?.artworkUri,
                        songKey = song?.key,
                        size = 40.dp,
                        shape = artworkShape,
                        modifier = Modifier.shadow(3.dp, artworkShape, clip = false),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
                ) {
                    Text(
                        text = song?.title ?: "未在播放",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 19.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = song?.artist?.takeIf { it.isNotBlank() } ?: "Nova",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (onAddToRoom != null) {
                CodaMiniControl(
                    icon = Icons.Default.Group,
                    contentDescription = "给一起听加歌",
                    enabled = true,
                    iconSize = 17.dp,
                    onClick = onAddToRoom,
                )
            }
            CodaMiniControl(
                icon = Icons.Default.SkipPrevious,
                contentDescription = "上一首",
                enabled = hasSong,
                onClick = { latestPrevious() },
            )
            CodaMiniControl(
                icon = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (state.isPlaying) "暂停" else "播放",
                enabled = hasSong,
                onClick = { latestToggle() },
            )
            CodaMiniControl(
                icon = Icons.Default.SkipNext,
                contentDescription = "下一首",
                enabled = hasSong,
                onClick = { latestNext() },
            )
        }
    }
}

@Composable
private fun CodaMiniControl(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    iconSize: Dp = 20.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    val tint = if (enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    }
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .then(if (enabled) Modifier.pressFeedback(scale = 0.88f) else Modifier)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * 浮层胶囊的触摸屏障：命中空白区域时吃掉事件，不让点击漏到下面的列表/导航页。
 */
private fun Modifier.codaTouchBarrier(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        while (true) {
            val event = awaitPointerEvent()
            event.changes.forEach { it.consume() }
            if (event.changes.none { it.pressed }) break
        }
    }
}