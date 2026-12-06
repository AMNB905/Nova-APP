package com.am.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * 落雪与积雪——全部纯代码绘制（Canvas），不引入任何图片、Lottie 或动画资源。
 *
 * 开关来自自家更新清单 update.json 根部的 `snow` 字段（App 启动拉一次 + 半小时轮询，
 * 断网沿用上次取值）：后台把字段一改，在网设备最迟半小时内陆续生效。
 *
 *  · [SnowfallOverlay]：整屏飘雪，叠在页面之上但不挂任何 pointerInput，触控原样穿透；
 *  · [SnowCap]：静态积雪，沿容器顶边堆一排深浅不一的白色鼓包，只在进组合时随机一次，
 *    不参与每帧动画，开销可以忽略。
 */

/** 所有弹窗窗口共用的有效飘雪状态，由 App 根节点提供。 */
val LocalSnowfallEnabled = staticCompositionLocalOf { false }
val LocalSnowCapsEnabled = staticCompositionLocalOf { false }

@Composable
fun WindowSnowfall(modifier: Modifier = Modifier) {
    SnowfallOverlay(enabled = LocalSnowfallEnabled.current, modifier = modifier)
}

@Composable
fun SnowfallSlot(content: @Composable () -> Unit) {
    Box {
        content()
        WindowSnowfall(Modifier.matchParentSize())
    }
}

@Composable
fun SnowfallLayer(content: @Composable BoxScope.() -> Unit) {
    Box {
        content()
        SnowCap(
            enabled = LocalSnowCapsEnabled.current,
            modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter),
        )
        WindowSnowfall(Modifier.matchParentSize())
    }
}

@Composable
fun SnowfallMenuLayer(content: @Composable ColumnScope.() -> Unit) {
    Box {
        Column(content = content)
        SnowCap(
            enabled = LocalSnowCapsEnabled.current,
            modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter),
        )
        WindowSnowfall(Modifier.matchParentSize())
    }
}

@Composable
fun SnowfallDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable BoxScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        SnowfallLayer(content)
    }
}

/** 飘雪数量：小而密的圆点，多层透明度做出远近感；再多就开始抢内容的风头了。 */
private const val SNOW_COUNT = 64

/** 一片雪花：初始位置与运动参数进组合时随机一次，之后每帧只按时钟推进。 */
private data class Snowflake(
    val x: Float,        // 归一化横向起点 0..1
    val y: Float,        // 归一化纵向起点 0..1
    val speed: Float,    // 纵向速度（屏/秒）：0.05~0.13，约 8~20 秒落一屏
    val radiusDp: Float, // 雪点半径：1.6~4.4dp
    val drift: Float,    // 横向正弦摆幅（屏宽占比）
    val swing: Float,    // 摆动频率（弧度/秒）
    val phase: Float,    // 初始相位：错开各片的摆动节奏
    val alpha: Float,    // 透明度：远的小而淡、近的大而实
)

/**
 * 整屏落雪。调用方给满屏尺寸即可；不挡触摸、不感知内容，播放页等沉浸场景
 * 由调用方按路由决定是否挂载。
 */
@Composable
fun SnowfallOverlay(
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!enabled) return
    val flakes = remember {
        List(SNOW_COUNT) {
            Snowflake(
                x = Random.nextFloat(),
                y = Random.nextFloat(),
                speed = 0.05f + Random.nextFloat() * 0.08f,
                radiusDp = 1.6f + Random.nextFloat() * 2.8f,
                drift = 0.010f + Random.nextFloat() * 0.022f,
                swing = 0.7f + Random.nextFloat() * 0.9f,
                phase = Random.nextFloat() * (2f * PI).toFloat(),
                alpha = 0.30f + Random.nextFloat() * 0.45f,
            )
        }
    }
    // 每帧推进一次时钟；全 App 只有这一张 Canvas 读它，重排范围极小
    val elapsed by produceState(0L) {
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { value = (it - start) / 1_000_000L }
        }
    }
    Canvas(modifier) {
        val t = elapsed / 1000f
        val w = size.width
        val h = size.height
        flakes.forEach { f ->
            // 纵向：起点上方一点落起，出底边后回卷到顶部，循环不断；
            // 横向：在起点附近正弦摆动，摆出「被风托着」的弧线。
            val y = ((f.y + f.speed * t) % 1f) * (h + h * 0.12f) - h * 0.06f
            val x = (f.x + f.drift * sin(f.phase + f.swing * t))
                .let { if (it < 0f) it + 1f else it } % 1f * w
            val radius = f.radiusDp.dp.toPx()
            // 深色轮廓把白雪从浅色页面和亮色封面里分出来；白色内芯在暗色区域仍清楚。
            drawCircle(
                color = Color.Black.copy(alpha = f.alpha * 0.42f),
                radius = radius + 1.1.dp.toPx(),
                center = Offset(x, y),
            )
            drawCircle(
                color = Color.White.copy(alpha = f.alpha),
                radius = radius,
                center = Offset(x, y),
            )
        }
    }
}

/**
 * 顶边积雪：沿容器顶边画一排深深浅浅的白色鼓包，两层叠加做出雪堆的厚薄层次。
 *
 * [cornerClip] 传容器自己的圆角形状：积雪被裁进同一轮廓，贴着圆角收口，
 * 不会在胶囊两端支棱出来；矩形顶边（如播放页）传 null 即可。
 *
 * 静态绘制：随机起伏只在进组合时定一次，之后不重画，适合叠在任何容器顶上。
 */
@Composable
fun SnowCap(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    depth: Dp = 8.dp,
    cornerClip: Shape? = null,
) {
    if (!enabled) return
    // 主层 9 个鼓包、副层 6 个小鼓包；副层只铺左侧一段，让雪看起来不是均匀的一条
    val bumps = remember { List(9) { 0.45f + Random.nextFloat() * 0.65f } }
    val sub = remember { List(6) { 0.35f + Random.nextFloat() * 0.5f } }
    val clipped = if (cornerClip != null) modifier.clip(cornerClip) else modifier
    Canvas(clipped.height(depth).fillMaxWidth()) {
        val w = size.width
        val h = size.height

        val main = Path()
        main.moveTo(0f, 0f)
        main.lineTo(w, 0f)
        val n = bumps.size
        for (i in n downTo 1) {
            val x1 = w * i / n
            val x0 = w * (i - 1) / n
            main.quadraticBezierTo((x0 + x1) / 2f, bumps[i - 1] * h, x0, h * 0.38f)
        }
        main.close()
        drawPath(main, Color.White.copy(alpha = 0.92f))
        drawPath(
            main,
            Color.Black.copy(alpha = 0.20f),
            style = Stroke(width = 1.2.dp.toPx()),
        )

        val overlay = Path()
        val span = w * 0.62f
        overlay.moveTo(0f, 0f)
        overlay.lineTo(span, 0f)
        for (i in sub.size downTo 1) {
            val x1 = span * i / sub.size
            val x0 = span * (i - 1) / sub.size
            overlay.quadraticBezierTo((x0 + x1) / 2f, sub[i - 1] * h, x0, h * 0.30f)
        }
        overlay.close()
        drawPath(overlay, Color.White.copy(alpha = 0.5f))
    }
}
