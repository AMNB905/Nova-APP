package com.am.music.ui.playlists

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.db.PlaylistWithCount
import com.am.music.data.playlist.PlaylistCovers
import com.am.music.playback.PlaybackNotice
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.DrawerOpenButton
import com.am.music.ui.components.AppSection
import com.am.music.ui.components.SectionSwitcherRow
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.playlistcover.CoverCropDialog
import com.am.music.ui.playlistcover.MediaPickerDialog
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 歌单页：直接移植 Coda 的「音乐库」歌单区（Features/Shared/AggregateLibrarySections.swift）。
 *
 * 从上到下是：大标题 + 菜单入口 → 「排序」玻璃胶囊 + 歌单数 + 新建玻璃圆钮 → 两列封面网格。
 * 每张卡片左上角的胶囊徽标写歌单首数，长按弹出重命名 / 删除 / 换封面等操作。
 * Nova 本地原有的「我喜欢的音乐」「最近播放」两个固定入口也做成同样卡片排在最前。
 */
@Composable
fun PlaylistsScreen(
    container: AppContainer,
    onFavoritesClick: () -> Unit,
    onRecentClick: () -> Unit,
    onPlaylistClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PlaylistsViewModel = viewModel { PlaylistsViewModel(container) },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val importState by viewModel.importState.collectAsStateWithLifecycle()
    var showCreateDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showReorderSheet by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<PlaylistWithCount?>(null) }
    var deleteTarget by remember { mutableStateOf<PlaylistWithCount?>(null) }
    val playlistOrder by container.settingsRepository.playlistOrder.collectAsStateWithLifecycle()
    val recentVisible by container.settingsRepository.recentEntryVisible
        .collectAsStateWithLifecycle()

    // 选封面：自建选择器（图片/视频）→ 裁成 1:1 → 存私有目录 → 写库。
    var coverTarget by remember { mutableStateOf<PlaylistWithCount?>(null) }
    var cropSource by remember { mutableStateOf<Bitmap?>(null) }
    var preparingCover by remember { mutableStateOf(false) }
    val coverScope = rememberCoroutineScope()

    fun loadCropSource(uri: Uri, isVideo: Boolean) {
        val context = container.appContext
        preparingCover = true
        coverScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                if (isVideo) {
                    PlaylistCovers.videoFrame(context, uri)
                } else {
                    PlaylistCovers.decode(context, uri)
                }
            }
            preparingCover = false
            if (bitmap != null) {
                cropSource = bitmap
            } else {
                PlaybackNotice.brief("这张读不出来（格式不支持或文件损坏），换一张试试")
            }
        }
    }

    val entryCount = 1 + (if (recentVisible) 1 else 0) + uiState.playlists.size

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = statusBarTopPadding()),
    ) {
        SectionSwitcherRow(selected = AppSection.Music)
        // Coda 手机端 Tab 根页的大标题：30sp bold，左对齐。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CodaPlaylistPageInset)
                .padding(top = 10.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "歌单",
                style = TextStyle(
                    fontSize = 30.sp,
                    lineHeight = 36.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.6).sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            DrawerOpenButton(container)
        }

        CodaPlaylistControls(
            count = entryCount,
            canReorder = uiState.playlists.size >= 2,
            hasCustomOrder = playlistOrder.isNotEmpty(),
            onOpenReorder = { showReorderSheet = true },
            onResetOrder = { viewModel.setOrder(null) },
            onCreate = { showCreateDialog = true },
            onImport = {
                viewModel.dismissImport()
                showImportDialog = true
            },
        )

        CloudSyncLine(container)

        if (!uiState.isLoading && !recentVisible) {
            RecentHiddenHint(
                onShow = { container.settingsRepository.setRecentEntryVisible(true) },
            )
        }

        if (uiState.isLoading) {
            CodaPlaylistSkeletonGrid(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 12.dp),
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = CodaPlaylistPageInset,
                    end = CodaPlaylistPageInset,
                    top = 12.dp,
                    bottom = 24.dp + bottomBarInset(),
                ),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                item(key = "favorites") {
                    CodaPlaylistCard(
                        title = "我喜欢的音乐",
                        countLabel = "${uiState.favoriteCount} 首",
                        badgeIcon = Icons.Default.Favorite,
                        placeholderIcon = Icons.Default.Favorite,
                        placeholderTint = MaterialTheme.colorScheme.onPrimary,
                        placeholderBackground = MaterialTheme.colorScheme.primary,
                        onClick = onFavoritesClick,
                        modifier = Modifier.animateItem(
                            placementSpec = Motion.place(),
                            fadeInSpec = androidx.compose.animation.core.tween(Motion.LIST_ENTER),
                            fadeOutSpec = androidx.compose.animation.core.tween(Motion.LIST_EXIT),
                        ),
                    )
                }
                if (recentVisible) {
                    item(key = "recent") {
                        CodaPlaylistCard(
                            title = "最近播放",
                            countLabel = "${uiState.recentCount} 首",
                            badgeIcon = Icons.Default.History,
                            placeholderIcon = Icons.Default.History,
                            onClick = onRecentClick,
                            menuActions = listOf(
                                CodaPlaylistMenuAction(
                                    label = "隐藏「最近播放」",
                                    icon = Icons.Default.VisibilityOff,
                                    onClick = {
                                        container.settingsRepository.setRecentEntryVisible(false)
                                        PlaybackNotice.brief("已隐藏「最近播放」，听歌记录照常保留")
                                    },
                                ),
                            ),
                            modifier = Modifier.animateItem(
                                placementSpec = Motion.place(),
                                fadeInSpec = androidx.compose.animation.core.tween(Motion.LIST_ENTER),
                                fadeOutSpec = androidx.compose.animation.core.tween(Motion.LIST_EXIT),
                            ),
                        )
                    }
                }
                items(uiState.playlists, key = { it.id }) { playlist ->
                    val actions = buildList {
                        add(
                            CodaPlaylistMenuAction(
                                label = "设置封面",
                                icon = Icons.Default.Image,
                                onClick = { coverTarget = playlist },
                            ),
                        )
                        if (playlist.coverPath != null) {
                            add(
                                CodaPlaylistMenuAction(
                                    label = "恢复默认封面",
                                    icon = Icons.Default.Restore,
                                    onClick = { viewModel.clearCover(playlist.id, playlist.coverPath) },
                                ),
                            )
                        }
                        add(
                            CodaPlaylistMenuAction(
                                label = "重命名",
                                icon = Icons.Default.Edit,
                                onClick = { renameTarget = playlist },
                            ),
                        )
                        add(
                            CodaPlaylistMenuAction(
                                label = "删除",
                                icon = Icons.Default.Delete,
                                onClick = { deleteTarget = playlist },
                            ),
                        )
                    }
                    CodaPlaylistCard(
                        title = playlist.name,
                        countLabel = "${playlist.songCount} 首",
                        badgeIcon = Icons.AutoMirrored.Filled.QueueMusic,
                        coverPath = playlist.coverPath,
                        coverUrl = playlist.coverUrl,
                        coverUri = playlist.firstUri,
                        onClick = { onPlaylistClick(playlist.id) },
                        menuActions = actions,
                        modifier = Modifier.animateItem(
                            placementSpec = Motion.place(),
                            fadeInSpec = androidx.compose.animation.core.tween(Motion.LIST_ENTER),
                            fadeOutSpec = androidx.compose.animation.core.tween(Motion.LIST_EXIT),
                        ),
                    )
                }
            }
        }
    }

    if (showImportDialog) {
        ImportPlaylistDialog(
            state = importState,
            onImport = { viewModel.importFromLink(it) },
            onCancel = { viewModel.cancelImport() },
            onDismiss = {
                viewModel.dismissImport()
                showImportDialog = false
            },
        )
    }

    if (showCreateDialog) {
        PlaylistNameDialog(
            title = "新建歌单",
            initialName = "",
            confirmLabel = "创建",
            onConfirm = {
                viewModel.create(it)
                showCreateDialog = false
            },
            onDismiss = { showCreateDialog = false },
        )
    }
    renameTarget?.let { target ->
        PlaylistNameDialog(
            title = "重命名歌单",
            initialName = target.name,
            confirmLabel = "保存",
            onConfirm = {
                viewModel.rename(target.id, it)
                renameTarget = null
            },
            onDismiss = { renameTarget = null },
        )
    }
    deleteTarget?.let { target ->
        AmAlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = {
                Text("删除歌单")
            },
            text = { Text("删除「${target.name}」？歌不会删。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.delete(target.id)
                        deleteTarget = null
                    },
                ) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            },
        )
    }

    if (showReorderSheet) {
        CodaPlaylistOrderSheet(
            playlists = uiState.playlists,
            onSave = { ordered ->
                viewModel.setOrder(ordered)
                showReorderSheet = false
            },
            onDismiss = { showReorderSheet = false },
        )
    }

    // 自建选择器：图片 / 视频两栏，选完抽帧（视频）或直读（图片），再进裁剪
    coverTarget?.let { target ->
        MediaPickerDialog(
            onDismiss = { coverTarget = null },
            onPick = { uri, isVideo -> loadCropSource(uri, isVideo) },
        )
    }

    // 裁剪：确认后写库，取消就什么都不改
    cropSource?.let { source ->
        CoverCropDialog(
            bitmap = source,
            onDismiss = {
                cropSource = null
                coverTarget = null
            },
            onConfirm = { cropped ->
                coverTarget?.let { viewModel.setCover(it.id, cropped) }
                cropSource = null
                coverTarget = null
            },
        )
    }

    if (preparingCover) {
        Dialog(onDismissRequest = {}) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(Radius.Card),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text("正在读取封面…", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** Coda AggregateLibrarySections 顶部控制行：排序玻璃胶囊 + 歌单数 + 新建玻璃圆钮。 */
@Composable
private fun CodaPlaylistControls(
    count: Int,
    canReorder: Boolean,
    hasCustomOrder: Boolean,
    onOpenReorder: () -> Unit,
    onResetOrder: () -> Unit,
    onCreate: () -> Unit,
    onImport: () -> Unit,
) {
    var sortExpanded by remember { mutableStateOf(false) }
    var addExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CodaPlaylistPageInset)
            .padding(top = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            CodaGlassIconButton(
                onClick = { sortExpanded = true },
                shape = RoundedCornerShape(50),
                horizontalPadding = 14,
                fill = false,
            ) {
                Icon(
                    imageVector = Icons.Default.SwapVert,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "排序",
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            DropdownMenu(
                expanded = sortExpanded,
                onDismissRequest = { sortExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text("调整歌单顺序…") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.SwapVert,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    enabled = canReorder,
                    onClick = {
                        sortExpanded = false
                        onOpenReorder()
                    },
                )
                if (hasCustomOrder) {
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("恢复默认顺序") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Restore,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            sortExpanded = false
                            onResetOrder()
                        },
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = "$count 个歌单",
            style = TextStyle(
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontFeatureSettings = "tnum",
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box {
            CodaGlassIconButton(
                onClick = { addExpanded = true },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "新建歌单",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            DropdownMenu(
                expanded = addExpanded,
                onDismissRequest = { addExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text("新建歌单") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        addExpanded = false
                        onCreate()
                    },
                )
                DropdownMenuItem(
                    text = { Text("从链接导入歌单") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Link,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        addExpanded = false
                        onImport()
                    },
                )
            }
        }
    }
}

/** 云同步状态条：登录后出现在控制行下，同步中 / 失败 / 最近时间一句话说清。 */
@Composable
private fun CloudSyncLine(container: AppContainer) {
    val accountUser by container.accountManager.session.collectAsStateWithLifecycle()
    val syncState by container.accountManager.syncState.collectAsStateWithLifecycle()
    if (accountUser != null) {
        val syncText = when {
            syncState.syncing -> "正在同步云歌单…"
            syncState.lastError != null -> "云同步失败：${syncState.lastError}"
            syncState.lastSyncAt == 0L -> "云同步已开启，等待首次同步"
            else -> "云同步已开启 · " + java.text.SimpleDateFormat(
                "M月d日 HH:mm",
                java.util.Locale.getDefault(),
            ).format(java.util.Date(syncState.lastSyncAt))
        }
        Text(
            text = syncText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CodaPlaylistPageInset)
                .padding(top = 10.dp),
        )
    }
}