package com.am.music.ui.social

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.am.music.ui.components.FadingImage
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.random.Random

/**
 * 个人主页「最近在听」的三维星群封面墙（0.8.9）。
 *
 * 为什么不做成一圈圆环：圆环只能左右转，转到侧面就只剩一条窄边；
 * 这里把每张封面当成一颗「各自漂浮的星」，给它们独立的三维坐标和朝向，
 * 整团一起缓慢自转，近大远小、远的淡。想换排布时不必改代码——
 * [CoverWallStyle] 三套配点算法（星云团 / 穿行星河 / 银道带）在主页设置里切换。
 *
 * 三条硬约束：
 * 1. 只用 Compose 自带的 graphicsLayer 做透视，不引第三方 3D 库（构建保持 --offline）；
 * 2. 每帧只改 layer，不改组合——角度存在 state 里、只在 graphicsLayer 块里读，
 *    这样自转不会触发 18 张卡片重组；
 * 3. 手指横拖转水平、竖拖改俯仰，到顶到底后不再吃事件，页面还能正常往下滚。
 */
enum class CoverWallStyle(val key: String, val label: String) {
    Nebula("nebula", "星云团"),
    Void("void", "穿行星河"),
    Stream("stream", "银道带"),
    ;

    companion object {
        fun of(key: String?): CoverWallStyle = entries.firstOrNull { it.key == key } ?: Nebula
    }
}

/** 封面墙的一格。只带展示要用的字段，播放索引由调用方自己换算。 */
data class CoverWallEntry(
    val id: String,
    val name: String,
    val artist: String,
    val cover: String,
    val source: String = "",
)

/**
 * 封面墙样式：本地偏好（不是账号字段）。
 *
 * 为什么存本地：后端 profile 里没有这个字段，加字段要一起改 Go 服务和同步逻辑；
 * 而「我的主页长什么样」当前只影响本机观感，先按本地偏好落地，改样式立刻全站生效。
 */
object CoverWallPrefs {
    private const val FILE = "profile_wall"
    private const val KEY = "style"

    private val state = MutableStateFlow(CoverWallStyle.Nebula)
    private var loaded = false

    fun styleFlow(context: Context): StateFlow<CoverWallStyle> {
        ensure(context)
        return state
    }

    fun set(context: Context, style: CoverWallStyle) {
        ensure(context)
        if (state.value == style) return
        state.value = style
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putString(KEY, style.key).apply()
    }

    private fun ensure(context: Context) {
        if (loaded) return
        loaded = true
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        state.value = CoverWallStyle.of(prefs.getString(KEY, null))
    }
}

/** 一颗封面星：单位空间坐标（x/y/z ∈ 约 ±1）+ 自身朝向 + 相对大小。 */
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
    var pitch by mutableStateOf(0.10f)
    var yawVel = 0f
    var pitchVel = 0f
    var dragging = false
}

private const val TWO_PI = 6.2831855f

// 拖动灵敏度（弧度/像素）。原来 0.010 太滑，手指一动星群就飞出去；这里降到约三分之一。
// 取负号在调用处处理：往右拖画面就往右走，才叫跟手。
private const val DRAG_YAW = 0.0034f
private const val DRAG_PITCH = 0.0026f
private const val DRAG_PITCH_SIDE = 0.0016f

/**
 * 每种排布自己的「体格」：卡片基准大小、初始俯仰、自转速度。
 *
 * 三种样式如果只换配点、尺寸和视角都一样，看上去会像同一团东西转了转角度——
 * 所以连卡片大小、俯角、转速一起换，才能一眼看出是三种不同的摆法。
 */
private class StyleShape(
    val cardFactor: Float,
    val startPitch: Float,
    val turnSeconds: Float,
)

private fun shapeOf(style: CoverWallStyle): StyleShape = when (style) {
    // 星云团：小卡片铺满整个球，略微俯看
    CoverWallStyle.Nebula -> StyleShape(cardFactor = 0.115f, startPitch = 0.12f, turnSeconds = 22f)
    // 穿行星河：卡片最小，但透视把它们放大到贴脸，正对着镜头看进走廊
    CoverWallStyle.Void -> StyleShape(cardFactor = 0.095f, startPitch = 0.02f, turnSeconds = 30f)
    // 银道带：卡片最大，俯角最高（负值＝从上往下看），像一张斜放的唱片
    CoverWallStyle.Stream -> StyleShape(cardFactor = 0.130f, startPitch = -0.26f, turnSeconds = 18f)
}

