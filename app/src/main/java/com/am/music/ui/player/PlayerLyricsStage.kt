package com.am.music.ui.player
import com.am.music.ui.theme.Radius

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.am.music.ui.components.RotatingLoadingHint
import com.am.music.ui.components.SkeletonBlock
import com.am.music.ui.theme.Motion
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 下拉多少就认作「想回封面」。 */
private val PULL_BACK_THRESHOLD = 96.dp

@Composable
internal fun PlayerLyricsStage(
    lyricsState: LyricsUiState,
    positionMs: Long,
    isPlaying: Boolean,
    coverUrl: String?,
    onSeek: (Long) -> Unit,
    /** 长按某一行歌词：进入逐句对齐，参数是行下标。 */
    onAlignLine: (Int) -> Unit,
    onImportLyrics: () -> Unit,
    onBackToCover: () -> Unit,
    /** 当前这首的 key：切歌过渡以它为键，一首歌只过渡一次。 */
    songKey: String? = null,
    /** 按歌取歌词快照：过渡里旧/新内容各显示各的歌（切回/回滚时旧歌瞬时恢复）。 */
    lyricsSnapshot: (String?) -> LyricsUiState = { lyricsState },
    /** 逐句对齐的进行态；active 时整屏点一下就是打点。 */
    align: LyricAlignUi = LyricAlignUi(),
    onAlignTap: () -> Unit = {},
    onAlignUndo: () -> Unit = {},
    onAlignNudge: (Boolean) -> Unit = {},
    onAlignDone: () -> Unit = {},
    onAlignCancel: () -> Unit = {},
    /**
     * 歌词页已切到 GlowMusic 舞台：整页底层由舞台画流体底 + 发光逐字歌词，
     * 这一层只留对齐面板 / 提示这类覆盖物，不再画第二份歌词，也不再抢「下滑/轻点回封面」的手势。
     */
    glowStageActive: Boolean = false,
    /** 舞台已 ready 并开始画歌词。 */
    glowStageReady: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val aligning = align.active
    val stageOwnsLyrics = glowStageActive && glowStageReady
    // 回封面的手势是「下滑 / 轻点空白」：不占位置、不出现按钮。
    // 下拉时整块歌词跟着手指走，松手够远就落回封面，不够远就弹回去。
    // 校准期间整套手势让位：此刻整屏的点击都是「打点」，一下滑回封面就白对齐了。
    val pull = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val maxPullPx = with(LocalDensity.current) { 220.dp.toPx() }
    val thresholdPx = with(LocalDensity.current) { PULL_BACK_THRESHOLD.toPx() }
    val haptics = LocalHapticFeedback.current

    // 刚进歌词页给一句提示，教一次手势就退场（之后完全靠手势，不再有按钮）
    var hintVisible by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(3200)
        hintVisible = false
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                translationY = pull.value
                alpha = 1f - 0.35f * (pull.value / maxPullPx).coerceIn(0f, 1f)
            }
            .then(
                if (aligning || stageOwnsLyrics) {
                    // 舞台接管歌词后，整页的点击/拖动都归舞台（点歌词跳转、上下浏览），
                    // 回封面的手势收到顶栏：在顶栏下滑即可。
                    Modifier
                } else {
                    // 空白处轻点即回封面；列表行自己会消费点击（那是「跳到这句」），互不抢
                    Modifier
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { onBackToCover() })
                        }
                        .draggable(
                            state = rememberDraggableState { delta ->
                                scope.launch {
                                    pull.snapTo((pull.value + delta).coerceIn(0f, maxPullPx))
                                }
                            },
                            orientation = Orientation.Vertical,
                            onDragStopped = {
                                if (pull.value > thresholdPx) onBackToCover() else pull.animateTo(0f, Motion.settle())
                            },
                        )
                },
            ),
    ) {
        // 切歌过渡以「歌」为单位：一首歌从 Loading 到 Ready（含对齐微调）只走一次过渡。
        // 之前按 lyricsState 分键，ready→loading→ready 会连播两次过渡（0.7.63 反馈的重复渲染/偏移）
        AnimatedContent(
            targetState = songKey,
            transitionSpec = {
                (fadeIn(tween(Motion.SWAP, delayMillis = 40)) +
                    slideInVertically(tween(Motion.ENTER)) { it / 8 }) togetherWith
                    fadeOut(tween(Motion.LIST_EXIT))
            },
            modifier = Modifier.fillMaxSize(),
            label = "lyricsSwap",
        ) { key ->
            val lyrics = lyricsSnapshot(key)
            when (lyrics) {
            LyricsUiState.Loading -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 歌词占位：三行长短不一的骨架，像正在成形的歌词，不像空转的圈
                listOf(0.62f, 0.44f, 0.74f, 0.36f, 0.56f).forEach { fraction ->
                    SkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .height(12.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                }
                Spacer(Modifier.height(8.dp))
                RotatingLoadingHint(
                    messages = listOf("正在取歌词…", "正在对齐时间轴…", "马上就好"),
                    modifier = Modifier.padding(horizontal = 0.dp),
                )
            }

            LyricsUiState.NotFound -> Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "暂无歌词",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = onImportLyrics) {
                    Text("导入 LRC 文件", style = MaterialTheme.typography.labelSmall)
                }
            }

            is LyricsUiState.Ready -> when {
                // 舞台在整页底层画歌词，这里留空，避免叠一份旧的 Canvas 歌词
                stageOwnsLyrics -> Unit
                // 舞台页面还在加载（WebView 首次拉起）：给一句过渡提示，不闪旧歌词
                glowStageActive -> Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.Center)
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    RotatingLoadingHint(
                        messages = listOf("正在点亮歌词舞台…", "马上就好"),
                        modifier = Modifier.padding(horizontal = 0.dp),
                    )
                }
                else -> LyricsView(
                    lines = lyrics.lines,
                    positionMs = positionMs,
                    isPlaying = isPlaying,
                    onSeek = onSeek,
                    onAlignLine = onAlignLine,
                    coverUrl = coverUrl,
                    alignTargetIndex = if (aligning) align.targetIndex else null,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        }

        // 舞台接管歌词后，刚进来给一句手势提示（之后完全靠手势，不再有按钮）
        if (stageOwnsLyrics && !aligning) {
            AnimatedVisibility(
                visible = hintVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Text(
                    text = "点歌词可跳转 · 在顶栏下滑回封面",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .background(
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                            RoundedCornerShape(Radius.Control),
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        // 校准中：整片区域就是「打点键」。压在歌词之上、面板之下，
        // 手指落在哪都算数，不用瞄准某一行，也就没有「按到空白被当成回封面」的分歧。
        if (aligning) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onAlignTap()
                            },
                        )
                    },
            )
            AlignPanel(
                align = align,
                targetText = (lyricsState as? LyricsUiState.Ready)
                    ?.lines?.getOrNull(align.targetIndex)?.text.orEmpty(),
                onUndo = onAlignUndo,
                onNudge = onAlignNudge,
                onDone = onAlignDone,
                onCancel = onAlignCancel,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            )
        }

        }
}

