package com.am.music.ui.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * App 外部的导航请求（0.7.46 / 0.7.67）。
 *
 * 系统媒体通知点回来 → 播放页；私信通知点回来 → 对应会话；
 * 好友申请通知点回来 → 好友页。Activity 收到 Intent 后把请求写进这些流，
 * AMMusicRoot 订阅并导航。用「自增 id + 参数」而不是布尔值，
 * 是为了连续点两次也能各响一次。
 */
object ExternalNavigation {

    private val _openPlayer = MutableStateFlow(0L)
    val openPlayer: StateFlow<Long> = _openPlayer.asStateFlow()

    fun requestOpenPlayer() {
        _openPlayer.value = _openPlayer.value + 1
    }

    data class ChatRequest(val username: String, val id: Long)

    private val _openChat = MutableStateFlow<ChatRequest?>(null)
    val openChat: StateFlow<ChatRequest?> = _openChat.asStateFlow()

    fun requestOpenChat(username: String) {
        if (username.isBlank()) return
        val next = (_openChat.value?.id ?: 0L) + 1
        _openChat.value = ChatRequest(username, next)
    }

    private val _openFriends = MutableStateFlow(0L)
    val openFriends: StateFlow<Long> = _openFriends.asStateFlow()

    fun requestOpenFriends() {
        _openFriends.value = _openFriends.value + 1
    }
}
