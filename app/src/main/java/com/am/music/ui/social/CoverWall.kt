package com.am.music.ui.social

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.am.music.ui.components.FadingImage
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * 个人主页「最近在听」的三维封面墙。
 *
 * 一张环绕的封面盘：所有封面沿一条「走廊」排开，靠透视把远处收进中心、近处甩到画面外，
 * 整盘绕中轴缓慢自转。手指横拖转水平、竖拖改俯仰，到顶到底后不再吃事件，页面还能正常往下滚。
 *
 * 入场是一段「流星汇聚」：每张封面各自从画面外沿螺旋被吸进来（方向左右交替），
 * 身后跟一条渐隐的主色尾线，依次错开落位；落位那一刻自转已经在跑，所以不会顿一下。
 *
 * 三条硬约束：
 * 1. 只用 Compose 自带的 graphicsLayer 做透视，不引第三方 3D 库（构建保持 --offline）；
 * 2. 每帧只改 layer / 只重绘，不改组合——角度和入场进度存在 state 里、只在 graphicsLayer
 *    或 Canvas 的 draw 块里读，这样自转和入场的 1.2 秒都不会触发 40 张卡片重组；
 * 3. 卡片按「一屏 40 张」调过密度：卡片更小、层更厚，但任何一张都还点得到。
 */
data class CoverWallEntry(
    val id: String,
    val name: String,
    val artist: String,
    val cover: String,
    val source: String = "",
)

/** 一张封面星：单位空间坐标（x/y/z ∈ 约 ±1）+ 自身朝向 + 相对大小。 */
private class Star(
    val x: Float,
    val y: Float,
    val z: Float,
    val tiltX: Float,
    val tiltY: Float,
    val size: Float,
)

/** 拖动 / 自转共享的角度与速度。用 state 存角度，layer 读它就能只重绘不重组。 */
private class GalaxyMotion {
    var yaw by mutableStateOf(0f)
    var pitch by mutableStateOf(START_PITCH)
    var yawVel = 0f
    var pitchVel = 0f
    var dragging = false
}

private const val TWO_PI = 6.2831855f

/** 卡片基准大小（相对墙高）。一屏 40 张，比 18 张时小一档才排得开。 */
private const val CARD_FACTOR = 0.086f

/** 自转一圈的秒数。40 张时转太快会晃，放慢一点。 */
private const val TURN_SECONDS = 34f

/** 初始俯角。0.02 ≈ 水平看进走廊。 */
private const val START_PITCH = 0.02f

// 拖动灵敏度（弧度/像素）。取负号在调用处处理：往右拖画面就往右走，才叫跟手。
private const val DRAG_YAW = 0.0034f
private const val DRAG_PITCH = 0.0026f
private const val DRAG_PITCH_SIDE = 0.0016f

// ── 入场：1.2 秒，40 张依次错开 ──────────────────────────────────────────
private const val INTRO_MS = 1200
/** 单张飞入占整段的比例：0.56 → 720ms，够看清轨迹又不拖沓。 */
private const val INTRO_CARD_SPAN = 0.56f
/** 相邻两张的出发间隔（占整段比例）：40 张刚好铺满 1.2 秒。 */
private const val INTRO_STAGGER = 0.0108f
/** 起点离原位多远（倍数）：1.8 倍时已经在画面外。 */
private const val INTRO_GROW = 1.8f
/** 螺旋最多多绕多少弧度（约 135°），左右交替。 */
private const val INTRO_SWIRL = 2.35f

private val IntroEasing: Easing = Motion.EmphasizedDecel

/** 一张封面的入场进度：第 index 张在整段进度 g 里走到哪了（0..1）。 */
private fun cardIntro(index: Int, g: Float): Float =
    ((g - index * INTRO_STAGGER) / INTRO_CARD_SPAN).coerceIn(0f, 1f)

/**
 * 把「星的原始坐标 + 入场进度 + 当前镜头角度」算成屏幕偏移、缩放和缓动值。
 *
 * 入场不是简单的直线插值：先把星绕中轴多旋开一段（左右交替），再按 1 → 1/2.8 的倍率
 * 收回来，所以轨迹是一条螺旋，最后精确落回原位（ease = 1 时与原坐标完全一致）。
 *
 * 结果写进 [out]：0/1 = 屏幕偏移，2 = 透视缩放，3 = 缓动后的入场进度，
 * 4/5 = 旋转后的单位坐标（卡片朝向用）。传数组而不是返回对象，是为了每帧近百次调用也不产生垃圾。
 */
