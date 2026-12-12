package com.am.music.ui.favorites
import com.am.music.ui.theme.Radius

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.am.music.ui.theme.Motion
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.model.Song
import com.am.music.ui.components.MotionIconButton
import com.am.music.playback.PlaybackNotice
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.AlbumArt
import com.am.music.ui.components.EmptyState
import com.am.music.ui.components.InlineLoading
import com.am.music.ui.components.SongActionsDialog
import com.am.music.ui.components.SongListSkeleton
import com.am.music.ui.components.SearchField
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.rememberPlayAction
import com.am.music.ui.listen.rememberListenQuickAdd
import com.am.music.ui.listen.rememberListenRoom
import com.am.music.ui.components.keyedRows
import com.am.music.ui.components.dragReorderContainer
import com.am.music.ui.components.rememberDragReorderState
import com.am.music.ui.playlists.filterPlaylistSongs
import com.am.music.ui.theme.pressFeedback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun FavoritesScreen(
    container: AppContainer,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: FavoritesViewModel = viewModel { FavoritesViewModel(container) },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val playbackState by container.playbackManager.state.collectAsStateWithLifecycle()
    var actionSong by remember { mutableStateOf<Song?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }
    val playAction = rememberPlayAction(container) { message = it }
    // 正在一起听时，把整张「我喜欢」也能一把推进房间队列
    val listenRoom = rememberListenRoom(container)
    val quickAdd = rememberListenQuickAdd(container)

    // 歌单内搜索：与歌单详情页同一套交互（展开动画 + 120ms 防抖后台筛选）
    var searching by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(uiState.songs) }
    var computing by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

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
    // 和歌单详情、播放队列同一套「长按整行拎起来」：空中卡片脱离列表排版，
    // 列表里的那一行只做隐形占位，别的行让位——列表换格碰不到被拎的卡片，就不会跳。
    // 搜索态下标是筛选结果的下标，不能拿去改真实顺序，只在非搜索时开启。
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
            // 标题必须锁一行：右边按钮一多，宽度被挤到几十 dp 时会一个字一行，
            // 顶栏跟着变高——这不是「换行」，是排版塌了
            Text(
                text = "我喜欢的",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (uiState.songs.isNotEmpty()) {
                // 「新加入在上 / 在下」切换：与歌单详情页同一颗图标、同一个口径
                MotionIconButton(onClick = { viewModel.toggleNewestFirst() }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Sort,
                        contentDescription = if (uiState.newestFirst) "新加入在上（点击切回加入顺序）" else "加入顺序（点击切换新加入在上）",
                        tint = if (uiState.newestFirst) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                    )
                }
                TextButton(
                    onClick = { playAction(displaySongs, 0) },
                ) {
                    Text("播放全部", style = MaterialTheme.typography.labelLarge)
                }
                // 搜索 / 下载全部 / 清空：一次性的动作收进这一颗，顶栏只留最常用的两个
                Box {
                    MotionIconButton(onClick = { menuOpen = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "更多操作",
                            tint = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (searching) "关闭搜索" else "搜索") },
                            leadingIcon = {
                                Icon(
                                    if (searching) Icons.Default.Close else Icons.Default.Search,
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                menuOpen = false
                                searching = !searching
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("下载全部 · 320K") },
                            leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                val songs = displaySongs
                                songs.forEach { container.downloadsRepository.download(it, "320") }
                                PlaybackNotice.brief("已加入下载：${songs.size} 首（320K）")
                            },
                        )
                        // 正在一起听：整张「我喜欢」一次进房间队列，不用回房间页一首首挑
                        if (listenRoom != null && quickAdd != null) {
                            DropdownMenuItem(
                                text = { Text("全部加入一起听 · ${listenRoom.name}") },
                                leadingIcon = { Icon(Icons.Default.Group, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    quickAdd(displaySongs.filter { it.isOnline })
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("清空收藏", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                menuOpen = false
                                showClearDialog = true
                            },
                        )
                    }
                }
            }
        }

        // 回执条：压下展开、收起收拢，清空收藏后不会让列表「跳一下」
        AnimatedVisibility(
            visible = message != null,
            enter = fadeIn(tween(Motion.EXIT)) + expandVertically(tween(Motion.SWAP, easing = Motion.EmphasizedDecel)),
            exit = fadeOut(tween(Motion.FAST)) + shrinkVertically(tween(Motion.LIST_EXIT, easing = Motion.EmphasizedAccel)),
        ) {
            Text(
                text = message.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
        }

        val phase = when {
            uiState.isLoading -> 0
            uiState.songs.isEmpty() -> 1
            else -> 2
        }
        androidx.compose.animation.Crossfade(targetState = phase, animationSpec = tween(Motion.SWAP), label = "favPhase") { stage ->
            when (stage) {
                0 -> Column(Modifier.fillMaxSize()) {
                    InlineLoading("正在整理收藏…")
                    Spacer(Modifier.height(6.dp))
                    SongListSkeleton(rows = 6)
                }
                1 -> EmptyState(
                    title = "还没有收藏",
                    subtitle = "从歌曲菜单里收藏",
                )
                else -> Column(Modifier.fillMaxSize()) {
                    // 搜索条从标题栏下面展开，与歌单详情页同一套动效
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
                                placeholder = "搜歌名、歌手、专辑",
                                onClear = { query = "" },
                                focusRequester = searchFocus,
                            )
                            val progressAlpha by animateFloatAsState(
                                targetValue = if (computing) 1f else 0f,
                                animationSpec = tween(Motion.FAST),
                                label = "favSearchProgress",
                            )
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 5.dp)
                                    .height(1.dp)
                                    .alpha(progressAlpha),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    val noResult = searching && !computing && query.isNotBlank() && displaySongs.isEmpty()
                    if (noResult) {
                        EmptyState(
                            title = "没找到「$query」",
                            subtitle = "换个词试试",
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
                                        label = "favReorderShift",
                                    )
                                    FavoriteSongRow(
                                        song = song,
                                        isCurrent = playbackState.currentSong?.key == song.key,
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
                            // 空中的那张卡：脱离列表排版，只跟手指走
                            val draggingSong = dragState.draggingKey
                                ?.let { k -> songRows.firstOrNull { it.first == k }?.second }
                            if (draggingSong != null) {
                                FavoriteSongRow(
                                    song = draggingSong,
                                    isCurrent = playbackState.currentSong?.key == draggingSong.key,
                                    isDragging = true,
                                    showHandle = !searching,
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
        )
    }

    if (showClearDialog) {
        AmAlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("清空收藏") },
            text = {
                Text("${uiState.songs.size} 首会移出「我喜欢的」，歌本身不动。")
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearAll()
                    showClearDialog = false
                    message = "收藏已清空"
                }) {
                    Text("清空")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("取消") }
            },
        )
    }
}

/**
 * 「我喜欢的」里的一行。列表和拖动层的卡片共用同一份，
 * 拎起来时才不会「长得不一样」。
 */
@Composable
private fun FavoriteSongRow(
    song: Song,
    isCurrent: Boolean,
    isDragging: Boolean,
    showHandle: Boolean,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 3f else 0f)
            .graphicsLayer {
                if (isDragging) {
                    scaleX = 1.02f
                    scaleY = 1.02f
                }
            }
            .clip(RoundedCornerShape(Radius.Panel))
            .background(
                if (isDragging) {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f)
                } else {
                    Color.Transparent
                },
            )
            .padding(start = 24.dp, end = 24.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AlbumArt(uri = song.artworkUri, size = 48.dp, songKey = song.key)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (isCurrent) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = song.artist,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        MotionIconButton(onClick = onMore) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = "更多操作",
                tint = MaterialTheme.colorScheme.secondary,
            )
        }
        if (showHandle) Icon(
            imageVector = Icons.Default.DragHandle,
            contentDescription = "拖动排序",
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                alpha = if (isDragging) 0.9f else 0.35f,
            ),
            modifier = Modifier
                .padding(start = 4.dp)
                .size(24.dp),
        )
    }
}