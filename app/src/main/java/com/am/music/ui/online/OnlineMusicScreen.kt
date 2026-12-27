package com.am.music.ui.online
import com.am.music.ui.theme.Radius

import com.am.music.ui.artist.ArtistNavigator
import com.am.music.ui.artist.ArtistSearchShortcut
import com.am.music.ui.artist.hasSingerApi
import com.am.music.ui.components.SearchField
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.am.music.ui.theme.Motion
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.ui.components.AlbumArt
import com.am.music.ui.components.CoverWallSkeleton
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.SkeletonBlock
import com.am.music.ui.components.SongActionsDialog
import com.am.music.ui.components.DrawerOpenButton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.rememberPlayAction
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.pressFeedback
import kotlinx.coroutines.delay

/**
 * 推荐页（原在线页）：Coda 风格发现页 + 多源并排搜索结果。
 *
 * 发现态布局对齐 Coda iPhone 推荐页：
 * - 大标题「推荐」+ 搜索 / 识曲 / 侧栏入口；
 * - 音源横向切换、专属精选推荐大卡片（封面下沿模糊倒影）；
 * - 每日推荐三行横向歌曲栏、推荐歌单两行横向封面墙；
 * - 搜索框折叠在标题右侧，展开后显示最近搜索 / 热门搜索。
 *
 * 搜索态仍然是整页换成多源横向并排（QQ / 网易 / 汽水 / 波点 / 酷狗），
 * 各列固定宽度、横向滑动、各自加载；歌单抽屉与分块部件在同包其他文件里。
 */