private fun projectMeteor(
    star: Star,
    index: Int,
    progress: Float,
    yaw: Float,
    pitch: Float,
    focal: Float,
    zAmp: Float,
    xAmp: Float,
    yAmp: Float,
    out: FloatArray,
) {
    val p = progress.coerceIn(0f, 1f)
    val ease = if (p >= 1f) 1f else IntroEasing.transform(p)
    val swing = (1f - ease) * INTRO_SWIRL * (if (index % 2 == 0) 1f else -1f)
    val grow = 1f + (1f - ease) * INTRO_GROW
    val cs = cos(swing)
    val sn = sin(swing)
    val bx = (star.x * cs - star.z * sn) * grow
    val bz = (star.x * sn + star.z * cs) * grow
    val by = star.y * grow

    val cy = cos(yaw)
    val sy = sin(yaw)
    val rx = bx * cy - bz * sy
    val rz = bx * sy + bz * cy
    val cp = cos(pitch)
    val sp = sin(pitch)
    val ry = by * cp - rz * sp
    val rz2 = by * sp + rz * cp
    val scale = focal / (focal - rz2 * zAmp).coerceAtLeast(focal * 0.3f)

    out[0] = rx * xAmp * scale
    out[1] = ry * yAmp * scale
    out[2] = scale
    out[3] = ease
    out[4] = rx
    out[5] = ry
}

/**
 * 封面墙的配点：一条走廊。
 *
 * 半径几乎不变（0.92 × 0.82/1.0/1.18 三档轻微错开），深度从镜头前 1.55 一路排到 −1.6：
 * 近处的被透视放大到贴脸、甩出画面，远处的收进中心，所以转起来的感觉是「往里穿」。
 * 用固定种子，保证同一份列表每次进页面的星位一样（不会「每次刷新星星乱跳」）。
 */
private fun starsFor(count: Int): List<Star> {
    if (count <= 0) return emptyList()
    val rnd = Random(20261213)
    fun jitter(span: Float) = (rnd.nextFloat() * 2f - 1f) * span
    val stars = ArrayList<Star>(count)
    for (i in 0 until count) {
        val t = if (count == 1) 0f else i.toFloat() / (count - 1)
        val angle = 2.399963f * i + 0.7f
        val ring = 0.92f * (0.82f + 0.18f * (i % 3))
        stars += Star(
            x = cos(angle) * ring * 1.12f + jitter(0.04f),
            y = sin(angle) * ring * 0.88f + jitter(0.04f),
            z = 1.55f - t * 3.15f,
            tiltX = jitter(6f),
            tiltY = jitter(22f),
            size = 0.86f + rnd.nextFloat() * 0.18f,
        )
    }
    // 远的先画、近的后画：没有真正的深度缓冲，用绘制顺序顶一下遮挡关系。
    return stars.sortedBy { it.z }
}

/**
 * 「最近在听」三维封面墙。
 *
 * @param entries 最多摆 40 张（再多小屏会互相糊住，内存也吃不消）
 * @param nowPlayingId / nowPlayingSource 正在播放的那首歌，匹配到的封面加一圈标记
 * @param onPlay 点中某张、且它已经飞到正前方时回调，参数是 entries 的下标
 */
