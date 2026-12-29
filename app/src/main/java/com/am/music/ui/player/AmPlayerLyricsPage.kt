package com.am.music.ui.player

import android.net.Uri
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.am.music.data.cover.CustomCover
import com.am.music.data.model.Song
import com.am.music.ui.components.rememberUriModel
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius
import java.io.File
import java.util.Locale
import kotlinx.coroutines.launch

/** 下拉多少就认作「想回封面」。 */
private val AM_PULL_BACK_THRESHOLD = 96.dp

/**
 * 打开歌词后的整页：复用 AM-plus-plus 播放页（歌词详情态）的布局。
 *
 * 未打开歌词时的大封面页（PlayerCoverStage）不经过这里，保持原样；
 * 点封面进入歌词后整页换成这套：
 * - NeriPlayer 风格的封面取色流光背景（旧系统退回封面虚化底）；
 * - 顶部小封面 + 歌名歌手 + 收藏 + 更多；
 * - 中间 AM++ lyrickt 歌词区（上下渐变淡出）；
 * - 底部进度条 / 上一首·播放暂停·下一首 / 队列。
 *
 * 回封面：下滑 / 轻点歌词空白 / 系统返回键（页面不再放返回按钮）。
 */
@Composable
internal fun AmPlayerLyricsPage(
    song: Song,
    customCover: CustomCover?,
    lyricsState: LyricsUiState,
    songKey: String?,
    lyricsSnapshot: (String?) -> LyricsUiState,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    isFavorite: Boolean,
    speed: Float,
    sleepRemainingSeconds: Long,
    soundEffectOn: Boolean,
    align: LyricAlignUi,
    onSeek: (Long) -> Unit,
    onAlignLine: (Int) -> Unit,
    onAlignTap: () -> Unit,
    onAlignUndo: () -> Unit,
    onAlignNudge: (Boolean) -> Unit,
    onAlignDone: () -> Unit,
    onAlignCancel: () -> Unit,
    onImportLyrics: () -> Unit,
    onBackToCover: () -> Unit,
    onToggleFavorite: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenLyricMv: () -> Unit,
    onOpenLyricCard: () -> Unit,
    onShareToFriend: () -> Unit,
    onOpenSoundEffect: () -> Unit,
    onOpenDownload: () -> Unit,
    onOpenSpeedPicker: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    livePosition: (() -> Long)? = null,
    /** 整页过渡进度：0 = 还在大封面页，1 = 歌词页完全就位。只在 graphicsLayer 里读取，避免逐帧重组整页。 */
    revealProgress: () -> Float = { 1f },
    /** 小封面正在由飞行的封面接管时隐藏，落位后显示。在图层里读取，避免逐帧重组。 */
    hideHeaderCover: () -> Boolean = { false },
    /** 顶部小封面的全局位置，用于「一镜到底」的落点。 */
    onHeaderCoverBounds: (Rect) -> Unit = {},
    /** 封面页 ↔ 歌词页共享控件：飞行期间隐藏原位并上报歌词页这一端的位置。 */
    hideChrome: (PlayerChromeElement) -> Boolean = { false },
    onChromeBounds: (PlayerChromeElement, Rect) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val artUri = remember(song.key, song.artworkUri, customCover?.path) {
        resolveAmArtworkUri(song, customCover)
    }
    val coverModel = rememberUriModel(artUri)

    val pull = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val maxPullPx = with(density) { 220.dp.toPx() }
    val thresholdPx = with(density) { AM_PULL_BACK_THRESHOLD.toPx() }
    val aligning = align.active
    val ready = lyricsState is LyricsUiState.Ready

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .windowInsetsPadding(WindowInsets.displayCutout),
            contentAlignment = Alignment.TopCenter,
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 540.dp),
            ) {
                val edge = maxWidth * 0.081f
                val compact = maxHeight < 600.dp
                val progressHeight = 46.dp
                val transportHeight = (maxHeight * 0.12f).coerceIn(64.dp, 100.dp)
                val bottomPad = if (compact) 4.dp else 14.dp

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            // 页面整体线性淡入；不再额外上移整列，避免目标小封面跟着漂移导致落点对不上。
                            val progress = revealProgress().coerceIn(0f, 1f)
                            translationY = pull.value
                            alpha = (1f - 0.35f * (pull.value / maxPullPx).coerceIn(0f, 1f)) * progress
                        },
                ) {
                    AmPlayerHeader(
                        title = song.title,
                        artist = song.artist,
                        coverModel = coverModel,
                        isFavorite = isFavorite,
                        speed = speed,
                        sleepRemainingSeconds = sleepRemainingSeconds,
                        soundEffectOn = soundEffectOn,
                        onToggleFavorite = onToggleFavorite,
                        onOpenQueue = onOpenQueue,
                        onOpenSpeedPicker = onOpenSpeedPicker,
                        onOpenSleepTimer = onOpenSleepTimer,
                        onOpenSoundEffect = onOpenSoundEffect,
                        onOpenDownload = onOpenDownload,
                        onShareToFriend = onShareToFriend,
                        onOpenLyricMv = onOpenLyricMv,
                        onOpenLyricCard = onOpenLyricCard,
                        hideCover = hideHeaderCover,
                        onCoverBounds = onHeaderCoverBounds,
                        hideChrome = hideChrome,
                        onChromeBounds = onChromeBounds,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 28.5.dp, end = 20.dp, top = 8.dp)
                            .height(AmHeaderHeight),
                    )
                    Spacer(Modifier.height(2.dp))

                    // 歌词区：夹在头部与底部控制之间；底部用 DstIn 渐变淡出，不硬切
                    val nonReadyPull = if (!ready && !aligning) {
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
                                    if (pull.value > thresholdPx) {
                                        onBackToCover()
                                    } else {
                                        pull.animateTo(0f, Motion.settle())
                                    }
                                },
                            )
                    } else {
                        Modifier
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                val fadeStart = size.height * 0.80f
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(Color.Black, Color.Transparent),
                                        startY = fadeStart,
                                        endY = size.height,
                                    ),
                                    topLeft = Offset(0f, fadeStart),
                                    size = Size(size.width, size.height - fadeStart),
                                    blendMode = BlendMode.DstIn,
                                )
                            }
                            .then(nonReadyPull),
                        contentAlignment = Alignment.Center,
                    ) {
                        AnimatedContent(
                            targetState = songKey,
                            transitionSpec = {
                                fadeIn(tween(Motion.SWAP, delayMillis = 40)) togetherWith
                                    fadeOut(tween(Motion.LIST_EXIT))
                            },
                            modifier = Modifier.fillMaxSize(),
                            label = "amLyricsSwap",
                        ) { key ->
                            when (val lyrics = lyricsSnapshot(key)) {
                                LyricsUiState.Loading -> AmLyricsLoading()
                                LyricsUiState.NotFound -> AmLyricsNotFound(onImportLyrics)
                                is LyricsUiState.Ready -> AmLyricsView(
                                    lines = lyrics.lines,
                                    positionMs = positionMs,
                                    isPlaying = isPlaying,
                                    durationMs = durationMs,
                                    onSeek = onSeek,
                                    onAlignLine = onAlignLine,
                                    onBackToCover = onBackToCover,
                                    onPull = { dy ->
                                        scope.launch {
                                            pull.snapTo(dy.coerceIn(0f, maxPullPx))
                                        }
                                    },
                                    onPullRelease = { back ->
                                        if (back) {
                                            onBackToCover()
                                        } else {
                                            scope.launch { pull.animateTo(0f, Motion.settle()) }
                                        }
                                    },
                                    pullThresholdPx = thresholdPx,
                                    alignTargetIndex = if (aligning) align.targetIndex else null,
                                    livePosition = livePosition,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = edge)
                            .padding(bottom = bottomPad),
                    ) {
                        AmProgressRow(
                            positionMs = positionMs,
                            durationMs = durationMs,
                            isPlaying = isPlaying,
                            onSeek = onSeek,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(progressHeight)
                                .onGloballyPositioned { coords ->
                                    onChromeBounds(PlayerChromeElement.Progress, coords.boundsInRoot())
                                }
                                .graphicsLayer {
                                    alpha = if (hideChrome(PlayerChromeElement.Progress)) 0f else 1f
                                },
                        )
                        AmTransportRow(
                            isPlaying = isPlaying,
                            onTogglePlayPause = onTogglePlayPause,
                            onPrevious = onPrevious,
                            onNext = onNext,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(transportHeight)
                                .onGloballyPositioned { coords ->
                                    onChromeBounds(PlayerChromeElement.Transport, coords.boundsInRoot())
                                }
                                .graphicsLayer {
                                    alpha = if (hideChrome(PlayerChromeElement.Transport)) 0f else 1f
                                },
                        )
                    }
                }

                // 逐句对齐：半透明点击层盖住整页（头部与底栏都让位），下方面板负责显示与操作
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
                    AmAlignPanel(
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
    }
}

