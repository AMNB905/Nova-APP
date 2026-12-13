package com.am.music.ui.online
import com.am.music.ui.theme.Radius

import com.am.music.ui.artist.ArtistNavigator
import com.am.music.ui.artist.ArtistSearchShortcut
import com.am.music.ui.artist.hasSingerApi
import com.am.music.ui.components.SearchField
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

/**
 * 在线页：顶栏 + 发现（听歌识曲/每日推荐/推荐歌单）+ 搜索结果。
 *
 * 拆分说明（这一层曾经是 1000 多行的单文件）：
 * - 分块部件在 `OnlineDiscoverParts.kt`（入口行、区块标题、封面墙、歌单卡、消息块）；
 * - 歌单抽屉在 `PlaylistDrawer.kt`；
 * - 数据口径在 `OnlineMusicViewModel`（先盘后网、按音源记忆、四列并行搜索）。
 *
 * 布局说明：**搜索时整页换成四列**（QQ / 网易 / 汽水 / 波点各一列）。
 * 四列各自滚动，谁先回源谁先出结果，慢的那列自己转等待动画；
 * 发现页仍是单列滚动，顶栏作为列表第一项跟着走。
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
    val playbackState by container.playbackManager.state.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    var actionSong by remember { mutableStateOf<Song?>(null) }
    val play = rememberPlayAction(container)
    val searching = uiState.query.isNotBlank()

    Box(modifier = modifier.fillMaxSize()) {
        if (searching) {
            // 搜索态：顶栏固定，下面四列各占四分之一宽、各自滚动
            Column(Modifier.fillMaxSize().imePadding()) {
                Spacer(Modifier.height(statusBarTopPadding()))
                OnlineTopBar(
                    container = container,
                    uiState = uiState,
                    viewModel = viewModel,
                    keyboard = keyboard,
                    onRecognize = onRecognize,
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
                    currentKey = playbackState.currentSong?.key,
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
            LazyColumn(
                // 键盘弹起时不把底部结果/歌单压在键盘下面
                modifier = Modifier.fillMaxSize().imePadding(),
                contentPadding = PaddingValues(top = statusBarTopPadding(), bottom = 24.dp + bottomBarInset()),
            ) {
                item(key = "topbar") {
                    OnlineTopBar(
                        container = container,
                        uiState = uiState,
                        viewModel = viewModel,
                        keyboard = keyboard,
                        onRecognize = onRecognize,
                    )
                }

                item(key = "recognize-entry") { RecognizeEntry(onClick = onRecognize) }
                // 汽水推荐：只有汽水音源有这块。点入口直接拉推荐流起播，进播放页听。
                if (uiState.platform == OnlinePlatform.QISHUI) {
                    item(key = "qishui-feed-entry") {
                        Box(Modifier.animateItem(fadeInSpec = tween(Motion.SWAP))) {
                            QishuiFeedEntry(onClick = { viewModel.startQishuiFeed(onOpenPlayer) })
                        }
                    }
                }

                // 每日推荐：一行三张封面，**自动轮换 + 可左右滑动**，高度固定；点封面直接起播。
                // 不提供刷新入口：这份数据每进程只拉一次，之后走本地快照。
                if (uiState.dailySongs.isNotEmpty()) {
                    item(key = "daily-label") {
                        Box(Modifier.animateItem(fadeInSpec = tween(Motion.SWAP))) {
                            SectionHeader(title = "每日推荐")
                        }
                    }
                    item(key = "daily-pager") {
                        Box(Modifier.animateItem(fadeInSpec = tween(Motion.SWAP))) {
                            DailyPager(uiState.dailySongs, play)
                        }
                    }
                } else if (uiState.isSearching) {
                    item(key = "daily-skeleton") {
                        Column(Modifier.animateItem(fadeOutSpec = tween(Motion.FAST))) {
                            SectionHeader(title = "每日推荐")
                            CoverWallSkeleton(cells = 3)
                        }
                    }
                }
                if (uiState.searchHistory.isNotEmpty()) {
                    item(key = "history-label") {
                        SectionHeader(
                            title = "最近搜索",
                            action = "清空",
                            onAction = viewModel::clearSearchHistory,
                        )
                    }
                    item(key = "history-list") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(uiState.searchHistory, key = { "history-$it" }) { word ->
                                KeywordChip(word) {
                                    keyboard?.hide()
                                    viewModel.searchKeyword(word)
                                }
                            }
                        }
                    }
                }
                if (uiState.hotKeywords.isNotEmpty()) {
                    item(key = "hot-label") { SectionLabel("热门搜索") }
                    item(key = "hot-list") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(uiState.hotKeywords, key = { it }) { word ->
                                KeywordChip(word) {
                                    keyboard?.hide()
                                    viewModel.searchKeyword(word)
                                }
                            }
                        }
                    }
                }
                if (uiState.playlists.isNotEmpty()) {
                    // 唯一保留「刷新」的入口：推荐歌单会变，用户想立刻看到新的就点这里
                    item(key = "playlist-label") {
                        Box(Modifier.animateItem(fadeInSpec = tween(Motion.SWAP))) {
                            SectionHeader(
                                title = "推荐歌单",
                                action = "刷新",
                                onAction = viewModel::refreshDiscover,
                            )
                        }
                    }
                    itemsIndexed(
                        uiState.playlists.chunked(2),
                        key = { i, row -> "${row.first().key}@$i" },
                    ) { _, row ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateItem(
                                    fadeInSpec = tween(Motion.SWAP),
                                    fadeOutSpec = tween(Motion.FAST),
                                    placementSpec = Motion.place(),
                                )
                                .padding(horizontal = 24.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            row.forEach { item ->
                                PlaylistCard(
                                    playlist = item,
                                    modifier = Modifier.weight(1f),
                                    onClick = { viewModel.openPlaylist(item) },
                                )
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                } else if (uiState.isSearching) {
                    item(key = "playlist-skeleton") {
                        Column(Modifier.animateItem(fadeOutSpec = tween(Motion.FAST))) {
                            SectionLabel("推荐歌单")
                            CoverWallSkeleton(cells = 2)
                        }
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
            currentKey = playbackState.currentSong?.key,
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
                    text = if (uiState.openedPlaylist != null) "歌单" else "在线",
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
            )

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlatformTab(
                    label = OnlinePlatform.QQ.label,
                    selected = uiState.platform == OnlinePlatform.QQ,
                    onClick = { viewModel.switchPlatform(OnlinePlatform.QQ) },
                )
                Spacer(Modifier.width(26.dp))
                PlatformTab(
                    label = OnlinePlatform.NETEASE.label,
                    selected = uiState.platform == OnlinePlatform.NETEASE,
                    onClick = { viewModel.switchPlatform(OnlinePlatform.NETEASE) },
                )
                Spacer(Modifier.width(26.dp))
                PlatformTab(
                    label = OnlinePlatform.QISHUI.label,
                    selected = uiState.platform == OnlinePlatform.QISHUI,
                    onClick = { viewModel.switchPlatform(OnlinePlatform.QISHUI) },
                )
                Spacer(Modifier.width(26.dp))
                PlatformTab(
                    label = OnlinePlatform.BODIAN.label,
                    selected = uiState.platform == OnlinePlatform.BODIAN,
                    onClick = { viewModel.switchPlatform(OnlinePlatform.BODIAN) },
                )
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
                    text = "返回在线首页",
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
 * 搜索四列：一屏并排看四个源。
 *
 * 每列都是自己的 LazyColumn（各自滚动、各自 loading），
 * 某一列回源了就只更新那一列，另外三列不动。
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
    val gap = 6.dp
    BoxWithConstraints(modifier) {
        val cardWidth = ((maxWidth - 24.dp - gap * 3) / 4).coerceAtLeast(48.dp)
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            columns.forEach { column ->
                SearchColumnPane(
                    column = column,
                    highlighted = column.platform == currentPlatform,
                    cardWidth = cardWidth,
                    currentKey = currentKey,
                    baseIndex = bases[column.platform] ?: 0,
                    onPlayAt = onPlayAt,
                    onRetry = { onRetryColumn(column.platform) },
                    onMore = onMore,
                )
            }
        }
    }
}

/** 一列：列头（音源 + 条数）+ 结果 / 骨架 / 重试。 */
@Composable
private fun RowScope.SearchColumnPane(
    column: SearchColumn,
    highlighted: Boolean,
    cardWidth: Dp,
    currentKey: String?,
    baseIndex: Int,
    onPlayAt: (Int) -> Unit,
    onRetry: () -> Unit,
    onMore: (Song) -> Unit,
) {
    Column(Modifier.weight(1f).fillMaxHeight()) {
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

/** 四列里的一格：窄封面 + 两行标题；长按出歌曲操作。 */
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

