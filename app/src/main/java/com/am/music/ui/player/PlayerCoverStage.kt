package com.am.music.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.am.music.data.cover.CustomCover
import com.am.music.data.model.Song
import com.am.music.ui.components.AlbumArt
import com.am.music.ui.components.sharedCoverTarget
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressScale
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 播放页的封面舞台。
 *
 * 手势分工：
 * - 左右拖：换歌，隔壁封面跟着滑进来；
 * - 单击：进歌词（歌词页用「轻点空白」或系统返回键回封面，见 [AmPlayerLyricsPage]）；
 * - 双击：收藏，一颗心从封面上浮起来。
 *
 * 这里只管画面和手势，播放状态与导航都由 [PlayerScreen] 决定。
 */
@Composable
internal fun PlayerCoverStage(
    song: Song,
    prevSong: Song?,
    nextSong: Song?,
    isPlaying: Boolean,
    entryProgress: Float,
    customCover: CustomCover?,
    onOpenLyrics: () -> Unit,
    onToggleFavorite: () -> Unit,
    onLongPressCover: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
    threeD: Boolean = true,
    /** 封面边长：跟随 AM++ 竖屏布局的可视高度动态计算。 */
    coverSize: Dp = 260.dp,
    /** 封面圆角：与歌词页小封面和飞行封面统一为 10dp。 */
    cornerRadius: Dp = 10.dp,
    /** 封面飞向歌词页头部时隐藏原位封面与倒影，由整页共享的飞行封面接管。 */
    coverHidden: () -> Boolean = { false },
    /** 大封面在根布局里的位置，用于取「一镜到底」的起点。 */
    onCoverBounds: (Rect) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val coverShape = RoundedCornerShape(cornerRadius)
    val reflectionHeight = if (threeD) coverSize * 0.30f else 0.dp
    val reflectionGap = if (threeD) 4.dp else 0.dp
    // 封面自带一圈很淡的主色光：播放时以 3.2 秒的周期明暗呼吸，暂停就静下来。
    // 光是从封面「发出来」的，不是页面背景，所以整块画面有中心。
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
    // 入场时光晕跟着封面一起亮起来，不会先出现一团光等人
    val glowAlpha = (if (isPlaying) 0.10f + 0.12f * glowRaw else 0.07f) *
        (0.2f + 0.8f * entryProgress)

    // 3D 封面：手机姿态驱动视差，播放时叠一层极缓的呼吸自转（暂停就停在半相位）
    val tilt = rememberFloat3DTilt()
    val breathClock = rememberInfiniteTransition(label = "coverBreath")
    val breathRaw by breathClock.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(5200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "coverBreathValue",
    )
    val breath = if (isPlaying) breathRaw else 0.5f

    val coverScope = rememberCoroutineScope()
    // 下滑封面回列表：和歌词页「下滑回封面」同一套手感——整块跟着手指走，
    // 松手够远才落下去，不够远弹回原位，不额外加按钮。
    val pull = remember { Animatable(0f) }
    val maxPullPx = with(androidx.compose.ui.platform.LocalDensity.current) { 200.dp.toPx() }
    val dismissThresholdPx = with(androidx.compose.ui.platform.LocalDensity.current) { 110.dp.toPx() }
    val haptics = LocalHapticFeedback.current
    val dragX = remember { Animatable(0f) }
    // 换歌方向：+1 下一首（从右侧进场）、-1 上一首。AnimatedContent 按它决定滑入方向
    var swapDir by remember { mutableIntStateOf(1) }
    var burstKey by remember { mutableIntStateOf(0) }
    // 倒影让整块舞台比封面高出「间距 + 倒影高」，光晕 / 侧封面 / 心形都要跟着上移一半才对齐封面中心
    val reflectionShift = (reflectionGap + reflectionHeight) / 2f
    val sideArtSize = coverSize * 0.9077f
    val glowSize = coverSize + 60.dp

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val dragFraction = (dragX.value / widthPx).coerceIn(-1.2f, 1.2f)

        // 光晕垫在最底层，所有封面都压在它上面
        Box(
            modifier = Modifier
                .offset(y = -reflectionShift)
                .size(glowSize)
                .graphicsLayer { alpha = glowAlpha * if (coverHidden()) 0f else 1f }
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

        // 往右拖：上一首的封面从左边滑进来（暗一点、小一点、反着斜）
        if (dragFraction > 0.01f && prevSong != null) {
            val p = dragFraction
            AlbumArt(
                uri = prevSong.artworkUri,
                songKey = prevSong.key,
                size = sideArtSize,
                shape = coverShape,
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = -reflectionShift)
                    .graphicsLayer {
                        translationX = -widthPx * 0.72f + p * widthPx * 0.8f
                        rotationZ = -p * 6f
                        val s = 0.84f + 0.08f * p
                        scaleX = s
                        scaleY = s
                        alpha = (p * 0.62f).coerceIn(0f, 0.5f)
                    },
            )
        }
        // 往左拖：下一首的封面从右边滑进来
        if (dragFraction < -0.01f && nextSong != null) {
            val p = -dragFraction
            AlbumArt(
                uri = nextSong.artworkUri,
                songKey = nextSong.key,
                size = sideArtSize,
                shape = coverShape,
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = -reflectionShift)
                    .graphicsLayer {
                        translationX = widthPx * 0.72f - p * widthPx * 0.8f
                        rotationZ = p * 6f
                        val s = 0.84f + 0.08f * p
                        scaleX = s
                        scaleY = s
                        alpha = (p * 0.62f).coerceIn(0f, 0.5f)
                    },
            )
        }

        Box(
            modifier = Modifier
                .graphicsLayer {
                    val e = entryProgress
                    // 入场：从小播放器那个尺寸（44%）长大，同时从偏左下往上抬一点
                    val entryScale = 0.44f + 0.56f * e
                    translationX = dragX.value + (1f - e) * (28.dp.toPx() * -1f)
                    translationY = (1f - e) * 76.dp.toPx() + pull.value
                    rotationZ = dragFraction * 5f
                    val s = (1f - 0.05f * abs(dragFraction)) * entryScale
                    scaleX = s
                    scaleY = s
                    // 往下拽的时候整块微微缩、微微淡，像要把这张唱片塞回架子里
                    val pulled = (pull.value / maxPullPx).coerceIn(0f, 1f)
                    alpha = (1f - 0.18f * abs(dragFraction)) * (0.38f + 0.62f * e) *
                        (1f - 0.45f * pulled) * if (coverHidden()) 0f else 1f
                }
                .pointerInput(song.key, widthPx) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            val target = (dragX.value + amount)
                                .coerceIn(-widthPx * 0.9f, widthPx * 0.9f)
                            coverScope.launch { dragX.snapTo(target) }
                        },
                        onDragEnd = {
                            val p = dragX.value / widthPx
                            when {
                                p < -0.2f && nextSong != null -> {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    swapDir = 1
                                    onNext()
                                    coverScope.launch { dragX.animateTo(0f, Motion.travel()) }
                                }

                                p > 0.2f && prevSong != null -> {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    swapDir = -1
                                    onPrevious()
                                    coverScope.launch { dragX.animateTo(0f, Motion.travel()) }
                                }

                                else -> coverScope.launch {
                                    dragX.animateTo(0f, Motion.settle())
                                }
                            }
                        },
                        onDragCancel = {
                            coverScope.launch { dragX.animateTo(0f, Motion.settle()) }
                        },
                    )
                }
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta ->
                        // 只认往下，往上不跟手——往上是歌词页的方向，这里不做
                        coverScope.launch {
                            pull.snapTo((pull.value + delta).coerceIn(0f, maxPullPx))
                        }
                    },
                    onDragStopped = { velocity ->
                        if (pull.value > dismissThresholdPx || velocity > 1400f) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onDismiss()
                        } else {
                            coverScope.launch { pull.animateTo(0f, Motion.settle()) }
                        }
                    },
                )
                .pointerInput(song.key) {
                    detectTapGestures(
                        onTap = { onOpenLyrics() },
                        onLongPress = { onLongPressCover() },
                        onDoubleTap = {
                            onToggleFavorite()
                            burstKey += 1
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            // 换歌：沿拖动方向滑进来（新封面从 92% 长到原位），旧封面反向滑出——
            // 和手势连起来看，就像一叠卡片被一张张翻过去
            AnimatedContent(
                targetState = song,
                transitionSpec = {
                    (fadeIn(tween(Motion.SWAP, delayMillis = 40)) +
                        slideInHorizontally(
                            animationSpec = tween(Motion.SWAP, easing = Motion.EmphasizedDecel),
                        ) { full -> full / 2 * swapDir } +
                        scaleIn(Motion.settle(), initialScale = 0.92f)) togetherWith
                        (fadeOut(tween(Motion.EXIT)) +
                            slideOutHorizontally(
                                animationSpec = tween(Motion.EXIT, easing = Motion.EmphasizedAccel),
                            ) { full -> -full / 3 * swapDir } +
                            scaleOut(tween(Motion.EXIT), targetScale = 1.04f))
                },
                label = "coverSwap",
            ) { current ->
                // 有自定义封面就画用户那一张，否则照旧走专辑图（0.7.45 起只支持图片）。
                // 两者尺寸/圆角/裁剪比例完全一致，换封面不会带动版式。
                val custom = customCover?.takeIf { it.songKey == current.key }
                // 封面本体抽出来：3D 和平面两种画法共用同一份内容，切换不会丢封面
                val rawArt: @Composable () -> Unit = {
                    if (custom != null) {
                        CustomCoverArt(
                            cover = custom,
                            size = coverSize,
                            shape = coverShape,
                        )
                    } else {
                        AlbumArt(
                            uri = current.artworkUri,
                            songKey = current.key,
                            size = coverSize,
                            shape = coverShape,
                            // 播放中让封面极缓推近（14 秒一个来回），静止的图也有气息
                            drift = isPlaying,
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    // 记录大封面在根布局里的实际方框（在 3D 倾斜层之外测量），飞行封面从这个方框接力。
                    // 隐藏时也要继续上报：从歌词页回来时大封面会重新挂载，必须拿到当前布局位置。
                    Box(
                        modifier = Modifier
                            .size(coverSize)
                            .onGloballyPositioned { coords ->
                                onCoverBounds(coords.boundsInRoot())
                            }
                            .pressScale(0.97f),
                    ) {
                        if (threeD) {
                            Float3DCover(
                                tilt = tilt,
                                breath = breath,
                                dragFraction = dragFraction,
                                modifier = Modifier.matchParentSize(),
                                size = coverSize,
                                shape = coverShape,
                                content = rawArt,
                            )
                        } else {
                            // 关掉 3D 就是一张安静的方图，按下的回弹还在
                            rawArt()
                        }
                    }
                    if (threeD) {
                        Spacer(Modifier.height(reflectionGap))
                        // 封面正下方的倒影：30% 高，从上往下淡出去，保留原来的倒影效果
                        Reflection(art = rawArt, side = coverSize, height = reflectionHeight)
                    }
                }
            }

            // 收藏迸发：每双击一次播一遍，纯视觉，不拦手势
            if (burstKey > 0) {
                key(burstKey) {
                    // 整块舞台现在比封面高出一个倒影，心要落在封面中心而不是倒影上
                    Box(Modifier.offset(y = -reflectionShift)) {
                        HeartBurst(color = MaterialTheme.colorScheme.primary, size = coverSize)
                    }
                }
            }
        }

        // 原版 NeriPlayer 的 sharedCoverTarget 接入点：固定在封面的休息位置上报目标坐标，
        // 不随 AnimatedContent 换歌重复挂载，避免旧内容销毁时把新封面的目标坐标清掉。
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = -reflectionShift)
                .size(coverSize)
                .sharedCoverTarget(cornerRadius),
        )
    }
}

