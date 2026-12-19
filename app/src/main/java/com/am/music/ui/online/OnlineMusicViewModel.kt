package com.am.music.ui.online

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.data.online.DiscoverFeed
import com.am.music.data.online.OnlinePlaylist
import com.am.music.ui.components.PlaybackPending
import kotlinx.coroutines.Job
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

data class OnlineUiState(
    val platform: OnlinePlatform = OnlinePlatform.QQ,
    val query: String = "",
    val hotKeywords: List<String> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val playlists: List<OnlinePlaylist> = emptyList(),
    val dailySongs: List<Song> = emptyList(),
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
    val isResolving: Boolean = false,
    val reachable: Boolean? = null,
    val message: String? = null,
)

class OnlineMusicViewModel(private val container: AppContainer) : ViewModel() {

    private val repository = container.onlineMusicRepository

    /** 每个音源各自一份发现页数据：切回上一个音源时不重新等接口。 */
    private val discoverByPlatform = mutableMapOf<OnlinePlatform, DiscoverFeed>()

    /** 关键词 → 各音源结果快照。同一个词再搜、或来回看结果，都不必重新请求。 */
    private val searchByKeyword = mutableMapOf<String, List<SearchColumn>>()

    /** 正在跑的那次搜索；新搜索先取消它，避免旧结果回写。 */
    private var searchJob: Job? = null

    private val _uiState = MutableStateFlow(
        OnlineUiState(searchHistory = container.searchHistoryRepository.recent())
    )
    val uiState: StateFlow<OnlineUiState> = _uiState.asStateFlow()

    // ── 汽水推荐流：点入口直接起播进播放页 ──
    // 续载逻辑在 container.qishuiFeedController（进程级常驻）：
    // ViewModel 随导航出栈销毁也不丢续载，修复「切 tab / 返回后播完 6 首不再加载」。

    init {
        loadDiscover(OnlinePlatform.QQ)
    }

    /**
     * 汽水推荐入口：拉第一批推荐歌 → 整条入队起播 → 回调打开播放页。
     * 不再有独立的推荐流页面；续载由进程级 [container.qishuiFeedController] 在队尾前补齐。
     */
    fun startQishuiFeed(onReady: () -> Unit) {
        container.qishuiFeedController.start(
            onError = { msg -> _uiState.update { it.copy(message = msg) } },
            onReady = onReady,
        )
    }

    fun onQueryChange(value: String) {
        _uiState.update { it.copy(query = value) }
    }

    /**
     * 切音源：**先渲染，不等待**。
     *
     * 顺序是「内存里这个音源的那一份 → 磁盘快照 → 后台刷新」，三档都不发请求，
     * 所以页签是按下去立刻换内容；网络刷新在后台悄悄进行，回来了再替换。
     */
    fun switchPlatform(platform: OnlinePlatform) {
        if (platform == _uiState.value.platform) return
        val cached = discoverByPlatform[platform]
        _uiState.update {
            it.copy(
                platform = platform,
                hotKeywords = cached?.hotKeywords ?: emptyList(),
                playlists = cached?.playlists ?: emptyList(),
                dailySongs = cached?.dailySongs ?: emptyList(),
                reachable = cached?.reachable,
                isRefreshing = true,
                message = null,
                // 搜索各源并排展示，列序固定、不随音源重排，也不重发请求
            )
        }
        // 内存里没有这份，就先读盘（只读磁盘，不碰网络）
        if (cached == null) {
            viewModelScope.launch {
                val snapshot = runCatching { repository.discoverSnapshot(platform, DAILY_LIMIT) }.getOrNull()
                if (snapshot != null && _uiState.value.platform == platform && discoverByPlatform[platform] == null) {
                    applyDiscover(platform, snapshot, refreshing = true)
                }
            }
        }
        loadDiscover(platform, forceRefresh = false, showSkeleton = false)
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

    /** 用户手动刷新（推荐歌单那一行的「刷新」）：只有这里会强制打接口。 */
    fun refreshDiscover() {
        loadDiscover(_uiState.value.platform, forceRefresh = true, showSkeleton = false)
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
            else -> loadDiscover(state.platform, forceRefresh = true)
        }
    }

