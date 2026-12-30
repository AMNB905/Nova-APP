package com.am.music.ui.components

import android.content.res.Configuration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.playback.PlaybackState
import com.am.music.ui.glass.AdvancedGlassRole
import com.am.music.ui.glass.AdvancedGlassSurface
import com.am.music.ui.glass.enhancedGlassRim
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

/** 尺寸与判断完全对齐 NeriPlayer 的 NeriMiniPlayerDefaults。 */
object NeriMiniPlayerDefaults {
    val Height = 64.dp
    val ContentVerticalPadding = 8.dp
    val ContentHorizontalPadding = 12.dp
    val ContentSpacing = 12.dp
    val CoverSize = 40.dp
    val ControlButtonSize = 48.dp
    val MinMetadataWidthWithSkipControls = 144.dp
}

private const val PHONE_SMALLEST_SCREEN_WIDTH_DP = 600

internal fun shouldShowMiniPlayerSkipControls(
    smallestScreenWidthDp: Int,
    availableSurfaceWidth: Dp,
    uiMode: Int
): Boolean {
    val isCar = (uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_CAR
    val compact = smallestScreenWidthDp < PHONE_SMALLEST_SCREEN_WIDTH_DP && !isCar
    val controlSize = if (compact) 36.dp else NeriMiniPlayerDefaults.ControlButtonSize
    val requiredWidth = NeriMiniPlayerDefaults.ContentHorizontalPadding * 2 +
        NeriMiniPlayerDefaults.CoverSize + NeriMiniPlayerDefaults.ContentSpacing * 2 +
        controlSize * 3 + 4.dp
    return availableSurfaceWidth >= requiredWidth
}

private const val DragOpenProgressThreshold = 0.3f
private const val DragOpenFlingVelocity = -900f
private const val DragCancelFlingVelocity = 600f

internal fun shouldOpenNowPlayingFromDrag(progress: Float, velocityY: Float): Boolean = when {
    velocityY > DragCancelFlingVelocity -> false
    velocityY < DragOpenFlingVelocity && progress > 0.04f -> true
    else -> progress > DragOpenProgressThreshold
}

/**
 * 完整移植自 NeriPlayer 的悬浮播放器：
 * - 24dp 内外边距的 clean 风格玻璃胶囊（实际胶囊高 58dp，总占位 64dp）
 * - 40dp 封面 + 歌名/歌手 + Neri 判定的上一首/播放/下一首
 * - 左右滑切歌带阻尼回弹；上滑时容器形变跟随手指实时展开播放页，松手按进度/速度判定打开或收回
 */
@Composable
fun NeriMiniPlayerBar(
    stateFlow: StateFlow<PlaybackState>,
    onOpenPlayer: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onDragOpen: (Float) -> Unit,
    onDragRelease: (open: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onAddToRoom: (() -> Unit)? = null,
) {
    val state by stateFlow.collectAsStateWithLifecycle()
    val song = state.currentSong
    val hasSong = song != null
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    val context = LocalContext.current
    val sharedCoverFlight = LocalSharedCoverFlight.current
    val latestOpen by rememberUpdatedState(onOpenPlayer)
    val latestPrevious by rememberUpdatedState(onPrevious)
    val latestToggle by rememberUpdatedState(onTogglePlayPause)
    val latestNext by rememberUpdatedState(onNext)
    val latestDragOpen by rememberUpdatedState(onDragOpen)
    val latestDragRelease by rememberUpdatedState(onDragRelease)
    val currentHasSong by rememberUpdatedState(hasSong)

    val shape = RoundedCornerShape(22.dp)
    val coverShape = RoundedCornerShape(10.dp)
    val coverCornerPx = with(density) { 10.dp.toPx() }
    val coverBitmap = rememberMiniCoverBitmap(song)
    val miniContentColor = MaterialTheme.colorScheme.onSurface
    val capsuleColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 1f)
    SideEffect {
        sharedCoverFlight?.miniPlayerContainerColor = capsuleColor
        sharedCoverFlight?.setMiniCoverBitmap(coverBitmap)
    }

    val swipeOffset = remember { Animatable(0f) }
    val coroutineScope = rememberCoroutineScope()
    val swipeThresholdPx = with(density) { 72.dp.toPx() }
    val reboundPeakPx = with(density) { 52.dp.toPx() }
    var dragDistancePx by remember { mutableFloatStateOf(0f) }
    var swipeJob by remember { mutableStateOf<Job?>(null) }
    fun resistedOffset(distancePx: Float): Float {
        if (distancePx == 0f) return 0f
        return sign(distancePx) * reboundPeakPx * (1f - exp(-abs(distancePx) / reboundPeakPx))
    }
    fun animateSwipeRelease(targetDirection: Float, onComplete: () -> Unit) {
        swipeJob?.cancel()
        swipeJob = coroutineScope.launch {
            swipeOffset.animateTo(
                targetValue = targetDirection * reboundPeakPx,
                animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing)
            )
            swipeOffset.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)
            )
            onComplete()
        }
    }

    val openDragDistancePx = with(density) { (config.screenHeightDp.dp * 0.5f).toPx() }
    val enabled = hasSong

    AdvancedGlassSurface(
        role = AdvancedGlassRole.MiniPlayer,
        modifier = modifier
            .fillMaxWidth()
            .height(NeriMiniPlayerDefaults.Height)
            .padding(horizontal = 16.dp)
            .padding(bottom = 6.dp)
            .onGloballyPositioned { coordinates ->
                sharedCoverFlight?.reportMiniPlayerContainer(coordinates.boundsInWindow())
            }
            .clip(shape)
            .then(
                Modifier.enhancedGlassRim(shape, MaterialTheme.colorScheme.surface.luminance() < 0.5f)
            )
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = {
                        swipeJob?.cancel()
                        dragDistancePx = 0f
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        dragDistancePx += dragAmount
                        swipeJob?.cancel()
                        swipeJob = coroutineScope.launch {
                            swipeOffset.snapTo(resistedOffset(dragDistancePx))
                        }
                    },
                    onDragCancel = {
                        dragDistancePx = 0f
                        swipeJob?.cancel()
                        swipeJob = coroutineScope.launch {
                            swipeOffset.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)
                            )
                        }
                    },
                    onDragEnd = {
                        val finalDistancePx = dragDistancePx
                        dragDistancePx = 0f
                        when {
                            finalDistancePx <= -swipeThresholdPx -> animateSwipeRelease(
                                targetDirection = -1f,
                                onComplete = { if (currentHasSong) latestNext() }
                            )
                            finalDistancePx >= swipeThresholdPx -> animateSwipeRelease(
                                targetDirection = 1f,
                                onComplete = { if (currentHasSong) latestPrevious() }
                            )
                            else -> {
                                swipeJob?.cancel()
                                swipeJob = coroutineScope.launch {
                                    swipeOffset.animateTo(
                                        targetValue = 0f,
                                        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)
                                    )
                                }
                            }
                        }
                    }
                )
            }
            .pointerInput(enabled, density.density, openDragDistancePx) {
                if (!enabled) return@pointerInput
                val tracker = VelocityTracker()
                var dragTotalPx = 0f
                var dragActivated = false
                fun dragProgress() = (-dragTotalPx / openDragDistancePx).coerceIn(0f, 1f)
                detectVerticalDragGestures(
                    onDragStart = {
                        tracker.resetTracking()
                        dragTotalPx = 0f
                        dragActivated = false
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        dragTotalPx += dragAmount
                        if (dragTotalPx < 0f) dragActivated = true
                        if (dragActivated) latestDragOpen(dragProgress())
                    },
                    onDragEnd = {
                        if (dragActivated) {
                            val progress = dragProgress()
                            val open = shouldOpenNowPlayingFromDrag(
                                progress, tracker.calculateVelocity().y / density.density
                            )
                            latestDragRelease(open)
                        }
                    },
                    onDragCancel = {
                        if (dragActivated) latestDragRelease(false)
                    }
                )
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                if (enabled) latestOpen()
            },
        shape = shape,
        fallbackColor = capsuleColor,
        tintColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val showSkipControls = shouldShowMiniPlayerSkipControls(
                config.smallestScreenWidthDp, maxWidth, config.uiMode
            )
            val compactControls = config.smallestScreenWidthDp < PHONE_SMALLEST_SCREEN_WIDTH_DP &&
                (config.uiMode and Configuration.UI_MODE_TYPE_MASK) != Configuration.UI_MODE_TYPE_CAR
            val controlButtonSize = if (compactControls) 36.dp else NeriMiniPlayerDefaults.ControlButtonSize
            val roomButtonSize = if (compactControls) 32.dp else 36.dp
            val controlsSpacing = if (compactControls) 2.dp else 0.dp
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NeriMiniPlayerDefaults.ContentSpacing),
                modifier = Modifier
                    .graphicsLayer {
                        translationX = swipeOffset.value
                        val offsetRatio = (abs(swipeOffset.value) / reboundPeakPx).coerceIn(0f, 1f)
                        scaleX = 1f - offsetRatio * 0.025f
                        scaleY = 1f - offsetRatio * 0.025f
                    }
                    .padding(
                        horizontal = NeriMiniPlayerDefaults.ContentHorizontalPadding,
                        vertical = NeriMiniPlayerDefaults.ContentVerticalPadding
                    )
            ) {
                Box(
                    modifier = Modifier
                        .size(NeriMiniPlayerDefaults.CoverSize)
                        .onGloballyPositioned { coords ->
                            sharedCoverFlight?.reportMiniCover(coords, coverCornerPx)
                        }
                        .then(
                            if (sharedCoverFlight != null) {
                                Modifier.graphicsLayer {
                                    alpha = if (sharedCoverFlight.hidesMiniCover) 0f else 1f
                                }
                            } else Modifier
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (song != null) {
                        AlbumArt(
                            uri = song.artworkUri,
                            songKey = song.key,
                            size = NeriMiniPlayerDefaults.CoverSize,
                            shape = coverShape,
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(NeriMiniPlayerDefaults.CoverSize)
                                .clip(coverShape)
                                .graphicsLayer { alpha = 0.9f },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MusicNote,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song?.title ?: "未在播放",
                        style = MaterialTheme.typography.titleMedium,
                        color = miniContentColor,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = song?.artist?.takeIf { it.isNotBlank() } ?: "Nova",
                        style = MaterialTheme.typography.bodyMedium,
                        color = miniContentColor.copy(alpha = 0.8f),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(controlsSpacing)
                ) {
                    if (onAddToRoom != null) {
                        NeriMiniIconButton(
                            onClick = onAddToRoom,
                            enabled = true,
                            size = roomButtonSize
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Group,
                                contentDescription = "给一起听加歌",
                                tint = miniContentColor,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    if (showSkipControls) {
                        NeriMiniIconButton(
                            onClick = { latestPrevious() },
                            enabled = enabled,
                            size = controlButtonSize
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipPrevious,
                                contentDescription = "上一首",
                                tint = if (enabled) miniContentColor else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                            )
                        }
                    }
                    NeriMiniIconButton(
                        onClick = { latestToggle() },
                        enabled = enabled,
                        size = if (showSkipControls) controlButtonSize else 40.dp
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (state.isPlaying) "暂停" else "播放",
                            tint = if (enabled) miniContentColor else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                            modifier = Modifier.size(if (compactControls) 22.dp else 26.dp)
                        )
                    }
                    if (showSkipControls) {
                        NeriMiniIconButton(
                            onClick = { latestNext() },
                            enabled = enabled,
                            size = controlButtonSize
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipNext,
                                contentDescription = "下一首",
                                tint = if (enabled) miniContentColor else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NeriMiniIconButton(
    onClick: () -> Unit,
    enabled: Boolean,
    size: Dp,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    Box(
        modifier = Modifier
            .size(size)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                context.performHapticFeedback()
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}


