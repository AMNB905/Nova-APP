package com.am.music.ui.player

import com.am.music.ui.theme.Radius
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.cover.CoverOverrideStore
import com.am.music.data.cover.CoverTransform
import com.am.music.data.cover.CustomCover
import com.am.music.playback.PlaybackNotice
import com.am.music.playback.SoundEffects
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.SleepTimerDialog
import com.am.music.ui.components.DownloadDialog
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.social.ShareSongSheet
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressFeedback
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PlayerTopBar(
    visible: Boolean,
    isFavorite: Boolean,
    onBack: () -> Unit,
    onToggleFavorite: () -> Unit,
    onEnterClearScreen: () -> Unit,
    onOpenLyricMv: () -> Unit,
    speed: Float,
    sleepRemainingSeconds: Long,
    onOpenSpeedPicker: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenSoundEffect: () -> Unit,
    onOpenDownload: () -> Unit,
    soundEffectOn: Boolean,
    onShareToFriend: () -> Unit,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** 歌词页里在顶栏下滑 → 回封面（歌词页改由 Glow 舞台接管触摸后，回封面的手势收在顶栏这条空白上）。 */
    onSwipeDownToCover: (() -> Unit)? = null,
    /** 歌词页才出现的菜单项：进逐句对齐（舞台里的歌词不支持长按）。 */
    showAlignLyricsItem: Boolean = false,
    onStartLyricAlign: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val swipeModifier = if (onSwipeDownToCover != null) {
        val thresholdPx = with(density) { 36.dp.toPx() }
        Modifier.pointerInput(onSwipeDownToCover) {
            var total = 0f
            detectVerticalDragGestures(
                onDragStart = { total = 0f },
                onDragCancel = { total = 0f },
                onDragEnd = { if (total > thresholdPx) onSwipeDownToCover() },
                onVerticalDrag = { change, dragAmount ->
                    change.consume()
                    total += dragAmount
                },
            )
        }
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .then(swipeModifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MotionIconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.secondary,
            )
        }
        Spacer(Modifier.weight(1f))
        if (visible) {
            Box {
                MotionIconButton(
                    onClick = { onMenuExpandedChange(true) },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "更多",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { onMenuExpandedChange(false) },
                    offset = DpOffset((-140).dp, 0.dp),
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
                            onMenuExpandedChange(false)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("分享给好友") },
                        leadingIcon = {
                            Icon(Icons.Default.MusicNote, contentDescription = null)
                        },
                        onClick = {
                            onMenuExpandedChange(false)
                            onShareToFriend()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("清屏模式") },
                        leadingIcon = { Icon(Icons.Default.Fullscreen, contentDescription = null) },
                        onClick = {
                            onEnterClearScreen()
                            onMenuExpandedChange(false)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("歌词 MV") },
                        leadingIcon = { Icon(Icons.Default.Movie, contentDescription = null) },
                        onClick = {
                            onMenuExpandedChange(false)
                            onOpenLyricMv()
                        },
                    )
                    if (showAlignLyricsItem && onStartLyricAlign != null) {
                        DropdownMenuItem(
                            text = { Text("对齐歌词") },
                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            onClick = {
                                onMenuExpandedChange(false)
                                onStartLyricAlign()
                            },
                        )
                    }
                    // 队列在下方播放条右侧已经有一个图标入口了，菜单里再放一遍是重复的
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
                            onMenuExpandedChange(false)
                            onOpenSoundEffect()
                        },
                    )
                    // 下载 / 保存到手机：正在听的这首就地处理，不用退回列表再找
                    DropdownMenuItem(
                        text = { Text("下载 / 保存到手机") },
                        leadingIcon = {
                            Icon(Icons.Default.Download, contentDescription = null)
                        },
                        onClick = {
                            onMenuExpandedChange(false)
                            onOpenDownload()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("倍速 " + formatSpeed(speed)) },
                        leadingIcon = {
                            Icon(Icons.Default.Speed, contentDescription = null)
                        },
                        onClick = {
                            onMenuExpandedChange(false)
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
                        leadingIcon = {
                            Icon(Icons.Default.Bedtime, contentDescription = null)
                        },
                        onClick = {
                            onMenuExpandedChange(false)
                            onOpenSleepTimer()
                        },
                    )
                }
            }
        }
    }
}

/** 「还剩 12:30」：分钟不补零，秒补两位。 */
internal fun formatCountdown(seconds: Long): String {
    val m = seconds / 60
    val s = seconds % 60
    return "%d:%02d".format(m, s)
}

/** 倍速显示成 1× / 1.25× 这种短写法，菜单一行放得下。 */
internal fun formatSpeed(speed: Float): String {
    val text = if (speed == speed.toInt().toFloat()) {
        speed.toInt().toString()
    } else {
        speed.toString().trimEnd('0').trimEnd('.')
    }
    return text + "×"
}

/** 待裁剪的封面文件：选完图先落盘，等用户在裁剪页点「完成」才真正生效。 */
internal data class PendingCover(
    val songKey: String,
    val path: String,
)

/** 封面来源菜单里的一行：整行可点、带按压反馈，和别的弹窗选项同一手感。 */
@Composable
internal fun CoverMenuRow(text: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.Control))
            .pressFeedback(scale = 0.98f, haptic = true)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
