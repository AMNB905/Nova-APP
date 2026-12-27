package com.am.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius
import com.am.music.ui.theme.pressFeedback
import kotlin.math.roundToInt

/** 底部浮岛里的一个格子。 */
data class FloatingTabSpec(
    val icon: ImageVector,
    val label: String,
)

/**
 * 液态玻璃胶囊：半透明磨砂底 + 顶部高光边 + 柔和投影。
 *
 * 底栏与小播放器共用这一层材质：深色主题下是透出底下内容的烟灰玻璃，
 * 浅色主题下是带一点灰度的白玻璃；边缘上亮下暗，像一块有厚度的玻璃片。
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val top = if (dark) Color(0xFF3C3E46).copy(alpha = 0.74f) else Color.White.copy(alpha = 0.80f)
    val middle = if (dark) Color(0xFF26272D).copy(alpha = 0.74f) else Color(0xFFF8F8FA).copy(alpha = 0.78f)
    val bottom = if (dark) Color(0xFF17181C).copy(alpha = 0.80f) else Color(0xFFE8E8EC).copy(alpha = 0.80f)
    val rimTop = if (dark) Color.White.copy(alpha = 0.32f) else Color.White.copy(alpha = 0.96f)
    val rimBottom = if (dark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.09f)
    val sheen = if (dark) 0.12f else 0.32f
    Box(
        modifier = modifier
            .shadow(
                elevation = 12.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.24f),
                spotColor = Color.Black.copy(alpha = 0.24f),
            )
            .clip(shape)
            .background(Brush.verticalGradient(listOf(top, middle, bottom)), shape)
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(listOf(rimTop, Color.White.copy(alpha = 0.12f), rimBottom)),
                shape = shape,
            ),
        content = {
            // 顶部一层镜面反光：只压在上半截，往下快速收干净
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.White.copy(alpha = sheen),
                            0.42f to Color.White.copy(alpha = sheen * 0.12f),
                            1f to Color.Transparent,
                        ),
                        shape,
                    ),
            )
            content()
        },
    )
}

/**
 * 浮岛的兼容外壳：现在统一使用液态玻璃材质。
 */
@Composable
fun FloatingIsland(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Radius.Sheet),
    content: @Composable () -> Unit,
) {
    LiquidGlassSurface(modifier = modifier, shape = shape) { content() }
}

/**
 * 浮岛式底部导航：一颗离底边、左右留白的液态玻璃胶囊，内容可以从它下面滚过去。
 *
 * 5 个格子平分宽度，图标在上文字在下；选中项背后有一枚会滑动的玻璃透镜。
 */
@Composable
fun FloatingTabBar(
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    items: List<FloatingTabSpec>,
    modifier: Modifier = Modifier,
) {
    LiquidGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp),
        shape = RoundedCornerShape(percent = 50),
    ) {
        FloatingTabBarContent(
            selectedIndex = selectedIndex,
            onTabSelected = onTabSelected,
            items = items,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * 五格导航的内容本体（不含外面的玻璃壳）。
 */
@Composable
fun FloatingTabBarContent(
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    items: List<FloatingTabSpec>,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        // 选中格背后那枚会滑动的透镜：换 tab 时从一格滑到另一格（弹簧，带一点过冲）
        TabGlowIndicator(selectedIndex = selectedIndex, count = items.size)

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, item ->
                TabCell(onClick = { onTabSelected(index) }) {
                    TabContent(item = item, selected = index == selectedIndex)
                }
            }
        }
    }
}

/**
 * 选中透镜：主色玻璃胶囊，位置走弹簧动画，所以中间的格子是被「路过」的。
 */
@Composable
private fun TabGlowIndicator(selectedIndex: Int, count: Int) {
    if (count <= 0) return
    val position by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = Motion.travel(),
        label = "tabLensPos",
    )
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val cellWidth = maxWidth / count
        val density = LocalDensity.current
        val pillWidth = (cellWidth - 8.dp).coerceAtLeast(0.dp)
        val accent = MaterialTheme.colorScheme.primary
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = with(density) { (cellWidth * position + 4.dp).roundToPx() },
                        y = with(density) { 4.dp.roundToPx() },
                    )
                }
                .width(pillWidth)
                .height(48.dp)
                .shadow(2.dp, CircleShape, clip = false)
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        listOf(accent.copy(alpha = 0.30f), accent.copy(alpha = 0.16f)),
                    ),
                )
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.34f), accent.copy(alpha = 0.10f)),
                    ),
                    shape = CircleShape,
                ),
        )
    }
}

@Composable
private fun TabContent(item: FloatingTabSpec, selected: Boolean) {
    // 选中的格子图标轻弹一下：像被拨了一下的玻璃键
    val emphasis by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 520f),
        label = "tabEmphasis",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
        },
        animationSpec = tween(Motion.EXIT),
        label = "tabColor",
    )
    Icon(
        imageVector = item.icon,
        contentDescription = null,
        modifier = Modifier
            .size(22.dp)
            .graphicsLayer {
                val s = 0.94f + 0.06f * emphasis
                scaleX = s
                scaleY = s
                translationY = -1f * emphasis
            },
        tint = contentColor,
    )
    Spacer(Modifier.height(2.dp))
    Text(
        text = item.label,
        style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 11.sp,
            lineHeight = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        ),
        color = contentColor,
    )
}

@Composable
private fun RowScope.TabCell(
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .clip(CircleShape)
            .pressFeedback(scale = 0.92f, haptic = true)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        content()
    }
}