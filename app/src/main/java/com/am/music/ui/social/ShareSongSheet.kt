package com.am.music.ui.social
import com.am.music.ui.theme.Radius

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.am.music.AppContainer
import com.am.music.data.account.UserSummary
import com.am.music.data.model.Song
import com.am.music.ui.components.FadingImage
import com.am.music.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 「分享给好友」：把当前这首作为 song 字段塞进私聊。
 *
 * 选人列表复用 friends()（服务端已按备注排序口径返回），点一位就发一条纯歌曲消息，
 * 对方在私聊里看到的是可点播的歌卡——不需要跳转链接，也不占剪贴板。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSongSheet(
    container: AppContainer,
    song: Song,
    onDismiss: () -> Unit,
    onOpenChat: (String) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var friends by remember { mutableStateOf(container.friendsCache.cached()) }
    // 备注优先：列表、头像首字母、「已发送」判定都走同一份名字
    val aliases = rememberAliases(container)
    var sendingTo by remember { mutableStateOf<String?>(null) }
    var sentTo by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        container.accountManager.friends().onSuccess { friends = it }
        // 没登录时 friends() 已经给出错误，这里只把错误落到文案上
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
        ) {
            Text(
                text = "分享给好友",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(10.dp))

            // 要分享的这首：缩略卡，避免发错歌
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.Panel))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!song.coverUrl.isNullOrBlank()) {
                    FadingImage(
                        model = song.coverUrl,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(Radius.Card)),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(Radius.Card))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.MusicNote, contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = song.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            sentTo?.let {
                Text(
                    text = "已分享给 $it",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(6.dp))
            }
            error?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(6.dp))
            }

            if (friends.isEmpty()) {
                Text(
                    text = "还没有好友，先去好友页加一位吧",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(friends, key = { it.id }) { friend ->
                        Row(
                            modifier = Modifier
                                .animateItem(
                                    placementSpec = Motion.place(),
                                    fadeInSpec = tween(Motion.LIST_ENTER, easing = Motion.EmphasizedDecel),
                                    fadeOutSpec = tween(Motion.LIST_EXIT, easing = Motion.EmphasizedAccel),
                                )
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(Radius.Card))
                                .clickable(enabled = sendingTo == null) {
                                    scope.launch {
                                        sendingTo = friend.id
                                        container.accountManager.sendChat(friend.username, "", song)
                                            .onSuccess {
                                                sentTo = aliases.nameOf(friend.id, friend.displayName, friend.username)
                                                error = null
                                            }
                                            .onFailure { error = it.message ?: "分享失败" }
                                        sendingTo = null
                                    }
                                }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Avatar(friend.avatar, aliases.nameOf(friend.id, friend.displayName, friend.username), 40.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = aliases.nameOf(friend.id, friend.displayName, friend.username),
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "@${friend.username}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = when {
                                    sendingTo == friend.id -> "发送中"
                                    sentTo == aliases.nameOf(friend.id, friend.displayName, friend.username) -> "已发送"
                                    else -> "发送"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }

    // 分享完停 1.2 秒自动收起，给一个「已分享」的回读
    LaunchedEffect(sentTo) {
        if (sentTo != null) {
            delay(1_200)
            onDismiss()
        }
    }
}
