package com.am.music.ui.ranking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.RankingBoard
import com.am.music.data.model.RankingBoards
import com.am.music.data.model.Song
import com.am.music.data.online.isKugou
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 排行榜：平台（QQ / 网易云 / 酷狗）→ 分类（仅酷狗）→ 榜单。
 *
 * QQ / 网易云榜单本地固定；酷狗榜单目录由 `/kugou/api/rank/list` 动态返回（58 个榜，
 * 按分类码分组）。取数口径在仓库层：每个进程每个榜单只真正拉一次，之后一律读磁盘快照；
 * 只有用户点「刷新」（[refresh]）才强制重拉。
 */
class RankingViewModel(private val container: AppContainer) : ViewModel() {

    private val _platform = MutableStateFlow(OnlinePlatform.QQ)
    val platform: StateFlow<OnlinePlatform> = _platform.asStateFlow()

    private val _boards = MutableStateFlow(RankingBoards.QQ)
    val boards: StateFlow<List<RankingBoard>> = _boards.asStateFlow()

    private val _selected = MutableStateFlow(RankingBoards.QQ.first())
    val selected: StateFlow<RankingBoard> = _selected.asStateFlow()

    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()

    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    /** 酷狗榜单分类（1 综合热门 / 2 地区…）及当前选中的分类码；其他平台为空 / 0。 */
    private val _classify = MutableStateFlow(0)
    val classify: StateFlow<Int> = _classify.asStateFlow()

    private val _classifyNames = MutableStateFlow<List<Pair<Int, String>>>(emptyList())
    val classifyNames: StateFlow<List<Pair<Int, String>>> = _classifyNames.asStateFlow()

    /** 本次进程里的榜单结果：切榜来回不重复请求。 */
    private val cache = ConcurrentHashMap<String, List<Song>>()

    /** 酷狗全量榜单目录（不随分类筛选变化）。 */
    private var kugouBoards: List<RankingBoard> = emptyList()

    /** 目录加载批次：切平台/重试时自增，旧请求回来直接丢弃。 */
    private var kugouLoadSeq = 0

    init {
        open(RankingBoards.QQ.first())
    }

    fun switchPlatform(platform: OnlinePlatform) {
        if (platform == _platform.value) return
        _platform.value = platform
        kugouLoadSeq++
        if (platform.isKugou) {
            loadKugouBoards()
            return
        }
        kugouBoards = emptyList()
        _classify.value = 0
        _classifyNames.value = emptyList()
        val boards = RankingBoards.of(platform)
        _boards.value = boards
        boards.firstOrNull()?.let { open(it) }
    }

    /** 切换酷狗榜单分类（综合热门/地区/人群特色/海外语种/曲风流派）。 */
    fun selectClassify(group: Int) {
        if (!_platform.value.isKugou || group == _classify.value) return
        _classify.value = group
        val visible = kugouBoards.filter { it.group == group }
        _boards.value = visible
        val first = visible.firstOrNull()
        if (first != null) {
            open(first)
        } else {
            _songs.value = emptyList()
            _loading.value = false
        }
    }

    fun open(board: RankingBoard, forceRefresh: Boolean = false) {
        _selected.value = board
        com.am.music.util.CrashBreadcrumb.action("榜单 ${board.platform.label}·${board.name}")
        if (!forceRefresh) {
            val cached = cache[board.key]
            if (!cached.isNullOrEmpty()) {
                _songs.value = cached
                _loading.value = false
                return
            }
        }
        _loading.value = true
        viewModelScope.launch {
            // 先读磁盘快照：冷启动也能先把上一份榜单画出来，不必对着空列表等接口
            if (!forceRefresh) {
                val snapshot = runCatching {
                    container.onlineMusicRepository.toplistSnapshot(
                        boardId = board.id,
                        platform = board.platform,
                    )
                }.getOrNull()
                if (_selected.value.key != board.key) return@launch
                if (!snapshot.isNullOrEmpty()) {
                    cache[board.key] = snapshot
                    _songs.value = snapshot
                    _loading.value = false
                } else {
                    _songs.value = emptyList()
                }
            } else {
                _songs.value = emptyList()
            }
            val songs = runCatching {
                container.onlineMusicRepository.toplistSongs(
                    boardId = board.id,
                    platform = board.platform,
                    forceRefresh = forceRefresh,
                )
            }.getOrDefault(emptyList())
            // 用户可能已经切到别的榜，只认当前选中
            if (_selected.value.key != board.key) return@launch
            if (songs.isNotEmpty()) cache[board.key] = songs
            // 拉空了也不能把快照上的内容抹掉，否则「有一份旧的」反而比「没有」更糟
            if (songs.isNotEmpty() || _songs.value.isEmpty()) _songs.value = songs
            _loading.value = false
        }
    }

