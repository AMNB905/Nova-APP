package com.am.music.ui.online

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.data.online.DiscoverFeed
import com.am.music.data.online.OnlinePlaylist
import com.am.music.data.online.UnifiedDiscover
import com.am.music.ui.components.PlaybackPending
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** 一列搜索结果的三种状态：Idle = 还没搜，Loading = 这一路还在路上。 */
enum class SearchColumnStatus { Idle, Loading, Done, Failed }

/**
 * 一个音源的一列：**各源各走各的请求**。
 *
 * 以前是「四个源一起 awaitAll 再一次性铺开」，最慢的那个源决定整页什么时候出现；
 * 现在谁先回来谁先占位、先渲染，慢的列自己转自己的等待动画。
 */
data class SearchColumn(
    val platform: OnlinePlatform,
    val songs: List<Song> = emptyList(),
    val status: SearchColumnStatus = SearchColumnStatus.Idle,
)

/** 推荐页「主题电台」的标签：与酷狗主题推荐接口的 tagids 一一对应。 */
data class RecommendTheme(val tag: String, val label: String)

val RECOMMEND_THEMES: List<RecommendTheme> = listOf(
    RecommendTheme("S14", "华语流行"),
    RecommendTheme("S18", "英文流行"),
    RecommendTheme("S17", "日系流行"),
    RecommendTheme("S16", "韩流热歌"),
    RecommendTheme("S15", "粤语经典"),
    RecommendTheme("S2", "国风"),
    RecommendTheme("S3", "电子"),
    RecommendTheme("S4", "说唱"),
    RecommendTheme("S5", "民谣"),
    RecommendTheme("S7", "R&B"),
    RecommendTheme("S11", "摇滚"),
    RecommendTheme("M4", "欢快"),
    RecommendTheme("M5", "放松"),
    RecommendTheme("C1", "哄睡"),
    RecommendTheme("C8", "跑步"),
)

data class OnlineUiState(
    val query: String = "",
    val hotKeywords: List<String> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val playlists: List<OnlinePlaylist> = emptyList(),
    val dailySongs: List<Song> = emptyList(),
    /** 五个音源刷歌推荐流合并出的「猜你喜欢」。 */
    val personalizedSongs: List<Song> = emptyList(),
    /** 主题电台当前选中的标签与歌曲。 */
    val selectedTheme: String = RECOMMEND_THEMES.first().tag,
    val themeSongs: List<Song> = emptyList(),
    val isLoadingTheme: Boolean = false,
    val openedPlaylist: OnlinePlaylist? = null,
    /**
     * 搜索各音源（QQ / 网易 / 汽水 / 波点 / 酷狗），顺序固定：列不随切音源跳动。
     * [songs] 是各列里已回源的那些按列顺序展开，播放下标都以它为准。
     */
    val searchColumns: List<SearchColumn> = OnlinePlatform.primaryEntries.map { SearchColumn(it) },
    val songs: List<Song> = emptyList(),
    val isSearching: Boolean = false,
    /** 已经有内容在显示、后台还在刷新（此时不该盖骨架屏）。 */
    val isRefreshing: Boolean = false,
    /** 猜你喜欢正在换一批或首屏加载中。 */
    val isLoadingPersonalized: Boolean = false,
    val isResolving: Boolean = false,
    val reachable: Boolean? = null,
    val message: String? = null,
)

class OnlineMusicViewModel(private val container: AppContainer) : ViewModel() {

    private val repository = container.onlineMusicRepository

    /** 单音源的猜你喜欢游标：session 来自上一页，played 是已经展示过的曲目 id。 */
    private data class FeedCursor(
        var session: Int = 1,
        val played: LinkedHashSet<String> = LinkedHashSet(),
        var current: List<Song> = emptyList(),
    ) {
        fun reset() {
            session = 1
            played.clear()
            current = emptyList()
        }

        fun accept(page: com.am.music.data.online.PersonalizedFeedPage) {
            session = page.nextSession.coerceAtLeast(session + 1)
            page.tracks.map { it.id }.filter { it.isNotBlank() }.forEach { played.add(it) }
            while (played.size > MAX_PLAYED_IDS) {
                val first = played.firstOrNull() ?: break
                played.remove(first)
            }
            current = page.tracks
        }
    }

