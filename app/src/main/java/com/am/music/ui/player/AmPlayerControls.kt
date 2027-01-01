package com.am.music.ui.player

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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.am.music.data.model.SongChorus
import com.am.music.ui.components.coverArtDecodePx
import com.am.music.ui.components.rememberCoverArtRequest
import com.am.music.ui.components.rememberSmoothPosition
import com.am.music.ui.theme.Motion
import com.am.music.util.formatDuration

/**
 * 歌词页（打开歌词后的整页）的头部与底部控件。
 *
 * 版式延续 AM++ 手机端播放页：
 * - 顶部：小封面 + 歌名/歌手 + 播放列表 + 收藏星标 + 更多；
 * - 底部：进度条（已播 / 剩余）→ 上一首 / 播放暂停 / 下一首。
 *
 * 音量条与返回按钮已移除；回封面统一走系统返回键。
 */
internal val AmHeaderHeight = 44.dp

/** 剩余时间显示成「-1:26」。 */
internal fun formatRemaining(durationMs: Long, positionMs: Long): String {
    val remaining = (durationMs - positionMs).coerceAtLeast(0L)
    return "-" + formatDuration(remaining)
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
    onToggleFavorite: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenSpeedPicker: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenSoundEffect: () -> Unit,
    onOpenDownload: () -> Unit,
    onShareToFriend: () -> Unit,
    onOpenLyricMv: () -> Unit,
    onOpenLyricCard: () -> Unit,
    showLyricTranslation: Boolean,
    onToggleLyricTranslation: () -> Unit,
    /** 一镜到底期间隐藏头部小封面；图片仍保持组合与加载，落位时切回无空帧。 */
    hideCover: () -> Boolean = { false },
    onCoverBounds: (Rect) -> Unit = {},
    /** 封面页 ↔ 歌词页共享的头部文字与按钮：飞行期间隐藏原位并上报包围盒。 */
    hideChrome: (PlayerChromeElement) -> Boolean = { false },
    onChromeBounds: (PlayerChromeElement, Rect) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val coverPx = coverArtDecodePx(AmHeaderHeight, density)
    val coverRequest = rememberCoverArtRequest(coverModel, coverPx, crossfade = false)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左侧：小封面 + 歌名歌手（纯信息展示，不再作为返回按钮）
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(AmHeaderHeight)
                    .graphicsLayer { alpha = if (hideCover()) 0f else 1f }
                    .clip(RoundedCornerShape(10.dp))
                    .onGloballyPositioned { coords ->
                        onCoverBounds(coords.boundsInRoot())
                    }
                    .background(Color.White.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                if (coverRequest != null) {
                    AsyncImage(
                        model = coverRequest,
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
            Column(
                modifier = Modifier
                    .weight(1f)
                    .onGloballyPositioned { coords ->
                        onChromeBounds(PlayerChromeElement.Title, coords.boundsInRoot())
                    }
                    .graphicsLayer {
                        alpha = if (hideChrome(PlayerChromeElement.Title)) 0f else 1f
                    },
            ) {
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
        Spacer(Modifier.width(6.dp))
        AmRoundButton(
            onClick = onOpenQueue,
            modifier = Modifier
                .onGloballyPositioned { coords ->
                    onChromeBounds(PlayerChromeElement.Queue, coords.boundsInRoot())
                }
                .graphicsLayer {
                    alpha = if (hideChrome(PlayerChromeElement.Queue)) 0f else 1f
                },
        ) {
            AmQueueGlyph(modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(4.dp))
        AmRoundButton(
            onClick = onToggleFavorite,
            modifier = Modifier
                .onGloballyPositioned { coords ->
                    onChromeBounds(PlayerChromeElement.Favorite, coords.boundsInRoot())
                }
                .graphicsLayer {
                    alpha = if (hideChrome(PlayerChromeElement.Favorite)) 0f else 1f
                },
            haptic = true,
        ) {
            AmStarGlyph(
                filled = isFavorite,
                modifier = Modifier.size(20.dp),
                tint = Color.White.copy(alpha = if (isFavorite) 1f else 0.88f),
            )
        }
        Spacer(Modifier.width(4.dp))
        Box(
            modifier = Modifier
                .onGloballyPositioned { coords ->
                    onChromeBounds(PlayerChromeElement.More, coords.boundsInRoot())
                }
                .graphicsLayer {
                    alpha = if (hideChrome(PlayerChromeElement.More)) 0f else 1f
                },
        ) {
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
                    text = { Text("歌词 MV") },
                    leadingIcon = { Icon(Icons.Default.Movie, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onOpenLyricMv()
                    },
                )
                DropdownMenuItem(
                    text = { Text("歌词卡片") },
                    leadingIcon = { Icon(Icons.Default.Photo, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onOpenLyricCard()
                    },
                )
                DropdownMenuItem(
                    text = { Text(if (showLyricTranslation) "显示翻译 · 已开" else "显示翻译") },
                    leadingIcon = {
                        Box(
                            modifier = Modifier.size(24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "译",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (showLyricTranslation) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    },
                    onClick = {
                        menuExpanded = false
                        onToggleLyricTranslation()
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
 * 有高潮信息时轨道在副歌区间自然隆起（NeriPlayer 同款），点按隆起跳到副歌起点。
 */
@Composable
internal fun AmProgressRow(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    chorus: SongChorus? = null,
    songKey: String? = null,
    chorusColors: List<Color> = emptyList(),
) {
    val smoothPosition = rememberSmoothPosition(positionMs, isPlaying)
    var scrubFraction by remember { mutableStateOf<Float?>(null) }
    val total = durationMs.coerceAtLeast(0L)
    val displayMs = scrubFraction?.let { (it * total).toLong() } ?: smoothPosition.coerceIn(0L, maxOf(total, 0L))
    val fraction = if (total > 0L) (displayMs.toFloat() / total).coerceIn(0f, 1f) else 0f
    // 点按吸附用「真实播放进度」，不能用拖动预览值：正在副歌里时允许段内微调
    val playbackFraction = if (total > 0L) {
        (smoothPosition.coerceIn(0L, total).toFloat() / total).coerceIn(0f, 1f)
    } else {
        0f
    }
    // 高潮配色优先跟当前封面走（和 NeriPlayer 的情绪色同一角色：入口 / 顶点 / 出口）；
    // 取色不可用时退回主题强调色。播放页固定深色底，浅色主题的墨黑 primary 不能直接用。
    val themePrimary = MaterialTheme.colorScheme.primary
    val fallbackAccent = if (themePrimary.luminance() < 0.25f) Color.White else themePrimary
    val accents = remember(chorusColors, fallbackAccent) {
        chorusColors.filter { it.alpha > 0f }.take(3).ifEmpty { listOf(fallbackAccent) }
    }
    val chorusAccent = rememberChorusAccent(
        trackKey = songKey,
        durationMs = total,
        accents = accents,
        chorus = chorus,
        enabled = total > 0L,
    )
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
            chorusAccent = chorusAccent,
            resolveTap = { downFraction ->
                chorusAccent?.resolveTap(downFraction, playbackFraction) ?: downFraction
            },
            isPlaying = isPlaying,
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


/**
 * 通用胶囊滑条：细轨道 + 白色已播段；按下时轨道略微变粗。
 * 进度条使用这套手势：按下即预览，拖动持续回调，松手提交。
 * 有 [chorusAccent] 时轨道在副歌区间隆起，并在松手时把「落点在高潮段里的点按」吸附到高潮起点。
 */
@Composable
internal fun AmCapsuleSlider(
    fraction: Float,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    height: Dp = 26.dp,
    onPreview: ((Float?) -> Unit)? = null,
    onCommit: (Float) -> Unit,
    chorusAccent: ChorusAccent? = null,
    resolveTap: ((Float) -> Float)? = null,
    isPlaying: Boolean = false,
) {
    var pressed by remember { mutableStateOf(false) }
    val thickness by animateDpAsState(
        targetValue = if (pressed) 11.dp else 7.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f),
        label = "amSliderThickness",
    )
    val latestPreview by rememberUpdatedState(onPreview)
    val latestCommit by rememberUpdatedState(onCommit)
    val latestResolveTap by rememberUpdatedState(resolveTap)
    val chorusPhase = rememberChorusPhase(isPlaying = isPlaying, active = chorusAccent != null)
    val chorusBasePath = remember { Path() }
    val chorusActivePath = remember { Path() }
    Canvas(
        modifier = modifier
            .height(height)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    pressed = true
                    val width = size.width.coerceAtLeast(1)
                    val downFraction = (down.position.x / width).coerceIn(0f, 1f)
                    var f = downFraction
                    var dragged = false
                    val slop = viewConfiguration.touchSlop
                    latestPreview?.invoke(f)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        if (!dragged && (change.position - down.position).getDistance() > slop) {
                            dragged = true
                        }
                        f = (change.position.x / width).coerceIn(0f, 1f)
                        latestPreview?.invoke(f)
                        change.consume()
                    }
                    pressed = false
                    latestPreview?.invoke(null)
                    val resolver = latestResolveTap
                    val commit = if (!dragged && resolver != null) resolver(downFraction) else f
                    latestCommit(commit)
                }
            },
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val bar = thickness.toPx()
        val half = bar / 2f
        val alpha = if (enabled) 1f else 0.35f
        val activeColor = Color.White.copy(alpha = 0.95f * alpha)
        val inactiveColor = Color.White.copy(alpha = 0.30f * alpha)
        val chorusInk = chorusAccent?.ink(
            size = Size(w, h),
            density = this,
            ink = SeekTrackInk(active = activeColor, inactive = inactiveColor),
        )
        if (chorusInk != null) {
            drawFlatChorusTrack(
                progress = fraction,
                phase = chorusPhase(),
                half = half,
                chorus = chorusInk,
                basePath = chorusBasePath,
                activePath = chorusActivePath,
            )
        } else {
            val cy = h / 2f
            val radius = CornerRadius(half, half)
            drawRoundRect(
                color = inactiveColor,
                topLeft = Offset(0f, cy - half),
                size = Size(w, bar),
                cornerRadius = radius,
            )
            val fill = w * fraction.coerceIn(0f, 1f)
            if (fill > 0f) {
                drawRoundRect(
                    color = activeColor,
                    topLeft = Offset(0f, cy - half),
                    size = Size(fill, bar),
                    cornerRadius = radius,
                )
            }
        }
    }
}