    /** 用户手动刷新当前榜：绕过缓存重拉；酷狗目录还没加载出来时改为重拉目录。 */
    fun refresh() {
        if (_platform.value.isKugou && kugouBoards.isEmpty()) {
            loadKugouBoards(forceRefresh = true)
            return
        }
        open(_selected.value, forceRefresh = true)
    }

    /** 榜单拉空（上游限流/失效）时手动重试。 */
    fun retry() {
        if (_platform.value.isKugou && kugouBoards.isEmpty()) {
            loadKugouBoards(forceRefresh = true)
            return
        }
        cache.remove(_selected.value.key)
        open(_selected.value, forceRefresh = true)
    }

    /**
     * 加载酷狗榜单目录：先吃磁盘快照秒开，再拉最新目录；成功后默认落在第一个分类的第一个榜。
     * 失败且没有任何快照时保持加载态结束（页面显示空态 + 重试按钮）。
     */
    private fun loadKugouBoards(forceRefresh: Boolean = false) {
        val seq = ++kugouLoadSeq
        kugouBoards = emptyList()
        _boards.value = emptyList()
        _classify.value = 0
        _classifyNames.value = emptyList()
        _songs.value = emptyList()
        _loading.value = true
        _selected.value = RankingBoard(
            id = "",
            name = "酷狗榜单",
            note = "正在加载榜单",
            platform = OnlinePlatform.KUGOU,
        )
        viewModelScope.launch {
            if (!forceRefresh) {
                val snapshot = runCatching {
                    container.onlineMusicRepository.kugouRankBoardsSnapshot()
                }.getOrNull()
                if (seq != kugouLoadSeq || !_platform.value.isKugou) return@launch
                if (!snapshot.isNullOrEmpty()) applyKugouBoards(snapshot)
            }
            val fresh = runCatching {
                container.onlineMusicRepository.kugouRankBoards(forceRefresh = forceRefresh)
            }.getOrDefault(emptyList())
            if (seq != kugouLoadSeq || !_platform.value.isKugou) return@launch
            if (fresh.isNotEmpty()) {
                applyKugouBoards(fresh)
            } else if (kugouBoards.isEmpty()) {
                _loading.value = false
            }
        }
    }

    private fun applyKugouBoards(all: List<RankingBoard>) {
        val firstLoad = kugouBoards.isEmpty()
        kugouBoards = all
        val groups = all
            .map { it.group to it.groupName }
            .distinctBy { it.first }
            .sortedBy { it.first }
        if (groups.isNotEmpty()) _classifyNames.value = groups
        val group = _classify.value
            .takeIf { current -> groups.any { it.first == current } }
            ?: groups.firstOrNull()?.first
            ?: 0
        _classify.value = group
        val visible = all.filter { it.group == group }
        _boards.value = visible
        if (firstLoad) {
            visible.firstOrNull()?.let { open(it) }
        } else if (_selected.value.id.isBlank()) {
            // 目录刷新后仍然停在占位（例如上一次目录拉取失败过）→ 落到第一个榜
            visible.firstOrNull()?.let { open(it) }
        }
    }
}