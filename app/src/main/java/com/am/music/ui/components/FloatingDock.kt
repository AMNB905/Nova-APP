package com.am.music.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius
import com.am.music.ui.theme.pressFeedback

/** 收拢后那颗圆钮的直径，正好等于导航栏高度，缩到一半圆角就是正圆。 */
private val DOCK_ROUND = 64.dp

/** 小播放器胶囊的高度（和原来单行时一致）。 */
private val DOCK_MINI_H = 62.dp

/** 收拢后圆钮与小播放器之间留的缝。 */
private val DOCK_SEAM = 8.dp

/** 展开时小播放器与导航栏之间留的缝（沿用原来的 10dp）。 */
private val DOCK_ROW_GAP = 10.dp

/**
 * 底部浮岛：两行叠着 ↔ 一行并排，由同一个进度量连续驱动。
 *
 * 展开：上面是小播放器胶囊（整行宽），下面是五格导航（整行宽）。
 * 收拢：导航那条从整行宽度缩成 64dp 的圆钮、停在左端，小播放器同时下沉到导航原来那一行、
 * 并向右让出圆钮的位置——两颗胶囊底部对齐，整块浮岛也顺势矮了一截。
 *
 * 为什么要共用一个 `t`：如果让「导航变圆」「播放器下沉」「浮岛变矮」各跑各的 spring，
 * 中间几帧三者位置对不上，会看到播放器压着导航、或者浮岛底部忽然空出一条。
 * 这里所有尺寸都由 `t` 现算，任何一帧都自洽。
 */
@Composable
fun FloatingDock(
    collapsed: Boolean,
    selectedIndex: Int,
    items: List<FloatingTabSpec>,
    onTabSelected: (Int) -> Unit,
    onExpand: () -> Unit,
    /** 有没有正在播的歌：没有时这一格整块淡走，浮岛高度跟着收回一条导航。 */
    miniVisible: Boolean,
    miniPlayer: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 收拢进度：0 = 两行，1 = 圆钮 + 播放器一行。
    // 收拢：走原来那根平顺弹簧（基本不过冲），干脆落位；
    // 展开：走带一点过冲的弹簧——t 会短暂冲到负数，整条导航先撑宽一点（约 8dp）、
    //       小播放器略高一点，再弹回原位。过冲钳在 -0.03 以内，正好落在左右 12dp 留白里不顶出屏幕。
    val tRaw by animateFloatAsState(
        targetValue = if (collapsed) 1f else 0f,
        animationSpec = if (collapsed) {
            spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow)
        } else {
            Motion.bouncy()
        },
        label = "dockCollapse",
    )
    val t = tRaw.coerceIn(-0.03f, 1f)
    // 有没有歌是另一件事：用一层「存在感」单独淡，别和收拢进度搅在一起，
    // 否则第一次点歌时播放大条会从「收拢态的一行」硬顶出来。
    val present by animateFloatAsState(
        targetValue = if (miniVisible) 1f else 0f,
        animationSpec = Motion.grow(),
        label = "dockMiniPresent",
    )

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val fullW = maxWidth
        val navW = lerp(fullW, DOCK_ROUND, t)
        // 收拢后小播放器要让出圆钮：宽度减少「直径 + 缝」，位置右移同样的距离
        val miniW = lerp(fullW, (fullW - DOCK_ROUND - DOCK_SEAM).coerceAtLeast(160.dp), t)
        val miniShift = (DOCK_ROUND + DOCK_SEAM) * t
        // 展开时它坐在导航上面（74dp），收拢时落进导航那一行（离底 1dp，居中于 64dp 的行）
        val miniBottom =
            (DOCK_ROUND + DOCK_ROW_GAP - (DOCK_ROUND + DOCK_ROW_GAP - 1.dp) * t) * present
        val dockH = DOCK_ROUND + (DOCK_ROW_GAP + DOCK_MINI_H) * (1f - t) * present
        val cornerDp = (Radius.Sheet.value + (DOCK_ROUND.value / 2f - Radius.Sheet.value) * t).dp
        // 五格在收拢的前半程就淡干净，别让人看见五个小格被挤成一条
        val cellsAlpha = (1f - t * 2f).coerceIn(0f, 1f)
        val iconAlpha = ((t - 0.45f) / 0.55f).coerceIn(0f, 1f)
        val currentIcon = items.getOrNull(selectedIndex)?.icon ?: items.firstOrNull()?.icon

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(dockH),
        ) {
            FloatingIsland(
                shape = RoundedCornerShape(Radius.Sheet),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = miniShift, y = -miniBottom)
                    .width(miniW)
                    .height(DOCK_MINI_H)
                    .graphicsLayer { alpha = present },
            ) {
                miniPlayer(Modifier)
            }

            FloatingIsland(
                shape = RoundedCornerShape(cornerDp),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .width(navW)
                    .height(DOCK_ROUND),
            ) {
                Box(Modifier.fillMaxSize()) {
                    FloatingTabBarContent(
                        selectedIndex = selectedIndex,
                        onTabSelected = onTabSelected,
                        items = items,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = cellsAlpha
                                // 淡出的同时缩一点：宽度在收，格子就不该再被横向压扁
                                val s = 1f - 0.08f * t
                                scaleX = s
                                scaleY = s
                            },
                    )
                    if (currentIcon != null) {
                        Icon(
                            imageVector = currentIcon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(23.dp)
                                .graphicsLayer {
                                    alpha = iconAlpha
                                    val s = 0.78f + 0.22f * t
                                    scaleX = s
                                    scaleY = s
                                },
                        )
                    }
                    // 收拢态整块只有一颗按钮：点它把五格栏放回来。
                    // 盖在五格上面是故意的——那五格虽然淡没了，布局还在，不盖住照样能点。
                    if (collapsed) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .pressFeedback(scale = 0.92f, haptic = true)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onExpand,
                                )
                                .semantics { contentDescription = "展开底部导航" },
                        )
                    }
                }
            }
        }
    }
}