    private val feedCursors: Map<OnlinePlatform, FeedCursor> =
        OnlinePlatform.primaryEntries.associateWith { FeedCursor() }

    /** 关键词 → 各音源结果快照。同一个词再搜、或来回看结果，都不必重新请求。 */
    private val searchByKeyword = mutableMapOf<String, List<SearchColumn>>()

    /** 正在跑的那次搜索；新搜索先取消它，避免旧结果回写。 */
    private var searchJob: Job? = null

    /** 推荐页基础数据（热词 / 歌单 / 每日）和猜你喜欢的请求，各自取消旧任务。 */
    private var discoverJob: Job? = null
    private var feedJob: Job? = null
    private var themeJob: Job? = null

    /** 主题电台按标签缓存，切回看过的标签不重新请求。 */
    private val themeCache = mutableMapOf<String, List<Song>>()
    private val themeSession = mutableMapOf<String, Int>()
    private val themePlayed = mutableMapOf<String, LinkedHashSet<String>>()

    private val _uiState = MutableStateFlow(
        OnlineUiState(searchHistory = container.searchHistoryRepository.recent())
    )
    val uiState: StateFlow<OnlineUiState> = _uiState.asStateFlow()

    init {
        loadUnifiedDiscover()
        loadPersonalizedInitial()
        loadTheme(RECOMMEND_THEMES.first().tag, refresh = false)
    }

    fun selectTheme(tag: String) {
        val cached = themeCache[tag].orEmpty()
        if (!cached.isEmpty()) {
            themeJob?.cancel()
            _uiState.update {
                it.copy(selectedTheme = tag, themeSongs = cached, isLoadingTheme = false)
            }
            return
        }
        loadTheme(tag, refresh = false)
    }

    fun refreshTheme() {
        loadTheme(_uiState.value.selectedTheme, refresh = true)
    }

    private fun loadTheme(tag: String, refresh: Boolean) {
        val cached = themeCache[tag].orEmpty()
        if (!refresh && cached.isNotEmpty()) {
            _uiState.update { it.copy(selectedTheme = tag, themeSongs = cached, isLoadingTheme = false) }
            return
        }
        themeJob?.cancel()
        _uiState.update {
            it.copy(
                selectedTheme = tag,
                themeSongs = if (refresh) it.themeSongs else emptyList(),
                isLoadingTheme = true,
            )
        }
        themeJob = viewModelScope.launch {
            val session = if (refresh) (themeSession[tag] ?: 1) + 1 else (themeSession[tag] ?: 1)
            val played = themePlayed[tag]?.toList().orEmpty()
            val page = runCatching {
                repository.themeSongs(tag, session, played, THEME_PAGE_SIZE)
            }.getOrNull()
            if (_uiState.value.selectedTheme != tag) return@launch
            val tracks = page?.tracks.orEmpty().distinctBy { it.key }
            if (tracks.isNotEmpty()) {
                themeSession[tag] = page?.nextSession?.coerceAtLeast(session + 1) ?: (session + 1)
                val playedSet = themePlayed.getOrPut(tag) { LinkedHashSet() }
                tracks.map { it.id }.filter { it.isNotBlank() }.forEach { playedSet.add(it) }
                while (playedSet.size > MAX_PLAYED_IDS) {
                    val first = playedSet.firstOrNull() ?: break
                    playedSet.remove(first)
                }
                themeCache[tag] = tracks
                _uiState.update { it.copy(themeSongs = tracks, isLoadingTheme = false) }
            } else {
                _uiState.update {
                    it.copy(
                        themeSongs = if (refresh) it.themeSongs else cached,
                        isLoadingTheme = false,
                    )
                }
            }
        }
    }

    fun onQueryChange(value: String) {
        _uiState.update { it.copy(query = value) }
    }

