package com.am.music.ui.listen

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
import com.am.music.ui.components.HintBus
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.pressFeedback
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 一起听（0.7.28 重做）。
 *
 * 同步口径（轮询 5 秒，服务端 listen.js 同版本）：
 * - 房间带 queue[] + queueIndex，任何人都能加歌 / 跳歌 / 拖动排序 / 邀请好友；
 * - 「跟听」开着时：本地自动切到房间当前歌、进度差 >10 秒自动 seek、播放态跟随；
 * - 自己在播房间的歌时，把本地真实进度推上去，别人下一轮就看见；
 * - 进度按服务端锚点外推（projectedPositionMs），5 秒轮询 + 外推天然满足 ≤10 秒差。
 *
 * 返回卡顿修复：房间缓存在 AccountManager.listenRoom（进程级），进页立刻有房可显示，
 * 不再「先卡大厅、等一轮网络才跳进房间」。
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
    var rooms by remember { mutableStateOf<List<ListenRoomBrief>>(emptyList()) }
    var invites by remember { mutableStateOf<List<ListenInvite>>(emptyList()) }
    var joinCode by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var follow by remember { mutableStateOf(true) }
    var showInvite by remember { mutableStateOf(false) }
    var showAddSong by remember { mutableStateOf(false) }
    var showChat by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        container.accountManager.listenRoom.collect { latest ->
            // 房间缓存的唯一可信源：创建 / 加入 / 轮询 / 退出都会翻新它
            if (room != latest) room = latest
        }
    }

    // 首次进一起听：教一次创建房间后把房间码发给好友（每条提示只弹一次）
    LaunchedEffect(Unit) {
        HintBus.show("listen_room_code", "创建房间后把房间码发给好友一起听")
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
        // ── 房内：5 秒轮询 + 跟听 + 上行推送 ──
        LaunchedEffect(current.code, follow) {
            while (true) {
                val latest = runCatching {
                    container.accountManager.listenState(current.code).getOrNull()?.room
                }.getOrNull()
                if (latest == null) {
                    message = "房间已结束"
                    break
                }
                // 0.7.33 强制跟听：房主开了 forceFollow，成员本地 follow 视为强制开启
                val effectiveFollow = follow || latest.forceFollow
                if (effectiveFollow) adoptRoomState(container, latest)
                pushLocalState(container, latest)
                delay(5_000)
            }
        }
        RoomView(
            container = container,
            room = current,
            follow = follow,
            onFollowChange = { follow = it },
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

// ── 同步内核 ────────────────────────────────────────────────

/**
 * 把本地播放器对齐到房间状态（只在跟听开时调用）：
 * - 歌不同 → 整条队列切过去 + seek 到外推位置；
 * - 歌相同 → 进度差 >10 秒才 seek（防跳变），播放态不一致时跟平。
 */
private suspend fun adoptRoomState(container: AppContainer, room: ListenRoom) {
    val manager = container.playbackManager
    val local = manager.state.value
    val target = room.queue.getOrNull(room.queueIndex) ?: room.song ?: return
    val maxPos = target.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
    val projected = room.projectedPositionMs().coerceIn(0L, maxPos)
    if (local.currentSong?.key != target.key) {
        val queue = room.queue.ifEmpty { listOf(target) }
        val index = if (room.queue.isEmpty()) 0 else room.queueIndex
        manager.playContext(queue, index)
        runCatching { manager.seekTo(projected) }
    } else {
        val drift = local.positionMs - projected
        if (abs(drift) > 10_000L) runCatching { manager.seekTo(projected) }
        if (room.playing != local.isPlaying) manager.togglePlayPause()
    }
}

/** 自己在播房间的歌才上行推送，别把「正在听别的」噪声盖到房间状态上。 */
private suspend fun pushLocalState(container: AppContainer, room: ListenRoom) {
    val state = container.playbackManager.state.value
    val local = state.currentSong ?: return
    val inQueue = room.queue.any { it.key == local.key } || room.song?.key == local.key
    if (!inQueue) return
    runCatching {
        container.accountManager.listenPush(
            code = room.code,
            song = local,
            positionMs = state.positionMs,
            playing = state.isPlaying,
        )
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
                        .clip(RoundedCornerShape(14.dp))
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
                shape = RoundedCornerShape(14.dp),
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
                        .clip(RoundedCornerShape(14.dp))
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