@Composable
fun CoverWall(
    entries: List<CoverWallEntry>,
    modifier: Modifier = Modifier,
    height: Dp = 320.dp,
    nowPlayingId: String? = null,
    nowPlayingSource: String? = null,
    onPlay: (Int) -> Unit = {},
) {
    if (entries.isEmpty()) return

    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val motion = remember { GalaxyMotion() }
    val stars = remember(entries.size) { starsFor(entries.size) }
    var focusIndex by remember { mutableIntStateOf(-1) }
    val focus = remember { Animatable(0f) }
    // 入场进度：0 = 全部还在外面，1 = 全部落位。每次进页面（组合新建）都会重播一遍。
    val intro = remember(entries.size) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var focusJob by remember { mutableStateOf<Job?>(null) }
    // 40 张时统一降一档取图尺寸，别把几十张 420px 全塞进内存
    val requestPx = if (entries.size > 22) 320 else 420
    val accent = MaterialTheme.colorScheme.primary

    // 自转 + 松手惯性。只在页面可见时跑，退到后台就停，别在白烧 CPU。
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(motion) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = 0L
            while (true) {
                withFrameNanos { now ->
                    if (last != 0L) {
                        val dt = ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
                        if (!motion.dragging) {
                            motion.yaw += (TWO_PI / TURN_SECONDS) * dt
                        }
                        if (abs(motion.yawVel) > 1e-4f) {
                            motion.yaw += motion.yawVel * dt
                            motion.yawVel *= (1f - 2.6f * dt).coerceAtLeast(0f)
                        }
                        if (abs(motion.pitchVel) > 1e-4f) {
                            motion.pitch = (motion.pitch + motion.pitchVel * dt).coerceIn(-0.5f, 0.5f)
                            motion.pitchVel *= (1f - 3.4f * dt).coerceAtLeast(0f)
                        }
                    }
                    last = now
                }
            }
        }
    }

    // 入场：一口气推到 1，每张的出发时间在 cardIntro 里错开。落位时自转已经跑了一会儿，
    // 所以「落位直接自转」——中间不会有停住再启动的那一下。
    LaunchedEffect(entries.size) {
        intro.snapTo(0f)
        intro.animateTo(1f, tween(INTRO_MS, easing = LinearEasing))
    }

    fun tap(index: Int) {
        // 入场还没落位就不接点击：这时候封面正在飞，点中的位置下一帧就变了
        if (intro.value < 0.93f) return
        focusJob?.cancel()
        focusJob = scope.launch {
            focusIndex = index
            focus.snapTo(0f)
            // 先飞到正前方，落位了才出声——「先对准再播」，不是点一下就从角落里响
            focus.animateTo(1f, tween(420, easing = Motion.EmphasizedDecel))
            onPlay(index)
            delay(2500)
            focus.animateTo(0f, tween(520, easing = Motion.EmphasizedAccel))
            focusIndex = -1
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(Radius.Card))
            .pointerInput(Unit) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    motion.yawVel = 0f
                    motion.pitchVel = 0f
                    var total = Offset.Zero
                    var axis = 0 // 0 未定，1 水平，2 垂直
                    var active = false
                    var lastTime = down.uptimeMillis
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val delta = change.positionChange()
                        val nowTime = change.uptimeMillis
                        val dtms = (nowTime - lastTime).coerceAtLeast(1L)
                        lastTime = nowTime
                        if (!active) {
                            total += delta
                            if (total.getDistance() > touchSlop) {
                                active = true
                                axis = if (abs(total.x) >= abs(total.y)) 1 else 2
                                motion.dragging = true
                            }
                        } else if (axis == 1) {
                            // 跟手：往右拖画面就往右走，所以 yaw 是减。顺带的上下也喂给俯仰。
                            motion.yaw -= delta.x * DRAG_YAW
                            motion.pitch = (motion.pitch - delta.y * DRAG_PITCH_SIDE).coerceIn(-0.5f, 0.5f)
                            motion.yawVel = ((-delta.x / dtms) * 1000f * DRAG_YAW).coerceIn(-7f, 7f)
                            motion.pitchVel = ((-delta.y / dtms) * 1000f * DRAG_PITCH_SIDE).coerceIn(-3f, 3f)
                            change.consume()
                        } else {
                            val next = (motion.pitch - delta.y * DRAG_PITCH).coerceIn(-0.5f, 0.5f)
                            val moved = next != motion.pitch
                            motion.pitch = next
                            if (moved) {
                                motion.pitchVel = ((-delta.y / dtms) * 1000f * DRAG_PITCH).coerceIn(-3f, 3f)
                                change.consume()
                            }
                            // 俯仰已经到顶/到底就不吃事件了，剩下的竖直距离交还给页面滚动
                        }
                    }
                    motion.dragging = false
                }
            },
    ) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val cardSize = (maxHeight * CARD_FACTOR).coerceAtLeast(26.dp)
        val focal = heightPx * 2.35f
        val zAmp = heightPx * 0.86f
        val xAmp = widthPx * 0.5f
        val yAmp = heightPx * 0.44f
        val focusScale = (heightPx * 0.58f) / with(density) { cardSize.toPx() }

        GalaxyBackdrop(dark = dark, modifier = Modifier.matchParentSize())

        // 流星尾线：画在封面下面，从当前点到轨迹后方一小段，用主色渐变收尾。
        // 入场结束后 p≈1，这里自动不再画任何东西。
        MeteorTrails(
            stars = stars,
            intro = intro,
            motion = motion,
            focal = focal,
            zAmp = zAmp,
            xAmp = xAmp,
            yAmp = yAmp,
            color = accent,
            dark = dark,
            modifier = Modifier.matchParentSize(),
        )

        entries.forEachIndexed { index, entry ->
            val star = stars.getOrNull(index) ?: return@forEachIndexed
            val isFocused = focusIndex == index
            CoverStar(
                entry = entry,
                star = star,
                index = index,
                intro = intro,
                motion = motion,
                focus = focus,
                focused = isFocused,
                playing = nowPlayingId != null &&
                    entry.id == nowPlayingId &&
                    (nowPlayingSource == null || entry.source == nowPlayingSource),
                cardSize = cardSize,
                focal = focal,
                zAmp = zAmp,
                xAmp = xAmp,
                yAmp = yAmp,
                focusScale = focusScale,
                dark = dark,
                requestPx = requestPx,
                modifier = Modifier
                    .align(Alignment.Center)
                    .zIndex(if (isFocused) 100f else index.toFloat()),
                onTap = { tap(index) },
            )
        }

        // 标题浮在星群里（不再占用块外一行），聚焦时让位
        Text(
            text = "最近在听",
            style = MaterialTheme.typography.labelLarge,
            color = if (dark) Color.White.copy(alpha = 0.62f) else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 14.dp, top = 12.dp)
                .graphicsLayer { alpha = 1f - 0.55f * focus.value },
        )

        // 聚焦时才出现的歌名歌手：平时整块画面只有封面
        if (focusIndex in entries.indices) {
            val focusedEntry = entries[focusIndex]
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp)
                    .graphicsLayer { alpha = focus.value },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = focusedEntry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (dark) Color.White else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = focusedEntry.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (dark) Color.White.copy(alpha = 0.65f) else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** 入场阶段的流星尾线。只读入场进度，所以平时（p=1）这块画布什么都不做。 */