    /**
     * 发现页取数：**先盘后网**。
     *
     * 1. 内存里这个音源的那一份（切回来的场景，零延迟）；
     * 2. 磁盘快照（冷启动场景，读几十 KB 的 JSON，几十毫秒）；
     * 3. 最后才发请求，而且每个进程只会真拉一次（接口层的「本进程已 fresh」）。
     *
     * 有内容时不显示骨架屏，只在顶部留一条细进度线，避免「明明有内容却闪一下空页」。
     */
    private fun loadDiscover(
        platform: OnlinePlatform,
        forceRefresh: Boolean = false,
        showSkeleton: Boolean = true,
    ) {
        val hasContent = discoverByPlatform[platform]?.isEmpty == false
        _uiState.update {
            it.copy(
                platform = platform,
                isSearching = showSkeleton && !hasContent,
                isRefreshing = hasContent || it.playlists.isNotEmpty(),
                message = null,
            )
        }
        viewModelScope.launch {
            // 汽水只有搜索，没有榜单/每日/歌单这些发现页内容——探活即可，
            // 不能因为「发现内容为空」误报「音源挂了」。波点有每日推荐，走正常发现页取数。
            if (platform == OnlinePlatform.QISHUI) {
                val reachable = runCatching { repository.health(platform) }.getOrDefault(false)
                _uiState.update {
                    if (it.platform == platform) {
                        it.copy(reachable = reachable, isSearching = false, isRefreshing = false)
                    } else {
                        it
                    }
                }
                discoverByPlatform[platform] = DiscoverFeed(reachable = reachable)
                return@launch
            }
            if (!hasContent) {
                val snapshot = runCatching { repository.discoverSnapshot(platform, DAILY_LIMIT) }.getOrNull()
                if (snapshot != null && _uiState.value.platform == platform) {
                    applyDiscover(platform, snapshot, refreshing = true)
                }
            }
            val fresh = runCatching {
                repository.discover(platform, DAILY_LIMIT, forceRefresh)
            }.getOrNull()
            if (fresh == null || fresh.isEmpty) {
                if (fresh != null) discoverByPlatform[platform] = fresh
                val dailyOnly = platform == OnlinePlatform.KUGOU || platform == OnlinePlatform.KUGOU_CONCEPT ||
                    platform == OnlinePlatform.BODIAN
                val emptyMessage = if (dailyOnly && fresh?.reachable == true) {
                    "今日推荐暂时取不到，稍后再试"
                } else {
                    "音源暂时挂了，稍后再试"
                }
                _uiState.update {
                    if (it.platform == platform && it.playlists.isEmpty() && it.dailySongs.isEmpty()) {
                        it.copy(
                            reachable = fresh?.reachable ?: it.reachable,
                            isSearching = false,
                            isRefreshing = false,
                            message = emptyMessage,
                        )
                    } else {
                        it.copy(isSearching = false, isRefreshing = false)
                    }
                }
                return@launch
            }
            discoverByPlatform[platform] = fresh
            applyDiscover(platform, fresh, refreshing = false)
        }
    }

    private fun applyDiscover(platform: OnlinePlatform, feed: DiscoverFeed, refreshing: Boolean) {
        _uiState.update {
            if (it.platform != platform) return@update it
            it.copy(
                hotKeywords = feed.hotKeywords,
                playlists = feed.playlists,
                dailySongs = feed.dailySongs,
                reachable = feed.reachable ?: it.reachable,
                isSearching = false,
                isRefreshing = refreshing,
                message = if (feed.isEmpty) {
                    val dailyOnly = platform == OnlinePlatform.KUGOU || platform == OnlinePlatform.KUGOU_CONCEPT ||
                        platform == OnlinePlatform.BODIAN
                    if (dailyOnly && feed.reachable == true) "今日推荐暂时取不到，稍后再试"
                    else "音源暂时挂了，稍后再试"
                } else null,
            )
        }
    }

    private companion object {
        /** 每日推荐一次要 30 首，够铺 10 行三列封面。 */
        const val DAILY_LIMIT = 30

    }
}

