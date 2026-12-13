package com.am.music.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.am.music.data.cover.CustomCover
import com.am.music.data.model.Song
import com.am.music.ui.components.AlbumArt
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

// 原型是 Coda 的 CoverFlowGeometry（66° / 0.9 / 0.62 / 0.25 / 42%），但那套是横屏的：
// 竖屏宽度只有 360dp 上下，照抄会让两侧封面只剩一条竖缝。这里的数按竖屏重调过——
// 转角收到 52°、间距放到 0.68、缩到 0.86，两侧能露出三分之一张脸，又不至于挤掉中间那张。
private const val SIDE_ANGLE = 52f
private const val SIDE_SCALE = 0.86f
private const val FIRST_GAP = 0.68f
private const val STEP = 0.28f
private const val REFLECT_RATIO = 0.30f
/** m34 = -0.30 / side；竖屏用更小的透视，边缘不会被拉得太夸张。 */
private const val PERSPECTIVE = 0.30f
/** 手指横向走 0.42 个封面宽，正好换一张。 */
private const val DRAG_STEP = 0.42f
/** 屏幕内最多画到第几张（两侧各 3 张，再多也看不清）。 */
private const val REACH = 3

/**
 * 播放页的封面舞台（0.8.14 起是 iPod 式 3D 封面流）。
 *
 * 以前左右拖是「一张封面跟手滑走、隔壁那张滑进来」；现在是整排封面在空间里一起走：
 * 中间那张正对镜头，两侧各转 52°、缩到 0.86、互相压叠，每张下面带 30% 高的倒影。
 * 拖动时整排连续跟手（每 0.42 个封面宽过一张），松手弹到最近的一张；
 * 停在哪张，就切到哪首歌——这就是「滑动切歌」的新形态。
 *
 * 手势分工没变：
 * - 左右拖：换歌（松手吸附并切歌）；
 * - 单击中间那张：进歌词；单击两侧：把它转到正中并切过去；
 * - 双击：收藏；长按：封面菜单；下滑：收回小播放器。
 */
