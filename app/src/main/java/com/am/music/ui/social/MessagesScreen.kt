package com.am.music.ui.social

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import coil.compose.AsyncImage
import com.am.music.AppContainer
import com.am.music.data.account.ChatConversation
import com.am.music.data.account.RoomInvitation
import com.am.music.ui.components.EmptyState
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 消息中心（0.7.35）：一起听房间邀请 + 私聊会话列表。
 *
 * 会话数据直接读老 chats.json（未读数也在里面），邀请读 invites.json；
 * 两个来源都是账户服务的老数据，不需要在手机上另存一份。
 */
@Composable
fun MessagesScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    onJoinRoom: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val aliases = rememberAliases(container)
    // 首帧快照：上次拿到的会话/邀请直接铺上，网络回来再覆盖（不再先白屏转圈）。
    val snapshot = remember { container.accountManager.cachedConversations() }
    val inviteSnapshot = remember { container.accountManager.cachedRoomInvitations() }
    var conversations by remember { mutableStateOf(snapshot.orEmpty()) }
    var invites by remember { mutableStateOf(inviteSnapshot.orEmpty().filter { it.pending }) }
    var loading by remember { mutableStateOf(snapshot == null) }
    var message by remember { mutableStateOf<String?>(null) }
    // 错误条收起时留住最后一句，不会先空一行再缩回去
    var lastMessage by remember { mutableStateOf("") }
    LaunchedEffect(message) { message?.let { lastMessage = it } }

    suspend fun reload() {
        container.accountManager.chatConversations().onSuccess { conversations = it }
        container.accountManager.roomInvitations().onSuccess { list ->
            invites = list.filter { it.pending }
        }
        loading = false
    }

    LaunchedEffect(Unit) {
        while (true) {
            reload()
            // 在消息中心停留时也让未读/最后一条跟上，不用退出重进
            delay(10_000)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 16.dp, top = statusBarTopPadding() + 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MotionIconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = "消息",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.height(8.dp))

        AnimatedVisibility(
            visible = message != null,
            enter = expandVertically(
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 380f), expandFrom = Alignment.Top,
            ) + fadeIn(tween(Motion.EXIT)),
            exit = shrinkVertically(animationSpec = tween(Motion.EXIT), shrinkTowards = Alignment.Top) +
                fadeOut(tween(Motion.FAST)),
        ) {
            Text(
                text = lastMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomBarInset() + 24.dp),
        ) {
            if (invites.isNotEmpty()) {
                item(key = "invites-header") { SectionLabel("一起听邀请") }
                items(invites, key = { "invite-" + it.id }) { invite ->
                    InviteRow(
                        modifier = Modifier.animateItem(
                            placementSpec = Motion.place(),
                            fadeInSpec = tween(Motion.LIST_ENTER, easing = Motion.EmphasizedDecel),
                            fadeOutSpec = tween(Motion.LIST_EXIT, easing = Motion.EmphasizedAccel),
                        ),
                        invite = invite,
                        displayName = aliases.nameOf(invite.fromUid, invite.fromNickname, invite.fromUsername),
                        onAccept = {
                            // 先把这行撤掉再打接口：加入/忽略是本地决定，等网络回来才消失会显得卡。
                            val removed = invite
                            invites = invites.filterNot { it.id == removed.id }
                            scope.launch {
                                container.accountManager.acceptRoomInvite(removed)
                                    .onSuccess { onJoinRoom(it.code) }
                                    .onFailure {
                                        invites = invites + removed
                                        message = "进房失败，房间可能已结束"
                                    }
                            }
                        },
                        onDismiss = {
                            val removed = invite
                            invites = invites.filterNot { it.id == removed.id }
                            scope.launch {
                                container.accountManager.handleRoomInvite(removed.id, accept = false)
                                    .onFailure {
                                        invites = invites + removed
                                        message = "忽略失败，稍后再试"
                                    }
                            }
                        },
                        onOpenProfile = { onOpenProfile(invite.fromUsername) },
                    )
                }
                item(key = "invites-divider") {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                    )
                }
            }

            if (conversations.isEmpty()) {
                if (!loading) {
                    item(key = "empty") {
                        EmptyState(
                            title = "还没有私聊",
                            subtitle = "到好友页选一位好友，或者在播放页把歌分享给他",
                        )
                    }
                }
            } else {
                items(conversations, key = { "conv-" + it.convId }) { conv ->
                    ConversationRow(
                        modifier = Modifier.animateItem(
                            placementSpec = Motion.place(),
                            fadeInSpec = tween(Motion.LIST_ENTER, easing = Motion.EmphasizedDecel),
                            fadeOutSpec = tween(Motion.LIST_EXIT, easing = Motion.EmphasizedAccel),
                        ),
                        conv = conv,
                        displayName = aliases.nameOf(conv.peerUid, conv.displayName, conv.peerUsername),
                        onClick = { onOpenChat(conv.peerUsername) },
                        onLongClickAvatar = { onOpenProfile(conv.peerUsername) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
}

@Composable
private fun InviteRow(
    modifier: Modifier = Modifier,
    invite: RoomInvitation,
    displayName: String,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(invite.fromAvatar, displayName, 44.dp, onClick = onOpenProfile)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = "$displayName 邀请你一起听",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "房间「${invite.roomName.ifBlank { invite.roomId }}」",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        TextButton(onClick = onDismiss) { Text("忽略") }
        TextButton(onClick = onAccept) { Text("加入") }
    }
}

@Composable
private fun ConversationRow(
    modifier: Modifier = Modifier,
    conv: ChatConversation,
    displayName: String,
    onClick: () -> Unit,
    onLongClickAvatar: () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Avatar(conv.peerAvatar, displayName, 48.dp, onClick = onLongClickAvatar)
            if (conv.online) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = if (conv.unread > 0) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = formatChatTime(conv.lastTs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = conv.lastText.ifBlank { "（暂无消息）" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (conv.unread > 0) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = if (conv.unread > 99) "99+" else conv.unread.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun Avatar(
    url: String,
    name: String,
    size: androidx.compose.ui.unit.Dp,
    onClick: (() -> Unit)? = null,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (url.isNotBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape),
            )
        } else {
            Text(
                text = name.take(1).ifBlank { "?" },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

internal fun formatChatTime(ts: Long): String {
    if (ts <= 0) return ""
    val now = System.currentTimeMillis()
    val diff = now - ts * 1000
    return when {
        diff < 60_000 * 5 -> "刚刚"
        diff < 60_000 * 60 * 24 -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts * 1000))
        diff < 60_000L * 60 * 24 * 7 -> SimpleDateFormat("E", Locale.getDefault()).format(Date(ts * 1000))
        else -> SimpleDateFormat("M月d日", Locale.getDefault()).format(Date(ts * 1000))
    }
}