@Composable
private fun MeteorTrails(
    stars: List<Star>,
    intro: Animatable<Float, AnimationVector1D>,
    motion: GalaxyMotion,
    focal: Float,
    zAmp: Float,
    xAmp: Float,
    yAmp: Float,
    color: Color,
    dark: Boolean,
    modifier: Modifier,
) {
    val bufHead = remember { FloatArray(6) }
    val bufTail = remember { FloatArray(6) }
    Canvas(modifier) {
        val g = intro.value
        if (g >= 0.999f) return@Canvas
        val baseAlpha = if (dark) 0.55f else 0.42f
        val strokeWidth = 1.6.dp.toPx()
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        for (index in stars.indices) {
            val star = stars[index]
            val p = cardIntro(index, g)
            if (p <= 0.03f || p >= 0.985f) continue
            val fade = (1f - p) * baseAlpha
            if (fade <= 0.01f) continue
            projectMeteor(star, index, p, motion.yaw, motion.pitch, focal, zAmp, xAmp, yAmp, bufHead)
            projectMeteor(
                star, index, (p - 0.09f).coerceAtLeast(0f),
                motion.yaw, motion.pitch, focal, zAmp, xAmp, yAmp, bufTail,
            )
            val head = Offset(cx + bufHead[0], cy + bufHead[1])
            val tail = Offset(cx + bufTail[0], cy + bufTail[1])
            if ((head - tail).getDistance() < 2f) continue
            drawLine(
                brush = Brush.linearGradient(
                    colors = listOf(Color.Transparent, color.copy(alpha = fade)),
                    start = tail,
                    end = head,
                ),
                start = tail,
                end = head,
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }
    }
}

/** 一张封面：位置、大小、朝向全部在 graphicsLayer 里按当前角度和入场进度算，不参与组合。 */
@Composable
private fun CoverStar(
    entry: CoverWallEntry,
    star: Star,
    index: Int,
    intro: Animatable<Float, AnimationVector1D>,
    motion: GalaxyMotion,
    focus: Animatable<Float, AnimationVector1D>,
    focused: Boolean,
    playing: Boolean,
    cardSize: Dp,
    focal: Float,
    zAmp: Float,
    xAmp: Float,
    yAmp: Float,
    focusScale: Float,
    dark: Boolean,
    requestPx: Int,
    modifier: Modifier,
    onTap: () -> Unit,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(Radius.Thumb)
    // 固定请求尺寸：卡片平时只有三十 dp，但聚焦时会放大好几倍，按布局尺寸取图会糊
    val request = remember(entry.cover, requestPx) {
        if (entry.cover.isBlank()) {
            null
        } else {
            coil.request.ImageRequest.Builder(context)
                .data(entry.cover)
                .size(requestPx, requestPx)
                .crossfade(false)
                .build()
        }
    }
    val buf = remember { FloatArray(6) }
    val marking = MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier
            .size(cardSize)
            .graphicsLayer {
                val fv = if (focused) focus.value else 0f
                val p = cardIntro(index, intro.value)
                projectMeteor(star, index, p, motion.yaw, motion.pitch, focal, zAmp, xAmp, yAmp, buf)
                var px = buf[0]
                var py = buf[1]
                var sc = buf[2] * star.size
                val ease = buf[3]
                val rx = buf[4]
                val ry = buf[5]
                var rotY = star.tiltY + rx * 8f
                var rotX = star.tiltX - ry * 6f
                val depth = ((sc - 0.6f) / 1.1f).coerceIn(0f, 1f)
                // 浅色底上半透明会「发白」，远处的底子抬高一点才不至于糊成一片
                var alphaValue = if (dark) 0.34f + 0.66f * depth else 0.52f + 0.48f * depth
                if (ease < 1f) {
                    // 入场：先淡入，再从 70% 大小长到 100%
                    alphaValue *= (p / 0.32f).coerceIn(0f, 1f)
                    sc *= 0.70f + 0.30f * ease
                }
                if (focused && fv > 0f) {
                    // 飞到正前方：位置归零、朝向拉正、放大到画面里最大的一张
                    px *= (1f - fv)
                    py *= (1f - fv)
                    sc += (focusScale - sc) * fv
                    rotY *= (1f - fv)
                    rotX *= (1f - fv)
                    alphaValue += (1f - alphaValue) * fv
                } else if (fv > 0f) {
                    // 其它星稍微退后一点，画面焦点只在中间那张
                    alphaValue *= 1f - 0.45f * focus.value
                }
                translationX = px
                translationY = py
                scaleX = sc
                scaleY = sc
                rotationY = rotY
                rotationX = rotX
                alpha = alphaValue
                cameraDistance = 18f * density
            }
            .clip(shape)
            .border(
                width = 0.6.dp,
                color = if (dark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.10f),
                shape = shape,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (request != null) {
            FadingImage(model = request, modifier = Modifier.fillMaxSize())
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (dark) Color(0xFF1B1830) else Color(0xFFDCD6EE)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = entry.name.take(1).ifBlank { "♪" },
                    style = MaterialTheme.typography.titleSmall,
                    color = if (dark) Color.White.copy(alpha = 0.6f) else Color(0xFF5B5470),
                )
            }
        }

        // 正在播放的那张：一圈主色描边 + 左下角一个小方块，远远也能认出来
        if (playing) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .border(1.6.dp, marking, shape),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(3.dp)
                    .size(cardSize * 0.12f)
                    .clip(RoundedCornerShape(Radius.Control))
                    .background(marking),
            )
        }
    }
}

