package com.am.music.ui.listen
import com.am.music.ui.theme.Radius

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.data.account.ListenRoom
import com.am.music.data.account.RoomChatMessage
import com.am.music.ui.social.nameOf
import com.am.music.ui.social.rememberAliases
import com.am.music.ui.theme.Motion
import kotlinx.coroutines.launch

/**
 * 房内聊天（0.7.35）。
 *
 * 消息存在房间对象的 chat[] 里（服务端 listen-chat），由一起听页的 5 秒轮询
 * 带回最新的 room —— 面板本身不发请求，只读 [room].chat，发送走上行接口。
 * 好处是「谁在听、聊天、队列」共用同一条同步链，不会出现两套时间线。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomChatSheet(
    container: AppContainer,
    room: ListenRoom,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val aliases = rememberAliases(container)
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // 自己刚发、还没被服务端那份 room.chat 带回来的消息：先挂在这儿，界面上立刻可见
    var pending by remember { mutableStateOf<List<RoomChatMessage>>(emptyList()) }
    val listState = rememberLazyListState()
    val session by container.accountManager.session.collectAsStateWithLifecycle()
    val myId = session?.id.orEmpty()
    val messages: List<RoomChatMessage> = remember(room.chat, pending) {
        val landed = room.chat.map { it.uid to it.text }.toSet()
        room.chat + pending.filterNot { (it.uid to it.text) in landed }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.72f)
                .padding(horizontal = 16.dp)
                .imePadding(),
        ) {
            Text(
                text = "房内聊天",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "房间里的消息所有人都能看到，离开房间不留记录",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))

            Box(Modifier.weight(1f)) {
                if (messages.isEmpty()) {
                    Text(
                        text = "还没有人说话，先聊两句吧",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp),
                ) {
                    itemsIndexed(
                        messages,
                        key = { _, m -> "${m.ts}:${m.uid}:${m.text}" },
                    ) { _, msg ->
                        RoomChatRow(
                            modifier = Modifier.animateItem(
                                placementSpec = Motion.place(),
                                fadeInSpec = tween(Motion.LIST_ENTER, easing = Motion.EmphasizedDecel),
                                fadeOutSpec = tween(Motion.LIST_EXIT, easing = Motion.EmphasizedAccel),
                            ),
                            msg = msg,
                            displayName = aliases.nameOf(msg.uid, msg.name),
                            mine = msg.uid == myId,
                        )
                    }
                }
            }

            error?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.take(200) },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("说点什么…") },
                    maxLines = 3,
                    shape = RoundedCornerShape(Radius.Sheet),
                )
                Spacer(Modifier.width(6.dp))
                IconButton(
                    onClick = {
                        val text = input.trim()
                        if (text.isEmpty() || sending) return@IconButton
                        // 乐观发送：自己的话先上屏、输入框先清空，接口在后台跑
                        val me = container.accountManager.session.value
                        val echo = RoomChatMessage(
                            id = "local-" + System.nanoTime(),
                            uid = me?.id.orEmpty(),
                            name = me?.nickname.orEmpty(),
                            avatar = me?.avatar.orEmpty(),
                            text = text,
                            ts = System.currentTimeMillis() / 1000,
                        )
                        pending = pending + echo
                        input = ""
                        error = null
                        sending = true
                        scope.launch {
                            container.accountManager.sendRoomChat(room.code, text)
                                .onSuccess { server ->
                                    // 换成服务端那条（id/时间更准），等轮询把它带回来时按内容去重
                                    pending = pending.map { if (it.id == echo.id) server else it }
                                }
                                .onFailure {
                                    pending = pending.filterNot { it.id == echo.id }
                                    input = text
                                    error = it.message ?: "发送失败"
                                }
                            sending = false
                        }
                    },
                    enabled = input.isNotBlank() && !sending,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "发送",
                        tint = if (input.isNotBlank()) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    )
                }
            }
        }
    }
}

@Composable
private fun RoomChatRow(
    msg: RoomChatMessage,
    displayName: String,
    mine: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!mine) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                if (msg.avatar.isNotBlank()) {
                    AsyncImage(
                        model = msg.avatar,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape),
                    )
                } else {
                    Text(
                        text = displayName.take(1).ifBlank { "?" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
        }
        Column(
            modifier = Modifier
                .widthIn(max = 250.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 14.dp,
                        topEnd = 14.dp,
                        bottomStart = if (mine) 14.dp else 4.dp,
                        bottomEnd = if (mine) 4.dp else 14.dp,
                    ),
                )
                .background(
                    if (mine) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            if (!mine) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = msg.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
