package com.am.music.ui.video

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.am.music.data.video.BangumiItem
import kotlinx.coroutines.Job

/**
 * 影视首页的搜索会话。
 *
 * 由 AppNavGraph 持有：从搜索结果打开详情/播放器时首页会离开组合，
 * 返回时仍能直接落回原来的搜索结果，而不是退回最近更新/索引 tab。
 */
@Stable
class VideoSearchState {
    var open by mutableStateOf(false)
    var query by mutableStateOf("")
    var keyword by mutableStateOf("")
    var items by mutableStateOf<List<BangumiItem>?>(null)
    var loading by mutableStateOf(false)
    var error by mutableStateOf(false)
    var hasMore by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var pendingFocus by mutableStateOf(false)

    internal var job: Job? = null
    internal var moreJob: Job? = null

    val active: Boolean
        get() = items != null || loading || error

    fun reset() {
        job?.cancel()
        job = null
        moreJob?.cancel()
        moreJob = null
        open = false
        query = ""
        keyword = ""
        items = null
        loading = false
        error = false
        hasMore = false
        loadingMore = false
        pendingFocus = false
    }
}
