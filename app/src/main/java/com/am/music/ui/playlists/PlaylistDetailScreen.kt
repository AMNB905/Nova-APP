package com.am.music.ui.playlists

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.model.Song
import com.am.music.playback.PlaybackNotice
import com.am.music.ui.components.AlbumArt
import com.am.music.ui.components.CodaGlassSurface
import com.am.music.ui.components.CodaTrackListSkeleton
import com.am.music.ui.components.CodaTrackSeparator
import com.am.music.ui.components.EmptyState
import com.am.music.ui.components.InlineLoading
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.SongActionsDialog
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.dragReorderContainer
import com.am.music.ui.components.keyedRows
import com.am.music.ui.components.rememberDragReorderState
import com.am.music.ui.components.rememberPlayAction
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.listen.rememberListenQuickAdd
import com.am.music.ui.listen.rememberListenRoom
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressFeedback
import com.am.music.util.formatDuration
import com.am.music.util.formatTotalDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * 本地歌单详情：按 Coda Features/Detail/PlaylistDetailView.swift + PlaylistDetailHero.swift 的
 * 手机端版式重排——顶部返回 → 搜索条 → 居中封面、标题、歌单信息、三键操作 →
 * 列表工具行 → Coda TrackList 曲目行；保留 Nova 的搜索、拖动排序、添加歌曲与公开逻辑。
 */