/**
 * 三套配点。都用固定种子，保证同一份列表每次进页面的星位一样（不会「每次刷新星星乱跳」）。
 */
private fun starsFor(style: CoverWallStyle, count: Int): List<Star> {
    if (count <= 0) return emptyList()
    val rnd = Random(20261213)
    fun jitter(span: Float) = (rnd.nextFloat() * 2f - 1f) * span
    val stars = ArrayList<Star>(count)
    when (style) {
        // 星云团：斐波那契球面方向（均匀、不结团）+ 连续随机半径，投影后中间自然更密。
        CoverWallStyle.Nebula -> for (i in 0 until count) {
            val t = (i + 0.5f) / count
            val y0 = 1f - 2f * t
            val r = sqrt((1f - y0 * y0).coerceAtLeast(0f))
            val theta = 2.399963f * i
            val radius = 0.38f + 0.62f * rnd.nextFloat().pow(0.8f)
            stars += Star(
                x = cos(theta) * r * radius * 1.42f + jitter(0.06f),
                y = y0 * radius * 0.92f + jitter(0.06f),
                z = sin(theta) * r * radius * 1.12f + jitter(0.06f),
                tiltX = jitter(8f),
                tiltY = jitter(15f),
                size = 0.84f + rnd.nextFloat() * 0.30f,
            )
        }
        // 穿行星河：一条走廊。半径几乎不变，靠透视把远处收进中心、近处甩到画面外，
        // 所以它转起来的感觉是「往里穿」，不是「围着一团转」。
        CoverWallStyle.Void -> for (i in 0 until count) {
            val t = if (count == 1) 0f else i.toFloat() / (count - 1)
            val angle = 2.399963f * i + 0.7f
            val ring = 0.92f * (0.82f + 0.18f * (i % 3))
            stars += Star(
                x = cos(angle) * ring * 1.12f + jitter(0.04f),
                y = sin(angle) * ring * 0.88f + jitter(0.04f),
                z = 1.55f - t * 3.15f,
                tiltX = jitter(6f),
                tiltY = jitter(22f),
                size = 0.92f + rnd.nextFloat() * 0.16f,
            )
        }
        // 银道带：一张斜放的唱片。两圈同心、均匀分布的环（内 6 张、外圈其余），
        // 卡面还顺着环切向微微侧过去，所以它看起来是「一圈一圈转的盘子」，
        // 而不是又一团随机散点——这是三种排布里最容易一眼分辨的一套。
        CoverWallStyle.Stream -> {
            val innerCount = if (count >= 8) 6 else 0
            for (i in 0 until count) {
                if (i < innerCount) {
                    val angle = (i + 0.5f) * TWO_PI / innerCount
                    val radius = 0.42f * (1f + jitter(0.05f))
                    stars += Star(
                        x = cos(angle) * radius * 0.92f,
                        y = sin(angle) * radius * 0.60f,
                        z = jitter(0.22f),
                        tiltX = jitter(5f),
                        tiltY = sin(angle) * 22f,
                        size = 0.92f + rnd.nextFloat() * 0.16f,
                    )
                } else {
                    val k = i - innerCount
                    val outerCount = count - innerCount
                    val angle = (k + 0.5f) * TWO_PI / outerCount
                    val radius = 0.93f * (1f + jitter(0.05f))
                    stars += Star(
                        x = cos(angle) * radius * 0.92f,
                        y = sin(angle) * radius * 0.60f,
                        z = jitter(0.22f),
                        tiltX = jitter(5f),
                        tiltY = sin(angle) * 28f,
                        size = 0.92f + rnd.nextFloat() * 0.16f,
                    )
                }
            }
        }
    }
    // 远的先画、近的后画：没有真正的深度缓冲，用绘制顺序顶一下遮挡关系。
    return stars.sortedBy { it.z }
}

