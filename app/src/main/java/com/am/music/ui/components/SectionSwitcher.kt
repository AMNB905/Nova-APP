package com.am.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.ui.theme.pressScale

/** 顶层的两个分区：音乐 / 影视。 */
enum class AppSection(val label: String) {
    Music("音乐"),
    Video("影视"),
}

/** 根布局提供：切换顶层分区（音乐 / 影视）。 */
val LocalSectionSwitch = staticCompositionLocalOf<(AppSection) -> Unit> { {} }

/**
 * Apple 风格分段控制：半透明材质底座 + 一个会滑动的选中胶囊。
 *
 * 遵循 apple-design skill 的要点：
 *  - 点按即响应（pressScale），不等松手才给反馈；
 *  - 选中指示器用弹簧从「当前位置」滑向目标，连续点击可中途反向打断；
 *  - 材质只叠一层，顶部留一条高光边，不做浅色半透明叠浅色；
 *  - 文字用 SemiBold 保证在半透明底上的可读性。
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
    val indicatorOffset by animateDpAsState(
        targetValue = segmentWidth * selectedIndex.coerceIn(0, options.lastIndex),
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 520f),
        label = "pillSegmentOffset",
    )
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
            .padding(outer),
        contentAlignment = Alignment.CenterStart,
    ) {
        // 选中胶囊：位置实时取自当前动画值，因此连续点击可被平滑打断
        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(segmentWidth)
                .height(height)
                .clip(shape)
                .background(indicatorColor),
        )
        Row(modifier = Modifier.height(height), verticalAlignment = Alignment.CenterVertically) {
            options.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                val textColor by animateColorAsState(
                    targetValue = if (selected) selectedTextColor else unselectedTextColor,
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
                            onClick = { if (!selected) onSelect(index) },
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

/**
 * 顶层分区切换：音乐 / 影视。
 * 悬浮感胶囊放在各主页面顶部（内容顶部留白之后），用户自行点击切换，不自动跳转。
 */
@Composable
fun SectionSwitcherRow(
    selected: AppSection,
    modifier: Modifier = Modifier,
) {
    val switch = LocalSectionSwitch.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        PillSegmentedControl(
            options = listOf(AppSection.Music.label, AppSection.Video.label),
            selectedIndex = if (selected == AppSection.Music) 0 else 1,
            onSelect = { index ->
                switch(if (index == 0) AppSection.Music else AppSection.Video)
            },
            segmentWidth = 66.dp,
            elevated = true,
        )
    }
}
