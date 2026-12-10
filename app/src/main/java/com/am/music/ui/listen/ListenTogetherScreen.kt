package com.am.music.ui.listen
import com.am.music.ui.theme.Radius

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.am.music.AppContainer
import com.am.music.data.account.AccountException
import com.am.music.data.account.ListenInvite
import com.am.music.data.account.ListenRoom
import com.am.music.data.account.ListenRoomBrief
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.pressFeedback
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 一起听（0.7.28 重做，0.7.72 同步内核迁出页面）。
 *
 * 同步口径（服务端 listen.js 同版本）：
 * - 房间带 queue[] + queueIndex，所有人都能加歌 / 邀请好友，切歌抹给房主；
 * - 真正的跟听、纠偏、上行都交给进程级的 `ListenSyncEngine`，页面关闭也照常同步；
 * - 「跟听」开关按房间码存在本地，进页沿用上次的选择，不再被重置成开。
 *
 * 返回卡顿修复：房间缓存在 AccountManager.listenRoom（进程级），进页立刻有房可显示，
 * 不再「先卡大厅、等一轮网络才跳进房间」；缓存由同步内核持续刷新，首帧就不落后。
 */
@Composable
fun ListenTogetherScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    // 进页即读进程级缓存：在房里就直接显示房间，不等网络
    var room by remember { mutableStateOf(container.accountManager.listenRoom.value) }
    var rooms by remember { mutableStateOf(container.accountManager.cachedListenRooms().orEmpty()) }
    var invites by remember { mutableStateOf<List<ListenInvite>>(emptyList()) }
    var joinCode by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // 跟听开关放在进程级同步内核里（按房间码持久化），进页不再被重置成开
    val follow by container.listenSync.follow.collectAsState()
    var showInvite by remember { mutableStateOf(false) }
    var showAddSong by remember { mutableStateOf(false) }
    var showChat by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        container.accountManager.listenRoom.collect { latest ->
            // 房间缓存的唯一可信源：创建 / 加入 / 轮询 / 退出都会翻新它
            if (room != latest) room = latest
        }
    }

    val current = room
    Column(modifier.fillMaxSize()) {
        Spacer(Modifier.height(statusBarTopPadding()))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 16.dp, top = 8.dp),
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
                text = "一起听",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
        }

        if (current == null) {
        // ── 大厅：收邀请轮询（5 秒）+ 房间列表 ──
        LaunchedEffect(Unit) {
            var tick = 0
            while (true) {
                runCatching {
                    val snapshot = container.accountManager.listenState(null).getOrNull()
                    if (snapshot != null) {
                        invites = snapshot.invites
                        snapshot.room?.let { room = it }
                    }
                }
                if (tick % 3 == 0) {
                    container.accountManager.listenRooms().onSuccess { rooms = it }
                }
                tick++
                delay(5_000)
            }
        }
        Lobby(
            container = container,
            rooms = rooms,
            invites = invites,
            joinCode = joinCode,
            onJoinCodeChange = { joinCode = it },
            busy = busy,
            message = message,
            onMessage = { message = it },
            onBusy = { busy = it },
            onRoom = { room = it },
            onInvite = { invite ->
                scope.launch {
                    busy = true
                    container.accountManager.acceptListenInvite(invite)
                        .onSuccess { entered -> if (entered == null) message = "房间已结束" }
                        .onFailure { message = (it as? AccountException)?.message ?: "进房失败" }
                    busy = false
                }
            },
            onInviteDecline = { invite ->
                scope.launch {
                    runCatching { container.accountManager.listenInviteHandle(invite.id, accept = false) }
                    invites = invites.filterNot { it.id == invite.id }
                }
            },
        )
    } else {
        // ── 房内：同步交给进程级的 ListenSyncEngine，页面只负责画 ──
        // 进页先把房间缓存对着服务端核一次，页面首帧和真实状态不打架
        LaunchedEffect(current.code) { container.listenSync.pokeNow() }
        RoomView(
            container = container,
            room = current,
            follow = follow,
            onFollowChange = { container.listenSync.setFollow(current.code, it) },
            message = message,
            onMessage = { message = it },
            onLeave = {
                scope.launch {
                    container.accountManager.listenLeave(current.code)
                    message = "已退出房间"
                }
            },
            onInviteFriends = { showInvite = true },
            onAddSong = { showAddSong = true },
            onOpenChat = { showChat = true },
            onOpenProfile = onOpenProfile,
        )
        }
    }

    if (showInvite && current != null) {
        InviteFriendsDialog(
            container = container,
            code = current.code,
            roomName = current.name,
            onDismiss = { showInvite = false },
            onMessage = { message = it },
        )
    }
    if (showAddSong && current != null) {
        AddSongDialog(
            container = container,
            code = current.code,
            onDismiss = { showAddSong = false },
            onMessage = { message = it },
        )
    }

    if (showChat && current != null) {
        RoomChatSheet(
            container = container,
            room = current,
            onDismiss = { showChat = false },
        )
    }

    message?.let { msg ->
        LaunchedEffect(msg) {
            delay(3_000)
            message = null
        }
    }
}