/**
 * 「最近在听」三维星群。
 *
 * @param entries 主页上最多取前 18 张（再多小屏会互相糊住）；全屏页可以给更多
 * @param height 传 null 表示撑满父容器（全屏页用）
 * @param nowPlayingId / nowPlayingSource 正在播放的那首歌，匹配到的封面加一圈标记
 * @param onOpenAll 非空时右上角出现「全部」，点了看完整的一整面墙
 * @param onPlay 点中某张、且它已经飞到正前方时回调，参数是 entries 的下标
 */
@Composable
fun CoverWall(
    entries: List<CoverWallEntry>,
    modifier: Modifier = Modifier,
    height: Dp? = 320.dp,
    title: String = "最近在听",
    topInset: Dp = 0.dp,
    nowPlayingId: String? = null,
    nowPlayingSource: String? = null,
    onOpenAll: (() -> Unit)? = null,
    onPlay: (Int) -> Unit = {},
) {
    if (entries.isEmpty()) return

    val context = LocalContext.current
    val style by CoverWallPrefs.styleFlow(context).collectAsStateWithLifecycle()
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val shape = remember(style) { shapeOf(style) }
    val motion = remember(style) {
        GalaxyMotion().also { it.pitch = shape.startPitch }
    }
    val stars = remember(style, entries.size) { starsFor(style, entries.size) }
    var focusIndex by remember { mutableIntStateOf(-1) }
    val focus = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var focusJob by remember { mutableStateOf<Job?>(null) }
    // 全屏页卡片多，按张数降一档取图尺寸，别把几十张 420px 全塞进内存
    val requestPx = if (entries.size > 22) 320 else 420

    // 自转 + 松手惯性。只在页面可见时跑，退到后台就停，别在白烧 CPU。
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(motion, shape) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = 0L
            while (true) {
                withFrameNanos { now ->
                    if (last != 0L) {
                        val dt = ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
                        if (!motion.dragging) {
                            motion.yaw += (TWO_PI / shape.turnSeconds) * dt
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

    fun tap(index: Int) {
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
            .then(if (height != null) Modifier.fillMaxWidth().height(height) else Modifier.fillMaxSize())
            .clip(RoundedCornerShape(Radius.Card))
            .pointerInput(style) {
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
        val cardSize = (maxHeight * shape.cardFactor).coerceAtLeast(28.dp)
        val focal = heightPx * 2.35f
        val zAmp = heightPx * 0.86f
        val xAmp = widthPx * 0.5f
        val yAmp = heightPx * 0.44f
        val focusScale = (heightPx * 0.58f) / with(density) { cardSize.toPx() }

        GalaxyBackdrop(dark = dark, modifier = Modifier.matchParentSize())

        entries.forEachIndexed { index, entry ->
            val star = stars.getOrNull(index) ?: return@forEachIndexed
            val isFocused = focusIndex == index
            CoverStar(
                entry = entry,
                star = star,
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
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = if (dark) Color.White.copy(alpha = 0.62f) else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 14.dp, top = 12.dp + topInset)
                .graphicsLayer { alpha = 1f - 0.55f * focus.value },
        )

        if (onOpenAll != null) {
            Text(
                text = "全部",
                style = MaterialTheme.typography.labelLarge,
                color = if (dark) Color.White.copy(alpha = 0.72f) else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 14.dp, top = 12.dp + topInset)
                    .clip(RoundedCornerShape(Radius.Sheet))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onOpenAll,
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .graphicsLayer { alpha = 1f - 0.55f * focus.value },
            )
        }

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

/** 一张封面：位置、大小、朝向全部在 graphicsLayer 里按当前角度算，不参与组合。 */
@Composable
private fun CoverStar(
    entry: CoverWallEntry,
    star: Star,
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
    // 固定请求尺寸：卡片平时只有三四十 dp，但聚焦时会放大好几倍，按布局尺寸取图会糊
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
    val marking = MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier
            .size(cardSize)
            .graphicsLayer {
                val fv = if (focused) focus.value else 0f
                val cy = cos(motion.yaw)
                val sy = sin(motion.yaw)
                val cp = cos(motion.pitch)
                val sp = sin(motion.pitch)
                // 绕 Y 轴转
                val rx = star.x * cy - star.z * sy
                val rz = star.x * sy + star.z * cy
                // 再绕 X 轴转
                val ry = star.y * cp - rz * sp
                val rz2 = star.y * sp + rz * cp
                // 透视：z 越大越靠近镜头
                val scale = focal / (focal - rz2 * zAmp).coerceAtLeast(focal * 0.3f)
                var px = rx * xAmp * scale
                var py = ry * yAmp * scale
                var sc = scale * star.size
                var rotY = star.tiltY + rx * 8f
                var rotX = star.tiltX - ry * 6f
                val depth = ((scale - 0.6f) / 1.1f).coerceIn(0f, 1f)
                // 浅色底上半透明会「发白」，远处的底子抬高一点才不至于糊成一片
                var alphaValue = if (dark) 0.34f + 0.66f * depth else 0.52f + 0.48f * depth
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

/** 主页设置里的样式缩略图：同一套配点、小尺寸、不加载真封面（用主题色块代替）。 */
@Composable
fun CoverWallPreview(
    style: CoverWallStyle,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(Radius.Thumb)
    val previewStars = remember(style) { starsFor(style, 11) }
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp)
                .clip(shape)
                .background(if (dark) Color(0xFF0B0914) else Color(0xFFF2EEFB))
                .border(
                    width = if (selected) 1.5.dp else 0.6.dp,
                    color = if (selected) accent else MaterialTheme.colorScheme.outline.copy(alpha = 0.7f),
                    shape = shape,
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                ),
        ) {
            Canvas(Modifier.matchParentSize()) {
                val stars = previewStars
                val yaw = 0.7f
                // 缩略图用这套排布自己的俯角，否则银道带会被看成一条线
                val pitch = shapeOf(style).startPitch
                val focal = size.height * 2.2f
                val zAmp = size.height * 0.8f
                val cy = cos(yaw)
                val sy = sin(yaw)
                val cp = cos(pitch)
                val sp = sin(pitch)
                stars.forEachIndexed { index, star ->
                    val rx = star.x * cy - star.z * sy
                    val rz = star.x * sy + star.z * cy
                    val ry = star.y * cp - rz * sp
                    val rz2 = star.y * sp + rz * cp
                    val scale = focal / (focal - rz2 * zAmp).coerceAtLeast(focal * 0.3f)
                    val centerX = size.width * 0.5f + rx * size.width * 0.42f * scale
                    val centerY = size.height * 0.52f + ry * size.height * 0.40f * scale
                    val side = size.height * 0.28f * star.size * scale
                    val alpha = (0.35f + 0.55f * (scale - 0.6f).coerceIn(0f, 1f)).coerceIn(0.25f, 0.95f)
                    drawRoundRect(
                        color = PREVIEW_TINTS[index % PREVIEW_TINTS.size].copy(alpha = alpha),
                        topLeft = Offset(centerX - side / 2f, centerY - side / 2f),
                        size = Size(side, side),
                        cornerRadius = CornerRadius(side * 0.08f),
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = style.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val PREVIEW_TINTS = listOf(
    Color(0xFF8E7CC3),
    Color(0xFF5B8DD6),
    Color(0xFFC77BA8),
    Color(0xFF6FB3A8),
    Color(0xFFD1A15E),
    Color(0xFF7D8CB8),
)

/**
 * 整面墙：主页里放不下的时候点「全部」进来的全屏页。
 *
 * 用 Dialog 而不是塞进主页的滚动列：一整屏的星群本来就不该被父级滚动抢手势，
 * Dialog 自带独立窗口，拖动、点击都只落在星群上。
 */
@Composable
fun CoverWallFullDialog(
    entries: List<CoverWallEntry>,
    nowPlayingId: String?,
    nowPlayingSource: String?,
    onPlay: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    if (entries.isEmpty()) return
    val topInset = statusBarTopPadding()
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(Modifier.fillMaxSize()) {
            CoverWall(
                entries = entries,
                height = null,
                title = "最近在听 · ${entries.size} 首",
                topInset = topInset,
                nowPlayingId = nowPlayingId,
                nowPlayingSource = nowPlayingSource,
                onPlay = onPlay,
            )
            Text(
                text = "关闭",
                style = MaterialTheme.typography.labelLarge,
                color = if (dark) Color.White.copy(alpha = 0.86f) else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 14.dp, top = 12.dp + topInset)
                    .clip(RoundedCornerShape(Radius.Sheet))
                    .background(
                        if (dark) Color.White.copy(alpha = 0.10f)
                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}
