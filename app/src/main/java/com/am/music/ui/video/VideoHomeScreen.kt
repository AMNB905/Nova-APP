package com.am.music.ui.video

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.am.music.AppContainer
import com.am.music.data.video.BangumiItem
import com.am.music.data.video.CalendarDay
import com.am.music.data.video.LatestItem
import com.am.music.data.video.TagItem
import com.am.music.data.video.VideoWatchRecord
import com.am.music.data.video.isMovieId
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.DrawerOpenButton
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.SearchField
import com.am.music.ui.components.SectionSwitchBarHeight
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.Radius
import com.am.music.ui.theme.pressScale
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val WEEK_NAMES = listOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")

private val TYPE_OPTIONS = listOf("" to "全部类型", "tv" to "正篇", "movie" to "剧场版", "ova" to "特别篇")
private val LANG_OPTIONS = listOf(
    "" to "全部语言",
    "ja" to "日语",
    "zh" to "国语",
    "en" to "英语",
    "ko" to "韩语",
    "other" to "其他",
)

/**
 * 影视首页：最近更新 / 电影 / 索引 / 日历 / 观看历史 五个 tab。
 *
 * 底部 Tab 栏由根布局统一提供（和音乐分区共用同一套液态玻璃 NeriGlassTabBar），
 * 选中态由根布局持有并从这里传入；番剧数据来自 /ac/api，电影聚合数据走同一组
 * 接口的 scope=movie 分支（后端统一封装豆瓣热门 + 多资源站可播线路）。
 */