// ── 大厅 ────────────────────────────────────────────────────

@Composable
private fun Lobby(
    container: AppContainer,
    rooms: List<ListenRoomBrief>,
    invites: List<ListenInvite>,
    joinCode: String,
    onJoinCodeChange: (String) -> Unit,
    busy: Boolean,
    message: String?,
    onMessage: (String?) -> Unit,
    onBusy: (Boolean) -> Unit,
    onRoom: (ListenRoom) -> Unit,
    onInvite: (ListenInvite) -> Unit,
    onInviteDecline: (ListenInvite) -> Unit,
) {
    val scope = rememberCoroutineScope()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
    ) {
        if (invites.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "邀请",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            invites.forEach { invite ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(Radius.Panel))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(invite.fromName, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "邀请你去「${invite.roomName}」一起听",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onClick = { onInvite(invite) }, enabled = !busy) { Text("接受") }
                    Spacer(Modifier.width(4.dp))
                    TextButton(onClick = { onInviteDecline(invite) }) { Text("拒绝") }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {
                scope.launch {
                    onBusy(true)
                    container.accountManager.listenCreate("我的房间")
                        .onSuccess {
                            onRoom(it)
                            onMessage("房间已创建，把房间码发给好友")
                        }
                        .onFailure { onMessage((it as? AccountException)?.message ?: "创建失败") }
                    onBusy(false)
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (busy) "创建中…" else "创建房间") }

        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = joinCode,
                onValueChange = { onJoinCodeChange(it.uppercase().take(8)) },
                singleLine = true,
                label = { Text("房间码") },
                shape = RoundedCornerShape(Radius.Panel),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(
                enabled = joinCode.length >= 4 && !busy,
                onClick = {
                    scope.launch {
                        onBusy(true)
                        container.accountManager.listenJoin(joinCode.trim())
                            .onSuccess { onRoom(it) }
                            .onFailure { onMessage((it as? AccountException)?.message ?: "加入失败") }
                        onBusy(false)
                    }
                },
            ) { Text("加入") }
        }

        message?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }

        if (rooms.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = "正在进行的房间",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            rooms.forEach { brief ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                        .clip(RoundedCornerShape(Radius.Panel))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .pressFeedback(scale = 1f, dim = 0.06f)
                        .clickable {
                            scope.launch {
                                container.accountManager.listenJoin(brief.code)
                                    .onSuccess { onRoom(it) }
                                    .onFailure { onMessage("加入失败") }
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(brief.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = buildString {
                                append(brief.hostName.ifBlank { "?" }).append(" 的房间 · ")
                                append(brief.memberCount).append(" 人")
                                if (brief.songName.isNotBlank()) append(" · 《").append(brief.songName).append("》")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = brief.code,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        Spacer(Modifier.height(bottomBarInset() + 24.dp))
    }
}
