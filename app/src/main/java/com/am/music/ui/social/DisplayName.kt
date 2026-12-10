package com.am.music.ui.social

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.am.music.AppContainer

/**
 * 全站的「显示名」口径：**备注优先，其次昵称，最后用户名**。
 *
 * 备注是纯本地偏好（[com.am.music.data.account.FriendMetaStore]，按好友 uid 键控），
 * 但以前只有好友页读过它——消息中心、私聊、他人主页、一起听成员、房内聊天、
 * 分享歌给好友全都在用服务端昵称，改了备注像没生效。这里收成一个入口，
 * 凡是「拿 uid + 兜底名」显示的文本都走它，备注就自然全站一致。
 *
 * @receiver 备注表（uid → 备注）
 */
@Composable
fun rememberAliases(container: AppContainer): Map<String, String> {
    val meta by container.friendMetaStore.meta.collectAsState()
    return meta.aliases
}

/** uid 有备注就用备注，否则用兜底名（昵称，空则用户名）。 */
fun Map<String, String>.nameOf(uid: String, fallback: String, username: String = ""): String {
    val fallbackName = fallback.ifBlank { username }
    return this[uid]?.takeIf { it.isNotBlank() } ?: fallbackName
}
