package com.am.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.ui.theme.Radius
import com.am.music.ui.theme.pressFeedback

/**
 * 封面页顶栏：AM++ 的单颗顶部拖动条 + 左侧返回圆钮。
 * 歌名行右侧的「更多」菜单统一复用 [PlayerMoreMenu]。
 */
@Composable
internal fun AmCoverTopBar(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
                .size(60.dp, 4.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.55f)),
        )
        AmRoundButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.CenterStart),
            size = 34.dp,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                modifier = Modifier.size(19.dp),
                tint = Color.White,
            )
        }
    }
}

/** 封面页歌名行右侧的「更多」菜单；内容与原播放页顶栏保持完全一致。 */
@Composable
internal fun PlayerMoreMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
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
    onShareToFriend: () -> Unit,
    offset: DpOffset = DpOffset((-150).dp, 0.dp),
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = offset,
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
                onDismiss()
            },
        )
        DropdownMenuItem(
            text = { Text("分享给好友") },
            leadingIcon = {
                Icon(Icons.Default.MusicNote, contentDescription = null)
            },
            onClick = {
                onDismiss()
                onShareToFriend()
            },
        )
        DropdownMenuItem(
            text = { Text("歌词 MV") },
            leadingIcon = { Icon(Icons.Default.Movie, contentDescription = null) },
            onClick = {
                onDismiss()
                onOpenLyricMv()
            },
        )
        DropdownMenuItem(
            text = { Text("歌词卡片") },
            leadingIcon = { Icon(Icons.Default.Photo, contentDescription = null) },
            onClick = {
                onDismiss()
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
                onDismiss()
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
                onDismiss()
                onOpenSoundEffect()
            },
        )
        DropdownMenuItem(
            text = { Text("下载 / 保存到手机") },
            leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
            onClick = {
                onDismiss()
                onOpenDownload()
            },
        )
        DropdownMenuItem(
            text = { Text("倍速 " + formatSpeed(speed)) },
            leadingIcon = { Icon(Icons.Default.Speed, contentDescription = null) },
            onClick = {
                onDismiss()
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
                onDismiss()
                onOpenSleepTimer()
            },
        )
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