@Composable
fun OnlineMusicScreen(
    container: AppContainer,
    modifier: Modifier = Modifier,
    onRecognize: () -> Unit = {},
    onOpenPlayer: () -> Unit = {},
    viewModel: OnlineMusicViewModel = viewModel { OnlineMusicViewModel(container) },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val currentSongKey by container.playbackManager.currentSongKey.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    var actionSong by remember { mutableStateOf<Song?>(null) }
    val play = rememberPlayAction(container)
    val searching = uiState.query.isNotBlank()
    var searchOpen by remember { mutableStateOf(false) }
    var pendingSearchFocus by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(pendingSearchFocus) {
        if (pendingSearchFocus) {
            delay(70)
            runCatching { searchFocus.requestFocus() }
            pendingSearchFocus = false
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (searching) {
            // 搜索态：顶栏固定，下面各音源固定列宽、横向滑动查看，列内各自滚动
            Column(Modifier.fillMaxSize().imePadding()) {
                Spacer(Modifier.height(statusBarTopPadding()))
                OnlineTopBar(
                    container = container,
                    uiState = uiState,
                    viewModel = viewModel,
                    keyboard = keyboard,
                    onRecognize = onRecognize,
                    searchFocus = searchFocus,
                )
                if (uiState.platform.hasSingerApi) {
                    ArtistSearchShortcut(
                        query = uiState.query,
                        onClick = {
                            keyboard?.hide()
                            ArtistNavigator.open(uiState.platform, uiState.query)
                        },
                    )
                }
                SearchBoard(
                    columns = uiState.searchColumns,
                    currentPlatform = uiState.platform,
                    currentKey = currentSongKey,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    onPlayAt = { index ->
                        keyboard?.hide()
                        viewModel.playAt(index)
                    },
                    onRetryColumn = viewModel::retryColumn,
                    onMore = { actionSong = it },
                )
                if (uiState.message != null) {
                    MessageBlock(message = uiState.message.orEmpty(), onRetry = viewModel::retry)
                }
            }
        } else {
            val platform = uiState.platform.unified()
            val featuredItems: List<CodaFeaturedItem> = when {
                uiState.playlists.isNotEmpty() -> uiState.playlists.take(5).map { playlist ->
                    CodaFeaturedItem(
                        key = "playlist:${playlist.key}",
                        coverUrl = playlist.coverUrl,
                        title = playlist.name,
                        detail = buildList {
                            if (playlist.trackCount > 0) add("${playlist.trackCount} 首")
                            if (playlist.playCount > 0) add("${formatCount(playlist.playCount)} 播放")
                            if (isEmpty()) add(playlist.creator)
                        }.joinToString(" · ").ifBlank { "精选歌单" },
                        platform = playlist.platform,
                        onClick = { viewModel.openPlaylist(playlist) },
                    )
                }
                uiState.dailySongs.isNotEmpty() -> uiState.dailySongs.take(5).mapIndexed { index, song ->
                    CodaFeaturedItem(
                        key = "song:${song.key}",
                        coverUrl = song.artworkUri?.toString() ?: song.coverUrl,
                        title = song.title,
                        detail = listOf(song.artist, song.album)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                            .ifBlank { "每日推荐" },
                        platform = song.platform ?: platform,
                        onClick = { play(uiState.dailySongs, index) },
                    )
                }
                else -> emptyList()
            }

            LazyColumn(
                // 键盘弹起时不把底部结果/歌单压在键盘下面
                modifier = Modifier.fillMaxSize().imePadding(),
                contentPadding = PaddingValues(top = statusBarTopPadding(), bottom = 24.dp + bottomBarInset()),
            ) {
                item(key = "header") {
                    Column {
                        CodaRecommendHeader(
                            reachable = uiState.reachable,
                            searchExpanded = searchOpen,
                            onToggleSearch = {
                                searchOpen = !searchOpen
                                if (searchOpen) pendingSearchFocus = true
                            },
                            onRecognize = onRecognize,
                            container = container,
                        )
                        AnimatedVisibility(
                            visible = searchOpen,
                            enter = expandVertically(tween(Motion.SWAP)) + fadeIn(tween(Motion.SWAP)),
                            exit = shrinkVertically(tween(Motion.SWAP)) + fadeOut(tween(Motion.FAST)),
                        ) {
                            Column {
                                Spacer(Modifier.height(8.dp))
                                SearchField(
                                    query = uiState.query,
                                    onQueryChange = { value ->
                                        viewModel.onQueryChange(value)
                                        if (uiState.query.isBlank() && value.isNotBlank()) {
                                            pendingSearchFocus = true
                                        }
                                    },
                                    onSearch = {
                                        keyboard?.hide()
                                        viewModel.search()
                                    },
                                    onClear = {
                                        keyboard?.hide()
                                        viewModel.resetSearch()
                                        if (searchOpen) pendingSearchFocus = true
                                    },
                                    placeholder = "搜索歌曲、歌手",
                                    focusRequester = searchFocus,
                                    shape = RoundedCornerShape(22.dp),
                                    horizontalPadding = 20.dp,
                                )
                            }
                        }
                        CodaPlatformSelector(
                            selected = uiState.platform,
                            onSelect = viewModel::switchPlatform,
                        )
                        if (uiState.isSearching || uiState.isResolving || uiState.isRefreshing) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp)
                                    .height(1.5.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                trackColor = MaterialTheme.colorScheme.surface,
                            )
                        }
                    }
                }

                if (searchOpen) {
                    item(key = "search-suggestions") {
                        CodaSearchSuggestions(
                            history = uiState.searchHistory,
                            hotKeywords = uiState.hotKeywords,
                            onClearHistory = viewModel::clearSearchHistory,
                            onWordClick = { word ->
                                searchOpen = false
                                keyboard?.hide()
                                viewModel.searchKeyword(word)
                            },
                        )
                    }
                }

                if (featuredItems.isNotEmpty()) {
                    item(key = "featured-header") {
                        Box(Modifier.animateItem(fadeInSpec = tween(Motion.SWAP))) {
                            CodaSectionHeader(title = "专属精选推荐")
                        }
                    }
                    item(key = "featured-shelf") {
                        Box(Modifier.animateItem(fadeInSpec = tween(Motion.SWAP))) {
                            CodaFeaturedShelf(featuredItems)
                        }
                    }
                } else if (uiState.isSearching && uiState.playlists.isEmpty() && uiState.dailySongs.isEmpty()) {
                    item(key = "featured-header-skeleton") {
                        Column(Modifier.animateItem(fadeOutSpec = tween(Motion.FAST))) {
                            CodaSectionHeader(title = "专属精选推荐")
                            CodaFeaturedSkeleton()
                        }
                    }
                }

                if (uiState.dailySongs.isNotEmpty()) {
                    item(key = "daily-header") {
                        Box(Modifier.animateItem(fadeInSpec = tween(Motion.SWAP))) {
                            CodaSectionHeader(title = "每日推荐", platform = platform)
                        }
                    }
                    item(key = "daily-shelf") {
                        Box(Modifier.animateItem(fadeInSpec = tween(Motion.SWAP))) {
                            CodaSongShelf(
                                songs = uiState.dailySongs,
                                currentKey = currentSongKey,
                                onPlayIndex = { index -> play(uiState.dailySongs, index) },
                                onLongClick = { actionSong = it },
                            )
                        }
                    }
                }

                if (uiState.playlists.isNotEmpty()) {
                    item(key = "playlist-header") {
                        Box(Modifier.animateItem(fadeInSpec = tween(Motion.SWAP))) {
                            CodaSectionHeader(
                                title = "推荐歌单",
                                platform = platform,
                                actionLabel = "刷新",
                                onAction = viewModel::refreshDiscover,
                            )
                        }
                    }
                    item(key = "playlist-shelf") {
                        Box(
                            Modifier.animateItem(
                                fadeInSpec = tween(Motion.SWAP),
                                fadeOutSpec = tween(Motion.FAST),
                                placementSpec = Motion.place(),
                            ),
                        ) {
                            CodaPlaylistShelf(
                                playlists = uiState.playlists,
                                onOpen = viewModel::openPlaylist,
                            )
                        }
                    }
                } else if (uiState.isSearching &&
                    uiState.dailySongs.isEmpty() &&
                    platform != OnlinePlatform.BODIAN
                ) {
                    item(key = "playlist-skeleton") {
                        Column(Modifier.animateItem(fadeOutSpec = tween(Motion.FAST))) {
                            CodaSectionHeader(title = "推荐歌单", platform = platform)
                            CodaPlaylistSkeleton()
                        }
                    }
                }

                if (featuredItems.isEmpty() &&
                    uiState.dailySongs.isEmpty() &&
                    uiState.playlists.isEmpty() &&
                    !uiState.isSearching &&
                    uiState.message == null
                ) {
                    item(key = "empty") {
                        CodaEmptyState(
                            message = if (platform == OnlinePlatform.QISHUI) {
                                "汽水暂不支持推荐流，搜索想听的歌吧"
                            } else {
                                "暂时没有推荐内容，搜索想听的歌吧"
                            },
                            actionLabel = "去搜索",
                            onAction = {
                                searchOpen = true
                                pendingSearchFocus = true
                            },
                        )
                    }
                }

                if (uiState.message != null) {
                    item(key = "message") {
                        MessageBlock(message = uiState.message.orEmpty(), onRetry = viewModel::retry)
                    }
                }
            }
        }

        // 歌单抽屉：常驻声明，开合交给内部动画；关闭后仍留一帧用于滑出
        PlaylistDrawer(
            playlist = uiState.openedPlaylist,
            songs = uiState.songs,
            loading = uiState.isSearching && uiState.songs.isEmpty(),
            currentKey = currentSongKey,
            onPlayAll = viewModel::playAll,
            onPlayAt = { index ->
                keyboard?.hide()
                viewModel.playAt(index)
            },
            onDismiss = viewModel::closePlaylist,
        )
    }

    actionSong?.let { song ->
        SongActionsDialog(
            song = song,
            container = container,
            onDismiss = { actionSong = null },
        )
    }
}