@Composable
internal fun PlayerCoverStage(
    song: Song,
    queue: List<Song>,
    songIndex: Int,
    isPlaying: Boolean,
    entryProgress: Float,
    customCover: CustomCover?,
    onOpenLyrics: () -> Unit,
    onToggleFavorite: () -> Unit,
    onLongPressCover: () -> Unit,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    threeD: Boolean = true,
    modifier: Modifier = Modifier,
) {
    // 封面自带一圈很淡的主色光：播放时以 3.2 秒的周期明暗呼吸，暂停就静下来。
    val coverGlow = rememberInfiniteTransition(label = "coverGlow")
    val glowRaw by coverGlow.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(3200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "coverGlowValue",
    )
    val glowAlpha = (if (isPlaying) 0.10f + 0.12f * glowRaw else 0.07f) *
        (0.2f + 0.8f * entryProgress)

    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    // 整排的位置，单位是「第几张」：12.4 = 第 12 张往左偏 0.4 张
    val position = remember { Animatable(songIndex.toFloat()) }
    // 下滑回列表
    val pull = remember { Animatable(0f) }
    val density = LocalDensity.current
    val maxPullPx = with(density) { 200.dp.toPx() }
    val dismissThresholdPx = with(density) { 110.dp.toPx() }
    var burstKey by remember { mutableIntStateOf(0) }

    // 外部切歌（点下一首 / 自动播下一首 / 一起听同步）时把整排带过去，别让它停在旧位置
    LaunchedEffect(songIndex, queue.size) {
        val target = songIndex.toFloat()
        val gap = abs(position.value - target)
        if (gap > REACH) {
            // 换了一整盘队列（比如从歌单选了别的专辑）：直接落位，不从第 50 张飞回来
            position.snapTo(target)
        } else if (gap > 0.001f) {
            position.animateTo(target, spring(dampingRatio = 0.86f, stiffness = 320f))
        }
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        // 封面尺寸：竖屏按屏宽取 0.70、封顶 300dp；高度只当兜底，免得横屏时顶到歌词区。
        val sideDp = minOf(maxWidth * 0.70f, 300.dp, maxHeight * 0.44f).coerceAtLeast(148.dp)
        val sidePx = with(density) { sideDp.toPx() }
        val reflectionPx = if (threeD) sidePx * REFLECT_RATIO else 0f
        val gapPx = if (threeD) with(density) { 4.dp.toPx() } else 0f
        val blockPx = sidePx + gapPx + reflectionPx
        val dragStepPx = sidePx * DRAG_STEP
        val cameraDp = (sidePx / PERSPECTIVE) / density.density

        // 光晕垫在最底层
        Box(
            modifier = Modifier
                .size(sideDp * 1.3f)
                .graphicsLayer { alpha = glowAlpha }
                .background(
                    Brush.radialGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.34f),
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                            Color.Transparent,
                        ),
                    ),
                    CircleShape,
                ),
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(with(density) { blockPx.toDp() })
                .graphicsLayer {
                    val e = entryProgress
                    val entryScale = 0.62f + 0.38f * e
                    translationY = (1f - e) * 60.dp.toPx() + pull.value
                    val pulled = (pull.value / maxPullPx).coerceIn(0f, 1f)
                    scaleX = entryScale * (1f - 0.06f * pulled)
                    scaleY = entryScale * (1f - 0.06f * pulled)
                    alpha = (0.4f + 0.6f * e) * (1f - 0.45f * pulled)
                }
                .pointerInput(queue.size, dragStepPx) {
                    var crossing = songIndex
                    detectHorizontalDragGestures(
                        onDragStart = {
                            crossing = position.value.roundToInt()
                        },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            val last = queue.lastIndex.coerceAtLeast(0)
                            val target = (position.value - amount / dragStepPx)
                                .coerceIn(0f, last.toFloat())
                            scope.launch { position.snapTo(target) }
                            // 每过一张轻震一下：Coda 的「翻过去有触感」就是这一下
                            val now = target.roundToInt()
                            if (now != crossing) {
                                crossing = now
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                        onDragEnd = {
                            val last = queue.lastIndex.coerceAtLeast(0)
                            val target = position.value.roundToInt().coerceIn(0, last)
                            scope.launch {
                                position.animateTo(
                                    target.toFloat(),
                                    spring(dampingRatio = 0.82f, stiffness = 380f),
                                )
                            }
                            if (target != songIndex) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSelect(target)
                            }
                        },
                        onDragCancel = {
                            scope.launch {
                                position.animateTo(
                                    songIndex.toFloat(),
                                    spring(dampingRatio = 0.86f, stiffness = 320f),
                                )
                            }
                        },
                    )
                }
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta ->
                        // 只认往下，往上不跟手——往上是歌词页的方向，这里不做
                        scope.launch {
                            pull.snapTo((pull.value + delta).coerceIn(0f, maxPullPx))
                        }
                    },
                    onDragStopped = { velocity ->
                        if (pull.value > dismissThresholdPx || velocity > 1400f) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onDismiss()
                        } else {
                            scope.launch { pull.animateTo(0f, Motion.settle()) }
                        }
                    },
                )
                .pointerInput(queue.size, songIndex, sidePx) {
                    detectTapGestures(
                        onTap = { offset ->
                            val centerX = size.width / 2f
                            val half = sidePx / 2f
                            if (abs(offset.x - centerX) <= half) {
                                // 点正中那张：进歌词（和以前一样，歌词入口不在菜单里）
                                onOpenLyrics()
                            } else {
                                // 点侧边那张：把它转到正中，同时切过去
                                val last = queue.lastIndex.coerceAtLeast(0)
                                val base = position.value.roundToInt()
                                val target = if (offset.x > centerX) base + 1 else base - 1
                                val clamped = target.coerceIn(0, last)
                                if (clamped != songIndex) {
                                    scope.launch {
                                        position.animateTo(
                                            clamped.toFloat(),
                                            spring(dampingRatio = 0.82f, stiffness = 380f),
                                        )
                                    }
                                    onSelect(clamped)
                                }
                            }
                        },
                        onLongPress = { onLongPressCover() },
                        onDoubleTap = { offset ->
                            val centerX = size.width / 2f
                            if (abs(offset.x - centerX) <= sidePx / 2f) {
                                onToggleFavorite()
                                burstKey += 1
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            // 只画「离正中最近那张的前后各 3 张」，拖动时位置全在 graphicsLayer 里按 position 算。
            // anchor 用 derivedStateOf 只在跨过一整张时才变——拖动过程只重绘、不重组，
            // 几百首的队列也不会每帧走一遍组合；同时长距离甩动也不会甩出画面外。
            val anchor by remember {
                derivedStateOf { position.value.roundToInt() }
            }
            val windowStart = (anchor - REACH).coerceAtLeast(0)
            val windowEnd = (anchor + REACH).coerceAtMost(queue.lastIndex)
            if (windowEnd >= windowStart) {
                for (i in windowStart..windowEnd) {
                    val item = queue.getOrNull(i)
                    if (item == null) continue
                    key(i) {
                        CoverFlowCard(
                            song = item,
                            index = i,
                            position = position,
                            side = sideDp,
                            sidePx = sidePx,
                            blockPx = blockPx,
                            reflectionPx = reflectionPx,
                            gapPx = gapPx,
                            cameraDp = cameraDp,
                            threeD = threeD,
                            z = 100f - abs(i - anchor),
                            custom = customCover?.takeIf { it.songKey == item.key },
                        )
                    }
                }
            }

            // 收藏迸发：每双击一次播一遍，纯视觉
            if (burstKey > 0) {
                key(burstKey) {
                    HeartBurst(color = MaterialTheme.colorScheme.primary, size = sideDp)
                }
            }
        }
    }
}

/**
 * 一张封面卡：位置、转角、缩放、明暗全由它离 [position] 的距离算出来。
 *
 * 距离在 −1..1 之间时按 Coda 的「近处插值」走（firstGap），超过 1 之后每格只挪 0.25 个封面宽，
 * 所以两侧的封面会一层层压在一起，越远越淡，像一条退进画里的封面带。
 */
@Composable
private fun CoverFlowCard(
    song: Song,
    index: Int,
    position: Animatable<Float, AnimationVector1D>,
    side: Dp,
    sidePx: Float,
    blockPx: Float,
    reflectionPx: Float,
    gapPx: Float,
    cameraDp: Float,
    threeD: Boolean,
    z: Float,
    custom: CustomCover?,
) {
    val shape = RoundedCornerShape(Radius.Control)
    Box(
        modifier = Modifier
            .zIndex(z)
            .width(side)
            .height(with(LocalDensity.current) { blockPx.toDp() })
            .graphicsLayer {
                val d = index - position.value
                val near = d.coerceIn(-1f, 1f)
                val x = (near * FIRST_GAP + (d - near) * STEP) * sidePx
                val angle = if (threeD) -near * SIDE_ANGLE else 0f
                val baseScale = 1f - abs(near) * (1f - SIDE_SCALE)
                // 明暗：越靠边越暗，让中间那张真正成为视觉中心（Coda 的 dimming）
                val dim = 1f - minOf(0.5f, abs(d) * 0.34f)
                translationX = x
                rotationY = angle
                scaleX = baseScale
                scaleY = baseScale
                alpha = dim
                this.cameraDistance = cameraDp * density
                // 绕封面自己的中心转，倒影跟着一起动
                transformOrigin = TransformOrigin(0.5f, sidePx / 2f / blockPx)
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.width(side)) {
            val art: @Composable (Dp) -> Unit = { size ->
                if (custom != null) {
                    CustomCoverArt(cover = custom, size = size, shape = shape)
                } else {
                    AlbumArt(
                        uri = song.artworkUri,
                        songKey = song.key,
                        size = size,
                        shape = shape,
                    )
                }
            }
            art(side)
            Spacer(Modifier.height(with(LocalDensity.current) { gapPx.toDp() }))
            if (threeD) {
                Reflection(art = art, side = side, height = with(LocalDensity.current) { reflectionPx.toDp() })
            }
        }
    }
}

/**
 * 倒影：把封面原地上下翻过来，只露出最上面那 30%，再从上到下淡出去。
 *
 * 这里不用平移——不同版本对 translation 和 scale 的先后处理并不一致，
 * 平移一错整块倒影就跑到裁剪区外面，只剩一层黑色渐变（0.8.14 的竖屏就是这样）。
 * 只翻不挪，倒影的顶部天然就是封面的底边。
 */
@Composable
private fun Reflection(
    art: @Composable (Dp) -> Unit,
    side: Dp,
    height: Dp,
) {
    Box(
        modifier = Modifier
            .width(side)
            .height(height)
            .clipToBounds()
            // DstIn 需要一块独立的离屏层，否则渐变会直接盖成一条黑条
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.30f),
                        0.40f to Color.Black.copy(alpha = 0.10f),
                        1f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            },
    ) {
        Box(
            // 必须 requiredSize：父容器只有 30% 高，普通 height 会被约束压扁
            modifier = Modifier
                .requiredSize(side)
                .graphicsLayer { scaleY = -1f },
        ) {
            art(side)
        }
    }
}

/**
 * 双击封面时的「收藏迸发」：一颗心从封面中央浮起来并放大淡出，
 * 同时一圈很淡的光环向外散开。720ms 一次，不接手势、不占布局。
 */
@Composable
private fun HeartBurst(color: Color, size: Dp) {
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        t.animateTo(1f, tween(720, easing = Motion.EmphasizedDecel))
    }
    val p = t.value
    Box(contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val radius = (14f + 72f * p) * density
            drawCircle(
                color = color.copy(alpha = 0.30f * (1f - p)),
                radius = radius,
                style = Stroke(width = (2.4f * (1f - p) + 0.4f) * density),
            )
        }
        Icon(
            imageVector = Icons.Default.Favorite,
            contentDescription = null,
            tint = color,
            modifier = Modifier
                .size(34.dp)
                .graphicsLayer {
                    alpha = 1f - p * p
                    translationY = -30.dp.toPx() * p
                    val s = 0.72f + 0.9f * p
                    scaleX = s
                    scaleY = s
                },
        )
    }
}
