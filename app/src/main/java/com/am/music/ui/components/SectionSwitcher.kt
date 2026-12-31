package com.am.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.ui.theme.pressScale
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 顶层的三个分区：音乐 / 影视 / 漫画小说。 */
enum class AppSection(val label: String) {
    Music("音乐"),
    Video("影视"),
    Reading("漫画小说"),
}

/** 根布局提供：切换顶层分区（音乐 / 影视 / 漫画小说）。 */
val LocalSectionSwitch = staticCompositionLocalOf<(AppSection) -> Unit> { {} }

/** 顶部分区切换条的固定高度（不含状态栏），各主页面用它给内容留出顶部空间。 */
val SectionSwitchBarHeight: Dp = 46.dp

/**
 * Apple 风格分段控制：半透明材质底座 + 一个可跟手拖动的选中胶囊。
 *
 * 按 apple-design skill 实现：
 *  - 按下立即缩放反馈，不等抬手；
 *  - 选中胶囊可以直接横向拖动，跟手 1:1 位移，两端带橡皮筋阻尼；
 *  - 松手按速度做动量投影，决定落到哪一段，再用无回弹弹簧（damping 1.0）
 *    带着松手速度接续动画，整个动画随时可被下一次点按/拖动打断；
 *  - 点按切换时从胶囊当前呈现位置出发，不瞬移、不重启动画；
 *  - 半透明材质只叠一层，顶部高光边交代厚度。
 */