@Composable
fun VideoHomeScreen(
    container: AppContainer,
    onOpenBangumi: (Int) -> Unit,
    onPlay: (Int, Int) -> Unit,
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
    searchState: VideoSearchState = remember { VideoSearchState() },
    searchScope: CoroutineScope = rememberCoroutineScope(),
) {
    val api = container.anichApi
    val scope = rememberCoroutineScope()
    val tab = selectedTab.coerceIn(0, 4)
    var refreshTick by remember { mutableIntStateOf(0) }
    val historyRecords by container.videoHistoryRepository.records.collectAsStateWithLifecycle()

    // ---- 搜索会话由 AppNavGraph 持有，进详情/播放器返回后仍停在搜索结果页 ----
    val state = searchState
    val focusRequester = remember { FocusRequester() }

    fun doSearch(keyword: String) {
        val kw = keyword.trim()
        if (kw.isEmpty()) return
        state.job?.cancel()
        state.moreJob?.cancel()
        state.keyword = kw
        state.items = null
        state.error = false
        state.hasMore = false
        state.loadingMore = false
        state.loading = true
        val movieMode = tab == 1
        state.job = searchScope.launch {
            val res = if (movieMode) api.moviesSearch(kw) else api.search(kw, 0)
            if (state.keyword != kw) return@launch
            if (res == null) {
                state.error = true
            } else {
                state.items = res.items
                state.hasMore = if (movieMode) false else res.items.isNotEmpty()
            }
            state.loading = false
        }
    }

    fun loadMoreSearch() {
        if (tab == 1) return
        if (state.loadingMore || !state.hasMore) return
        val last = state.items?.lastOrNull()?.id ?: return
        val kw = state.keyword
        state.loadingMore = true
        state.moreJob = searchScope.launch {
            val res = api.search(kw, last)
            if (state.keyword != kw) return@launch
            if (res != null) {
                state.items = (state.items.orEmpty() + res.items).distinctBy { it.id }
                state.hasMore = res.items.isNotEmpty()
            } else {
                state.hasMore = false
            }
            state.loadingMore = false
        }
    }

    fun closeSearch() {
        state.reset()
    }

    BackHandler(enabled = state.open || state.active) {
        closeSearch()
    }

    // ---- 最近更新 ----
    var latest by remember { mutableStateOf<List<LatestItem>?>(null) }
    var latestError by remember { mutableStateOf(false) }

    // ---- 电影（豆瓣热门 + 资源站聚合） ----
    var movieItems by remember { mutableStateOf<List<BangumiItem>?>(null) }
    var movieError by remember { mutableStateOf(false) }
    var movieNextPage by remember { mutableIntStateOf(0) }
    var movieLoadingMore by remember { mutableStateOf(false) }

    // ---- 日历 ----
    var calendar by remember { mutableStateOf<List<CalendarDay>?>(null) }
    var calendarError by remember { mutableStateOf(false) }
    var selectedDay by remember { mutableIntStateOf(-1) }

    // ---- 索引 ----
    var genres by remember { mutableStateOf<List<TagItem>>(emptyList()) }
    var filterType by remember { mutableStateOf("") }
    var filterLang by remember { mutableStateOf("") }
    var filterYear by remember { mutableStateOf("") }
    var filterGenre by remember { mutableStateOf("") }
    var indexItems by remember { mutableStateOf<List<BangumiItem>>(emptyList()) }
    var indexLoading by remember { mutableStateOf(false) }
    var indexError by remember { mutableStateOf(false) }
    var indexLoaded by remember { mutableStateOf(false) }
    var indexHasMore by remember { mutableStateOf(false) }
    var indexLoadingMore by remember { mutableStateOf(false) }

    LaunchedEffect(state.open, state.pendingFocus) {
        if (state.open && state.pendingFocus) {
            delay(160)
            runCatching { focusRequester.requestFocus() }
            state.pendingFocus = false
        }
    }

    LaunchedEffect(tab, refreshTick) {
        when (tab) {
            0 -> {
                if (latest == null || refreshTick > 0) {
                    latest = null
                    latestError = false
                    val r = api.latest()
                    if (r == null) latestError = true else latest = r
                }
            }
            1 -> {
                if (movieItems == null || refreshTick > 0) {
                    movieItems = null
                    movieError = false
                    movieNextPage = 0
                    val r = api.moviesHot(1)
                    if (r == null) {
                        movieError = true
                    } else {
                        movieItems = r.items
                        movieNextPage = r.next
                    }
                }
            }
            3 -> {
                if (calendar == null || refreshTick > 0) {
                    calendar = null
                    calendarError = false
                    val r = api.calendar()
                    if (r == null) calendarError = true else calendar = r
                }
            }
            2 -> {
                if (!indexLoaded || refreshTick > 0) {
                    if (genres.isEmpty()) {
                        scope.launch {
                            val g = api.tags("genre")
                            if (!g.isNullOrEmpty()) genres = g
                        }
                    }
                    indexItems = emptyList()
                    indexHasMore = false
                    indexError = false
                    indexLoaded = true
                }
            }
        }
    }

    fun loadMoreMovies() {
        if (movieLoadingMore || movieNextPage <= 0) return
        movieLoadingMore = true
        val page = movieNextPage
        scope.launch {
            val res = api.moviesHot(page)
            if (res != null) {
                movieItems = (movieItems.orEmpty() + res.items).distinctBy { it.id }
                movieNextPage = res.next
            } else {
                movieNextPage = 0
            }
            movieLoadingMore = false
        }
    }

    // 索引：筛选变化（或首次加载 / 重试）时拉第一页
    LaunchedEffect(tab, filterType, filterLang, filterYear, filterGenre, refreshTick) {
        if (tab != 2) return@LaunchedEffect
        indexLoading = true
        indexError = false
        val res = api.list(
            type = filterType,
            lang = filterLang,
            year = filterYear,
            genre = filterGenre,
            skip = 0,
        )
        if (res == null) {
            indexError = true
            indexItems = emptyList()
            indexHasMore = false
        } else {
            indexItems = res.items
            indexHasMore = res.items.isNotEmpty()
        }
        indexLoading = false
    }

    fun loadMoreIndex() {
        if (indexLoadingMore || !indexHasMore) return
        val last = indexItems.lastOrNull()?.id ?: return
        indexLoadingMore = true
        scope.launch {
            val res = api.list(
                type = filterType,
                lang = filterLang,
                year = filterYear,
                genre = filterGenre,
                skip = last,
            )
            if (res != null) {
                indexItems = (indexItems + res.items).distinctBy { it.id }
                indexHasMore = res.items.isNotEmpty()
            } else {
                indexHasMore = false
            }
            indexLoadingMore = false
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 顶部分区切换由根布局固定在壳层，这里留出切换条高度
        Spacer(Modifier.height(statusBarTopPadding() + SectionSwitchBarHeight))
        VideoTopBar(
            title = "影视",
            applyTopInset = false,
            actions = {
                val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
                if (!landscape) DrawerOpenButton(container)
                MotionIconButton(
                    onClick = {
                        if (state.open) {
                            closeSearch()
                        } else {
                            state.open = true
                            state.pendingFocus = true
                        }
                    },
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = if (state.open) Icons.Default.Close else Icons.Default.Search,
                        contentDescription = if (state.open) "关闭搜索" else "搜索",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
            },
        )

        AnimatedVisibility(visible = state.open) {
            Column {
                SearchField(
                    query = state.query,
                    onQueryChange = { state.query = it },
                    placeholder = if (tab == 1) "搜索电影" else "搜索番剧",
                    onClear = { state.query = "" },
                    onSearch = { doSearch(state.query) },
                    focusRequester = focusRequester,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Spacer(Modifier.height(8.dp))
            }
        }

        if (state.active) {
            SearchResults(
                items = state.items,
                keyword = state.keyword,
                loading = state.loading,
                error = state.error,
                loadingMore = state.loadingMore,
                hasMore = state.hasMore && !state.loading,
                onRetry = { doSearch(state.keyword.ifEmpty { state.query }) },
                onLoadMore = { loadMoreSearch() },
                onOpen = onOpenBangumi,
                emptyText = if (tab == 1) "没有找到相关电影" else "没有找到相关番剧",
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.height(4.dp))
            // tab 条改为底部 NeriGlassTabBar（由根布局渲染），内容仍按切换方向做弹簧横移转场。
            AnimatedContent(
                targetState = tab,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                transitionSpec = {
                    val forward = targetState > initialState
                    val slideIn = spring<IntOffset>(dampingRatio = 1f, stiffness = 420f)
                    if (forward) {
                        (slideInHorizontally(slideIn) { it / 10 } + fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally(tween(160)) { -it / 12 } + fadeOut(tween(140)))
                    } else {
                        (slideInHorizontally(slideIn) { -it / 10 } + fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally(tween(160)) { it / 12 } + fadeOut(tween(140)))
                    }
                },
                label = "videoTabContent",
            ) { currentTab ->
                when (currentTab) {
                    0 -> LatestTab(
                        items = latest,
                        error = latestError,
                        onRetry = { refreshTick++ },
                        onOpen = onOpenBangumi,
                        onPlay = onPlay,
                        modifier = Modifier.fillMaxSize(),
                    )
                    1 -> MovieTab(
                        items = movieItems,
                        error = movieError,
                        hasMore = movieNextPage > 0 && !movieLoadingMore,
                        loadingMore = movieLoadingMore,
                        onRetry = { refreshTick++ },
                        onLoadMore = { loadMoreMovies() },
                        onOpen = onOpenBangumi,
                        modifier = Modifier.fillMaxSize(),
                    )
                    2 -> IndexTab(
                        genres = genres,
                        filterType = filterType,
                        filterLang = filterLang,
                        filterYear = filterYear,
                        filterGenre = filterGenre,
                        onFilterType = { filterType = it },
                        onFilterLang = { filterLang = it },
                        onFilterYear = { filterYear = it },
                        onFilterGenre = { filterGenre = it },
                        onReset = {
                            filterType = ""
                            filterLang = ""
                            filterYear = ""
                            filterGenre = ""
                        },
                        items = indexItems,
                        loading = indexLoading,
                        error = indexError,
                        hasMore = indexHasMore,
                        loadingMore = indexLoadingMore,
                        onRetry = { refreshTick++ },
                        onLoadMore = { loadMoreIndex() },
                        onOpen = onOpenBangumi,
                        modifier = Modifier.fillMaxSize(),
                    )
                    3 -> CalendarTab(
                        days = calendar,
                        error = calendarError,
                        selectedDay = selectedDay,
                        onSelectDay = { selectedDay = it },
                        onRetry = { refreshTick++ },
                        onOpen = onOpenBangumi,
                        modifier = Modifier.fillMaxSize(),
                    )
                    else -> HistoryTab(
                        records = historyRecords,
                        onPlay = onPlay,
                        onOpenDetail = onOpenBangumi,
                        onClear = { container.videoHistoryRepository.clear() },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun LatestTab(
    items: List<LatestItem>?,
    error: Boolean,
    onRetry: () -> Unit,
    onOpen: (Int) -> Unit,
    onPlay: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        error -> VideoMessage("加载失败，请检查网络后重试", modifier, actionText = "重试", onAction = onRetry)
        items == null -> LoadingBox(modifier)
        items.isEmpty() -> VideoMessage("暂无更新", modifier)
        else -> LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = modifier,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 40.dp + bottomBarInset()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            items(items, key = { "${it.id}-${it.ep}" }) { item ->
                PosterCard(
                    title = item.title,
                    image = item.image,
                    subtitle = item.name.ifBlank { "第 ${item.ep} 集" },
                    badge = "第 ${item.ep} 集",
                    badgeAccent = item.isNew,
                    modifier = Modifier.animateItem(
                        fadeInSpec = tween(220),
                        fadeOutSpec = tween(140),
                    ),
                    onClick = { onOpen(item.id) },
                    onBadgeClick = { onPlay(item.id, item.ep.coerceAtLeast(1)) },
                )
            }
        }
    }
}

@Composable
private fun MovieTab(
    items: List<BangumiItem>?,
    error: Boolean,
    hasMore: Boolean,
    loadingMore: Boolean,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        error -> VideoMessage("加载失败，请检查网络后重试", modifier, actionText = "重试", onAction = onRetry)
        items == null -> LoadingBox(modifier)
        items.isEmpty() -> VideoMessage("暂无热门电影", modifier)
        else -> LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = modifier,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 40.dp + bottomBarInset()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            items(items, key = { it.id }) { item ->
                PosterCard(
                    title = item.title,
                    image = item.image,
                    subtitle = item.tagline,
                    badge = item.status.ifBlank { null },
                    modifier = Modifier.animateItem(
                        fadeInSpec = tween(220),
                        fadeOutSpec = tween(140),
                    ),
                    onClick = { onOpen(item.id) },
                )
            }
            if (hasMore || loadingMore) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (loadingMore) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            VideoChip(text = "加载更多", onClick = onLoadMore)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResults(
    items: List<BangumiItem>?,
    keyword: String,
    loading: Boolean,
    error: Boolean,
    loadingMore: Boolean,
    hasMore: Boolean,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
    emptyText: String = "没有找到相关番剧",
) {
    Column(modifier = modifier) {
        if (items != null) {
            Text(
                text = "「$keyword」共 ${items.size} 条结果",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 4.dp),
            )
        }
        when {
            loading -> LoadingBox()
            error -> VideoMessage("搜索失败，请稍后重试", actionText = "重试", onAction = onRetry)
            items.isNullOrEmpty() -> VideoMessage(emptyText)
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 40.dp + bottomBarInset()),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                items(items, key = { it.id }) { item ->
                    PosterCard(
                        title = item.title,
                        image = item.image,
                        subtitle = item.tagline,
                        modifier = Modifier.animateItem(
                            fadeInSpec = tween(220),
                            fadeOutSpec = tween(140),
                        ),
                        onClick = { onOpen(item.id) },
                    )
                }
                if (hasMore || loadingMore) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (loadingMore) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                VideoChip(text = "加载更多", onClick = onLoadMore)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterSelector(
    label: String,
    options: List<Pair<String, String>>,
    value: String,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val currentLabel = options.firstOrNull { it.first == value }?.second ?: label
    Box {
        VideoChip(
            text = if (value.isEmpty()) label else currentLabel,
            selected = value.isNotEmpty(),
            onClick = { expanded = true },
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { (v, l) ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = l,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (v == value) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    },
                    onClick = {
                        expanded = false
                        if (v != value) onSelect(v)
                    },
                )
            }
        }
    }
}

@Composable
private fun IndexTab(
    genres: List<TagItem>,
    filterType: String,
    filterLang: String,
    filterYear: String,
    filterGenre: String,
    onFilterType: (String) -> Unit,
    onFilterLang: (String) -> Unit,
    onFilterYear: (String) -> Unit,
    onFilterGenre: (String) -> Unit,
    onReset: () -> Unit,
    items: List<BangumiItem>,
    loading: Boolean,
    error: Boolean,
    hasMore: Boolean,
    loadingMore: Boolean,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val yearNow = remember { Calendar.getInstance().get(Calendar.YEAR) }
    val yearOptions = remember(yearNow) {
        listOf("" to "全部年份") + (0..25).map { (yearNow - it).toString() to "${yearNow - it}年" }
    }
    val genreOptions = remember(genres) {
        listOf("" to "全部分类") + genres.map { it.name to it.name }
    }
    val hasFilter = filterType.isNotEmpty() || filterLang.isNotEmpty() ||
        filterYear.isNotEmpty() || filterGenre.isNotEmpty()

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterSelector("类型", TYPE_OPTIONS, filterType, onFilterType)
            FilterSelector("语言", LANG_OPTIONS, filterLang, onFilterLang)
            FilterSelector("年份", yearOptions, filterYear, onFilterYear)
            FilterSelector("分类", genreOptions, filterGenre, onFilterGenre)
            if (hasFilter) {
                VideoChip(text = "重置", onClick = onReset)
            }
        }

        when {
            error -> VideoMessage("加载失败，请稍后重试", actionText = "重试", onAction = onRetry)
            loading -> LoadingBox()
            items.isEmpty() -> VideoMessage("没有符合条件的番剧")
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 40.dp + bottomBarInset()),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                items(items, key = { it.id }) { item ->
                    PosterCard(
                        title = item.title,
                        image = item.image,
                        subtitle = item.tagline,
                        modifier = Modifier.animateItem(
                            fadeInSpec = tween(220),
                            fadeOutSpec = tween(140),
                        ),
                        onClick = { onOpen(item.id) },
                    )
                }
                if (hasMore || loadingMore) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (loadingMore) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                VideoChip(text = "加载更多", onClick = onLoadMore)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryTab(
    records: List<VideoWatchRecord>,
    onPlay: (Int, Int) -> Unit,
    onOpenDetail: (Int) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmClear by remember { mutableStateOf(false) }
    if (records.isEmpty()) {
        VideoMessage("还没有观看记录\n去挑一部开始看吧", modifier)
        return
    }
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 16.dp, top = 2.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "观看历史",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            VideoChip(text = "清空", onClick = { confirmClear = true })
        }
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 32.dp + bottomBarInset()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(records, key = { it.bangumiId }) { record ->
                val progress = if (record.durationMs > 0L) {
                    (record.positionMs.toFloat() / record.durationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressScale(0.985f)
                        .clickable { onPlay(record.bangumiId, record.episode) }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 96.dp, height = 58.dp)
                            .clip(RoundedCornerShape(Radius.Thumb))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        AsyncImage(
                            model = record.cover,
                            contentDescription = record.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        // 封面底部进度条（Apple TV 风格细白条）
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(3.dp)
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.35f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(progress)
                                    .height(3.dp)
                                    .background(MaterialTheme.colorScheme.onSurface),
                            )
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = record.title,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val epLabel = if (isMovieId(record.bangumiId)) {
                            record.episodeTitle.ifBlank { "正片" }
                        } else {
                            buildString {
                                append("第 ${record.episode} 集")
                                if (record.episodeTitle.isNotBlank()) append(" · ${record.episodeTitle}")
                            }
                        }
                        Text(
                            text = epLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        val timeLabel = if (record.durationMs > 0L) {
                            "已看 ${formatClock(record.positionMs)} / ${formatClock(record.durationMs)}"
                        } else {
                            "已看 ${formatClock(record.positionMs)}"
                        }
                        Text(
                            text = timeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    TextButton(onClick = { onOpenDetail(record.bangumiId) }) {
                        Text("详情", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
    if (confirmClear) {
        AmAlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空观看历史") },
            text = { Text("清空后所有观看进度都会丢失，确定继续？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClear()
                    },
                ) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun CalendarTab(
    days: List<CalendarDay>?,
    error: Boolean,
    selectedDay: Int,
    onSelectDay: (Int) -> Unit,
    onRetry: () -> Unit,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        error -> VideoMessage("加载失败，请稍后重试", modifier, actionText = "重试", onAction = onRetry)
        days == null -> LoadingBox(modifier)
        days.isEmpty() -> VideoMessage("暂无日历数据", modifier)
        else -> {
            // 默认选中今天（Calendar.DAY_OF_WEEK: 1=周日 … 7=周六；上游 sort: 0=周日 … 6=周六）
            val todaySort = remember { Calendar.getInstance().get(Calendar.DAY_OF_WEEK) % 7 }
            val active = selectedDay.takeIf { s -> days.any { it.sort == s } }
                ?: todaySort.takeIf { s -> days.any { it.sort == s } }
                ?: days.first().sort
            val bucket = days.firstOrNull { it.sort == active }
            Column(modifier = modifier) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    days.forEach { d ->
                        val isToday = d.sort == todaySort
                        VideoChip(
                            text = WEEK_NAMES[d.sort % 7] + if (isToday) " · 今天" else "",
                            selected = d.sort == active,
                            onClick = { onSelectDay(d.sort) },
                        )
                    }
                }
                val list = bucket?.list.orEmpty()
                if (list.isEmpty()) {
                    VideoMessage("这一天没有番剧")
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 6.dp, bottom = 32.dp + bottomBarInset()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(list, key = { it.id }) { item ->
                            val ep = item.episodes.firstOrNull { !it.future } ?: item.episodes.lastOrNull()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .pressScale(0.985f)
                                    .clickable { onOpen(item.id) }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AsyncImage(
                                    model = item.image,
                                    contentDescription = item.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(width = 58.dp, height = 80.dp)
                                        .clip(RoundedCornerShape(Radius.Thumb))
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (item.genres.isNotEmpty()) {
                                        Text(
                                            text = item.genres.take(3).joinToString(" · "),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 2.dp),
                                        )
                                    }
                                    if (ep != null) {
                                        val date = formatVideoDate(ep.date)
                                        Text(
                                            text = buildString {
                                                append(ep.name.ifBlank { "第 ${ep.sort} 集" })
                                                if (date.isNotEmpty()) append(" · $date")
                                                if (ep.future) append(" · 待更新")
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (ep.future) {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                            } else {
                                                MaterialTheme.colorScheme.primary
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
