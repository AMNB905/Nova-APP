package com.am.music.ui.local

import com.am.music.ui.components.SearchField
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.am.music.ui.theme.animateListItem
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.download.DownloadsRepository
import com.am.music.data.model.Song
import com.am.music.ui.components.DrawerOpenButton
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.PhaseTransition
import com.am.music.ui.components.IconAppear
import com.am.music.ui.components.RotatingLoadingHint
import com.am.music.ui.components.SongActionsDialog
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.RenameSongDialog
import com.am.music.playback.PlaybackNotice
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.am.music.ui.components.SongItem
import com.am.music.ui.components.SongListSkeleton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.util.formatBytes
import com.am.music.util.formatTotalDuration
import com.am.music.ui.theme.pressFeedback

@Composable
fun LocalMusicScreen(
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    container: AppContainer,
    modifier: Modifier = Modifier,
    viewModel: LocalMusicViewModel = viewModel { LocalMusicViewModel(container) },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val currentSongKey by container.playbackManager.currentSongKey.collectAsStateWithLifecycle()
    var actionSong by remember { mutableStateOf<Song?>(null) }

    // 多选：本地页两段（已下载 / 本机）用同一套选择状态，批量删除能一次跨两段
    var selecting by remember { mutableStateOf(false) }
    val selected = remember { androidx.compose.runtime.mutableStateMapOf<String, Song>() }
    var batchConfirmDelete by remember { mutableStateOf(false) }
    var renamingBatch by remember { mutableStateOf<Song?>(null) }
    val scope = rememberCoroutineScope()
    val downloadFolder by container.settingsRepository.downloadFolder.collectAsStateWithLifecycle()
    val downloadKeys = remember(uiState.downloads) { uiState.downloads.map { it.key }.toSet() }

    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    // 排序选择要记住：每次进本地页都重选一遍太烦
    val viewPrefs = remember { context.getSharedPreferences("am_local_view", Context.MODE_PRIVATE) }
    var sortIndex by remember { mutableIntStateOf(viewPrefs.getInt("sort", 0)) }
    var showSortMenu by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(hasPermission) {
        if (hasPermission) viewModel.load()
    }

    val hasDownloads = uiState.downloads.isNotEmpty()

    // 「添加顺序」= 保持扫描顺序；其余按用户选的维度过
    val comparator: Comparator<Song>? = remember(sortIndex) {
        when (sortIndex) {
            1 -> compareBy<Song> { it.title.lowercase() }.thenBy { it.artist.lowercase() }
            2 -> compareBy<Song> { it.artist.lowercase() }.thenBy { it.title.lowercase() }
            3 -> compareByDescending<Song> { it.durationMs }
            else -> null
        }
    }
    val downloads = remember(uiState.downloads, comparator) {
        comparator?.let { uiState.downloads.sortedWith(it) } ?: uiState.downloads
    }
    val localSongs = remember(uiState.songs, comparator) {
        comparator?.let { uiState.songs.sortedWith(it) } ?: uiState.songs
    }

    val q = query.trim()
    val searching = q.isNotEmpty()
    // 搜索时把「已下载」和「本机」并成一条结果流：用户心里只有一个曲库，不该自己在两段里找
    val results = remember(downloads, localSongs, q, sortIndex) {
        if (q.isEmpty()) emptyList() else (downloads + localSongs)
            .distinctBy { it.key }
            .filter { s ->
                s.title.contains(q, ignoreCase = true) ||
                    s.artist.contains(q, ignoreCase = true) ||
                    s.album.contains(q, ignoreCase = true)
            }
    }
    // 「播放全部」和点歌都基于当前看到的那一份：搜索结果里点一首，队列就是搜索结果
    val allSongs = remember(downloads, localSongs) { downloads + localSongs }
    val visible = if (searching) results else allSongs
    val localTotalMs = remember(localSongs) { localSongs.sumOf { it.durationMs } }

    // 权限 / 扫库 / 空 / 列表 四态之间也走同一套置换：
    // 扫完的那一刻是「骨架塌下去、列表长上来」，不是整屏闪一下
    val phase = when {
        !hasPermission && !hasDownloads -> 0
        uiState.isLoading && !hasDownloads -> 1
        uiState.songs.isEmpty() && !hasDownloads -> 2
        else -> 3
    }
    PhaseTransition(
        targetState = phase,
        modifier = Modifier.fillMaxSize(),
        label = "localPhase",
    ) { stage ->
    when (stage) {
        // 没有任何可显示的曲目时，才把权限当障碍；已下载的歌不需要任何权限就能放
        0 -> PermissionPlaceholder(onRequestPermission, Modifier)
        // 扫库期间先给骨架 + 一句「在扫什么」，不转圈、不假装卡住
        1 -> Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = statusBarTopPadding() + 22.dp),
        ) {
            RotatingLoadingHint(
                messages = listOf("正在扫描本机音乐…", "正在读取时长与封面…", "马上就好"),
            )
            Spacer(Modifier.height(18.dp))
            SongListSkeleton(rows = 7)
        }

        2 -> EmptyPlaceholder(Modifier)

        // 头部作为列表第一项：往下滑标题跟着走，歌曲从状态栏下面穿过（全局沉浸）
        else -> LazyColumn(
            modifier = Modifier.fillMaxSize().imePadding(),
            contentPadding = PaddingValues(top = statusBarTopPadding(), bottom = 24.dp + bottomBarInset()),
        ) {
            item(key = "header") {
                if (selecting) {
                    SelectionHeader(
                        count = selected.size,
                        allSelected = selected.size == visible.size && visible.isNotEmpty(),
                        onSelectAll = {
                            if (selected.size == visible.size) selected.clear()
                            else visible.forEach { selected[it.key] = it }
                        },
                        onDone = {
                            selecting = false
                            selected.clear()
                        },
                        onRename = {
                            selected.values.singleOrNull()?.let { renamingBatch = it }
                        },
                        onExport = {
                            val downloaded = selected.values.filter { it.key in downloadKeys }
                            if (downloaded.isEmpty()) {
                                PlaybackNotice.brief("本机音乐已经在手机里了，只有「已下载」里的歌需要保存")
                            } else {
                                container.mediaExporter.exportAll(downloaded, "320", downloadFolder)
                                selecting = false
                                selected.clear()
                            }
                        },
                        onDelete = { batchConfirmDelete = true },
                    )
                } else Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 24.dp, end = 16.dp, top = 20.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "本地",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = when {
                                searching -> "在 ${downloads.size + localSongs.size} 首里找到 ${results.size} 首"
                                hasDownloads -> "${downloads.size} 首已下载 · ${formatBytes(uiState.downloadBytes)}"
                                else -> "${localSongs.size} 首 · ${formatTotalDuration(localTotalMs)}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (visible.isNotEmpty()) {
                        TextButton(
                            onClick = { container.playbackManager.playContext(visible, 0) },
                        ) {
                            Text("播放全部", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    Box {
                        MotionIconButton(
                            onClick = { showSortMenu = true },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                Icons.Default.Sort,
                                contentDescription = "排序",
                                modifier = Modifier.size(16.dp),
                                tint = if (sortIndex != 0) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.secondary
                                },
                            )
                        }
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false },
                        ) {
                            LOCAL_SORT_LABELS.forEachIndexed { index, label ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = label,
                                            color = if (index == sortIndex) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                        )
                                    },
                                    trailingIcon = if (index == sortIndex) {
                                        {
                                            Icon(
                                                Icons.Default.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        sortIndex = index
                                        viewPrefs.edit().putInt("sort", index).apply()
                                        showSortMenu = false
                                    },
                                )
                            }
                        }
                    }
                    MotionIconButton(
                        onClick = { viewModel.load(forceRefresh = true) },
                        modifier = Modifier.size(36.dp),
                    ) {
                        // 扫描时图标自己转：转一圈是「在动」，停住是「扫完了」，不用另加进度条。
                        // 不在扫描时压根不建这个无限动画，省得空转掉帧。
                        val angle = if (uiState.isLoading) {
                            val spin = rememberInfiniteTransition(label = "scanSpin")
                            val a by spin.animateFloat(
                                initialValue = 0f,
                                targetValue = 720f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(1400, easing = LinearEasing),
                                    repeatMode = RepeatMode.Restart,
                                ),
                                label = "scanAngle",
                            )
                            a
                        } else {
                            0f
                        }
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "刷新",
                            modifier = Modifier
                                .size(16.dp)
                                .graphicsLayer { rotationZ = angle },
                            tint = if (uiState.isLoading) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.secondary
                            },
                        )
                    }
                    // 多选：批量删除 / 批量保存到手机都从这里进（长按某一首也能进）
                    if (visible.isNotEmpty()) {
                        MotionIconButton(
                            onClick = {
                                selecting = true
                                selected.clear()
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                Icons.Default.Checklist,
                                contentDescription = "多选",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                    DrawerOpenButton(container)
                }
            }

            if (downloads.isNotEmpty() || localSongs.isNotEmpty()) {
                item(key = "search") {
                    SearchField(
                        query = query,
                        placeholder = "搜索本机歌曲、歌手、专辑",
                        onQueryChange = { query = it },
                        onClear = {
                            query = ""
                            focusManager.clearFocus()
                        },
                    )
                }
            }

            if (searching) {
                if (results.isEmpty()) {
                    item(key = "no-result") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = "没找到「$q」",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "换个词试试",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    item(key = "section-results") {
                        SectionTitle(title = "搜索结果", meta = "${results.size} 首")
                    }
                    itemsIndexed(results, key = { i, song -> "hit:${song.key}@$i" }) { index, song ->
                        SongItem(
                            song = song,
                            isCurrent = currentSongKey == song.key,
                            modifier = animateListItem(),
                            selectionMode = selecting,
                            selected = song.key in selected,
                            onLongClick = {
                                if (!selecting) {
                                    selecting = true
                                    selected.clear()
                                    selected[song.key] = song
                                }
                            },
                            onClick = {
                                if (selecting) {
                                    toggleSelection(selected, song)
                                } else {
                                    container.playbackManager.playContext(results, index)
                                }
                            },
                            onMoreClick = { actionSong = song },
                            badge = song.downloadedQuality?.let { DownloadsRepository.qualityLabel(it) },
                        )
                    }
                }
            } else if (hasDownloads || localSongs.isNotEmpty()) {
                if (hasDownloads) {
                    item(key = "section-downloads") {
                        SectionTitle(
                            title = "已下载",
                            meta = "${downloads.size} 首 · ${formatBytes(uiState.downloadBytes)}",
                        )
                    }
                    itemsIndexed(downloads, key = { i, song -> "dl:${song.key}@$i" }) { index, song ->
                        SongItem(
                            song = song,
                            isCurrent = currentSongKey == song.key,
                            modifier = animateListItem(),
                            selectionMode = selecting,
                            selected = song.key in selected,
                            onLongClick = {
                                if (!selecting) {
                                    selecting = true
                                    selected.clear()
                                    selected[song.key] = song
                                }
                            },
                            onClick = {
                                if (selecting) {
                                    toggleSelection(selected, song)
                                } else {
                                    container.playbackManager.playContext(visible, index)
                                }
                            },
                            onMoreClick = { actionSong = song },
                            badge = DownloadsRepository.qualityLabel(song.downloadedQuality ?: ""),
                        )
                    }
                }

                if (uiState.isLoading && hasDownloads) {
                    item(key = "section-scanning") {
                        RotatingLoadingHint(messages = listOf("正在扫描本机音乐…"))
                    }
                }

                if (localSongs.isNotEmpty()) {
                    item(key = "section-local") {
                        SectionTitle(title = "本机音乐", meta = "${localSongs.size} 首")
                    }
                    itemsIndexed(localSongs, key = { i, song -> "local:${song.key}@$i" }) { index, song ->
                        SongItem(
                            song = song,
                            isCurrent = currentSongKey == song.key,
                            modifier = animateListItem(),
                            selectionMode = selecting,
                            selected = song.key in selected,
                            onLongClick = {
                                if (!selecting) {
                                    selecting = true
                                    selected.clear()
                                    selected[song.key] = song
                                }
                            },
                            onClick = {
                                if (selecting) {
                                    toggleSelection(selected, song)
                                } else {
                                    container.playbackManager.playContext(visible, downloads.size + index)
                                }
                            },
                            onMoreClick = { actionSong = song },
                        )
                    }
                }
            }

            if (!hasPermission) {
                item(key = "permission-hint") {
                    PermissionHintRow(onRequestPermission)
                }
            }
        }
    }
    }

    actionSong?.let { song ->
        LocalSongActionsDialog(
            song = song,
            container = container,
            downloaded = song.key in downloadKeys,
            onDismiss = { actionSong = null },
            onChanged = { viewModel.load(forceRefresh = true) },
        )
    }

    // 批量删除：下载的删记录 + 文件；本机的走系统确认窗，两条路合起来报一个数
    if (batchConfirmDelete) {
        AmAlertDialog(
            onDismissRequest = { batchConfirmDelete = false },
            title = { Text("删除 ${selected.size} 首？") },
            text = {
                Text(
                    text = "已下载的会从 App 里删掉，本机文件会从手机里删除。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        batchConfirmDelete = false
                        val victims = selected.values.toList()
                        val downloaded = victims.filter { it.key in downloadKeys }
                        val onDevice = victims.filter { it.key !in downloadKeys }
                        selecting = false
                        selected.clear()
                        scope.launch {
                            downloaded.forEach { container.downloadsRepository.deleteSong(it.key) }
                            if (onDevice.isEmpty()) {
                                PlaybackNotice.brief("已删除 ${downloaded.size} 首")
                            } else {
                                val report = container.localAudioEditor.delete(onDevice)
                                val total = downloaded.size + report.deleted
                                PlaybackNotice.brief(
                                    when {
                                        report.cancelled && total == 0 -> "已取消删除"
                                        report.cancelled -> "已删除 $total 首，剩下的取消了"
                                        total > 0 && report.failed == 0 -> "已删除 $total 首"
                                        total > 0 -> "已删除 $total 首，${report.failed} 首没删掉"
                                        else -> report.hint ?: "没删掉，文件可能正被占用"
                                    }
                                )
                                viewModel.load(forceRefresh = true)
                            }
                        }
                    },
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { batchConfirmDelete = false }) { Text("取消") }
            },
        )
    }

    renamingBatch?.let { song ->
        RenameSongDialog(
            current = song.title,
            onConfirm = { next ->
                renamingBatch = null
                scope.launch {
                    if (song.key in downloadKeys) {
                        container.downloadsRepository.recordsOf(song.key).forEach { row ->
                            container.downloadsRepository.renameDownload(row, next)
                        }
                        PlaybackNotice.brief("已改名为「${next.trim()}」")
                    } else {
                        val ok = container.localAudioEditor.rename(song, next)
                        PlaybackNotice.brief(if (ok) "已改名为「${next.trim()}」" else "系统没允许改名")
                        if (ok) viewModel.load(forceRefresh = true)
                    }
                }
            },
            onDismiss = { renamingBatch = null },
        )
    }
}