/** 背景：主题跟随的星云底 + 一层静态星点（不闪，闪会抢封面）。 */
@Composable
private fun GalaxyBackdrop(dark: Boolean, modifier: Modifier) {
    val dots = remember {
        List(64) { i ->
            val rnd = Random((i * 7919 + 13).toLong())
            Triple(rnd.nextFloat(), rnd.nextFloat(), 0.5f + rnd.nextFloat() * 1.1f)
        }
    }
    val bg = if (dark) {
        listOf(Color(0xFF07060C), Color(0xFF0F0C1C), Color(0xFF08070E))
    } else {
        listOf(Color(0xFFF7F4FD), Color(0xFFE9E4F6), Color(0xFFF9F7FE))
    }
    val glowA = if (dark) Color(0xFF6B4CC0) else Color(0xFF9C7FE0)
    val glowB = if (dark) Color(0xFF2E5E9E) else Color(0xFF7FA6DC)
    val dotColor = if (dark) Color.White else Color(0xFF4A4460)
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(bg))
        val a = Offset(size.width * 0.24f, size.height * 0.30f)
        val aRadius = size.minDimension * 0.9f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(glowA.copy(alpha = if (dark) 0.30f else 0.16f), Color.Transparent),
                center = a,
                radius = aRadius,
            ),
            radius = aRadius,
            center = a,
        )
        val b = Offset(size.width * 0.80f, size.height * 0.72f)
        val bRadius = size.minDimension * 0.8f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(glowB.copy(alpha = if (dark) 0.22f else 0.14f), Color.Transparent),
                center = b,
                radius = bRadius,
            ),
            radius = bRadius,
            center = b,
        )
        dots.forEach { (fx, fy, r) ->
            drawCircle(
                color = dotColor.copy(alpha = if (dark) 0.55f * r else 0.30f * r),
                radius = r * 1.1f,
                center = Offset(fx * size.width, fy * size.height),
            )
        }
    }
}
