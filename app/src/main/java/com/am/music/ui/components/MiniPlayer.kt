package com.am.music.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Group
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.playback.PlaybackState
import com.am.music.ui.player.AmPlayPauseGlyph
import com.am.music.ui.player.AmSkipGlyph
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressFeedback
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 液态玻璃悬浮小播放器。
 *
 * 43dp 高的胶囊，外层玻璃材质由 [FloatingDock] 统一提供，这里只排内容：
 * 左小封面 + 歌名歌手，右侧播放/暂停与下一首两枚实心图标，支持左右横滑切歌、点按进播放页。
 * 不再显示进度条、队列序号等附加信息，保持和参考一样的简洁形态。
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun MiniPlayer(
    stateFlow: StateFlow<PlaybackState>,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showDivider: Boolean = true,
    progressTrackColor: Color? = null,
    // 在迷你条上往右滑 = 上一首；不传就只有下一首可滑
    onPrevious: (() -> Unit)? = null,
    /** 保留原回调签名，当前玻璃迷你条不显示队列序号。 */
    onOpenQueue: (() -> Unit)? = null,
    /** 在一起听时多一颗「加歌」按钮：不管人在哪个页面，点它就能给房间选歌。 */
    onAddToRoom: (() -> Unit)? = null,
    compact: Boolean = false,
) {
    val state by stateFlow.collectAsStateWithLifecycle()
    val song = state.currentSong ?: return
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    // 横滑时整块内容跟着手指走，松手过 36dp 就换歌，否则弹回去
    val slide = remember { Animatable(0f) }
    val contentColor = MaterialTheme.colorScheme.onSurface
    val secondaryColor = contentColor.copy(alpha = 0.64f)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(43.dp)
            .graphicsLayer {
                translationX = slide.value
                // 拖远了稍微淡一点：像一张牌被抽出来
                alpha = 1f - 0.22f * (abs(slide.value) / 72.dp.toPx()).coerceIn(0f, 1f)
            }
            .pointerInput(song.key) {
                val limit = 72.dp.toPx()
                val trigger = 36.dp.toPx()
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        val target = (slide.value + amount).coerceIn(-limit, limit)
                        scope.launch { slide.snapTo(target) }
                    },
                    onDragEnd = {
                        val offset = slide.value
                        when {
                            offset <= -trigger -> {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onNext()
                            }

                            offset >= trigger && onPrevious != null -> {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onPrevious()
                            }
                        }
                        scope.launch { slide.animateTo(0f, Motion.settle()) }
                    },
                    onDragCancel = {
                        scope.launch { slide.animateTo(0f, Motion.settle()) }
                    },
                )
            }
            .pressFeedback(scale = 0.985f, haptic = true)
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 封面和标题一起换，换歌时整块一起过渡
        AnimatedContent(
            targetState = song,
            transitionSpec = {
                (fadeIn(tween(Motion.SWAP, delayMillis = 40)) +
                    slideInVertically(tween(Motion.ENTER, easing = Motion.EmphasizedDecel)) { it / 6 }) togetherWith
                    fadeOut(tween(Motion.LIST_EXIT))
            },
            modifier = Modifier.weight(1f),
            label = "miniMeta",
        ) { current ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlbumArt(
                    uri = current.artworkUri,
                    songKey = current.key,
                    size = 28.dp,
                    shape = RoundedCornerShape(5.dp),
                )
                Spacer(Modifier.width(8.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 4.dp),
                ) {
                    Text(
                        text = current.title,
                        fontSize = 13.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = current.artist,
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        color = secondaryColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        // 在一起听时：不管人现在在哪个页面，这颗按钮都在，点开就能给房间挑歌
        if (onAddToRoom != null) {
            MiniTransportButton(
                onClick = { onAddToRoom.invoke() },
                description = "给一起听加歌",
            ) {
                Icon(
                    imageVector = Icons.Default.Group,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = secondaryColor,
                )
            }
        }
        MiniTransportButton(
            onClick = onTogglePlayPause,
            description = if (state.isPlaying) "暂停" else "播放",
        ) {
            AnimatedContent(
                targetState = state.isPlaying,
                transitionSpec = {
                    (fadeIn(tween(Motion.FAST, delayMillis = 20)) +
                        scaleIn(Motion.pop(), initialScale = 0.56f)) togetherWith
                        fadeOut(tween(Motion.MICRO))
                },
                label = "miniPlayPause",
            ) { playing ->
                AmPlayPauseGlyph(
                    playing = playing,
                    modifier = Modifier.size(20.dp),
                    tint = contentColor,
                )
            }
        }
        MiniTransportButton(
            onClick = onNext,
            description = "下一首",
        ) {
            AmSkipGlyph(
                forward = true,
                modifier = Modifier.size(22.dp),
                tint = contentColor,
            )
        }
    }
}

@Composable
private fun MiniTransportButton(
    onClick: () -> Unit,
    description: String,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .pressFeedback(scale = 0.86f, haptic = true)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}