/** 当前封面地址：优先用户自定的歌曲封面，再退回歌曲自带封面。 */
internal fun resolveAmArtworkUri(song: Song, customCover: CustomCover?): Uri? {
    val custom = customCover?.takeIf { it.songKey == song.key && it.fileExists() }
    return if (custom != null) Uri.fromFile(File(custom.path)) else song.artworkUri
}

/**
 * 歌词页背景：Android 13+ 用封面取色的流光色场（NeriPlayer 同款动态取色思路）；
 * 取色未就绪或旧系统退回封面放大重虚化 + 饱和度抬高，再叠一层轻暗角。
 */
/**
 * 播放页共享背景：封面取色流光（Android 13+）/ 虚化封面暗角（旧系统）。
 * 封面页与歌词页共用同一层背景，切页时不会出现两块底图交叉淡入的接缝。
 */
@Composable
internal fun AmPlayerBackdropForSong(
    song: Song,
    customCover: CustomCover?,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val artUri = remember(song.key, song.artworkUri, customCover?.path) {
        resolveAmArtworkUri(song, customCover)
    }
    val coverModel = rememberUriModel(artUri)
    val flowPalette = rememberCoverFlowPalette(coverModel)
    AmPlayerBackdrop(
        model = coverModel,
        palette = flowPalette,
        isPlaying = isPlaying,
        modifier = modifier,
    )
}