/** 顶栏（标题 / 搜索框 / 音源切换 / 进度细线）：搜索态固定、发现态作为列表首项。 */
@Composable
private fun OnlineTopBar(
    container: AppContainer,
    uiState: OnlineUiState,
    viewModel: OnlineMusicViewModel,
    keyboard: SoftwareKeyboardController?,
    onRecognize: () -> Unit,
    searchFocus: FocusRequester? = null,
) {
    Column {
        // ---------------------------------------------------------- 顶栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 16.dp, top = 20.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = when {
                        uiState.openedPlaylist != null -> "歌单"
                        uiState.query.isNotBlank() -> "搜索"
                        else -> "推荐"
                    },
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (uiState.openedPlaylist == null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = uiState.platform.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (uiState.openedPlaylist == null) {
                ConnectionStatus(reachable = uiState.reachable)
                Spacer(Modifier.width(14.dp))
                Text(
                    text = "听歌识曲",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Radius.Control))
                        .pressFeedback(scale = 0.92f, haptic = true)
                        .clickable(onClick = onRecognize)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
            if (uiState.openedPlaylist == null) {
                DrawerOpenButton(container)
            }
        }

        Spacer(Modifier.height(16.dp))

        if (uiState.openedPlaylist == null) {
            SearchField(
                query = uiState.query,
                onQueryChange = viewModel::onQueryChange,
                onSearch = {
                    keyboard?.hide()
                    viewModel.search()
                },
                onClear = {
                    keyboard?.hide()
                    viewModel.resetSearch()
                },
                placeholder = "搜索歌曲、歌手",
                focusRequester = searchFocus,
                shape = RoundedCornerShape(22.dp),
                horizontalPadding = 20.dp,
            )

            Spacer(Modifier.height(14.dp))

            val tabScroll = rememberScrollState()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(tabScroll)
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OnlinePlatform.primaryEntries.forEachIndexed { index, platform ->
                    if (index > 0) Spacer(Modifier.width(22.dp))
                    PlatformTab(
                        label = platform.label,
                        selected = uiState.platform.unified() == platform,
                        onClick = { viewModel.switchPlatform(platform) },
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MotionIconButton(onClick = viewModel::closePlaylist) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                }
                Text(
                    text = "返回推荐首页",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline,
        )

        // 有内容时后台刷新不遮页面：只在顶栏下留一条 1.5dp 的细线表示「在动」
        if (uiState.isSearching || uiState.isResolving || uiState.isRefreshing) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.5.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                trackColor = MaterialTheme.colorScheme.surface,
            )
        }
    }
}

