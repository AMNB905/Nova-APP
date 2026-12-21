package com.am.music.ui.player.lyricmv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.am.music.ui.theme.Radius
import java.io.File
import kotlin.math.roundToInt

@Composable
internal fun MvLibraryPanel(
    ui: LyricMvUiState,
    filter: String,
    onFilterChange: (String) -> Unit,
    onSelect: (String) -> Unit,
    onDownload: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearCache: () -> Unit,
    onClose: () -> Unit,
) {
    val filters = remember(ui.effects, ui.cachedCount) {
        buildList {
            add(MvFilter("all", "全部 ${ui.effects.size}"))
            add(MvFilter("cached", "已下载 ${ui.cachedCount}"))
            val groups = ui.effects.map { it.group to it.groupZh }.filter { it.first.isNotBlank() }.distinct()
            groups.forEach { (key, label) -> add(MvFilter(key, label.ifBlank { key })) }
        }
    }
    val effectiveFilter = filters.firstOrNull { it.key == filter }?.key ?: "all"
    val filtered = remember(ui.effects, effectiveFilter) {
        when (effectiveFilter) {
            "all" -> ui.effects
            "cached" -> ui.effects.filter { it.cached && !it.outdated }
            else -> ui.effects.filter { it.group == effectiveFilter }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 16.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("歌词 MV 效果", style = MaterialTheme.typography.titleLarge, color = MvInk)
                Spacer(Modifier.height(3.dp))
                Text(
                    text = buildString {
                        append("${ui.cachedCount}/${ui.effects.size} 已下载 · ${formatBytes(ui.cachedBytes)}")
                        if (ui.offlineMirror) append(" · 离线清单")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MvMuted,
                )
            }
            if (ui.cachedCount > 0) {
                Text(
                    text = "清空下载",
                    style = MaterialTheme.typography.labelSmall,
                    color = MvDanger,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Radius.Control))
                        .clickable(onClick = onClearCache)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(Radius.Control))
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "关闭效果库",
                    modifier = Modifier.size(20.dp),
                    tint = MvInk.copy(alpha = 0.75f),
                )
            }
        }

        if (ui.effects.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filters, key = { it.key }) { item ->
                    val selected = item.key == effectiveFilter
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(Radius.Control))
                            .background(if (selected) MvInk else MvInk.copy(alpha = 0.06f))
                            .clickable { onFilterChange(item.key) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) Color.Black else MvInk.copy(alpha = 0.78f),
                        )
                    }
                }
            }
        }

        if (!ui.persistent && ui.ready) {
            Text(
                text = "当前环境无法持久保存缓存，退出歌词 MV 后需重新下载",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFE7C08B),
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
            )
        }

        Spacer(Modifier.height(10.dp))

        when {
            ui.effects.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MvInk,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("正在读取云端效果清单…", style = MaterialTheme.typography.bodySmall, color = MvMuted)
                    }
                }
            }

            filtered.isEmpty() -> {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = "还没有下载效果，点任意效果右下角的下载按钮即可下载到本机",
                        style = MaterialTheme.typography.bodySmall,
                        color = MvMuted,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 30.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(filtered, key = { it.id }) { effect ->
                        MvEffectCard(
                            effect = effect,
                            onSelect = { onSelect(effect.id) },
                            onDownload = { onDownload(effect.id) },
                            onRemove = { onRemove(effect.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MvEffectCard(
    effect: MvEffectItem,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
) {
    val shape = RoundedCornerShape(Radius.Card)
    val borderColor = if (effect.active) MvInk else MvInk.copy(alpha = 0.08f)
    val context = LocalContext.current
    val localPreview = remember(effect.previewPath) {
        effect.previewPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MvCard)
            .border(if (effect.active) 1.dp else 0.5.dp, borderColor, shape)
            .clickable(onClick = onSelect)
            .padding(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(Radius.Thumb))
                .background(MvThumb),
            contentAlignment = Alignment.Center,
        ) {
            if (effect.previewUrl.isNotBlank() || localPreview != null) {
                val previewModel = localPreview ?: effect.previewUrl
                val previewKey = localPreview?.let {
                    "mv-preview:${effect.id}:${it.length()}:${it.lastModified()}"
                } ?: "mv-preview:${effect.id}:${effect.previewUrl}"
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(previewModel)
                        .crossfade(false)
                        .memoryCacheKey(previewKey)
                        .build(),
                    contentDescription = "${effect.labelZh}效果预览",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Movie,
                    contentDescription = null,
                    modifier = Modifier.size(26.dp),
                    tint = MvInk.copy(alpha = 0.24f),
                )
            }

            if (effect.active) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(Radius.Control))
                        .background(MvInk)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text("使用中", style = MaterialTheme.typography.labelSmall, color = Color.Black)
                }
            } else if (effect.outdated && effect.cached) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(Radius.Control))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text("可更新", style = MaterialTheme.typography.labelSmall, color = MvInk)
                }
            }

            if (effect.status == "downloading") {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.58f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(
                            progress = { effect.progress ?: 0f },
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                            color = MvInk,
                            trackColor = MvInk.copy(alpha = 0.18f),
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = effect.progress?.let { "${(it * 100).roundToInt()}%" } ?: "下载中",
                            style = MaterialTheme.typography.labelSmall,
                            color = MvInk,
                        )
                    }
                }
            } else if (effect.status == "loading") {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.46f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = MvInk,
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = effect.labelZh,
                    style = MaterialTheme.typography.titleSmall,
                    color = MvInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${effect.groupZh.ifBlank { "效果" }} · ${formatMvSize(effect.size)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MvMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                effect.active -> {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "使用中",
                        modifier = Modifier.padding(7.dp).size(18.dp),
                        tint = MvInk,
                    )
                }

                effect.busy -> {
                    Spacer(Modifier.size(34.dp))
                }

                effect.cached -> {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(Radius.Control))
                            .clickable(onClick = onRemove),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "删除${effect.labelZh}下载",
                            modifier = Modifier.size(17.dp),
                            tint = MvMuted,
                        )
                    }
                }

                else -> {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(Radius.Control))
                            .clickable(onClick = onDownload),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "下载${effect.labelZh}",
                            modifier = Modifier.size(18.dp),
                            tint = MvInk,
                        )
                    }
                }
            }
        }
        val detail = effect.error?.takeIf { it.isNotBlank() } ?: effect.description
        if (detail.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = if (!effect.error.isNullOrBlank()) MvDanger else MvMuted.copy(alpha = 0.82f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
