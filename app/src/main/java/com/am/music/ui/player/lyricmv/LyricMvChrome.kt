package com.am.music.ui.player.lyricmv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.player.LyricsUiState
import com.am.music.ui.theme.Radius

@Composable
internal fun LyricMvTopBar(
    modifier: Modifier = Modifier,
    activeLabel: String,
    title: String,
    artist: String,
    onBack: () -> Unit,
    onOpenLibrary: () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .padding(start = 10.dp, end = 14.dp, top = statusBarTopPadding()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MotionIconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "退出歌词 MV",
                modifier = Modifier.size(19.dp),
                tint = MvInk,
            )
        }
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(
                text = "歌词 MV",
                style = MaterialTheme.typography.titleMedium,
                color = MvInk,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "$activeLabel · $title - $artist",
                style = MaterialTheme.typography.labelSmall,
                color = MvInk.copy(alpha = 0.66f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(Radius.Control))
                .background(Color.Black.copy(alpha = 0.42f))
                .border(1.dp, MvInk.copy(alpha = 0.18f), RoundedCornerShape(Radius.Control))
                .clickable(onClick = onOpenLibrary)
                .padding(horizontal = 11.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.GridView,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = MvInk,
            )
            Spacer(Modifier.width(6.dp))
            Text("效果库", style = MaterialTheme.typography.labelMedium, color = MvInk)
        }
    }
}

@Composable
internal fun MvNoLyricsHint(
    lyricsState: LyricsUiState,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(Radius.Card))
            .background(Color.Black.copy(alpha = 0.58f))
            .border(1.dp, MvInk.copy(alpha = 0.10f), RoundedCornerShape(Radius.Card))
            .padding(horizontal = 16.dp, vertical = 11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (lyricsState is LyricsUiState.Loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 1.6.dp,
                    color = MvInk,
                )
                Spacer(Modifier.width(9.dp))
            }
            Text(
                text = if (lyricsState is LyricsUiState.Loading) "正在加载歌词…" else "当前歌曲暂无歌词",
                style = MaterialTheme.typography.bodySmall,
                color = MvInk.copy(alpha = 0.86f),
            )
        }
    }
}

@Composable
internal fun MvBottomBar(
    modifier: Modifier = Modifier,
    activeLabel: String,
    progress: Float,
    onOpenLibrary: () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .padding(bottom = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(Radius.Control))
                .background(Color.Black.copy(alpha = 0.50f))
                .border(1.dp, MvInk.copy(alpha = 0.16f), RoundedCornerShape(Radius.Control))
                .clickable(onClick = onOpenLibrary)
                .padding(horizontal = 15.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.Movie,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MvInk,
            )
            Spacer(Modifier.width(7.dp))
            Text(activeLabel, style = MaterialTheme.typography.labelMedium, color = MvInk)
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = "切换效果",
                modifier = Modifier.size(16.dp),
                tint = MvInk.copy(alpha = 0.55f),
            )
        }
        Spacer(Modifier.height(14.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .height(2.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(MvInk.copy(alpha = 0.18f)),
        ) {
            if (progress > 0f) {
                Box(
                    Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .background(MvInk.copy(alpha = 0.86f)),
                )
            }
        }
    }
}

@Composable
internal fun MvNoticeBar(message: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .padding(start = 24.dp, end = 24.dp, bottom = 108.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(Radius.Card))
                .background(Color(0xFF241A1D))
                .border(1.dp, Color(0xFF6B3B43), RoundedCornerShape(Radius.Card))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFF7D2D7),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun MvBootstrapErrorOverlay(
    message: String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MvCanvas.copy(alpha = 0.88f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Default.Movie,
                contentDescription = null,
                modifier = Modifier.size(34.dp),
                tint = MvInk.copy(alpha = 0.72f),
            )
            Spacer(Modifier.height(14.dp))
            Text("歌词 MV 暂时无法加载", style = MaterialTheme.typography.titleMedium, color = MvInk)
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MvMuted,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(20.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(Radius.Control))
                    .background(MvInk)
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 24.dp, vertical = 9.dp),
            ) {
                Text("重试", style = MaterialTheme.typography.labelLarge, color = Color.Black)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "返回播放页",
                style = MaterialTheme.typography.labelMedium,
                color = MvMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(Radius.Control))
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
internal fun androidx.compose.foundation.layout.BoxScope.MvLibrarySheet(
    ui: LyricMvUiState,
    filter: String,
    onFilterChange: (String) -> Unit,
    onSelect: (String) -> Unit,
    onDownload: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearCache: () -> Unit,
    onClose: () -> Unit,
) {
    val scrimInteraction = remember { MutableInteractionSource() }
    val panelInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.58f))
            .clickable(interactionSource = scrimInteraction, indication = null, onClick = onClose),
    )
    Column(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .fillMaxHeight(0.9f)
            .clip(RoundedCornerShape(topStart = Radius.Panel, topEnd = Radius.Panel))
            .background(MvPanel)
            .border(
                0.5.dp,
                MvInk.copy(alpha = 0.08f),
                RoundedCornerShape(topStart = Radius.Panel, topEnd = Radius.Panel),
            )
            .clickable(interactionSource = panelInteraction, indication = null) {},
    ) {
        MvLibraryPanel(
            ui = ui,
            filter = filter,
            onFilterChange = onFilterChange,
            onSelect = onSelect,
            onDownload = onDownload,
            onRemove = onRemove,
            onClearCache = onClearCache,
            onClose = onClose,
        )
    }
}

@Composable
internal fun MvClearCacheDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("清空已下载效果") },
        text = {
            Text("已下载的歌词 MV 效果会从本机删除；当前使用中的效果需要重新下载后才能继续显示。")
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("清空", color = MvDanger)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}