@Composable
fun PillSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    segmentWidth: Dp,
    modifier: Modifier = Modifier,
    height: Dp = 34.dp,
    padded: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f),
    indicatorColor: Color = MaterialTheme.colorScheme.primary,
    selectedTextColor: Color = MaterialTheme.colorScheme.onPrimary,
    unselectedTextColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    elevated: Boolean = false,
) {
    val shape = RoundedCornerShape(50)
    val outer = if (padded) 3.dp else 0.dp
    val selected = selectedIndex.coerceIn(0, options.lastIndex.coerceAtLeast(0))
    val density = LocalDensity.current
    val segmentPx = with(density) { segmentWidth.toPx() }
    val maxOffset = segmentPx * options.lastIndex.coerceAtLeast(0)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    // 胶囊当前位置：驱动动画的 Animatable + 拖动中的实时位置（拖动时直接跟手，不走动画）
    val offset = remember { Animatable(selected * segmentPx) }
    var dragOffset by remember { mutableStateOf<Float?>(null) }
    var pendingVelocity by remember { mutableFloatStateOf(0f) }
    var lastHapticIndex by remember { mutableIntStateOf(selected) }

    // 选中值变化（点按或拖动落位）时从当前呈现位置出发做临界阻尼弹簧，可中断
    LaunchedEffect(selected, segmentPx, options.size) {
        val target = selected * segmentPx
        val dragStart = dragOffset
        val velocity = pendingVelocity
        pendingVelocity = 0f
        if (dragStart != null) {
            offset.snapTo(dragStart)
            dragOffset = null
        }
        offset.animateTo(
            targetValue = target,
            animationSpec = spring(dampingRatio = 1f, stiffness = 460f),
            initialVelocity = velocity,
        )
    }

    val onDragDelta by rememberUpdatedState<(Float) -> Unit> { delta ->
        val base = dragOffset ?: offset.value
        if (dragOffset == null) dragOffset = base
        val next = rubberBandOffset(base + delta, maxOffset)
        dragOffset = next
        if (maxOffset > 0f) {
            val index = (next / segmentPx).roundToInt().coerceIn(0, options.lastIndex)
            if (index != lastHapticIndex) {
                lastHapticIndex = index
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }

    Box(
        modifier = modifier
            .then(
                if (elevated) {
                    Modifier.shadow(
                        elevation = 12.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.18f),
                        spotColor = Color.Black.copy(alpha = 0.22f),
                    )
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(containerColor)
            .border(
                width = 0.6.dp,
                brush = Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.06f)),
                ),
                shape = shape,
            )
            .draggable(
                state = rememberDraggableState { delta -> onDragDelta(delta) },
                orientation = Orientation.Horizontal,
                enabled = options.size > 1,
                onDragStarted = {
                    scope.launch { offset.stop() }
                    dragOffset = offset.value
                    lastHapticIndex = selected
                },
                onDragStopped = { velocity ->
                    val startVal = dragOffset ?: offset.value
                    val projected = (startVal + projectMomentum(velocity))
                        .coerceIn(0f, maxOffset)
                    val targetIndex = if (segmentPx <= 0f) 0 else {
                        (projected / segmentPx).roundToInt().coerceIn(0, options.lastIndex)
                    }
                    if (targetIndex != selected) {
                        pendingVelocity = velocity
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(targetIndex)
                    } else {
                        scope.launch {
                            offset.snapTo(startVal)
                            dragOffset = null
                            offset.animateTo(
                                targetValue = targetIndex * segmentPx,
                                animationSpec = spring(dampingRatio = 1f, stiffness = 460f),
                                initialVelocity = velocity,
                            )
                        }
                    }
                },
            )
            .padding(outer),
        contentAlignment = Alignment.CenterStart,
    ) {
        // 选中胶囊：位置在 layout 阶段读取，拖动时逐帧跟手
        Box(
            modifier = Modifier
                .offset { androidx.compose.ui.unit.IntOffset((dragOffset ?: offset.value).roundToInt(), 0) }
                .width(segmentWidth)
                .height(height)
                .clip(shape)
                .background(indicatorColor)
                .border(0.5.dp, Color.White.copy(alpha = 0.16f), shape),
        )
        Row(modifier = Modifier.height(height), verticalAlignment = Alignment.CenterVertically) {
            options.forEachIndexed { index, label ->
                val isSelected = index == selected
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) selectedTextColor else unselectedTextColor,
                    animationSpec = tween(140),
                    label = "pillSegmentText",
                )
                val interaction = remember(index) { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .width(segmentWidth)
                        .fillMaxHeight()
                        .clip(shape)
                        .pressScale(0.96f)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Tab,
                            onClick = {
                                if (!isSelected) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(index)
                                }
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.1.sp,
                        ),
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 松手速度按 Apple 的动量投影公式换成继续滑行的距离（px）。 */
private fun projectMomentum(velocityPxPerSec: Float, decelerationRate: Float = 0.998f): Float {
    return (velocityPxPerSec / 1000f) * decelerationRate / (1f - decelerationRate)
}

/** 超出边界后的橡皮筋阻尼：把手势的冲量衰减成越来越小的位移。 */
private fun rubberBandOffset(raw: Float, maxOffset: Float): Float {
    if (maxOffset <= 0f) return 0f
    return when {
        raw < 0f -> -rubberBand(-raw, maxOffset)
        raw > maxOffset -> maxOffset + rubberBand(raw - maxOffset, maxOffset)
        else -> raw
    }
}

private fun rubberBand(overshoot: Float, dimension: Float, constant: Float = 0.55f): Float {
    return overshoot * dimension * constant / (dimension + constant * abs(overshoot))
}

/**
 * 顶层分区切换：音乐 / 影视 / 漫画小说。
 * 由根布局固定在所有主页面顶部（同一位置持续存在），切换时只有页面内容在下方转场，
 * 胶囊指示器与内容方向保持一致；三段仍可直接点按或横向拖动胶囊切换。
 */
@Composable
fun SectionSwitcherRow(
    selected: AppSection,
    modifier: Modifier = Modifier,
) {
    val switch = LocalSectionSwitch.current
    val sections = AppSection.entries
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        PillSegmentedControl(
            options = sections.map { it.label },
            selectedIndex = sections.indexOf(selected).coerceAtLeast(0),
            onSelect = { index -> sections.getOrNull(index)?.let(switch) },
            segmentWidth = 76.dp,
            elevated = true,
        )
    }
}
