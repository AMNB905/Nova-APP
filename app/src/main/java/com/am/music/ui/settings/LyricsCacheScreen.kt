package com.am.music.ui.settings
import com.am.music.ui.theme.Radius

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.am.music.AppContainer
import com.am.music.data.lyrics.CachedLyric
import com.am.music.ui.components.EmptyState
import com.am.music.ui.components.InlineLoading
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressFeedback
import com.am.music.util.formatBytes
import kotlinx.coroutines.launch

/**
 * 歌词缓存管理。
 *
 * 设置页原来只有一颗「清理」按钮——要么全清，要么不动。这里把落盘的歌词一条条列出来，
 * 想删哪首勾哪首，也可以全选一次删掉；删的是缓存，下次播这首歌会重新取词，歌词本身不会丢。
 */
@Composable
fun LyricsCacheScreen(
    container: AppContainer,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<CachedLyric>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var deleting by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        entries = container.lyricsRepository.cachedEntries()
        loading = false
    }

    LaunchedEffect(Unit) { reload() }

    val allSelected = entries.isNotEmpty() && selected.size == entries.size
    val totalBytes = entries.sumOf { it.bytes }

    Column(modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 4.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MotionIconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Text(
                text = "歌词缓存",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            if (entries.isNotEmpty()) {
                TextButton(
                    onClick = {
                        selected = if (allSelected) emptySet() else entries.map { it.fileName }.toSet()
                    },
                ) {
                    Text(
                        text = if (allSelected) "取消全选" else "全选",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Text(
            text = when {
                loading -> "正在统计…"
                entries.isEmpty() -> "还没有离线歌词"
                else -> "${entries.size} 首 · ${formatBytes(totalBytes)}"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 2.dp, bottom = 8.dp),
        )

        // 回执条：压下展开、收起收拢，删完列表不会「跳一下」
        AnimatedVisibility(
            visible = message != null,
            enter = fadeIn(tween(Motion.EXIT)) + expandVertically(tween(Motion.SWAP, easing = Motion.EmphasizedDecel)),
            exit = fadeOut(tween(Motion.FAST)) + shrinkVertically(tween(Motion.LIST_EXIT, easing = Motion.EmphasizedAccel)),
        ) {
            Text(
                text = message.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 24.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline,
        )

        when {
            loading -> InlineLoading("正在读取…", Modifier.padding(top = 12.dp))
            entries.isEmpty() -> Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                EmptyState(
                    title = "没有缓存的歌词",
                    subtitle = "播过的歌取到歌词后会存在这里",
                    modifier = Modifier.padding(top = 40.dp),
                )
            }
            else -> LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(
                    top = 4.dp,
                    // 删除条出现时把列表尾让出来，最后一行不会被那条压住
                    bottom = bottomBarInset() + if (selected.isEmpty()) 12.dp else 64.dp,
                ),
            ) {
                items(entries, key = { it.fileName }) { entry ->
                    val checked = entry.fileName in selected
                    LyricsCacheRow(
                        entry = entry,
                        checked = checked,
                        onToggle = {
                            selected = if (checked) {
                                selected - entry.fileName
                            } else {
                                selected + entry.fileName
                            }
                        },
                    )
                }
            }
        }

        // 选中了才出现的删除条：一直摆着一条灰色「删除」反而像主操作
        AnimatedVisibility(
            visible = selected.isNotEmpty(),
            enter = fadeIn(tween(Motion.FAST)) + expandVertically(tween(Motion.SWAP, easing = Motion.EmphasizedDecel)),
            exit = fadeOut(tween(Motion.FAST)) + shrinkVertically(tween(Motion.LIST_EXIT, easing = Motion.EmphasizedAccel)),
        ) {
            Column {
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = bottomBarInset())
                        .height(52.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                ) {
                    TextButton(
                        enabled = !deleting,
                        onClick = {
                            val targets = entries.filter { it.fileName in selected }
                            scope.launch {
                                deleting = true
                                container.lyricsRepository.deleteCaches(targets.map { it.fileName })
                                selected = emptySet()
                                reload()
                                deleting = false
                                message = "已删除 ${targets.size} 首歌词"
                            }
                        },
                    ) {
                        Text(
                            text = if (deleting) "正在删除…" else "删除已选 ${selected.size} 首",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (deleting) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsCacheRow(
    entry: CachedLyric,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressFeedback(scale = 1f, dim = 0.05f)
            .clickable(onClick = onToggle)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 勾选框：纸白/墨黑体系里的小方框，不用 Material 的圆角勾选圈
        Box(
            modifier = Modifier
                .size(18.dp)
                .background(
                    color = if (checked) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    shape = RoundedCornerShape(Radius.Control),
                )
                .then(
                    if (checked) {
                        Modifier
                    } else {
                        Modifier.border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outline,
                            shape = RoundedCornerShape(Radius.Control),
                        )
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = entry.title.ifBlank { "未知曲目" },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOf(entry.artist, formatBytes(entry.bytes))
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
