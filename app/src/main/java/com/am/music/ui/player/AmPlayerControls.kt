package com.am.music.ui.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.am.music.ui.components.rememberSmoothPosition
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressFeedback
import com.am.music.util.formatDuration
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * AM++ 风格歌词页（打开歌词后的整页）的头部与底部控件。
 *
 * 版式对齐 AM++ 手机端播放页：
 * - 顶部：小封面 + 歌名/歌手 + 收藏星标 + 更多；
 * - 底部：进度条（已播 / 剩余）→ 上一首 / 播放暂停 / 下一首 → 音量条 → 歌词 / 清屏 / 队列。
 *
 * 这里只做 Nova 自己的界面实现，所有控制都接回 Nova 现有的播放能力。
 */
internal val AmHeaderHeight = 44.dp

/** 剩余时间显示成「-1:26」。 */
internal fun formatRemaining(durationMs: Long, positionMs: Long): String {
    val remaining = (durationMs - positionMs).coerceAtLeast(0L)
    return "-" + formatDuration(remaining)
}

/** 音量进度 → 系统媒体音量档位（0..1 映射到 min..max）。 */
internal fun volumeLevelFor(fraction: Float, min: Int, max: Int): Int {
    if (max <= min) return min.coerceAtLeast(0)
    return min + (fraction.coerceIn(0f, 1f) * (max - min)).roundToInt()
}

/** 系统媒体音量档位 → 0..1 的条位置。 */
internal fun volumeFraction(level: Int, min: Int, max: Int): Float {
    if (max <= min || level < 0) return 0f
    return ((level - min).toFloat() / (max - min)).coerceIn(0f, 1f)
}

