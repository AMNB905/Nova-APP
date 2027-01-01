package com.am.music.ui.mc

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.am.music.data.mc.McBook
import kotlinx.coroutines.Job

/**
 * 漫画小说首页的搜索会话。
 *
 * 由 AppNavGraph 持有：从搜索结果打开详情/阅读器时首页会离开组合，
 * 返回时仍能直接落回原来的搜索结果，而不是退回热门/小说 tab。
 */
@Stable
class McSearchState {
    var open by mutableStateOf(false)
    var query by mutableStateOf("")
    var keyword by mutableStateOf("")
    var items by mutableStateOf<List<McBook>?>(null)
    var loading by mutableStateOf(false)
    var error by mutableStateOf(false)
    var kindFilter by mutableIntStateOf(0) // 0 全部 / 1 小说 / 2 漫画
    var pendingFocus by mutableStateOf(false)

    internal var job: Job? = null

    val active: Boolean
        get() = items != null || loading || error

    fun reset() {
        job?.cancel()
        job = null
        open = false
        query = ""
        keyword = ""
        items = null
        loading = false
        error = false
        kindFilter = 0
        pendingFocus = false
    }
}