/**
 * 搜索多源板：每个音源一列，固定列宽横向滑动。
 *
 * 每列都是自己的 LazyColumn（各自滚动、各自 loading），
 * 某一列回源了就只更新那一列，其它列不动。
 */
@Composable
private fun SearchBoard(
    columns: List<SearchColumn>,
    currentPlatform: OnlinePlatform,
    currentKey: String?,
    modifier: Modifier = Modifier,
    onPlayAt: (Int) -> Unit,
    onRetryColumn: (OnlinePlatform) -> Unit,
    onMore: (Song) -> Unit,
) {
    // 已回源列的起始下标：与 ViewModel 里 songs 的展开顺序严格一致（列序 + Done 过滤）
    val bases = remember(columns) {
        var cursor = 0
        buildMap {
            columns.forEach { column ->
                if (column.status == SearchColumnStatus.Done) {
                    put(column.platform, cursor)
                    cursor += column.songs.size
                }
            }
        }
    }
    val gap = 8.dp
    val columnWidth = 88.dp
    BoxWithConstraints(modifier) {
        val boardHeight = maxHeight
        LazyRow(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            items(columns, key = { it.platform.key }) { column ->
                SearchColumnPane(
                    column = column,
                    highlighted = column.platform == currentPlatform,
                    cardWidth = columnWidth,
                    currentKey = currentKey,
                    baseIndex = bases[column.platform] ?: 0,
                    onPlayAt = onPlayAt,
                    onRetry = { onRetryColumn(column.platform) },
                    onMore = onMore,
                    modifier = Modifier.width(columnWidth).height(boardHeight),
                )
            }
        }
    }
}