@Composable
internal fun AmPlayerHeader(
    title: String,
    artist: String,
    coverModel: Any?,
    isFavorite: Boolean,
    speed: Float,
    sleepRemainingSeconds: Long,
    soundEffectOn: Boolean,
    onBackToCover: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenSpeedPicker: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenSoundEffect: () -> Unit,
    onOpenDownload: () -> Unit,
    onShareToFriend: () -> Unit,
    onEnterClearScreen: () -> Unit,
    onOpenLyricMv: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val headerTapInteraction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左侧：小封面 + 歌名歌手；点一下回 Nova 的大封面页
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(12.dp))
                .pressFeedback(scale = 0.98f)
                .clickable(
                    interactionSource = headerTapInteraction,
                    indication = null,
                    role = Role.Button,
                    onClick = onBackToCover,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(AmHeaderHeight)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                if (coverModel != null) {
                    AsyncImage(
                        model = coverModel,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = Color.White.copy(alpha = 0.7f),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                AnimatedContent(
                    targetState = title,
                    transitionSpec = { fadeIn(tween(Motion.FAST)) togetherWith fadeOut(tween(Motion.MICRO)) },
                    label = "amHeaderTitle",
                ) { text ->
                    Text(
                        text = text,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(2.dp))
                AnimatedContent(
                    targetState = artist,
                    transitionSpec = { fadeIn(tween(Motion.FAST)) togetherWith fadeOut(tween(Motion.MICRO)) },
                    label = "amHeaderArtist",
                ) { text ->
                    Text(
                        text = text,
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        AmRoundButton(onClick = onToggleFavorite, haptic = true) {
            AmStarGlyph(
                filled = isFavorite,
                modifier = Modifier.size(20.dp),
                tint = Color.White.copy(alpha = if (isFavorite) 1f else 0.88f),
            )
        }
        Spacer(Modifier.width(6.dp))
        Box {
            AmRoundButton(onClick = { menuExpanded = true }) {
                AmMoreGlyph(modifier = Modifier.size(20.dp))
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                offset = DpOffset((-150).dp, 0.dp),
            ) {
                DropdownMenuItem(
                    text = { Text(if (isFavorite) "取消收藏" else "收藏") },
                    leadingIcon = {
                        Icon(
                            imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = null,
                            tint = if (isFavorite) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    },
                    onClick = {
                        onToggleFavorite()
                        menuExpanded = false
                    },
                )
                DropdownMenuItem(
                    text = { Text("分享给好友") },
                    leadingIcon = { Icon(Icons.Default.MusicNote, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onShareToFriend()
                    },
                )
                DropdownMenuItem(
                    text = { Text("清屏模式") },
                    leadingIcon = { Icon(Icons.Default.Fullscreen, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onEnterClearScreen()
                    },
                )
                DropdownMenuItem(
                    text = { Text("歌词 MV") },
                    leadingIcon = { Icon(Icons.Default.Movie, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onOpenLyricMv()
                    },
                )
                DropdownMenuItem(
                    text = { Text(if (soundEffectOn) "音效 · 已开" else "音效") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = if (soundEffectOn) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onOpenSoundEffect()
                    },
                )
                DropdownMenuItem(
                    text = { Text("下载 / 保存到手机") },
                    leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onOpenDownload()
                    },
                )
                DropdownMenuItem(
                    text = { Text("倍速 " + formatSpeed(speed)) },
                    leadingIcon = { Icon(Icons.Default.Speed, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onOpenSpeedPicker()
                    },
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            if (sleepRemainingSeconds > 0L) {
                                "定时关闭 · 还剩 ${formatCountdown(sleepRemainingSeconds)}"
                            } else {
                                "定时关闭"
                            }
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.Bedtime, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onOpenSleepTimer()
                    },
                )
            }
        }
    }
}

/**
 * 进度条：细胶囊轨道，按下变粗一点；拖动时左侧时间实时跟着走，松手才真正 seek。
 */
@Composable
internal fun AmProgressRow(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val smoothPosition = rememberSmoothPosition(positionMs, isPlaying)
    var scrubFraction by remember { mutableStateOf<Float?>(null) }
    val total = durationMs.coerceAtLeast(0L)
    val displayMs = scrubFraction?.let { (it * total).toLong() } ?: smoothPosition.coerceIn(0L, maxOf(total, 0L))
    val fraction = if (total > 0L) (displayMs.toFloat() / total).coerceIn(0f, 1f) else 0f
    val timeColor by animateColorAsState(
        targetValue = if (scrubFraction != null) Color.White else Color.White.copy(alpha = 0.78f),
        animationSpec = tween(Motion.FAST),
        label = "amProgressTimeColor",
    )
    val timeStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 12.sp,
        color = timeColor,
        fontFeatureSettings = "tnum",
    )

    Column(modifier = modifier, verticalArrangement = Arrangement.Center) {
        AmCapsuleSlider(
            fraction = fraction,
            enabled = total > 0L,
            onPreview = { f -> scrubFraction = f },
            onCommit = { f -> onSeek((f * total).toLong()) },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 1.dp),
        ) {
            Text(text = formatDuration(displayMs), style = timeStyle)
            Spacer(Modifier.weight(1f))
            Text(text = formatRemaining(total, displayMs), style = timeStyle)
        }
    }
}

/** 传输键：上一首 / 播放暂停 / 下一首，等距排开。 */
@Composable
internal fun AmTransportRow(
    isPlaying: Boolean,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.weight(0.4f))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
            AmTapBox(onClick = onPrevious, modifier = Modifier.size(64.dp), haptic = true, scale = 0.86f) {
                AmSkipGlyph(forward = false, modifier = Modifier.size(36.dp, 24.dp))
            }
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
            AmTapBox(onClick = onTogglePlayPause, modifier = Modifier.size(72.dp), haptic = true, scale = 0.88f) {
                AnimatedContent(
                    targetState = isPlaying,
                    transitionSpec = {
                        (fadeIn(tween(Motion.FAST, delayMillis = 20)) +
                            scaleIn(Motion.pop(), initialScale = 0.6f)) togetherWith
                            (fadeOut(tween(Motion.MICRO)) + scaleOut(tween(Motion.MICRO), targetScale = 0.84f))
                    },
                    label = "amPlayPause",
                ) { playing ->
                    AmPlayPauseGlyph(playing = playing, modifier = Modifier.size(42.dp, 38.dp))
                }
            }
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
            AmTapBox(onClick = onNext, modifier = Modifier.size(64.dp), haptic = true, scale = 0.86f) {
                AmSkipGlyph(forward = true, modifier = Modifier.size(36.dp, 24.dp))
            }
        }
        Spacer(Modifier.weight(0.4f))
    }
}

/** 系统媒体音量滑条：左小喇叭、右大喇叭，拖动直接调系统媒体音量。 */
@Composable
internal fun AmVolumeRow(modifier: Modifier = Modifier) {
    val volume = rememberMusicVolume(active = true)
    var preview by remember { mutableStateOf<Float?>(null) }
    val level = preview?.let { volumeLevelFor(it, volume.min, volume.max) } ?: volume.level
    val fraction = volumeFraction(level, volume.min, volume.max)
    val enabled = volume.enabled
    val tint = Color.White.copy(alpha = if (enabled) 0.78f else 0.32f)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AmSpeakerGlyph(withWaves = false, modifier = Modifier.size(24.dp, 22.dp), tint = tint)
        AmCapsuleSlider(
            fraction = fraction,
            enabled = enabled,
            height = 44.dp,
            onPreview = { f ->
                preview = f
                if (f != null) volume.set(f)
            },
            onCommit = { f ->
                volume.set(f)
                preview = null
            },
            modifier = Modifier.weight(1f),
        )
        AmSpeakerGlyph(withWaves = true, modifier = Modifier.size(30.dp, 22.dp), tint = tint)
    }
}

/** 底栏三个图标：歌词（当前选中，点一下回封面）/ 清屏 / 队列。 */
@Composable
internal fun AmPlayerToolbar(
    onBackToCover: () -> Unit,
    onEnterClearScreen: () -> Unit,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AmTapBox(
            onClick = onBackToCover,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            scale = 0.9f,
        ) {
            AmLyricsBubbleBadge(modifier = Modifier.size(28.dp), alpha = 0.62f)
        }
        AmTapBox(
            onClick = onEnterClearScreen,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            scale = 0.9f,
        ) {
            Icon(
                imageVector = Icons.Default.Fullscreen,
                contentDescription = "清屏模式",
                modifier = Modifier.size(23.dp),
                tint = Color.White.copy(alpha = 0.62f),
            )
        }
        AmTapBox(
            onClick = onOpenQueue,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            scale = 0.9f,
        ) {
            AmQueueGlyph(modifier = Modifier.size(24.dp))
        }
    }
}

