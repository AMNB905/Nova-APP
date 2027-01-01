package com.am.music.ui.player

import android.media.AudioManager
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.data.cover.CustomCover
import com.am.music.data.model.Song
import com.am.music.data.model.SongChorus
import com.am.music.playback.PlayMode
import com.am.music.playback.QishuiPrepareManager
import com.am.music.ui.artist.ArtistNames
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * 歌曲封面页：对齐 AM++ 竖屏播放页版式。
 *
 * 自上而下：顶部拖动条与返回、大封面（含倒影）、歌名/歌手 + 收藏/更多、
 * 进度条、上一首/播放暂停/下一首、音量、底部工具栏（播放模式 / 歌词 / 队列）。
 * 视觉沿用 Nova 歌词页的白色控件、胶囊进度条与取色流光背景。
 */
@Composable
internal fun AmPlayerCoverPage(
    song: Song,
    prevSong: Song?,
    nextSong: Song?,
    isPlaying: Boolean,
    entryProgress: Float,
    customCover: CustomCover?,
    isFavorite: Boolean,
    playMode: PlayMode,
    speed: Float,
    sleepRemainingSeconds: Long,
    soundEffectOn: Boolean,
    showLyricTranslation: Boolean,
    onToggleLyricTranslation: () -> Unit,
    positionMs: Long,
    durationMs: Long,
    chorus: SongChorus? = null,
    chorusColors: List<Color> = emptyList(),
    threeD: Boolean,
    /** 飞行封面接管期间隐藏原位大封面与倒影；在图层里读取，避免逐帧重组整页。 */
    coverHidden: () -> Boolean = { false },
    prepareState: QishuiPrepareManager.PrepareState?,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onOpenLyrics: () -> Unit,
    onToggleFavorite: () -> Unit,
    onLongPressCover: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
    onSeek: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
    onCyclePlayMode: () -> Unit,
    onOpenQueue: () -> Unit,
    onShareToFriend: () -> Unit,
    onOpenLyricMv: () -> Unit,
    onOpenLyricCard: () -> Unit,
    onOpenSoundEffect: () -> Unit,
    onDownload: () -> Unit,
    onOpenSpeedPicker: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onCoverBounds: (Rect) -> Unit,
    /** 封面页 ↔ 歌词页共享控件：飞行期间隐藏原位、上报两端包围盒。 */
    hideChrome: (PlayerChromeElement) -> Boolean = { false },
    onChromeBounds: (PlayerChromeElement, Rect) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.displayCutout),
        contentAlignment = Alignment.TopCenter,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = 540.dp),
        ) {
            val width = maxWidth
            val height = maxHeight
            val compact = height < 680.dp
            val edge = width * 0.081f
            val topBarHeight = if (compact) 34.dp else 42.dp
            val titleHeight = if (compact) 46.dp else 50.dp
            val progressHeight = if (compact) 42.dp else 48.dp
            val transportHeight = (height * 0.115f).coerceIn(64.dp, 94.dp)
            val volumeHeight = if (compact) 28.dp else 38.dp
            val toolbarHeight = if (compact) 38.dp else 46.dp
            val bottomPad = if (compact) 4.dp else 10.dp
            val footer = titleHeight + progressHeight + transportHeight +
                volumeHeight + toolbarHeight + bottomPad
            val titleTop = (height - footer).coerceAtLeast(topBarHeight)
            val coverAreaHeight = (titleTop - topBarHeight).coerceAtLeast(0.dp)
            val verticalPad = if (compact) 4.dp else 12.dp
            val reflectionGap = if (threeD) 4.dp else 0.dp
            val reflectionFactor = if (threeD) 1.30f else 1f
            val maxByHeight = (coverAreaHeight - verticalPad * 2f - reflectionGap)
                .coerceAtLeast(0.dp) / reflectionFactor
            val coverSize = minOf(width * 0.878f, maxByHeight).coerceAtLeast(120.dp)

            AmCoverTopBar(
                onBack = onBack,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .padding(horizontal = edge)
                    .height(topBarHeight),
            )

            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(topBarHeight + coverAreaHeight)
                    .padding(top = topBarHeight),
                contentAlignment = Alignment.Center,
            ) {
                PlayerCoverStage(
                    song = song,
                    prevSong = prevSong,
                    nextSong = nextSong,
                    isPlaying = isPlaying,
                    entryProgress = entryProgress,
                    customCover = customCover,
                    onOpenLyrics = onOpenLyrics,
                    onToggleFavorite = onToggleFavorite,
                    onLongPressCover = onLongPressCover,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onDismiss = onDismiss,
                    threeD = threeD,
                    coverSize = coverSize,
                    cornerRadius = 10.dp,
                    coverHidden = coverHidden,
                    onCoverBounds = onCoverBounds,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = edge)
                    .padding(bottom = bottomPad),
            ) {
                AmCoverTitleRow(
                    song = song,
                    isFavorite = isFavorite,
                    onToggleFavorite = onToggleFavorite,
                    menuExpanded = menuExpanded,
                    onMenuExpandedChange = onMenuExpandedChange,
                    onShareToFriend = onShareToFriend,
                    onOpenLyricMv = onOpenLyricMv,
                    onOpenLyricCard = onOpenLyricCard,
                    showLyricTranslation = showLyricTranslation,
                    onToggleLyricTranslation = onToggleLyricTranslation,
                    speed = speed,
                    sleepRemainingSeconds = sleepRemainingSeconds,
                    onOpenSpeedPicker = onOpenSpeedPicker,
                    onOpenSleepTimer = onOpenSleepTimer,
                    onOpenSoundEffect = onOpenSoundEffect,
                    onOpenDownload = onDownload,
                    soundEffectOn = soundEffectOn,
                    hideChrome = hideChrome,
                    onChromeBounds = onChromeBounds,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(titleHeight),
                )
                AmProgressRow(
                    positionMs = positionMs,
                    durationMs = durationMs,
                    isPlaying = isPlaying,
                    onSeek = onSeek,
                    chorus = chorus,
                    songKey = song.key,
                    chorusColors = chorusColors,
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
                AmVolumeRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(volumeHeight),
                )
                AmCoverToolbar(
                    playMode = playMode,
                    onCyclePlayMode = onCyclePlayMode,
                    onOpenLyrics = onOpenLyrics,
                    onOpenQueue = onOpenQueue,
                    hideChrome = hideChrome,
                    onChromeBounds = onChromeBounds,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(toolbarHeight),
                )
            }

            prepareState?.let { p ->
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = edge)
                        .padding(bottom = footer + 8.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.Panel))
                        .background(Color.Black.copy(alpha = 0.38f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        progress = { p.progress },
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                        trackColor = Color.White.copy(alpha = 0.18f),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "汽水音源完整解密中",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White,
                        )
                        Text(
                            text = "${(p.progress * 100).toInt()}% · ${p.stage}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.68f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AmCoverTitleRow(
    song: Song,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
    onShareToFriend: () -> Unit,
    onOpenLyricMv: () -> Unit,
    onOpenLyricCard: () -> Unit,
    showLyricTranslation: Boolean,
    onToggleLyricTranslation: () -> Unit,
    speed: Float,
    sleepRemainingSeconds: Long,
    onOpenSpeedPicker: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenSoundEffect: () -> Unit,
    onOpenDownload: () -> Unit,
    soundEffectOn: Boolean,
    hideChrome: (PlayerChromeElement) -> Boolean,
    onChromeBounds: (PlayerChromeElement, Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        AnimatedContent(
            targetState = song,
            transitionSpec = {
                fadeIn(tween(Motion.SWAP, delayMillis = 30)) togetherWith
                    fadeOut(tween(Motion.LIST_EXIT))
            },
            modifier = Modifier
                .weight(1f)
                .onGloballyPositioned { coords ->
                    onChromeBounds(PlayerChromeElement.Title, coords.boundsInRoot())
                }
                .graphicsLayer {
                    alpha = if (hideChrome(PlayerChromeElement.Title)) 0f else 1f
                },
            label = "amCoverMeta",
        ) { current ->
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = current.title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (current.artist.isNotBlank()) {
                    Spacer(Modifier.height(1.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ArtistNames(
                            artist = current.artist,
                            platform = current.platform,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.sp,
                                lineHeight = 17.sp,
                            ),
                            color = Color.White.copy(alpha = 0.68f),
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        AmRoundButton(
            onClick = onToggleFavorite,
            modifier = Modifier
                .onGloballyPositioned { coords ->
                    onChromeBounds(PlayerChromeElement.Favorite, coords.boundsInRoot())
                }
                .graphicsLayer {
                    alpha = if (hideChrome(PlayerChromeElement.Favorite)) 0f else 1f
                },
            size = 34.dp,
            haptic = true,
        ) {
            AmStarGlyph(
                filled = isFavorite,
                modifier = Modifier.size(19.dp),
                tint = Color.White.copy(alpha = if (isFavorite) 1f else 0.86f),
            )
        }
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .onGloballyPositioned { coords ->
                    onChromeBounds(PlayerChromeElement.More, coords.boundsInRoot())
                }
                .graphicsLayer {
                    alpha = if (hideChrome(PlayerChromeElement.More)) 0f else 1f
                },
        ) {
            AmRoundButton(
                onClick = { onMenuExpandedChange(true) },
                size = 34.dp,
            ) {
                AmMoreGlyph(modifier = Modifier.size(20.dp))
            }
            PlayerMoreMenu(
                expanded = menuExpanded,
                onDismiss = { onMenuExpandedChange(false) },
                isFavorite = isFavorite,
                onToggleFavorite = onToggleFavorite,
                onOpenLyricMv = onOpenLyricMv,
                onOpenLyricCard = onOpenLyricCard,
                showLyricTranslation = showLyricTranslation,
                onToggleLyricTranslation = onToggleLyricTranslation,
                speed = speed,
                sleepRemainingSeconds = sleepRemainingSeconds,
                onOpenSpeedPicker = onOpenSpeedPicker,
                onOpenSleepTimer = onOpenSleepTimer,
                onOpenSoundEffect = onOpenSoundEffect,
                onOpenDownload = onOpenDownload,
                soundEffectOn = soundEffectOn,
                onShareToFriend = onShareToFriend,
                offset = androidx.compose.ui.unit.DpOffset((-150).dp, 0.dp),
            )
        }
    }
}

/** 系统媒体音量条：沿用 AM++ 封面页的音量滑条与 Nova 的白色胶囊样式。 */
@Composable
private fun AmVolumeRow(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val audio = remember(context) { context.getSystemService(AudioManager::class.java) }
    var minLevel by remember { mutableIntStateOf(0) }
    var maxLevel by remember { mutableIntStateOf(0) }
    var level by remember { mutableIntStateOf(0) }
    var enabled by remember { mutableStateOf(false) }

    LaunchedEffect(audio) {
        val manager = audio ?: return@LaunchedEffect
        fun refresh() {
            runCatching {
                minLevel = if (Build.VERSION.SDK_INT >= 28) {
                    manager.getStreamMinVolume(AudioManager.STREAM_MUSIC)
                } else {
                    0
                }
                maxLevel = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                level = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
                enabled = maxLevel > minLevel && !manager.isVolumeFixed
            }.onFailure { enabled = false }
        }
        refresh()
        while (isActive) {
            delay(400)
            refresh()
        }
    }

    val fraction = if (maxLevel > minLevel) {
        ((level - minLevel).toFloat() / (maxLevel - minLevel)).coerceIn(0f, 1f)
    } else {
        0f
    }
    val apply: (Float) -> Unit = { target ->
        val manager = audio
        if (manager != null && enabled) {
            val targetLevel = minLevel + ((maxLevel - minLevel) * target.coerceIn(0f, 1f)).roundToInt()
            if (targetLevel != level) {
                runCatching {
                    manager.setStreamVolume(AudioManager.STREAM_MUSIC, targetLevel, 0)
                    level = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
                }.onFailure { enabled = false }
            }
        }
    }
    val tint = Color.White.copy(alpha = if (enabled) 0.68f else 0.30f)
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AmSpeakerGlyph(
            withWaves = false,
            modifier = Modifier.size(19.dp, 18.dp),
            tint = tint,
        )
        Spacer(Modifier.width(10.dp))
        AmCapsuleSlider(
            fraction = fraction,
            enabled = enabled,
            modifier = Modifier.weight(1f),
            onPreview = { f -> if (f != null) apply(f) },
            onCommit = { f -> apply(f) },
        )
        Spacer(Modifier.width(10.dp))
        AmSpeakerGlyph(
            withWaves = true,
            modifier = Modifier.size(21.dp, 18.dp),
            tint = tint,
        )
    }
}

@Composable
private fun AmCoverToolbar(
    playMode: PlayMode,
    onCyclePlayMode: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
    hideChrome: (PlayerChromeElement) -> Boolean,
    onChromeBounds: (PlayerChromeElement, Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AmTapBox(
            onClick = onCyclePlayMode,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            haptic = true,
            scale = 0.86f,
        ) {
            Icon(
                imageVector = when (playMode) {
                    PlayMode.LIST_LOOP -> Icons.Default.Repeat
                    PlayMode.SINGLE_LOOP -> Icons.Default.RepeatOne
                    PlayMode.SHUFFLE -> Icons.Default.Shuffle
                    PlayMode.SEQUENTIAL -> Icons.AutoMirrored.Filled.PlaylistPlay
                },
                contentDescription = playMode.label,
                modifier = Modifier.size(22.dp),
                tint = Color.White.copy(alpha = 0.72f),
            )
        }
        AmTapBox(
            onClick = onOpenLyrics,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            scale = 0.86f,
        ) {
            AmLyricsGlyph(modifier = Modifier.size(23.dp))
        }
        AmTapBox(
            onClick = onOpenQueue,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            scale = 0.86f,
        ) {
            // 只上报图标本身的 22dp 包围盒：飞向歌词页头部时会从无底圆图标长成 36dp 圆钮。
            Box(
                modifier = Modifier
                    .onGloballyPositioned { coords ->
                        onChromeBounds(PlayerChromeElement.Queue, coords.boundsInRoot())
                    }
                    .graphicsLayer {
                        alpha = if (hideChrome(PlayerChromeElement.Queue)) 0f else 1f
                    },
            ) {
                AmQueueGlyph(
                    modifier = Modifier.size(22.dp),
                    tint = Color.White.copy(alpha = 0.68f),
                )
            }
        }
    }
}