@Composable
fun PlaylistDetailScreen(
    container: AppContainer,
    playlistId: Long,
    onBack: () -> Unit,
    onAddSongs: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PlaylistDetailViewModel = viewModel(key = "playlist-$playlistId") {
        PlaylistDetailViewModel(container, playlistId)
    },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val currentSongKey by container.playbackManager.currentSongKey.collectAsStateWithLifecycle()
    var actionSong by remember { mutableStateOf<Song?>(null) }
    val playAction = rememberPlayAction(container)
    val listenRoom = rememberListenRoom(container)
    val quickAdd = rememberListenQuickAdd(container)

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(uiState.songs) }
    var computing by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current

    // 歌单内搜索：120ms 防抖 + 后台线程筛选，几百首的本地歌单边打边筛也不卡输入框。
    LaunchedEffect(query, uiState.songs) {
        if (query.isBlank()) {
            results = uiState.songs
            computing = false
            return@LaunchedEffect
        }
        computing = true
        delay(120)
        results = withContext(Dispatchers.Default) { filterPlaylistSongs(uiState.songs, query) }
        computing = false
    }

    val searching = query.isNotBlank()
    val displaySongs = if (searching) results else uiState.songs
    val songRows = displaySongs.keyedRows { it.key }
    val rowKeys = songRows.map { it.first }.toSet()

    val lazyListState = rememberLazyListState()
    // 头部固定 4 个 item（顶栏 / 搜索 / 封面英雄区 / 列表工具行），拖动下标要扣掉它们。
    val headerItemCount = 4
    val dragState = rememberDragReorderState(
        listState = lazyListState,
        itemCount = { displaySongs.size },
        onMove = { from, to -> viewModel.moveSong(from, to) },
        onFinished = { viewModel.commitOrder() },
        itemIndexOffset = { headerItemCount },
        isRowKey = { key -> key in rowKeys },
    )

    var menuOpen by remember { mutableStateOf(false) }

    val notice = uiState.message
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(2000)
            viewModel.clearMessage()
        }
    }

    val coverUri = remember(uiState.coverPath, uiState.songs.firstOrNull()?.key) {
        val path = uiState.coverPath
        if (!path.isNullOrBlank() && File(path).exists()) {
            Uri.fromFile(File(path))
        } else {
            uiState.songs.firstOrNull()?.artworkUri
        }
    }
    val totalDurationMs = remember(uiState.songs) { uiState.songs.sumOf { it.durationMs } }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = statusBarTopPadding()),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = lazyListState,
                modifier = Modifier
                    .fillMaxSize()
                    .dragReorderContainer(
                        state = dragState,
                        enabled = !searching && displaySongs.isNotEmpty(),
                    ),
                contentPadding = PaddingValues(bottom = bottomBarInset() + 16.dp),
            ) {
                item(key = "header:topBar") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .padding(start = 4.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MotionIconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                        Spacer(Modifier.weight(1f))
                    }
                }

                item(key = "header:search") {
                    CodaPlaylistSearchBar(
                        query = query,
                        onQueryChange = { query = it },
                        placeholder = "在歌单中搜索",
                        onClear = {
                            query = ""
                            focusManager.clearFocus()
                        },
                    )
                }

                item(key = "header:hero") {
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val coverSize = minOf(maxWidth * 0.68f, 300.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .shadow(
                                        elevation = 18.dp,
                                        shape = RoundedCornerShape(12.dp),
                                        clip = false,
                                    )
                            ) {
                                AlbumArt(
                                    uri = coverUri,
                                    size = coverSize,
                                    songKey = "playlist-cover-$playlistId",
                                    shape = RoundedCornerShape(12.dp),
                                )
                            }

                            Text(
                                text = uiState.name.ifBlank { "歌单" },
                                modifier = Modifier
                                    .padding(top = 20.dp, start = 24.dp, end = 24.dp),
                                style = TextStyle(
                                    fontSize = 22.sp,
                                    lineHeight = 28.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.3).sp,
                                    textAlign = TextAlign.Center,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )

                            Row(
                                modifier = Modifier.padding(top = 8.dp, start = 20.dp, end = 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LibraryMusic,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "本地歌单",
                                    style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }

                            val meta = buildString {
                                append("${uiState.songs.size} 首歌曲")
                                if (totalDurationMs > 0) {
                                    append(" · ")
                                    append(formatTotalDuration(totalDurationMs))
                                }
                                if (uiState.isPublic) append(" · 已公开")
                            }
                            Text(
                                text = meta,
                                modifier = Modifier.padding(top = 6.dp, start = 20.dp, end = 20.dp),
                                style = TextStyle(
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.86f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )

                            // Coda PlaylistPrimaryActions：圆形添加键 + 中央播放胶囊 + 圆形更多键
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .widthIn(max = 328.dp)
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    CodaGlassSurface(modifier = Modifier.size(52.dp)) {
                                        Box(
                                            modifier = Modifier
                                                .matchParentSize()
                                                .clip(CircleShape)
                                                .clickable(onClick = onAddSongs),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Add,
                                                contentDescription = "添加歌曲",
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(24.dp),
                                            )
                                        }
                                    }

                                    val hasSongs = displaySongs.isNotEmpty()
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(52.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.onSurface)
                                            .clickable(enabled = hasSongs) { playAction(displaySongs, 0) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.PlayArrow,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.surface,
                                                modifier = Modifier.size(20.dp),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = "播放",
                                                style = TextStyle(
                                                    fontSize = 15.sp,
                                                    lineHeight = 20.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                ),
                                                color = MaterialTheme.colorScheme.surface.copy(
                                                    alpha = if (hasSongs) 1f else 0.5f,
                                                ),
                                            )
                                        }
                                    }

                                    Box {
                                        CodaGlassSurface(modifier = Modifier.size(52.dp)) {
                                            Box(
                                                modifier = Modifier
                                                    .matchParentSize()
                                                    .clip(CircleShape)
                                                    .clickable { menuOpen = true },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.MoreVert,
                                                    contentDescription = "更多操作",
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(24.dp),
                                                )
                                            }
                                        }
                                        DropdownMenu(
                                            expanded = menuOpen,
                                            onDismissRequest = { menuOpen = false },
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text("下载全部 ${uiState.songs.size} 首") },
                                                leadingIcon = {
                                                    Icon(
                                                        Icons.Default.Download,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                },
                                                onClick = {
                                                    menuOpen = false
                                                    val songs = uiState.songs
                                                    songs.forEach { container.downloadsRepository.download(it, "320") }
                                                    PlaybackNotice.brief("已加入下载：${songs.size} 首（320K）")
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = {
                                                    Text(if (uiState.isPublic) "取消公开到主页" else "公开到主页")
                                                },
                                                onClick = {
                                                    menuOpen = false
                                                    viewModel.togglePublic()
                                                },
                                            )
                                            if (listenRoom != null && quickAdd != null) {
                                                DropdownMenuItem(
                                                    text = { Text("全部加入一起听 · ${listenRoom.name}") },
                                                    leadingIcon = {
                                                        Icon(
                                                            Icons.Default.Group,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(18.dp),
                                                        )
                                                    },
                                                    onClick = {
                                                        menuOpen = false
                                                        quickAdd(uiState.songs.filter { it.isOnline })
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            AnimatedVisibility(
                                visible = notice != null,
                                enter = fadeIn(tween(Motion.FAST)),
                                exit = fadeOut(tween(Motion.FAST)),
                            ) {
                                Text(
                                    text = notice.orEmpty(),
                                    modifier = Modifier.padding(top = 8.dp, start = 20.dp, end = 20.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (uiState.isPublic) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                }

                item(key = "header:listHeader") {
                    val countText = when {
                        !searching -> "${uiState.songs.size} 首歌曲"
                        computing -> "正在筛选…"
                        else -> "找到 ${displaySongs.size} 首 · 共 ${uiState.songs.size} 首"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = countText,
                            style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (uiState.songs.isNotEmpty() && !searching) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { viewModel.toggleNewestFirst() }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SwapVert,
                                    contentDescription = null,
                                    tint = if (uiState.newestFirst) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (uiState.newestFirst) "最新在上" else "加入顺序",
                                    style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                                    color = if (uiState.newestFirst) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                }

                val noResult = searching && !computing && query.isNotBlank() && displaySongs.isEmpty()
                when {
                    uiState.isLoading -> item(key = "state:loading") {
                        Column(Modifier.fillMaxWidth()) {
                            InlineLoading("正在读取歌单…")
                            CodaTrackListSkeleton(rows = 6)
                        }
                    }

                    uiState.songs.isEmpty() && !searching -> item(key = "state:empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            EmptyState(title = "歌单还是空的")
                        }
                    }

                    noResult -> item(key = "state:noResult") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            EmptyState(title = "没找到「$query」")
                        }
                    }

                    else -> itemsIndexed(songRows, key = { _, row -> row.first }) { index, row ->
                        val song = row.second
                        val rowKey = row.first
                        val isDragging = dragState.dragging(rowKey)
                        val shiftY by animateFloatAsState(
                            targetValue = dragState.shiftFor(index),
                            animationSpec = tween(Motion.MICRO),
                            label = "reorderShift",
                        )
                        PlaylistSongRow(
                            song = song,
                            isCurrent = currentSongKey == song.key,
                            isDragging = isDragging,
                            showHandle = !searching,
                            onMore = { actionSong = song },
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    translationY = shiftY
                                    if (isDragging) alpha = 0f
                                }
                                .pressFeedback(scale = 1f, dim = 0.05f)
                                .onSizeChanged { dragState.updateRowHeight(it.height.toFloat()) }
                                .pointerInput(rowKey, index, displaySongs) {
                                    detectTapGestures(onTap = { playAction(displaySongs, index) })
                                },
                        )
                    }
                }
            }

            // 长按拖起来的浮层卡片，与列表同一份行组件
            val draggingSong = dragState.draggingKey
                ?.let { key -> songRows.firstOrNull { it.first == key }?.second }
            if (draggingSong != null) {
                PlaylistSongRow(
                    song = draggingSong,
                    isCurrent = currentSongKey == draggingSong.key,
                    isDragging = true,
                    showHandle = !searching,
                    drawSeparator = false,
                    onMore = {},
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset { IntOffset(0, dragState.overlayTopPx.roundToInt()) },
                )
            }
        }
    }

    actionSong?.let { song ->
        SongActionsDialog(
            song = song,
            container = container,
            onDismiss = { actionSong = null },
            onRemoveFromPlaylist = { viewModel.removeSong(song.key) },
        )
    }
}