/**
 * 逐句对齐面板。三层信息，从上到下：
 * 这正在干什么（标题 + 完成 / 取消）、下一句是哪句、已经定了几句 + 手调。
 *
 * 刻意不做「下一步 / 再点一次」这类按钮：整屏点一下就够，面板只负责显示状态。
 */
@Composable
private fun AlignPanel(
    align: LyricAlignUi,
    targetText: String,
    onUndo: () -> Unit,
    onNudge: (Boolean) -> Unit,
    onDone: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .background(
                MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                RoundedCornerShape(Radius.Control),
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "对齐歌词",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onCancel, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(
                    text = "取消",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onDone, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("完成", style = MaterialTheme.typography.labelLarge)
            }
        }
        Text(
            text = targetText.ifBlank { "…" },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
        Spacer(Modifier.height(2.dp))
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (align.picked == 0) {
                    "听到这句开口就点屏幕"
                } else {
                    "已定 ${align.picked} 句 · ${formatShift(align.offsetMs)}"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            PanelAction(text = "−0.1", enabled = true) { onNudge(false) }
            PanelAction(text = "+0.1", enabled = true) { onNudge(true) }
            PanelAction(text = "撤销", enabled = align.picked > 0, onClick = onUndo)
        }
    }
}

@Composable
private fun PanelAction(text: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 8.dp),
        modifier = Modifier.width(52.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            },
        )
    }
}

/** +320 → "+0.3s"：带符号，一眼看出是推后还是提前。 */
private fun formatShift(ms: Long): String =
    String.format(Locale.US, "%+.1fs", ms / 1000f)
