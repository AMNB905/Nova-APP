package com.am.music.ui.navigation

import com.am.music.data.model.OnlinePlatform

/** 弹层等没有 NavController 的界面发起的导航请求，由根导航统一消费。 */
sealed interface NavRequest {
    data class Artist(
        val platform: OnlinePlatform,
        val artistId: String,
        val name: String,
    ) : NavRequest

    /** 打开某首歌的回忆坐标；songKey 为空时由页面自动挑最近/最常听的一首。 */
    data class Memory(val songKey: String) : NavRequest
}