/** 多选状态里点一行：选中/取消，不做播放。 */
private fun toggleSelection(
    selected: androidx.compose.runtime.snapshots.SnapshotStateMap<String, Song>,
    song: Song,
) {
    if (selected.containsKey(song.key)) selected.remove(song.key) else selected[song.key] = song
}

/**
 * 多选时的头部：上面是计数 + 全选/完成，下面是这一批能做的事。
 * 动作直接摆出来，不塞进「更多」——多选状态下的每个动作都是要马上下手的。
 */
@Composable
private fun SelectionHeader(
    count: Int,
    allSelected: Boolean,
    onSelectAll: () -> Unit,
    onDone: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 16.dp, top = 20.dp, bottom = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (count == 0) "选择歌曲" else "已选 $count 首",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onSelectAll) {
                Text(if (allSelected) "取消全选" else "全选")
            }
            TextButton(onClick = onDone) { Text("完成") }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDelete, enabled = count > 0) {
                Text(
                    text = "删除",
                    color = if (count > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline,
                )
            }
            TextButton(onClick = onExport, enabled = count > 0) { Text("保存到手机") }
            TextButton(onClick = onRename, enabled = count == 1) { Text("重命名") }
        }
    }
}

@Composable
private fun PermissionPlaceholder(onRequestPermission: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Default.LibraryMusic,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(16.dp))
        Text("要音频权限", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            text = "授权后才能扫描本机歌曲",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRequestPermission) {
            Text("授予权限")
        }
    }
}

@Composable
private fun EmptyPlaceholder(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("未找到本地音乐", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            text = "把歌放进手机，点右上角刷新",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 小节标题：一条 0.5dp 线 + 左标题右计数，和整站的「列表分段」语言一致。 */
@Composable
private fun SectionTitle(title: String, meta: String) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(top = 14.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 本地页排序项：0 保持扫描顺序，其余按字段。 */
private val LOCAL_SORT_LABELS = listOf("添加顺序", "歌名", "艺人", "时长")

@Composable
private fun PermissionHintRow(onRequestPermission: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(top = 14.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressFeedback(scale = 0.98f, haptic = true)
                .clickable(onClick = onRequestPermission)
                .padding(horizontal = 24.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "需要音频权限",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text("授予", style = MaterialTheme.typography.labelSmall)
        }
    }
}





