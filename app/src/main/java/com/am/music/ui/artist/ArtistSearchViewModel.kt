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
    val kugou: List<Singer> = emptyList(),
    /** 最近搜过的歌手名（本地 8 条，和在线页共用一份）。 */
    val history: List<String> = emptyList(),
    val loading: Boolean = false,
    /** 所有源都失败；只有部分失败时用其它源的结果，不打扰用户。 */
    val failed: Boolean = false,
    val searched: Boolean = false,
) {
    val total: Int get() = qq.size + netease.size + kugou.size
}

/**
 * 歌手搜索：一次搜两个源。
 *
 * 「搜歌手」不该让用户先想清楚记忆里的名字属于哪个平台——同名歌手在两边都有，
 * 一屏摆出来让他自己认人更快。所以不做平台切换，两个源并行发、分组显示。
 */
class ArtistSearchViewModel(
    private val container: AppContainer,
    /** 从酷狗概念版歌曲点进来时，歌手搜索也走概念版接口，点开的主页沿用概念版音源。 */
    preferredPlatform: OnlinePlatform? = null,
) : ViewModel() {

    private val kugouPlatform: OnlinePlatform =
        if (preferredPlatform == OnlinePlatform.KUGOU_CONCEPT) OnlinePlatform.KUGOU_CONCEPT
        else OnlinePlatform.KUGOU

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
                kugou = emptyList(),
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
            kugou = hits.kugou,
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
        val kg = async { runCatching { repo.searchSingers(q, kugouPlatform, limit = 20) } }
        val a = qq.await()
        val b = wy.await()
        val c = kg.await()
        Hits(
            qq = a.getOrDefault(emptyList()),
            netease = b.getOrDefault(emptyList()),
            kugou = c.getOrDefault(emptyList()),
            ok = a.isSuccess || b.isSuccess || c.isSuccess,
        )
    }

    private data class Hits(
        val qq: List<Singer>,
        val netease: List<Singer>,
        val kugou: List<Singer>,
        val ok: Boolean,
    ) {
        val isEmpty: Boolean get() = qq.isEmpty() && netease.isEmpty() && kugou.isEmpty()
    }

    private companion object {
        const val DEBOUNCE_MS = 320L
    }
}