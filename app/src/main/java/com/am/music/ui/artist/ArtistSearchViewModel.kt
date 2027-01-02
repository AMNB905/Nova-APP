package com.am.music.ui.artist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.online.Singer
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ArtistSearchUiState(
    val query: String = "",
    val qq: List<Singer> = emptyList(),
    val netease: List<Singer> = emptyList(),
    val bodian: List<Singer> = emptyList(),
    val kugou: List<Singer> = emptyList(),
    val qishui: List<Singer> = emptyList(),
    /** 最近搜过的歌手名（本地 8 条，和在线页共用一份）。 */
    val history: List<String> = emptyList(),
    val loading: Boolean = false,
    /** 所有源都失败；只有部分失败时用其它源的结果，不打扰用户。 */
    val failed: Boolean = false,
    val searched: Boolean = false,
) {
    val total: Int get() = qq.size + netease.size + bodian.size + kugou.size + qishui.size
}

/**
 * 歌手搜索：一次搜四个源（QQ / 网易云 / 波点 / 酷狗）。
 *
 * 「搜歌手」不该让用户先想清楚记忆里的名字属于哪个平台——同名歌手在多个平台都有，
 * 一屏摆出来让他自己认人更快。所以不做平台切换，多个源并行发、分组显示。
 */
class ArtistSearchViewModel(
    private val container: AppContainer,
    /** 从歌曲点进来时用于记住偏好；酷狗标准版/概念版已合并为统一「酷狗」入口。 */
    preferredPlatform: OnlinePlatform? = null,
) : ViewModel() {

    private val kugouPlatform: OnlinePlatform = OnlinePlatform.KUGOU

    private val _ui = MutableStateFlow(ArtistSearchUiState(history = container.searchHistoryRepository.recent()))
    val ui: StateFlow<ArtistSearchUiState> = _ui.asStateFlow()

    private var job: Job? = null

    /** 页面第一次进来做过首搜了吗（返回本页时不再重发一遍）。 */
    var entered: Boolean = false
        private set

    /** 「按名字自动落到主页」是不是已经用掉了。 */
    var autoOpenDone: Boolean = false
        private set

    fun markEntered() {
        entered = true
    }

    fun markAutoOpenDone() {
        autoOpenDone = true
    }

    /** 边输边搜：320ms 到顶再发，别一个字一个请求。 */
    fun setQuery(text: String) {
        _ui.value = _ui.value.copy(query = text)
        job?.cancel()
        val q = text.trim()
        if (q.isEmpty()) {
            _ui.value = _ui.value.copy(
                qq = emptyList(),
                netease = emptyList(),
                bodian = emptyList(),
                kugou = emptyList(),
                qishui = emptyList(),
                loading = false,
                failed = false,
                searched = false,
            )
            return
        }
        job = viewModelScope.launch {
            delay(DEBOUNCE_MS)
            run(q)
        }
    }

    /** 回车 / 点搜索 / 从歌名进来：立刻搜，不等待。 */
    fun searchNow(text: String = _ui.value.query) {
        val q = text.trim()
        _ui.value = _ui.value.copy(query = text)
        job?.cancel()
        if (q.isEmpty()) return
        job = viewModelScope.launch { run(q) }
    }

    fun retry() = searchNow()

    fun clearHistory() {
        _ui.value = _ui.value.copy(history = container.searchHistoryRepository.clear())
    }

    private suspend fun run(q: String) {
        _ui.value = _ui.value.copy(loading = true, failed = false)
        val hits = fetch(q)
        // 等的这段时间用户又改了词，这一次结果直接作废
        if (_ui.value.query.trim() != q) return
        _ui.value = _ui.value.copy(
            qq = hits.qq,
            netease = hits.netease,
            bodian = hits.bodian,
            kugou = hits.kugou,
            qishui = hits.qishui,
            loading = false,
            searched = true,
            failed = !hits.ok,
            history = container.searchHistoryRepository.push(q),
        )
    }

    /**
     * 两个源并行；都空时再退一步：合唱 / 合作曲的歌手字段常是「A/B」「A、B」，
     * 拿整串搜不到就只用第一位再搜一次（不切词，只按常见分隔符取首个）。
     */
    private suspend fun fetch(q: String): Hits {
        var hits = query(q)
        if (hits.isEmpty && hits.ok) {
            val first = q.split('/', '、', ',', '，', '&', ';', '；').firstOrNull()?.trim().orEmpty()
            if (first.isNotEmpty() && first != q) hits = query(first)
        }
        return hits
    }

    private suspend fun query(q: String): Hits = coroutineScope {
        val repo = container.onlineMusicRepository
        val qq = async { runCatching { repo.searchSingers(q, OnlinePlatform.QQ, limit = 20) } }
        val wy = async { runCatching { repo.searchSingers(q, OnlinePlatform.NETEASE, limit = 20) } }
        val bd = async { runCatching { repo.searchSingers(q, OnlinePlatform.BODIAN, limit = 20) } }
        val kg = async { runCatching { repo.searchSingers(q, kugouPlatform, limit = 20) } }
        val qs = async { runCatching { repo.searchSingers(q, OnlinePlatform.QISHUI, limit = 20) } }
        val a = qq.await()
        val b = wy.await()
        val d = bd.await()
        val c = kg.await()
        val e = qs.await()
        Hits(
            qq = a.getOrDefault(emptyList()),
            netease = b.getOrDefault(emptyList()),
            bodian = d.getOrDefault(emptyList()),
            kugou = c.getOrDefault(emptyList()),
            qishui = e.getOrDefault(emptyList()),
            ok = a.isSuccess || b.isSuccess || d.isSuccess || c.isSuccess || e.isSuccess,
        )
    }

    private data class Hits(
        val qq: List<Singer>,
        val netease: List<Singer>,
        val bodian: List<Singer>,
        val kugou: List<Singer>,
        val qishui: List<Singer>,
        val ok: Boolean,
    ) {
        val isEmpty: Boolean
            get() = qq.isEmpty() && netease.isEmpty() && bodian.isEmpty() && kugou.isEmpty() && qishui.isEmpty()
    }

    private companion object {
        const val DEBOUNCE_MS = 320L
    }
}