/**
 * 通用胶囊滑条：细轨道 + 白色已播段；按下时轨道略微变粗。
 * 进度条与音量条共用同一套手势：按下即预览，拖动持续回调，松手提交。
 */
@Composable
internal fun AmCapsuleSlider(
    fraction: Float,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    height: Dp = 26.dp,
    onPreview: ((Float?) -> Unit)? = null,
    onCommit: (Float) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val thickness by animateDpAsState(
        targetValue = if (pressed) 11.dp else 7.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f),
        label = "amSliderThickness",
    )
    val latestPreview by rememberUpdatedState(onPreview)
    val latestCommit by rememberUpdatedState(onCommit)
    Canvas(
        modifier = modifier
            .height(height)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    pressed = true
                    var f = (down.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    latestPreview?.invoke(f)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        f = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        latestPreview?.invoke(f)
                        change.consume()
                    }
                    pressed = false
                    latestPreview?.invoke(null)
                    latestCommit(f)
                }
            },
    ) {
        val w = size.width
        val h = size.height
        val bar = thickness.toPx()
        val cy = h / 2f
        val radius = CornerRadius(bar / 2f, bar / 2f)
        val alpha = if (enabled) 1f else 0.35f
        drawRoundRect(
            color = Color.White.copy(alpha = 0.30f * alpha),
            topLeft = Offset(0f, cy - bar / 2f),
            size = Size(w, bar),
            cornerRadius = radius,
        )
        val fill = w * fraction.coerceIn(0f, 1f)
        if (fill > 0f) {
            drawRoundRect(
                color = Color.White.copy(alpha = 0.95f * alpha),
                topLeft = Offset(0f, cy - bar / 2f),
                size = Size(fill, bar),
                cornerRadius = radius,
            )
        }
    }
}

/** 系统媒体音量：读当前档位 + 监听系统音量变化，拖动时同步写回。 */
private class MusicVolume(context: Context) {
    private val audio by lazy { context.getSystemService(AudioManager::class.java) }
    var min by mutableIntStateOf(0)
        private set
    var max by mutableIntStateOf(0)
        private set
    var level by mutableIntStateOf(-1)
        private set
    var enabled by mutableStateOf(false)
        private set

    fun refresh() {
        val manager = audio ?: return
        try {
            min = if (Build.VERSION.SDK_INT >= 28) {
                manager.getStreamMinVolume(AudioManager.STREAM_MUSIC)
            } else {
                0
            }
            max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            level = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
            enabled = max > min && !manager.isVolumeFixed
        } catch (_: RuntimeException) {
            enabled = false
        }
    }

    fun set(fraction: Float) {
        val manager = audio ?: return
        val target = volumeLevelFor(fraction, min, max)
        if (!enabled || target == level) return
        try {
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        } catch (_: RuntimeException) {
            refresh()
            enabled = false
            return
        }
        // 安全音量 / 路由限制可能覆盖请求值，按系统实际值回读
        refresh()
    }
}

@Composable
private fun rememberMusicVolume(active: Boolean): MusicVolume {
    val context = LocalContext.current.applicationContext
    val volume = remember(context) { MusicVolume(context) }
    LaunchedEffect(context, volume, active) {
        volume.refresh()
        if (!active) return@LaunchedEffect
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                volume.refresh()
            }
        }
        val filter = IntentFilter().apply {
            addAction("android.media.VOLUME_CHANGED_ACTION")
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            addAction(Intent.ACTION_HEADSET_PLUG)
        }
        val registered = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
        }.isSuccess
        try {
            while (true) {
                delay(500)
                volume.refresh()
            }
        } finally {
            if (registered) {
                runCatching { context.unregisterReceiver(receiver) }
            }
        }
    }
    return volume
}