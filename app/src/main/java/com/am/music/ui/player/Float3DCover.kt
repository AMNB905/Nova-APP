package com.am.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.am.music.ui.theme.Radius

/**
 * 播放页的 3D 封面。
 *
 * 移植自 3D-Float-for-iOS 的空间场景思路：前景 / 主体 / 高光分别放在不同的视觉深度上，
 * 由手机姿态（[tilt]）驱动反向位移，转动时就能「看进去」一层，而不是一张纸片在转。
 *
 * 和原版的差别只有一处：那边是整块面板带控件旋转，这里只有封面本身转，
 * 标题和操作栏留在平面上——字跟着转看起来会晕，读起来也费劲。
 *
 * @param breath 0..1 的呼吸相位，播放时让卡片有极缓的自转，静止时也有气息
 * @param dragFraction 左右换歌的拖动量（-1.2..1.2），叠一点倾斜当作「被推着走」
 */
@Composable
internal fun Float3DCover(
    tilt: Float3DTilt,
    breath: Float,
    dragFraction: Float,
    modifier: Modifier = Modifier,
    size: Dp = 260.dp,
    shape: Shape = RoundedCornerShape(Radius.Control),
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current.density
    // 姿态占大头，呼吸只加零点几度：手不动的时候卡片几乎静止，凑近看才发现它在呼吸
    val rotationY = tilt.y * 5.0f - dragFraction * 8f + (breath - 0.5f) * 1.6f
    val rotationX = -tilt.x * 4.0f + (breath - 0.5f) * 1.1f

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                this.rotationX = rotationX
                this.rotationY = rotationY
                // 相机距离决定透视强度：太近成鱼眼，太远看着像平面斜切。
                // 80dp 是拿 260dp 的卡片试出来的——5° 左右能看到两侧厚薄差，又不至于变形。
                cameraDistance = 80.dp.toPx()
            },
    ) {
        // 深层：同一张封面放大 + 模糊，位移和主图反着来，看起来是「封面向里凹进去一层」
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(shape)
                .graphicsLayer {
                    scaleX = 1.18f
                    scaleY = 1.18f
                    translationX = -tilt.y * 7.dp.toPx() - dragFraction * 10.dp.toPx()
                    translationY = tilt.x * 6.dp.toPx()
                    alpha = 0.55f
                },
        ) {
            Box(Modifier.matchParentSize().blur(18.dp)) { content() }
        }

        // 主体：真正的那张封面
        Box(modifier = Modifier.matchParentSize().clip(shape)) { content() }

        // 前层：一道斜向高光，随视角扫过封面上沿，像有一层玻璃压在上面
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(shape)
                .graphicsLayer { translationX = tilt.y * 9.dp.toPx() }
                .background(
                    Brush.linearGradient(
                        0f to Color.White.copy(alpha = 0.16f + 0.06f * breath),
                        0.42f to Color.White.copy(alpha = 0.02f),
                        1f to Color.Transparent,
                    ),
                ),
        )

        // 边框：只留一根极细的亮边，倾斜时勾出卡片的厚度
        Box(
            modifier = Modifier
                .matchParentSize()
                .border(1.dp, Color.White.copy(alpha = 0.14f), shape),
        )
    }
}