/** 一列：列头（音源 + 条数）+ 结果 / 骨架 / 重试。 */
@Composable
private fun SearchColumnPane(
    column: SearchColumn,
    highlighted: Boolean,
    cardWidth: Dp,
    currentKey: String?,
    baseIndex: Int,
    onPlayAt: (Int) -> Unit,
    onRetry: () -> Unit,
    onMore: (Song) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 3.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = column.platform.label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Normal,
                color = if (highlighted) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            when (column.status) {
                SearchColumnStatus.Done -> Text(
                    text = column.songs.size.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SearchColumnStatus.Loading -> Text(
                    text = "…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SearchColumnStatus.Failed -> Text(
                    text = "!",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                SearchColumnStatus.Idle -> Unit
            }
        }
        when (column.status) {
            SearchColumnStatus.Idle -> Unit
            SearchColumnStatus.Loading -> BoardColumnSkeleton(cardWidth = cardWidth)
            SearchColumnStatus.Failed -> Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 3.dp, vertical = 8.dp),
            ) {
                Text(
                    text = "没连上",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onRetry, contentPadding = PaddingValues(0.dp)) {
                    Text("重试", style = MaterialTheme.typography.labelMedium)
                }
            }
            SearchColumnStatus.Done -> if (column.songs.isEmpty()) {
                Text(
                    text = "没找到",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 3.dp, vertical = 8.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    // 搜索板会画到屏幕底边，底部要留出浮岛 tab 和迷你播放器的高度，不然最后几行点不到
                    contentPadding = PaddingValues(bottom = 24.dp + bottomBarInset()),
                ) {
                    itemsIndexed(
                        column.songs,
                        key = { index, song -> "${column.platform.key}-${song.key}@$index" },
                    ) { index, song ->
                        BoardSongCard(
                            song = song,
                            isCurrent = currentKey != null && currentKey == song.key,
                            cardWidth = cardWidth,
                            onClick = { onPlayAt(baseIndex + index) },
                            onLongClick = { onMore(song) },
                        )
                    }
                }
            }
        }
    }
}

/** 搜索板里的一格：窄封面 + 两行标题；长按出歌曲操作。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BoardSongCard(
    song: Song,
    isCurrent: Boolean,
    cardWidth: Dp,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val titleColor by animateColorAsState(
        targetValue = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(Motion.SWAP),
        label = "boardTitleColor",
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pressFeedback(scale = 0.96f, haptic = false)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 5.dp),
    ) {
        Box(Modifier.size(cardWidth)) {
            AlbumArt(
                uri = song.artworkUri,
                songKey = song.key,
                size = cardWidth,
                shape = RoundedCornerShape(Radius.Card),
            )
            if (isCurrent) {
                Box(
                    Modifier
                        .matchParentSize()
                        .clip(RoundedCornerShape(Radius.Card))
                        .border(
                            width = 1.5.dp,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                            shape = RoundedCornerShape(Radius.Card),
                        ),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = song.title,
            style = MaterialTheme.typography.labelMedium,
            color = titleColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = song.artist,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 单列等待动画：三格「封面 + 两行字」的呼吸骨架，尺寸对齐真实卡片。 */
@Composable
private fun BoardColumnSkeleton(cardWidth: Dp, rows: Int = 3) {
    Column(Modifier.fillMaxWidth()) {
        repeat(rows) {
            SkeletonBlock(Modifier.size(cardWidth), corner = Radius.Card)
            Spacer(Modifier.height(5.dp))
            SkeletonBlock(Modifier.fillMaxWidth(0.92f).height(11.dp))
            Spacer(Modifier.height(4.dp))
            SkeletonBlock(Modifier.fillMaxWidth(0.55f).height(9.dp))
            Spacer(Modifier.height(14.dp))
        }
    }
}