/**
 * 双击封面时的「收藏迸发」：一颗心从封面中央浮起来并放大淡出，
 * 同时一圈很淡的光环向外散开。720ms 一次，不接手势、不占布局。
 */
@Composable
private fun HeartBurst(color: Color, size: Dp) {
    val t = remember { Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        t.animateTo(1f, tween(720, easing = Motion.EmphasizedDecel))
    }
    val p = t.value
    Box(contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxWidth().size(size)) {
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

/**
 * 封面倒影：把封面原地上下翻过来，只露出最上面 30%，再从上到下淡出去。
 *
 * 只翻不挪：不同版本对 translation / scale 的先后处理不一致，一平移就容易把
 * 整块倒影推出裁剪区（之前竖屏那块黑条就是这么来的）。翻过来后，
 * 倒影的顶边天然就是封面的底边。requiredSize 保证里面那张仍是完整尺寸，
 * 不会被 30% 高的父容器压扁；Offscreen 让 DstIn 渐变能正确做遮罩。
 */
@Composable
private fun Reflection(
    art: @Composable () -> Unit,
    side: Dp,
    height: Dp,
) {
    Box(
        modifier = Modifier
            .width(side)
            .height(height)
            .clipToBounds()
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
            modifier = Modifier
                // 倒影容器只有封面的 30% 高；requiredSize 超界时 Compose 会默认把
                // 超出的内容居中裁剪，结果只露出封面中间 30%（倒影上移缺一截）。
                // 先用 wrapContentHeight(unbounded) 接住约束并顶部对齐，再让里面
                // 保持完整封面尺寸翻转，露出的才是封面最底部 30% 的镜像。
                .wrapContentHeight(Alignment.Top, unbounded = true)
                .requiredSize(side)
                // 直接在绘制阶段上下翻转，不再依赖 graphicsLayer 的 scaleY：
                // 图层变换首帧可能还没生效，会先露出未翻转的封面内容再变成镜像。
                .drawWithContent {
                    val content = { drawContent() }
                    withTransform({
                        scale(
                            scaleX = 1f,
                            scaleY = -1f,
                            pivot = Offset(size.width / 2f, size.height / 2f),
                        )
                    }) {
                        content()
                    }
                },
        ) {
            art()
        }
    }
}