@Composable
private fun CodaPlaylistSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .height(46.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            .padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = TextStyle(
                fontSize = 15.sp,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurface,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            maxLines = 1,
                        )
                    }
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onClear),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "清除搜索",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        } else {
            Spacer(Modifier.width(8.dp))
        }
    }
}

/**
 * 歌单里的一行：直接对齐 Coda Features/Shared/TrackList.swift 的 TrackRow 度量——
 * 64dp 行高、48dp 封面 / 6dp 圆角、15sp medium 歌名、12sp 次要歌手、右侧 12sp 等宽时长；
 * 分隔线从封面右侧文字起点（80dp）开始。列表和拖动浮层共用这一份，拎起来时长一样。
 */
@Composable
private fun PlaylistSongRow(
    song: Song,
    isCurrent: Boolean,
    isDragging: Boolean,
    showHandle: Boolean,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    drawSeparator: Boolean = true,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 3f else 0f)
            .graphicsLayer {
                if (isDragging) {
                    scaleX = 1.02f
                    scaleY = 1.02f
                }
            }
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (isDragging) {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.96f)
                } else {
                    Color.Transparent
                },
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(start = 20.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlbumArt(
                uri = song.artworkUri,
                size = 48.dp,
                songKey = song.key,
                shape = RoundedCornerShape(6.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    style = TextStyle(
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = if (isCurrent) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = song.artist,
                    style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val duration = formatDuration(song.durationMs)
            if (duration != "0:00") {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = duration,
                    style = TextStyle(
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontFeatureSettings = "tnum",
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    maxLines = 1,
                )
            }
            MotionIconButton(onClick = onMore, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = "更多操作",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.secondary,
                )
            }
            if (showHandle) {
                Icon(
                    imageVector = Icons.Default.DragHandle,
                    contentDescription = "拖动排序",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                        alpha = if (isDragging) 0.9f else 0.35f,
                    ),
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .size(20.dp),
                )
            } else {
                Spacer(Modifier.width(8.dp))
            }
        }
        if (drawSeparator && !isDragging) {
            CodaTrackSeparator(leadingInset = 80.dp, trailingInset = 20.dp)
        }
    }
}