    fun search() {
        val keyword = _uiState.value.query.trim()
        if (keyword.isEmpty()) return
        val memo = searchByKeyword[keyword]
        // 新搜索立刻顶掉上一次：旧请求即使已经发出也不许再回写状态，
        // 否则「改词之后搜不动」「isSearching 卡在 true」都会在这里发生。
        searchJob?.cancel()
        if (memo != null) {
            // 搜过的词直接出结果（含全部音源），不再等一次网络
            val history = container.searchHistoryRepository.push(keyword)
            _uiState.update {
                it.copy(
                    isSearching = false,
                    message = null,
                    openedPlaylist = null,
                    searchHistory = history,
                    searchColumns = memo,
                    songs = flattenDone(memo),
                )
            }
            return
        }
        val loading = OnlinePlatform.primaryEntries.map { SearchColumn(it, status = SearchColumnStatus.Loading) }
        _uiState.update {
            it.copy(
                isSearching = true,
                message = null,
                openedPlaylist = null,
                searchColumns = loading,
                songs = emptyList(),
            )
        }
        searchJob = viewModelScope.launch {
            val anySuccess = AtomicBoolean(false)
            // 各个音源各发各的：谁先回来谁先渲染，不去等最慢的那一路。
            coroutineScope {
                OnlinePlatform.primaryEntries.forEach { platform ->
                    launch {
                        val result = runCatching { repository.search(keyword, platform) }
                        if (result.isSuccess) anySuccess.set(true)
                        if (_uiState.value.query.trim() != keyword) return@launch
                        applyColumn(
                            platform = platform,
                            songs = result.getOrNull().orEmpty(),
                            status = if (result.isSuccess) SearchColumnStatus.Done else SearchColumnStatus.Failed,
                        )
                    }
                }
            }
            if (_uiState.value.query.trim() != keyword) return@launch
            val columns = _uiState.value.searchColumns
            val total = columns.sumOf { it.songs.size }
            // 请求失败和「真的没有这首歌」是两件事：全失败的词不写缓存，
            // 不然弱网抖一次，这个词在这次进程里就永远「查无此歌」了。
            if (anySuccess.get()) searchByKeyword[keyword] = columns
            val history = if (total > 0) container.searchHistoryRepository.push(keyword) else _uiState.value.searchHistory
            _uiState.update {
                it.copy(
                    isSearching = false,
                    searchHistory = history,
                    message = when {
                        total > 0 -> null
                        !anySuccess.get() -> "网络不稳，点重试"
                        else -> "没找到「$keyword」，换个词"
                    },
                )
            }
        }
    }

    /**
     * 单列重试：只重跑这一列的请求，另外三列的结果原地不动。
     * 某一家接口抽风时，不用整页重搜。
     */
    fun retryColumn(platform: OnlinePlatform) {
        val keyword = _uiState.value.query.trim()
        if (keyword.isEmpty()) return
        applyColumn(platform, emptyList(), SearchColumnStatus.Loading)
        viewModelScope.launch {
            val result = runCatching { repository.search(keyword, platform) }
            if (_uiState.value.query.trim() != keyword) return@launch
            applyColumn(
                platform = platform,
                songs = result.getOrNull().orEmpty(),
                status = if (result.isSuccess) SearchColumnStatus.Done else SearchColumnStatus.Failed,
            )
            if (result.isSuccess) searchByKeyword[keyword] = _uiState.value.searchColumns
            val total = _uiState.value.searchColumns.sumOf { it.songs.size }
            if (total > 0 && _uiState.value.message != null) {
                _uiState.update { it.copy(message = null) }
            }
        }
    }

    /** 落一列的结果：列状态 + 已回源歌曲的顺序展开一起更新。 */
    private fun applyColumn(platform: OnlinePlatform, songs: List<Song>, status: SearchColumnStatus) {
        val columns = _uiState.value.searchColumns.map { column ->
            if (column.platform != platform) column
            else column.copy(songs = songs, status = status)
        }
        _uiState.update {
            it.copy(
                searchColumns = columns,
                songs = flattenDone(columns),
                isSearching = columns.any { column -> column.status == SearchColumnStatus.Loading },
            )
        }
    }

