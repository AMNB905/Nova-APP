package com.am.music.ui.playlists
import com.am.music.ui.theme.Radius

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.am.music.AppContainer
import com.am.music.playback.PlaybackNotice
import com.am.music.data.db.PlaylistWithCount
import com.am.music.data.settings.PlaylistViewMode
import com.am.music.data.playlist.PlaylistCovers
import com.am.music.ui.components.DrawerOpenButton
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.SkeletonBlock
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.rememberCoverModel
import com.am.music.ui.components.rememberUriModel
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.playlistcover.CoverCropDialog
import com.am.music.ui.playlistcover.MediaPickerDialog
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressScale
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.am.music.ui.theme.Layout
/**
 * 歌单页 = 一面海报墙。
 *
 * 原来的行式列表（小图标 + 标题 + 首数 + 更多）把「歌单」这个内容压成了文字条目，
 * 满屏都是「歌单名 / 12 首」——看得出有几个歌单，看不出它们是些什么。
 * 现在一格一格铺开：封面占满一张方版，名字和首数在下面，像唱片店里贴的那面墙。
 *
 * 两个特殊入口（我喜欢、最近播放）也做成同样的方版，混在墙的最前面，
 * 保证第一行永远有三格，不会出现「两个入口孤零零挂在一列里」的断层。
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
    var renameTarget by remember { mutableStateOf<PlaylistWithCount?>(null) }
    var deleteTarget by remember { mutableStateOf<PlaylistWithCount?>(null) }
    // 海报墙 / 唱片架：两种看法，同一批歌单。默认跟设置里的「歌单视图」走，
    // 页面上的图标只是快捷开关，切完照旧写回设置（下次进来还是这个看法）
    val playlistViewMode by container.settingsRepository.playlistViewMode
        .collectAsStateWithLifecycle()
    val shelfMode = playlistViewMode == PlaylistViewMode.SHELF
    // 「最近播放」是可以收起来的：设置里关掉后入口从两种视图里一起消失，
    // 听歌记录照常累积，重新打开还会在原位。
    val recentVisible by container.settingsRepository.recentEntryVisible
        .collectAsStateWithLifecycle()

    // 选封面：自建选择器（图片/视频）→ 裁成 1:1 → 存私有目录 → 写库。
    // 比系统相册选择器多两步，换来的是「视频抽帧」和「统一方版」这两件它做不到的事。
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
            // 选完先不关掉「要改哪个歌单」的记忆，裁剪确认时才写库。
            // 读不出来别静默关掉选择器（那等于白选一次），说一句、留在原地换一张。
            if (bitmap != null) {
                cropSource = bitmap
            } else {
                PlaybackNotice.brief("这张读不出来（格式不支持或文件损坏），换一张试试")
            }
        }
    }

    // 两种看法之间不留白也不闪：旧的一屏往后褪、新的一屏从右侧推上来，
    // 方向固定（架子从右进、列表从左回），看第二眼就知道自己切到哪儿了
    AnimatedContent(
        targetState = shelfMode,
        transitionSpec = {
            val inFrom = if (targetState) 1 else -1
            (fadeIn(tween(Motion.SWAP, delayMillis = 30)) +
                slideInHorizontally(tween(Motion.SWAP, easing = Motion.EmphasizedDecel)) { full ->
                    full / 6 * inFrom
                }) togetherWith
                (fadeOut(tween(Motion.FAST)) +
                    scaleOut(tween(Motion.FAST), targetScale = if (targetState) 0.94f else 1.06f))
        },
        label = "playlistViewMode",
        modifier = modifier.fillMaxSize(),
    ) { shelf ->
        if (shelf) {
            PlaylistsShelfView(
                uiState = uiState,
                container = container,
                showRecent = recentVisible,
                onFavoritesClick = onFavoritesClick,
                onRecentClick = onRecentClick,
                onShowRecent = { container.settingsRepository.setRecentEntryVisible(true) },
                onPlaylistClick = onPlaylistClick,
                onImport = {
                    viewModel.dismissImport()
                    showImportDialog = true
                },
                onCreate = { showCreateDialog = true },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 108.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 24.dp,
            end = 24.dp,
            top = statusBarTopPadding(),
            bottom = 20.dp + bottomBarInset(),
        ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 标题也放进网格里（跨满整行）：往下滑时海报从状态栏下面穿过（全局沉浸）
        item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 20.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "歌单",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { viewModel.dismissImport(); showImportDialog = true }) {
                    Text("导入", style = MaterialTheme.typography.labelLarge)
                }
                TextButton(onClick = { showCreateDialog = true }) {
                    Text("新建", style = MaterialTheme.typography.labelLarge)
                }
                DrawerOpenButton(container)
            }
        }

        // 云同步状态条：登录后出现在标题下、海报墙之上，同步中/失败/最近时间一句话说清
        item(key = "cloud-sync", span = { GridItemSpan(maxLineSpan) }) {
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
                    modifier = Modifier.padding(start = 2.dp, bottom = 4.dp),
                )
            }
        }

        if (uiState.isLoading) {
            // 冷启动那一下：先把墙的骨架铺出来，等库读到了再换成真格子。
            // 这一段不是「顺便有个转圈」，而是把海报墙的形状先立住，读完之后只是「贴图」。
            repeat(6) { i ->
                // 骨架也走 animateItem：读库完成时它是「淡出」，不是被真格子直接顶掉
                item(key = "skeleton-$i") {
                    PosterSkeleton(
                        index = i,
                        modifier = Modifier.animateItem(fadeOutSpec = tween(Motion.EXIT)),
                    )
                }
            }
        } else item(key = "favorites") {
            PosterTile(
                modifier = posterEnter(0),
                title = "我喜欢的音乐",
                subtitle = "${uiState.favoriteCount} 首",
                placeholder = Icons.Default.Favorite,
                placeholderTint = MaterialTheme.colorScheme.onPrimary,
                placeholderBackground = MaterialTheme.colorScheme.primary,
                onClick = onFavoritesClick,
            )
        }
        if (!uiState.isLoading && recentVisible) item(key = "recent") {
            PosterTile(
                modifier = posterEnter(1),
                title = "最近播放",
                subtitle = "${uiState.recentCount} 首",
                placeholder = Icons.Default.History,
                onClick = onRecentClick,
                // 角落的 ⋮ 里挂一条「隐藏」：不给最近播放改名/删封面，
                // 但允许把它从墙上收起来（记录还在，随时能从同一处、设置里放回来）
                onHide = {
                    container.settingsRepository.setRecentEntryVisible(false)
                    PlaybackNotice.brief("已隐藏「最近播放」，听歌记录照常保留")
                },
            )
        }
        if (!uiState.isLoading && !recentVisible) {
            item(key = "recent-hidden", span = { GridItemSpan(maxLineSpan) }) {
                RecentHiddenHint(onShow = { container.settingsRepository.setRecentEntryVisible(true) })
            }
        }
        if (!uiState.isLoading) item(key = "create") {
            NewPlaylistTile(modifier = posterEnter(2), onClick = { showCreateDialog = true })
        }

        if (!uiState.isLoading) items(uiState.playlists, key = { it.id }) { playlist ->
            // animateItem：新建 / 删除歌单时整面墙重排，剩下的格子滑到新位置，而不是瞬间错位
            PosterTile(
                modifier = Modifier
                    .animateItem(
                        placementSpec = Motion.place(),
                        fadeInSpec = tween(Motion.LIST_ENTER),
                        fadeOutSpec = tween(Motion.LIST_EXIT),
                    )
                    .then(posterEnter(3 + uiState.playlists.indexOf(playlist))),
                title = playlist.name,
                subtitle = "${playlist.songCount} 首",
                coverPath = playlist.coverPath,
                coverUrl = playlist.coverUrl,
                coverUri = playlist.firstUri,
                onClick = { onPlaylistClick(playlist.id) },
                onPickCover = { coverTarget = playlist },
                onClearCover = playlist.coverPath?.let { path ->
                    { viewModel.clearCover(playlist.id, path) }
                },
                onRename = { renameTarget = playlist },
                onDelete = { deleteTarget = playlist },
            )
        }

        if (!uiState.isLoading && uiState.playlists.isEmpty()) {
            item(key = "empty-hint", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = "还没有歌单",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp, bottom = 8.dp),
                )
            }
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
            text = { Text("删掉「${target.name}」？歌不会删。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.delete(target.id)
                        deleteTarget = null
                    }
                ) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            },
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

/**
 * 海报墙的入场：每格按序号错开一点，淡入的同时向上浮 14dp，整面墙像被一口气摊开。
 *
 * 错开只算到第 11 格（450ms 封顶）——再往后排的格子本来就落在屏幕外，
 * 等用户滑到那里时早该是实心的，没必要继续排队。
 * 每个格子只播一次：state 跟着 item key 走，之后新建 / 删除歌单的重排交给 animateItem。
 */
