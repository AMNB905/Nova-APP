package com.am.music.ui.ranking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.RankingBoard
import com.am.music.data.model.RankingBoards
import com.am.music.data.model.Song
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 排行榜：平台（QQ / 网易云 / 酷狗 / 汽水 / 波点）→ 分类 → 榜单。
 *
 * 五个平台的完整榜单目录统一由服务端动态返回（带分类、封面、描述、更新频率与播放量），
 * [RankingBoards] 只作为目录尚未到达时的首屏兜底。取数口径在仓库层：每个进程每个榜单
 * 只真正拉一次，之后一律读磁盘快照；只有用户点「刷新」（[refresh]）才强制重拉。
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

    /** 当前平台榜单分类码及分类名列表（各平台自定分组）。 */
    private val _classify = MutableStateFlow(0)
    val classify: StateFlow<Int> = _classify.asStateFlow()

    private val _classifyNames = MutableStateFlow<List<Pair<Int, String>>>(emptyList())
    val classifyNames: StateFlow<List<Pair<Int, String>>> = _classifyNames.asStateFlow()

    /** 本次进程里的榜单结果：切榜来回不重复请求。 */
    private val cache = ConcurrentHashMap<String, List<Song>>()

    /** 当前平台全量榜单目录（不随分类筛选变化）。 */
    private var allBoards: List<RankingBoard> = emptyList()

    /** 目录加载批次：切平台/重试时自增，旧请求回来直接丢弃。 */
    private var catalogSeq = 0

    init {
        val first = RankingBoards.QQ.first()
        applyCatalog(OnlinePlatform.QQ, RankingBoards.QQ)
        open(first)
        loadBoards(OnlinePlatform.QQ, catalogSeq)
    }

    fun switchPlatform(platform: OnlinePlatform) {
        val p = platform.unified()
        if (p == _platform.value) return
        _platform.value = p
        val seq = ++catalogSeq
        allBoards = emptyList()
        _classify.value = 0
        _classifyNames.value = emptyList()
        _songs.value = emptyList()
        val fallback = RankingBoards.of(p)
        if (fallback.isNotEmpty()) {
            applyCatalog(p, fallback)
        } else {
            _boards.value = emptyList()
            _loading.value = true
            _selected.value = placeholder(p)
        }
        loadBoards(p, seq)
    }

    /** 切换当前平台的榜单分类。 */
    fun selectClassify(group: Int) {
        if (group == _classify.value) return
        if (_classifyNames.value.none { it.first == group }) return
        _classify.value = group
        val visible = allBoards.filter { it.group == group }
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

    /** 用户手动刷新当前榜：绕过缓存重拉；目录还没加载出来时改为重拉目录。 */
    fun refresh() {
        if (allBoards.isEmpty()) {
            reloadCatalog(forceRefresh = true)
            return
        }
        open(_selected.value, forceRefresh = true)
    }

    /** 榜单拉空（上游限流/失效）时手动重试。 */
    fun retry() {
        if (allBoards.isEmpty()) {
            reloadCatalog(forceRefresh = true)
            return
        }
        cache.remove(_selected.value.key)
        open(_selected.value, forceRefresh = true)
    }

    private fun reloadCatalog(forceRefresh: Boolean) {
        val platform = _platform.value
        val seq = ++catalogSeq
        if (allBoards.isEmpty()) {
            _boards.value = emptyList()
            _songs.value = emptyList()
            _loading.value = true
            _selected.value = placeholder(platform)
        }
        loadBoards(platform, seq, forceRefresh)
    }

    /**
     * 加载指定平台的榜单目录：先吃磁盘快照秒开，再拉最新目录。
     * 失败且没有任何快照时保持加载态结束（页面显示空态 + 重试按钮）。
     */
    private fun loadBoards(platform: OnlinePlatform, seq: Int, forceRefresh: Boolean = false) {
        viewModelScope.launch {
            if (!forceRefresh) {
                val snapshot = runCatching {
                    container.onlineMusicRepository.rankingBoardsSnapshot(platform)
                }.getOrNull()
                if (seq != catalogSeq || _platform.value != platform) return@launch
                if (!snapshot.isNullOrEmpty()) applyCatalog(platform, snapshot)
            }
            val fresh = runCatching {
                container.onlineMusicRepository.rankingBoards(platform, forceRefresh = forceRefresh)
            }.getOrDefault(emptyList())
            if (seq != catalogSeq || _platform.value != platform) return@launch
            if (fresh.isNotEmpty()) {
                applyCatalog(platform, fresh)
            } else if (allBoards.isEmpty()) {
                _loading.value = false
            }
        }
    }

    private fun applyCatalog(platform: OnlinePlatform, all: List<RankingBoard>) {
        allBoards = all
        val groups = all
            .map { it.group to it.groupName }
            .distinctBy { it.first }
            .sortedBy { it.first }
        _classifyNames.value = groups
        val group = _classify.value
            .takeIf { current -> groups.any { it.first == current } }
            ?: groups.firstOrNull()?.first
            ?: 0
        _classify.value = group
        val visible = all.filter { it.group == group }
        _boards.value = visible
        val current = _selected.value
        val resolved = all.firstOrNull { it.key == current.key }
        if (resolved != null) {
            // 保留用户当前选择，只刷新元信息（封面/描述/更新频率）
            if (resolved != current) _selected.value = resolved
        } else {
            val target = visible.firstOrNull()
            if (target != null) {
                open(target)
            } else {
                _songs.value = emptyList()
                _loading.value = false
            }
        }
    }

    private fun placeholder(platform: OnlinePlatform) = RankingBoard(
        id = "",
        name = "${platform.label}榜单",
        note = "正在加载榜单",
        platform = platform,
    )
}
