package com.am.music.data.social

import android.content.Context
import com.am.music.data.account.AccountManager
import com.am.music.data.account.SocialNotify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 社交通知轮询器（0.7.67）。
 *
 * 每 20 秒拉一次 social-notify（只返回未读会话 + 最近好友申请，很小），
 * 用「上次通知到的时间戳」去重：同一个会话只在有新消息时再响一次；
 * 正在看的那个会话（[activeChat]）不打扰，退出后未读自然还在消息中心。
 *
 * 只在进程存活时工作——没有推送通道，这不追求离线必达，
 * 但 App 在后台（没被系统杀）时消息照样会弹出来。
 */
class SocialWatcher(
    context: Context,
    private val accounts: AccountManager,
    private val scope: CoroutineScope,
) {
    private val prefs = context.getSharedPreferences("nova_social_watch", Context.MODE_PRIVATE)
    private val alerts = SocialAlerts(context)

    private val _unreadTotal = MutableStateFlow(0)
    val unreadTotal: StateFlow<Int> = _unreadTotal.asStateFlow()

    /** 当前正打开着的私聊（username 小写）；为空表示没在看任何会话。 */
    @Volatile
    var activeChat: String? = null

    /** 好友页是否正在前台显示：显示时新申请直接进列表，不再弹通知。 */
    @Volatile
    var friendsScreenVisible: Boolean = false

    private var started = false

    fun start() {
        if (started) return
        started = true
        alerts.ensureChannels()
        scope.launch { loop() }
        scope.launch {
            accounts.session.collect { user ->
                if (user == null) resetForLogout()
            }
        }
    }

    /**
     * 系统闹钟叫醒进程时补一次即时轮询（0.7.71）：
     * 进程刚从冻结里出来时，循环里那个 delay 可能还没到点，这一下能让消息立刻弹出来。
     */
    fun pollNow() {
        if (!accounts.isLoggedIn) return
        scope.launch {
            accounts.socialNotify().onSuccess { summary ->
                runCatching { sync(summary) }
            }
        }
    }

    fun openChat(username: String) {
        activeChat = username.lowercase()
        alerts.cancelChat(username)    }

    fun closeChat(username: String) {
        if (activeChat == username.lowercase()) activeChat = null
    }

    fun onFriendsScreenOpened() {
        friendsScreenVisible = true
        alerts.cancelAllFriendRequests()
    }

    fun onFriendsScreenClosed() {
        friendsScreenVisible = false
    }

    private suspend fun loop() {
        var interval = 20_000L
        while (currentCoroutineContext().isActive) {
            if (!accounts.isLoggedIn) {
                resetForLogout()
                interval = 30_000L
            } else {
                val result = accounts.socialNotify()
                if (result.isSuccess) {
                    runCatching { sync(result.getOrThrow()) }
                    interval = 20_000L
                } else {
                    interval = (interval + 10_000L).coerceAtMost(120_000L)
                }
            }
            delay(interval)
        }
    }

    private suspend fun sync(summary: SocialNotify) {
        _unreadTotal.value = summary.unreadTotal

        // 1) 私信：有未读且最后一条比「已通知过的」新，才响。
        val notified = prefs.getStringSet(KEY_NOTIFIED_CHATS, emptySet()).orEmpty().toMutableSet()
        val stillUnread = summary.conversations.map { it.peerUsername.lowercase() }.toSet()
        (notified - stillUnread).forEach { name ->
            alerts.cancelChat(name)
            notified.remove(name)
        }
        for (conversation in summary.conversations) {
            val name = conversation.peerUsername.lowercase()
            if (name.isBlank()) continue
            val lastNotified = prefs.getLong(keyChatTs(name), 0L)
            val viewing = activeChat != null && activeChat == name
            if (viewing || conversation.lastTs <= lastNotified) continue
            alerts.notifyChat(conversation)
            prefs.edit().putLong(keyChatTs(name), conversation.lastTs).apply()
            notified.add(name)
        }
        prefs.edit().putStringSet(KEY_NOTIFIED_CHATS, notified).apply()

        // 2) 好友申请：第一次运行只做基线（不把历史申请全弹一遍），之后只弹新增。
        val keys = summary.friendRequests.map { "${it.fromUid}:${it.ts}" }.toSet()
        val seenRaw = prefs.getStringSet(KEY_SEEN_REQUESTS, null)
        if (seenRaw == null) {
            prefs.edit().putStringSet(KEY_SEEN_REQUESTS, keys).apply()
        } else {
            val fresh = summary.friendRequests.filter { "${it.fromUid}:${it.ts}" !in seenRaw }
            if (!friendsScreenVisible) {
                fresh.take(3).forEach { alerts.notifyFriendRequest(it) }
            }
            prefs.edit().putStringSet(KEY_SEEN_REQUESTS, keys).apply()
        }
    }

    private fun resetForLogout() {
        _unreadTotal.value = 0
        activeChat = null
        alerts.cancelAllSocial()
        prefs.edit().clear().apply()
    }

    private fun keyChatTs(name: String) = "chat_ts_$name"

    private companion object {
        const val KEY_NOTIFIED_CHATS = "notified_chats"
        const val KEY_SEEN_REQUESTS = "seen_requests"
    }
}
