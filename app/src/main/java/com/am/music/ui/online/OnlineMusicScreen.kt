package com.am.music.ui.online
import com.am.music.ui.theme.Radius

import com.am.music.ui.artist.ArtistNavigator
import com.am.music.ui.artist.hasSingerApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.ui.components.AlbumArt
import com.am.music.ui.components.CoverWallSkeleton
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.SearchField
import com.am.music.ui.components.SkeletonBlock
import com.am.music.ui.components.SongActionsDialog
import com.am.music.ui.components.DrawerOpenButton
import com.am.music.ui.components.SectionSwitchBarHeight
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.rememberPlayAction
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressFeedback
import com.am.music.ui.theme.pressScale

/**
 * 推荐页（原在线页）：Coda 风格发现页 + Coda 搜索单曲列表。
 *
 * 发现态布局对齐 Coda iPhone 推荐页：
 * - 大标题「推荐」+ 搜索 / 识曲 / 侧栏入口；
 * - 音源横向切换、专属精选推荐大卡片（封面下沿模糊倒影）；
 * - 每日推荐三行横向歌曲栏、推荐歌单两行横向封面墙；
 * - 搜索框折叠在标题右侧，展开后显示最近搜索 / 热门搜索。
 *
 * 搜索态整页换成 Coda SearchView 版式：大标题「搜索」、12dp 圆角搜索框、
 * 「综合 + 各音源」范围胶囊、「单曲」区块标题与 Coda TrackRow 单列列表；
 * 各音源仍独立回源，谁先回来谁先出现，失败音源单独重试。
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
    val playback by container.playbackManager.state.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    var actionSong by remember { mutableStateOf<Song?>(null) }
    val play = rememberPlayAction(container)
    val searching = uiState.query.isNotBlank()
    var searchOpen by remember { mutableStateOf(false) }
    var pendingSearchFocus by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    // 推荐页内联搜索框和搜索页搜索框切换时，把 TextFieldValue（含光标/选区/组合区）
    // 提到页面级保存，新输入框直接用同一份值；外层 query 变化（清空/历史词）再同步回来。
    var searchFieldValue by remember { mutableStateOf(TextFieldValue("")) }
    LaunchedEffect(uiState.query) {
        if (uiState.query != searchFieldValue.text) {
            searchFieldValue = TextFieldValue(uiState.query, TextRange(uiState.query.length))
        }
    }
    LaunchedEffect(pendingSearchFocus) {
        if (pendingSearchFocus) {
            // 页面刚切换完先把焦点交给新输入框，下一帧再确保键盘保持弹出。
            runCatching { searchFocus.requestFocus() }
            withFrameNanos { }
            runCatching { searchFocus.requestFocus() }
            keyboard?.show()
            pendingSearchFocus = false
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (searching) {
            // 搜索态：Coda SearchView 版式——大标题 + 圆角搜索框 + 综合/音源范围胶囊
            // + 单曲区块标题 + Coda TrackRow 列表。各音源仍然独立回源，结果按范围合并展示。
            var scope by remember { mutableStateOf<OnlinePlatform?>(null) }
            LaunchedEffect(uiState.query) { scope = null }
            Column(Modifier.fillMaxSize().imePadding()) {
                Spacer(Modifier.height(statusBarTopPadding() + SectionSwitchBarHeight))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 20.dp, top = 8.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MotionIconButton(
                        onClick = {
                            keyboard?.hide()
                            viewModel.resetSearch()
                        },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回推荐",
                            modifier = Modifier.size(19.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                    Text(
                        text = "搜索",
                        style = TextStyle(
                            fontSize = 30.sp,
                            lineHeight = 36.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.6).sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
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
                    shape = RoundedCornerShape(12.dp),
                    horizontalPadding = CodaSearchPageInset,
                    containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                    verticalPadding = 13.dp,
                    innerHorizontalPadding = 16.dp,
                    valueState = searchFieldValue,
                    onValueStateChange = { searchFieldValue = it },
                )
                Spacer(Modifier.height(8.dp))
                CodaSearchScopeChips(
                    columns = uiState.searchColumns,
                    selected = scope,
                    onSelect = { scope = it },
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
                if (uiState.platform.hasSingerApi) {
                    CodaArtistShortcut(
                        platform = uiState.platform,
                        query = uiState.query,
                        onClick = {
                            keyboard?.hide()
                            ArtistNavigator.open(uiState.platform, uiState.query)
                        },
                    )
                }
                CodaSearchResultList(
                    columns = uiState.searchColumns,
                    selectedScope = scope,
                    isSearching = uiState.isSearching,
                    currentKey = currentSongKey,
                    isPlaying = playback.isPlaying,
                    onPlayAt = { index ->
                        keyboard?.hide()
                        viewModel.playAt(index)
                    },
                    onRetry = viewModel::retryColumn,
                    onMore = { actionSong = it },
                    modifier = Modifier.weight(1f),
                )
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

            // 顶部分区切换由根布局固定在壳层，这里给内容留出切换条高度
            Column(Modifier.fillMaxSize().imePadding()) {
                LazyColumn(
                    // 键盘弹起时不把底部结果/歌单压在键盘下面
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        top = statusBarTopPadding() + SectionSwitchBarHeight,
                        bottom = 24.dp + bottomBarInset(),
                    ),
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
                                    valueState = searchFieldValue,
                                    onValueStateChange = { newValue ->
                                        val wasBlank = searchFieldValue.text.isBlank()
                                        searchFieldValue = newValue
                                        if (wasBlank && newValue.text.isNotBlank()) {
                                            pendingSearchFocus = true
                                        }
                                    },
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
            isPlaying = playback.isPlaying,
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

/** Coda 风格的「找歌手」入口：搜索范围行，12dp 圆角浅底，左侧音源徽标、右侧细箭头。 */
@Composable
private fun CodaArtistShortcut(
    platform: OnlinePlatform,
    query: String,
    onClick: () -> Unit,
) {
    val keyword = query.trim()
    if (keyword.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CodaSearchPageInset)
            .padding(top = 6.dp, bottom = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
            .pressScale(0.98f)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CodaPlatformMark(platform = platform, size = 18.dp)
        Spacer(Modifier.width(9.dp))
        Text(
            text = "找歌手「$keyword」",
            style = TextStyle(
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
