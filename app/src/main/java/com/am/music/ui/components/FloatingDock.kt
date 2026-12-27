package com.am.music.ui.components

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
import com.am.music.ui.theme.pressFeedback

/** 收拢后圆钮的直径，与小播放器高度一致，缩到一半圆角就是正圆。 */
private val DOCK_MINI_H = 43.dp

/** 展开时导航胶囊的高度。 */
private val DOCK_NAV_H = 56.dp

/** 收拢后圆钮与小播放器之间留的缝。 */
private val DOCK_SEAM = 8.dp

/** 展开时小播放器与导航栏之间留的缝。 */
private val DOCK_ROW_GAP = 8.dp

/** 胶囊形状：整颗两端都是半圆。 */
private val DOCK_CAPSULE = RoundedCornerShape(percent = 50)

/**
 * 液态玻璃底部浮岛：两行叠着 ↔ 一行并排，由同一个进度量连续驱动。
 *
 * 展开：上面是小播放器胶囊（整行宽、43dp），下面隔 8dp 是五格导航（整行宽、56dp）。
 * 收拢：导航那条从整行宽度缩成 43dp 的圆钮停在左端，小播放器同时下沉到同一行、
 * 向右让出圆钮的位置——两颗玻璃胶囊底部对齐，整块浮岛顺势矮成一整行。
 *
 * 所有尺寸都由同一个 `t` 现算，任何一帧都自洽。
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
    // 收拢走平顺弹簧；展开走带一点过冲的弹簧，整条导航会先撑宽一点再弹回，像玻璃被拨了一下。
    val tRaw by animateFloatAsState(
        targetValue = if (collapsed) 1f else 0f,
        animationSpec = if (collapsed) {
            spring(dampingRatio = 0.86f, stiffness = 250f)
        } else {
            Motion.bouncy()
        },
        label = "dockCollapse",
    )
    val t = tRaw.coerceIn(-0.04f, 1f)
    // 有没有歌是另一件事：用一层「存在感」单独淡，别和收拢进度搅在一起
    val present by animateFloatAsState(
        targetValue = if (miniVisible) 1f else 0f,
        animationSpec = Motion.grow(),
        label = "dockMiniPresent",
    )

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val fullW = maxWidth
        val rowW = DOCK_MINI_H + DOCK_SEAM
        val navW = lerp(fullW, DOCK_MINI_H, t)
        val navH = lerp(DOCK_NAV_H, DOCK_MINI_H, t)
        // 收拢后小播放器要让出圆钮：宽度减少「直径 + 缝」，位置右移同样的距离
        val miniW = lerp(fullW, (fullW - rowW).coerceAtLeast(160.dp), t)
        val miniShift = rowW * t
        // 展开时坐在导航上面（nav 高 + gap），收拢时落进同一行
        val miniBottom = (DOCK_NAV_H + DOCK_ROW_GAP) * (1f - t).coerceAtLeast(0f) * present
        val dockH = navH + (DOCK_ROW_GAP + DOCK_MINI_H) * (1f - t).coerceAtLeast(0f) * present
        // 五格在收拢的前半程就淡干净，别让人看见五个小格被挤成一条
        val cellsAlpha = (1f - t * 2f).coerceIn(0f, 1f)
        val iconAlpha = ((t - 0.45f) / 0.55f).coerceIn(0f, 1f)
        val currentIcon = items.getOrNull(selectedIndex)?.icon ?: items.firstOrNull()?.icon

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(dockH),
        ) {
            LiquidGlassSurface(
                shape = DOCK_CAPSULE,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = miniShift, y = -miniBottom)
                    .width(miniW)
                    .height(DOCK_MINI_H)
                    .graphicsLayer { alpha = present },
            ) {
                miniPlayer(Modifier.fillMaxSize())
            }

            LiquidGlassSurface(
                shape = DOCK_CAPSULE,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .width(navW)
                    .height(navH),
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
                                val s = 1f - 0.08f * t.coerceAtLeast(0f)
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
                                .size(21.dp)
                                .graphicsLayer {
                                    alpha = iconAlpha
                                    val s = 0.78f + 0.22f * t.coerceIn(0f, 1f)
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