@Composable
private fun AmPlayerBackdrop(
    model: Any?,
    palette: CoverFlowPalette?,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // Modifier.blur 走 RenderEffect，Android 12 以下不生效：
    // 旧系统直接铺清晰封面会压不住白字，所以退回重暗角底，保证歌词始终读得清
    val blurSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val flowAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && palette != null
    val fallback = Brush.verticalGradient(listOf(Color(0xFF3A3B40), Color(0xFF1F2024)))
    Box(modifier = modifier.background(Color(0xFF242529))) {
        if (flowAvailable) {
            // 流光层铺满后不再叠封面虚化层，省掉整屏 blur 的开销
            Box(Modifier.fillMaxSize().background(fallback))
            var revealed by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { revealed = true }
            val flowAlpha by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (revealed) 1f else 0f,
                animationSpec = tween(650),
                label = "amCoverFlowReveal",
            )
            AmCoverFlowBackdrop(
                palette = palette!!,
                isPlaying = isPlaying,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = flowAlpha },
            )
        } else {
            AnimatedContent(
                targetState = model,
                transitionSpec = { fadeIn(tween(650)) togetherWith fadeOut(tween(650)) },
                modifier = Modifier.fillMaxSize(),
                label = "amBackdropArt",
            ) { art ->
                if (art == null) {
                    Box(Modifier.fillMaxSize().background(fallback))
                } else {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(art)
                            .build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        colorFilter = ColorFilter.colorMatrix(
                            ColorMatrix().apply {
                                setToSaturation(1.35f)
                                // 压一档亮度：保留封面的色相，白字在亮封面上也有足够对比度
                                timesAssign(ColorMatrix().apply { setToScale(0.72f, 0.72f, 0.72f, 1f) })
                            },
                        ),
                        modifier = if (blurSupported) {
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = 1.26f
                                    scaleY = 1.26f
                                }
                                .blur(46.dp)
                        } else {
                            Modifier.fillMaxSize()
                        },
                    )
                }
            }
            val scrim = if (blurSupported) {
                listOf(
                    0f to Color.Black.copy(alpha = 0.40f),
                    0.25f to Color.Black.copy(alpha = 0.26f),
                    0.60f to Color.Black.copy(alpha = 0.26f),
                    1f to Color.Black.copy(alpha = 0.48f),
                )
            } else {
                listOf(
                    0f to Color.Black.copy(alpha = 0.78f),
                    0.25f to Color.Black.copy(alpha = 0.82f),
                    0.60f to Color.Black.copy(alpha = 0.82f),
                    1f to Color.Black.copy(alpha = 0.88f),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(colorStops = scrim.toTypedArray())),
            )
        }
    }
}

@Composable
private fun AmLyricsLoading() {
    Column(
        modifier = Modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        listOf(0.62f, 0.44f, 0.74f, 0.36f, 0.56f).forEach { fraction ->
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(13.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color.White.copy(alpha = 0.22f)),
            )
            Spacer(Modifier.height(16.dp))
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = "正在取歌词…",
            style = MaterialTheme.typography.labelMedium.copy(color = Color.White.copy(alpha = 0.74f)),
        )
    }
}

@Composable
private fun AmLyricsNotFound(onImportLyrics: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = "暂无歌词",
            style = MaterialTheme.typography.bodyMedium.copy(color = Color.White.copy(alpha = 0.84f)),
        )
        Spacer(Modifier.height(4.dp))
        TextButton(
            onClick = onImportLyrics,
            colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
        ) {
            Text("导入 LRC 文件", style = MaterialTheme.typography.labelMedium)
        }
    }
}

/**
 * 逐句对齐面板：整屏点一下打点，面板只显示状态与撤销/微调。
 * 沿用 Nova 原有的对齐交互与主题样式。
 */
@Composable
private fun AmAlignPanel(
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
                    "已定 ${align.picked} 句 · ${formatAlignShift(align.offsetMs)}"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            AmAlignPanelAction(text = "−0.1", enabled = true) { onNudge(false) }
            AmAlignPanelAction(text = "+0.1", enabled = true) { onNudge(true) }
            AmAlignPanelAction(text = "撤销", enabled = align.picked > 0, onClick = onUndo)
        }
    }
}

@Composable
private fun AmAlignPanelAction(text: String, enabled: Boolean, onClick: () -> Unit) {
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
private fun formatAlignShift(ms: Long): String =
    String.format(Locale.US, "%+.1fs", ms / 1000f)