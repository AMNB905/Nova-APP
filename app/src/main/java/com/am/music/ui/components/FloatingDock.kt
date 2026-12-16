package com.am.music.ui.components

import androidx.compose.animation.core.animateFloatAsState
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
    // 走带过冲的弹簧：收拢时 t 会短暂冲过 1（浮岛矮下去又被顶回一点，小播放器多沉一点再被拉回，图标轻弹一下）；
    // 展开时 t 会短暂冲到负数（浮岛略长高一点、小播放器略高一点再坐正）。
    // 过冲不能跑满：纵向钳在 -0.03～1.06，横向再收紧到 -0.02～1.02（见下面 ph），
    // 这样圆钮始终近圆、小播放器跟圆钮的缝最多从 8dp 张到约 15dp，不会像断开。
    val tRaw by animateFloatAsState(
        targetValue = if (collapsed) 1f else 0f,
        animationSpec = Motion.bouncy(),
        label = "dockCollapse",
    )
    // 纵向量的过冲上限：收拢侧 1.06，展开侧 -0.03（浮岛略长高一点再坐正）
    val t = tRaw.coerceIn(-0.03f, 1.06f)
    // 平缓进度：圆角、五格淡出这类不能越界的量
    val p = t.coerceIn(0f, 1f)
    // 横向量的过冲上限更紧：收拢侧最多 1.02、展开侧最多 -0.02。
    // 再大圆钮会被压成椭圆、播放器跟圆钮的缝会从 8dp 张开到快 30dp，看着像断开了一下。
    val ph = t.coerceIn(-0.02f, 1.02f)
    // 有没有歌同样是弹簧：第一次点歌时整块从底线弹上来，清空时弹走
    val presentRaw by animateFloatAsState(
        targetValue = if (miniVisible) 1f else 0f,
        animationSpec = Motion.bouncy(),
        label = "dockMiniPresent",
    )
    val present = presentRaw.coerceAtLeast(0f)

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val fullW = maxWidth
        // 导航宽度：收拢侧允许一点点过冲——会短暂压窄再弹回正圆（上限由上面的 ph 钳住）
        val navW = lerp(fullW, DOCK_ROUND, ph)
        // 收拢后小播放器让出圆钮：左缘让到圆钮右边，右缘始终贴齐整行
        val miniShift = (DOCK_ROUND + DOCK_SEAM) * ph
        val miniW = (fullW - miniShift).coerceAtLeast(160.dp)
        // 展开时小播放器坐在导航上面（74dp），收拢时落进导航那一行（离底 1dp）；
        // 过冲时它会比落点再低一点 / 高一点，再被弹簧拉回去
        val miniBottom =
            (DOCK_ROUND + DOCK_ROW_GAP - (DOCK_ROUND + DOCK_ROW_GAP - 1.dp) * t) * present
        val dockH = DOCK_ROUND + (DOCK_ROW_GAP + DOCK_MINI_H) * (1f - t) * present
        val cornerDp = (Radius.Sheet.value + (DOCK_ROUND.value / 2f - Radius.Sheet.value) * p).dp
        // 五格在收拢的前半程就淡干净，别让人看见五个小格被挤成一条
        val cellsAlpha = (1f - p * 2f).coerceIn(0f, 1f)
        val iconAlpha = ((t - 0.45f) / 0.55f).coerceIn(0f, 1f)
        // 圆钮落位那一下：跟着过冲量轻轻鼓一下，图标会弹一点再稳
        val iconPop = (t - 1f).coerceAtLeast(0f)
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
                    .graphicsLayer { alpha = present.coerceIn(0f, 1f) },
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
                                val s = 1f - 0.08f * p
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
                                    // 过冲那一下让图标轻轻鼓一下，再被弹簧拉回原大
                                    val s = 0.78f + 0.22f * t + 0.9f * iconPop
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