package com.am.music.ui.navigation

import com.am.music.data.model.OnlinePlatform

/** 弹层等没有 NavController 的界面发起的导航请求，由根导航统一消费。 */
sealed interface NavRequest {
    data class Artist(
        val platform: OnlinePlatform,
        val artistId: String,
        val name: String,
    ) : NavRequest
}
