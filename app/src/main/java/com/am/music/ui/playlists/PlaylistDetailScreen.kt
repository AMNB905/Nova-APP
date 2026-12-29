package com.am.music.ui.playlists
import com.am.music.ui.theme.Radius

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.ui.components.CodaTrackListSkeleton
import com.am.music.ui.components.CodaTrackSeparator
import com.am.music.util.formatDuration
import kotlin.math.roundToInt
import com.am.music.ui.theme.Motion
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.model.Song
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.AlbumArt
import com.am.music.ui.components.keyedRows
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.InlineLoading
import com.am.music.ui.components.SongActionsDialog
import com.am.music.playback.PlaybackNotice
import com.am.music.ui.components.SongListSkeleton
import com.am.music.ui.components.rememberPlayAction
import com.am.music.ui.listen.rememberListenQuickAdd
import com.am.music.ui.listen.rememberListenRoom
import com.am.music.ui.components.dragReorderContainer
import com.am.music.ui.components.rememberDragReorderState
import com.am.music.ui.theme.pressFeedback
import com.am.music.ui.components.EmptyState
import com.am.music.ui.components.PhaseTransition
import com.am.music.ui.components.SearchField
import com.am.music.ui.theme.Layout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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
    // 正在一起听时，整张歌单可以一把推进房间队列
    val listenRoom = rememberListenRoom(container)
    val quickAdd = rememberListenQuickAdd(container)

    // 歌单内搜索：搜索条「展开/收起」有动画，筛选走 120ms 防抖 + 后台线程，
    // 700 首的歌单边打边筛也不会把输入框卡住。
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(uiState.songs) }
    var menuOpen by remember { mutableStateOf(false) }
    var computing by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    // 展开那一刻才要焦点：等位移起头再弹键盘，两者不抢
    LaunchedEffect(searching) {
        if (searching) {
            delay(80)
            searchFocus.requestFocus()
        } else {
            query = ""
            computing = false
            focusManager.clearFocus()
        }
    }

    LaunchedEffect(query, uiState.songs, searching) {
        if (!searching || query.isBlank()) {
            // 没在搜 / 清空了：保持「全部曲目」这份结果，别停留在上一次的关键词
            results = uiState.songs
            computing = false
            return@LaunchedEffect
        }
        computing = true
        delay(120)
        val found = withContext(Dispatchers.Default) { filterPlaylistSongs(uiState.songs, query) }
        results = found
        computing = false
    }

    val displaySongs = if (searching) results else uiState.songs

    val lazyListState = rememberLazyListState()
    // 和播放队列同一套「长按整行拎起来」：越半行换一格、边缘自动滚、松手才落库。
    // 搜索态下标对应的是筛选结果，不能拿它去改真实顺序，所以只在非搜索时开启。
    val dragState = rememberDragReorderState(
        listState = lazyListState,
        itemCount = { displaySongs.size },
        onMove = { from, to -> viewModel.moveSong(from, to) },
        onFinished = { viewModel.commitOrder() },
    )

    Column(modifier.fillMaxSize().padding(top = com.am.music.ui.components.statusBarTopPadding())) {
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
                text = uiState.name,
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (uiState.songs.isNotEmpty()) {
                // 「最新在上 / 在下」切换：点亮 = 最新加入的排最上面（toggle 会按加入时间整体重排）
                MotionIconButton(onClick = { viewModel.toggleNewestFirst() }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Sort,
                        contentDescription = if (uiState.newestFirst) "最新在上（点击切回加入顺序）" else "加入顺序（点击切换最新在上）",
                        tint = if (uiState.newestFirst) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                    )
                }
                MotionIconButton(onClick = { searching = !searching }) {
                    Icon(
                        imageVector = if (searching) Icons.Default.Close else Icons.Default.Search,
                        contentDescription = if (searching) "关闭歌单搜索" else "在歌单里搜索",
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
            // 更多：公开到主页（0.7.81）——公开后别人主页能看到并克隆这份歌单
            Box {
                MotionIconButton(onClick = { menuOpen = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "更多操作",
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    // 整张歌单一次性下载：下载仓库自己有两条并发，全塞进去排队就行
                    DropdownMenuItem(
                        text = { Text("下载全部 ${uiState.songs.size} 首") },
                        leadingIcon = {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        onClick = {
                            menuOpen = false
                            val songs = uiState.songs
                            songs.forEach { container.downloadsRepository.download(it, "320") }
                            PlaybackNotice.brief("已加入下载：${songs.size} 首（320K）")
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(if (uiState.isPublic) "取消公开到主页" else "公开到主页") },
                        onClick = {
                            menuOpen = false
                            viewModel.togglePublic()
                        },
                    )
                    // 正在一起听：不用回房间页一首首挑，整张歌单直接进队列
                    if (listenRoom != null && quickAdd != null) {
                        DropdownMenuItem(
                            text = { Text("全部加入一起听 · ${listenRoom.name}") },
                            leadingIcon = {
                                Icon(Icons.Default.Group, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                menuOpen = false
                                quickAdd(uiState.songs.filter { it.isOnline })
                            },
                        )
                    }
                }
            }
            TextButton(onClick = onAddSongs) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("添加歌曲")
            }
        }

        // 公开开关的回执：2 秒后自己收起来，不占位置
        val notice = uiState.message
        LaunchedEffect(notice) {
            if (notice != null) {
                delay(2000)
                viewModel.clearMessage()
            }
        }
        AnimatedVisibility(
            visible = notice != null,
            enter = fadeIn(tween(Motion.FAST)),
            exit = fadeOut(tween(Motion.FAST)),
        ) {
            Text(
                text = notice.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = if (uiState.isPublic) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Layout.Gutter, vertical = 2.dp),
            )
        }

        // 读库 / 空 / 有歌 三态走同一套置换：骨架换列表时是「塌下去、长上来」
        val phase = when {
            uiState.isLoading -> 0
            uiState.songs.isEmpty() -> 1
            else -> 2
        }
        PhaseTransition(
            targetState = phase,
            modifier = Modifier.fillMaxSize(),
            label = "playlistDetailPhase",
        ) { stage ->
        when (stage) {
            0 -> Column(Modifier.fillMaxSize()) {
                InlineLoading("正在读取歌单…")
                CodaTrackListSkeleton(rows = 6)
            }
            1 -> EmptyState(
                title = "歌单还是空的",
            )
            else -> Column(Modifier.fillMaxSize()) {
                // 搜索条从标题栏下面「展开」：高度和透明度一起动，不是突然多出一行
                AnimatedVisibility(
                    visible = searching,
                    enter = fadeIn(tween(Motion.EXIT)) +
                        expandVertically(
                            animationSpec = tween(Motion.ENTER, easing = Motion.EmphasizedDecel),
                            expandFrom = Alignment.Top,
                        ),
                    exit = fadeOut(tween(Motion.FAST)) +
                        shrinkVertically(
                            animationSpec = tween(Motion.EXIT, easing = Motion.EmphasizedAccel),
                            shrinkTowards = Alignment.Top,
                        ),
                ) {
                    Column {
                        Spacer(Modifier.height(4.dp))
                        SearchField(
                            query = query,
                            onQueryChange = { query = it },
                            placeholder = "在歌单里搜歌名、歌手、专辑",
                            onClear = { query = "" },
                            focusRequester = searchFocus,
                        )
                        // 后台正在筛：一条 1dp 细线扫过，是「真的在算」的状态，不是假转圈。
                        // 位置固定留好、只淡入淡出——不然每打一个字列表都会被顶一下。
                        val progressAlpha by animateFloatAsState(
                            targetValue = if (computing) 1f else 0f,
                            animationSpec = tween(Motion.FAST),
                            label = "searchProgress",
                        )
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Layout.Gutter, vertical = 5.dp)
                                .height(1.dp)
                                .alpha(progressAlpha),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = Color.Transparent,
                        )
                    }
                }

                val countText = when {
                    !searching -> "${uiState.songs.size} 首"
                    query.isBlank() -> "${uiState.songs.size} 首"
                    computing -> "正在筛选…"
                    else -> "找到 ${displaySongs.size} 首 · 共 ${uiState.songs.size} 首"
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AnimatedContent(
                        targetState = countText,
                        transitionSpec = { fadeIn(tween(Motion.FAST)) togetherWith fadeOut(tween(Motion.MICRO)) },
                        label = "playlistCount",
                        modifier = Modifier.weight(1f),
                    ) { text ->
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(
                        onClick = { playAction(displaySongs, 0) },
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        // 搜索态下按钮实际只播命中的几首，文案得跟着说真话
                        Text(
                            if (searching && query.isNotBlank() && displaySongs.isNotEmpty()) {
                                "播放这 ${displaySongs.size} 首"
                            } else {
                                "全部播放"
                            }
                        )
                    }
                }
                val noResult = searching && !computing && query.isNotBlank() && displaySongs.isEmpty()
                if (noResult) {
                    EmptyState(
                        title = "没找到「$query」",
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    val songRows = displaySongs.keyedRows { it.key }
                    Box(Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = lazyListState,
                            modifier = Modifier
                                .fillMaxSize()
                                // 手势挂在列表容器上：自动滚屏把被拎那行推出视口也不会脱手
                                .dragReorderContainer(dragState, enabled = !searching),
                            contentPadding = PaddingValues(bottom = bottomBarInset()),
                        ) {
                            itemsIndexed(songRows, key = { _, row -> row.first }) { index, row ->
                                val song = row.second
                                val rowKey = row.first
                                val isDragging = dragState.dragging(rowKey)
                                // 只有「让位」这一点点过渡；被拎那行不在这层画，动不到它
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
                                        // 被拎那行在列表里只占位：透明，不参与任何位移
                                        .graphicsLayer {
                                            translationY = shiftY
                                            if (isDragging) alpha = 0f
                                        }
                                        .pressFeedback(scale = 1f, dim = 0.05f)
                                        // 行高以真实量出来的为准；手势在容器上，这里只负责量高
                                        .onSizeChanged { dragState.updateRowHeight(it.height.toFloat()) }
                                        .pointerInput(rowKey, index) {
                                            detectTapGestures(onTap = { playAction(displaySongs, index) })
                                        },
                                )
                            }
                        }
                        // 空中的那张卡：脱离列表排版，只跟手指走。列表滚、别的行让位都碰不到它。
                        val draggingSong = dragState.draggingKey
                            ?.let { k -> songRows.firstOrNull { it.first == k }?.second }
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
            }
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

/**
 * 歌单里的一行：直接对齐 Coda Features/Shared/TrackList.swift 的 TrackRow 度量——
 * 64dp 行高、48dp 封面 / 6dp 圆角、15sp medium 歌名、12sp 次要歌手、右侧 12sp 等宽时长；
 * 分隔线从封面右侧文字起点（80dp）开始。列表和拖动浮层共用这一份，拎起来时长一样。
 */
@Composable
private fun PlaylistSongRow(
    song: com.am.music.data.model.Song,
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
                    style = androidx.compose.ui.text.TextStyle(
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
                    style = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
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
                    style = androidx.compose.ui.text.TextStyle(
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