    /** 清空搜索框：结果、提示、请求一起收掉，不要留着上一次的搜索结果和骨架。 */
    fun resetSearch() {
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                query = "",
                isSearching = false,
                searchColumns = OnlinePlatform.primaryEntries.map { SearchColumn(it) },
                songs = emptyList(),
                message = null,
            )
        }
    }

    /** 已回源的音源按列顺序展开；播放下标以它为准，未回源的列不占位。 */
    private fun flattenDone(columns: List<SearchColumn>): List<Song> =
        columns.filter { it.status == SearchColumnStatus.Done }.flatMap { it.songs }

    fun clearSearchHistory() {
        _uiState.update { it.copy(searchHistory = container.searchHistoryRepository.clear()) }
    }

    fun removeSearchHistory(keyword: String) {
        _uiState.update { it.copy(searchHistory = container.searchHistoryRepository.remove(keyword)) }
    }

    fun searchKeyword(keyword: String) {
        _uiState.update { it.copy(query = keyword) }
        search()
    }

    /**
     * 打开歌单：**先给快照，再让后台刷新**。
     *
     * 大歌单（实测 481 首）一次要几秒，而「刚刚打开过」再点开应该立刻看到列表；
     * 抽屉里的骨架只在真的没有快照时出现。
     */
    fun openPlaylist(playlist: OnlinePlaylist) {
        _uiState.update {
            it.copy(
                openedPlaylist = playlist,
                songs = emptyList(),
                isSearching = true,
                message = null,
            )
        }
        viewModelScope.launch {
            val snapshot = runCatching {
                repository.playlistSongsSnapshot(playlist.id, playlist.platform)
            }.getOrNull()
            if (snapshot != null && _uiState.value.openedPlaylist?.id == playlist.id) {
                _uiState.update { it.copy(songs = snapshot.distinctBy { it.key }, isSearching = false) }
            }
            val songs = runCatching {
                repository.playlistSongs(playlist.id, playlist.platform)
            }.getOrDefault(emptyList())
            if (_uiState.value.openedPlaylist?.id != playlist.id) return@launch
            _uiState.update {
                it.copy(
                    // 同一个歌单里同一首出现两次（或分页/快照与最新结果拼在一起）时，
                    // 列表的 key 会撞：LazyColumn 直接抛 IllegalArgumentException。
                    // 这里按 key 去重，顺带让「N 首」的数字与真实行数一致。
                    songs = songs.ifEmpty { snapshot.orEmpty() }.distinctBy { it.key },
                    isSearching = false,
                    message = when {
                        songs.isEmpty() && snapshot == null -> "歌单暂时取不到歌曲"
                        songs.size == playlist.trackCount -> null
                        playlist.trackCount > 0 && songs.size < playlist.trackCount ->
                            "只拿到 ${songs.size} 首（标 ${playlist.trackCount} 首）"
                        else -> null
                    },
                )
            }
        }
    }

    fun closePlaylist() {
        _uiState.update { it.copy(openedPlaylist = null, songs = emptyList(), message = null) }
    }

    /** 用户手动刷新（推荐歌单那一行的「刷新」）：基础推荐、猜你喜欢、主题电台一起重来。 */
    fun refreshDiscover() {
        loadUnifiedDiscover(forceRefresh = true, showSkeleton = false)
        refreshPersonalized()
        refreshTheme()
    }

    /** 「猜你喜欢」换一批：带上各源游标和已展示 id，五源并发取下一批。 */
    fun refreshPersonalized() {
        if (_uiState.value.isLoadingPersonalized) return
        feedJob?.cancel()
        _uiState.update { it.copy(isLoadingPersonalized = true) }
        feedJob = viewModelScope.launch {
            val platforms = OnlinePlatform.primaryEntries
            val previousCurrent = platforms.associateWith { feedCursors.getValue(it).current }
            val results = coroutineScope {
                platforms.map { platform ->
                    async {
                        val cursor = feedCursors.getValue(platform)
                        platform to runCatching {
                            repository.personalizedFeed(
                                platform = platform,
                                session = cursor.session,
                                played = cursor.played.toList(),
                                limit = FEED_PAGE_SIZE,
                            )
                        }
                    }
                }.awaitAll()
            }
            var anySuccess = false
            val nextCurrent = linkedMapOf<OnlinePlatform, List<Song>>()
            for ((platform, result) in results) {
                val cursor = feedCursors.getValue(platform)
                val page = result.getOrNull()
                if (page != null) {
                    anySuccess = true
                    cursor.accept(page)
                    nextCurrent[platform] = page.tracks
                } else {
                    // 这一源这次没回来：这一批先不摆它的旧歌，避免「换一批」还是老面孔
                    cursor.current = emptyList()
                    nextCurrent[platform] = emptyList()
                }
            }
            val merged = if (anySuccess) {
                UnifiedDiscover.mergePersonalized(nextCurrent, UnifiedDiscover.FEED_MERGE_LIMIT)
            } else {
                emptyList()
            }
            if (merged.isEmpty()) {
                // 全失败（或全空页）：保留旧的一批，恢复各源游标里的当前列表
                platforms.forEach { platform ->
                    feedCursors.getValue(platform).current = previousCurrent.getValue(platform)
                }
                _uiState.update { it.copy(isLoadingPersonalized = false) }
                return@launch
            }
            _uiState.update { state ->
                val hasBase = state.playlists.isNotEmpty() || state.dailySongs.isNotEmpty()
                state.copy(
                    personalizedSongs = merged,
                    isLoadingPersonalized = false,
                    message = if (hasBase || merged.isNotEmpty()) null else state.message,
                )
            }
        }
    }

    /** 首屏猜你喜欢：五源各自回来就更新架子，最快的一源先出内容，不互相等。 */
    private fun loadPersonalizedInitial() {
        feedJob?.cancel()
        feedCursors.values.forEach { it.reset() }
        _uiState.update { it.copy(isLoadingPersonalized = true) }
        feedJob = viewModelScope.launch {
            val platforms = OnlinePlatform.primaryEntries
            coroutineScope {
                platforms.forEach { platform ->
                    launch {
                        val page = runCatching {
                            repository.personalizedFeed(
                                platform = platform,
                                session = 1,
                                played = emptyList(),
                                limit = FEED_PAGE_SIZE,
                            )
                        }.getOrNull() ?: return@launch
                        val cursor = feedCursors.getValue(platform)
                        cursor.accept(page)
                        publishPersonalized()
                    }
                }
            }
            _uiState.update { it.copy(isLoadingPersonalized = false) }
        }
    }

    private fun publishPersonalized() {
        val merged = UnifiedDiscover.mergePersonalized(
            tracksBySource = feedCursors.mapValues { it.value.current },
            limit = UnifiedDiscover.FEED_MERGE_LIMIT,
        )
        if (merged.isEmpty()) return
        _uiState.update { state ->
            state.copy(
                personalizedSongs = merged,
                message = if (state.playlists.isEmpty() && state.dailySongs.isEmpty()) null else state.message,
            )
        }
    }

    /**
     * 播放：只解析被点的那一首，立刻出声；后面的曲目由播放队列按需补（一次一首）。
     * 之前是「整窗 60 首解析完再播」，要等十几秒才出声音。
     */
    fun playAt(index: Int) {
        val state = _uiState.value
        if (index !in state.songs.indices || state.isResolving) return
        val song = state.songs[index]
        viewModelScope.launch {
            _uiState.update { it.copy(isResolving = true, message = null) }
            PlaybackPending.set(song)
            val resolved = try {
                runCatching { repository.resolve(song) }.getOrNull()
            } finally {
                _uiState.update { it.copy(isResolving = false) }
                PlaybackPending.set(null)
            }
            if (resolved == null) {
                _uiState.update {
                    it.copy(message = "放不了：可能没有版权或需要 VIP")
                }
                return@launch
            }
            container.playbackManager.playContext(state.songs, index, resolved)
        }
    }

    fun playAll() {
        if (_uiState.value.songs.isEmpty()) return
        playAt(0)
    }

    fun retry() {
        val state = _uiState.value
        val playlist = state.openedPlaylist
        when {
            playlist != null -> openPlaylist(playlist)
            state.query.isNotBlank() -> search()
            else -> {
                loadUnifiedDiscover(forceRefresh = true, showSkeleton = false)
                if (state.personalizedSongs.isEmpty()) loadPersonalizedInitial() else refreshPersonalized()
            }
        }
    }

    /**
     * 融合推荐页取数：**先盘后网**。
     *
     * 1. 各音源旧快照合并后先铺出来（冷启动几十毫秒）；
     * 2. 后台把五个音源的热词 / 歌单 / 每日推荐并发拉一遍再合并；
     * 3. 有内容时只在顶部留一条细进度线，不盖骨架屏。
     */
    private fun loadUnifiedDiscover(
        forceRefresh: Boolean = false,
        showSkeleton: Boolean = true,
    ) {
        discoverJob?.cancel()
        val hasContent = _uiState.value.let {
            it.playlists.isNotEmpty() || it.dailySongs.isNotEmpty() || it.hotKeywords.isNotEmpty()
        }
        _uiState.update {
            it.copy(
                isSearching = showSkeleton && !hasContent,
                isRefreshing = hasContent,
                message = null,
            )
        }
        discoverJob = viewModelScope.launch {
            if (!hasContent) {
                val snapshot = runCatching { repository.unifiedDiscoverSnapshot(DAILY_LIMIT) }.getOrNull()
                if (snapshot != null && !snapshot.isEmpty) {
                    applyUnified(snapshot, refreshing = true)
                }
            }
            val fresh = runCatching {
                repository.unifiedDiscover(DAILY_LIMIT, forceRefresh)
            }.getOrNull()
            if (fresh == null || fresh.isEmpty) {
                _uiState.update { state ->
                    val hasAny = state.playlists.isNotEmpty() ||
                        state.dailySongs.isNotEmpty() ||
                        state.personalizedSongs.isNotEmpty()
                    state.copy(
                        reachable = fresh?.reachable ?: state.reachable,
                        isSearching = false,
                        isRefreshing = false,
                        message = if (hasAny) null else unifiedEmptyMessage(fresh?.reachable == true),
                    )
                }
                return@launch
            }
            applyUnified(fresh, refreshing = false)
        }
    }

    private fun applyUnified(feed: DiscoverFeed, refreshing: Boolean) {
        _uiState.update { state ->
            val hasAny = feed.playlists.isNotEmpty() ||
                feed.dailySongs.isNotEmpty() ||
                state.personalizedSongs.isNotEmpty()
            state.copy(
                hotKeywords = feed.hotKeywords,
                playlists = feed.playlists,
                dailySongs = feed.dailySongs,
                reachable = feed.reachable ?: state.reachable,
                isSearching = false,
                isRefreshing = refreshing,
                message = when {
                    hasAny -> null
                    refreshing -> state.message
                    else -> unifiedEmptyMessage(feed.reachable == true)
                },
            )
        }
    }

    private fun unifiedEmptyMessage(reachable: Boolean): String =
        if (!reachable) "音源暂时挂了，稍后再试" else "推荐内容暂时取不到，稍后再试"

    private companion object {
        /** 每日推荐一次每源要 40 首，合并后再截断。 */
        const val DAILY_LIMIT = 40

        /** 每条推荐流一页 10 首，五源交错后最多 54 首。 */
        const val FEED_PAGE_SIZE = 10

        /** 主题电台一次取 10 首。 */
        const val THEME_PAGE_SIZE = 10

        /** 每个音源最多记住最近 300 个已展示 id，避免 played 参数无限增长。 */
        const val MAX_PLAYED_IDS = 300
    }
}

