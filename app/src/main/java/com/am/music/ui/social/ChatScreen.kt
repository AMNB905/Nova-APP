package com.am.music.ui.social
import com.am.music.ui.theme.Radius

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.am.music.AppContainer
import com.am.music.data.account.PrivateChatMessage
import com.am.music.data.model.Song
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 好友私聊（0.7.35）。
 *
 * 服务端契约是 PHP 版 chat-* 的（老 messages 目录原样读写）：
 * 进页拉最近 30 条并标记已读，之后每 4 秒轻量轮询新消息；往上翻按 before 游标加载历史。
 * 输入框右侧的「♫」把**正在播放的那首**作为 song 字段分享出去。
 */
@Composable
fun ChatScreen(
    container: AppContainer,
    username: String,
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val playback by container.playbackManager.state.collectAsStateWithLifecycle()
    val session by container.accountManager.session.collectAsStateWithLifecycle()
    val aliases = rememberAliases(container)

    // 首帧快照：这个会话上次的最新一页直接铺上，网络回来再合并。
    val snapshot = remember(username) { container.accountManager.cachedChatHistory(username) }
    var messages by remember(username) { mutableStateOf(snapshot?.items.orEmpty()) }
    var peerName by remember(username) { mutableStateOf(snapshot?.peer?.displayName ?: username) }
    var peerAvatar by remember(username) { mutableStateOf(snapshot?.peer?.avatar.orEmpty()) }
    var peerId by remember(username) { mutableStateOf(snapshot?.peer?.id.orEmpty()) }
    var input by remember(username) { mutableStateOf("") }
    var loadingOlder by remember { mutableStateOf(false) }
    var hasMore by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var recallTarget by remember(username) { mutableStateOf<PrivateChatMessage?>(null) }

    val listState = rememberLazyListState()
    val myId = session?.id.orEmpty()
    // 键盘弹起时 ime 里已经含了导航栏那一段，再补一次导航栏就会空出一条，补两次就顶到屏幕顶
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val navBottomPx = WindowInsets.navigationBars.getBottom(density)
    val bottomInset = with(density) { (navBottomPx - imeBottomPx).coerceAtLeast(0).toDp() }

    // 备注优先：标题、空态、气泡里的对方名字都用这一份
    val shownName = aliases.nameOf(peerId, peerName, username)

    // 这一页自己接管键盘：不让系统再去平移/压缩窗口，只由 imePadding 决定内容抬多高，
    // 否则「窗口已经被系统顶上去」再加一次内边距，输入框就会飞到屏幕顶部。
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val previous = window?.attributes?.softInputMode
        if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        }
        onDispose {
            if (window != null && previous != null) window.setSoftInputMode(previous)
        }
    }

    suspend fun reloadLatest(dropLocal: Long = 0L) {
        container.accountManager.chatHistory(username, before = 0L, limit = 30)
            .onSuccess { page ->
                peerName = page.peer?.displayName ?: username
                peerId = page.peer?.id ?: peerId
                peerAvatar = page.peer?.avatar.orEmpty()
                val merged = mergeMessages(messages, page.items)
                messages = if (dropLocal != 0L) merged.filterNot { it.localTag == dropLocal } else merged
                error = null
            }
            .onFailure { error = "消息加载失败，检查网络后重试" }
    }

    // 打开会话期间告诉通知轮询器：这个人的消息我正在看，别弹通知。
    DisposableEffect(username) {
        container.socialWatcher.openChat(username)
        onDispose { container.socialWatcher.closeChat(username) }
    }

    LaunchedEffect(username) {
        // 不再清空列表：先把本地快照留在屏幕上，网络回来只做合并，进会话零白屏。
        reloadLatest()
        container.accountManager.markChatRead(username)
    }

    // 轻量轮询：4 秒拉一次最新 30 条（与 PHP 版轮询口径一致，省流量）
    LaunchedEffect(username) {
        while (true) {
            delay(4_000)
            container.accountManager.chatHistory(username, before = 0L, limit = 30).onSuccess { page ->
                peerName = page.peer?.displayName ?: peerName
                peerId = page.peer?.id ?: peerId
                peerAvatar = page.peer?.avatar.orEmpty()
                val merged = mergeMessages(messages, page.items)
                if (merged != messages) {
                    messages = merged
                    container.accountManager.markChatRead(username)
                }
            }
        }
    }

    // 滚到顶部时往前翻历史
    // 列表是 reverseLayout（0 在底部=最新），所以「翻到顶」是可见项末尾逼近 items 末尾
    LaunchedEffect(listState, messages.size) {
        snapshotFlow {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to messages.size
        }
            .collect { (lastVisible, total) ->
                val oldest = messages.firstOrNull() ?: return@collect
                if (total > 0 && lastVisible >= total - 1 && hasMore && !loadingOlder) {
                    loadingOlder = true
                    container.accountManager.chatHistory(username, before = oldest.ts, limit = 30)
                        .onSuccess { page ->
                            if (page.items.isEmpty()) {
                                hasMore = false
                            } else {
                                messages = mergeMessages(page.items, messages)
                            }
                        }
                    loadingOlder = false
                }
            }
    }

    // 新消息到达时贴到底部
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(0)
    }

    /**
     * 乐观发送（0.7.70）：先把自己的气泡插进列表、清空输入框，界面立刻有反馈，
     * 再异步打接口。成功就把这条临时气泡换成服务端那条，失败则标红留着重发。
     */
    fun doSend(text: String, song: Song? = null, resendOf: PrivateChatMessage? = null) {
        val raw = text.trim()
        if (raw.isEmpty() && song == null) return
        val me = container.accountManager.session.value
        val localId = resendOf?.localTag?.takeIf { it != 0L } ?: -System.nanoTime()
        val echo = PrivateChatMessage(
            id = localId,
            fromUid = me?.id.orEmpty(),
            toUid = username,
            fromName = me?.nickname.orEmpty(),
            fromAvatar = me?.avatar.orEmpty(),
            text = raw,
            ts = System.currentTimeMillis() / 1000,
            song = song,
            localTag = localId,
        )
        messages = if (resendOf != null) {
            messages.map { if (it.localTag == localId) echo else it }
        } else {
            mergeMessages(messages, listOf(echo))
        }
        input = ""
        scope.launch {
            container.accountManager.sendChat(username, raw, song)
                .onSuccess {
                    error = null
                    reloadLatest(dropLocal = localId)
                }
                .onFailure {
                    messages = messages.map {
                        if (it.localTag == localId) it.copy(failed = true) else it
                    }
                }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        // 顶栏：头像 + 昵称（点进主页）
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
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(Radius.Card))
                    .clickable { onOpenProfile(username) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(peerAvatar, shownName, 36.dp)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = shownName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "点这里看主页",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // 消息列表：reverseLayout + 反向数据，天然贴底
        Box(Modifier.weight(1f)) {
            if (messages.isEmpty()) {
                Text(
                    text = error ?: "和 ${shownName} 打个招呼吧",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                )
            }
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 16.dp,
                    vertical = 12.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val ordered = messages.reversed()
                // 稳定 key：新消息淡入落位、翻历史时旧行平滑让位，而不是整列硬跳
                itemsIndexed(
                    ordered,
                    key = { _, m -> m.key },
                ) { _, msg ->
                    val mine = msg.fromUid == myId
                    val canRecall = mine && !msg.recalled && msg.id > 0L &&
                        System.currentTimeMillis() / 1000 - msg.ts in 0..120L
                    MessageRow(
                        modifier = Modifier.animateItem(
                            placementSpec = Motion.place(),
                            fadeInSpec = tween(Motion.LIST_ENTER, easing = Motion.EmphasizedDecel),
                            fadeOutSpec = tween(Motion.LIST_EXIT, easing = Motion.EmphasizedAccel),
                        ),
                        message = msg,
                        mine = mine,
                        peerAvatar = peerAvatar,
                        peerName = shownName,
                        onRecall = if (canRecall) ({ recallTarget = msg }) else null,
                        onResend = if (msg.failed) {
                            ({ doSend(msg.text, msg.song, resendOf = msg) })
                        } else {
                            null
                        },
                        onPlaySong = { song ->
                            container.playbackManager.playContext(listOf(song), 0)
                        },
                    )
                }
            }
        }

        // 输入区：底部内边距 = 键盘没盖住的那点导航栏高度，键盘在时正好是 0，气泡贴着键盘。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 8.dp + bottomInset),
            verticalAlignment = Alignment.Bottom,
        ) {
            val nowSong = playback.currentSong
            IconButton(
                onClick = { nowSong?.let { doSend("", it) } },
                enabled = nowSong != null,
            ) {
                Icon(
                    imageVector = Icons.Filled.MusicNote,
                    contentDescription = "分享正在播放的歌曲",
                    tint = if (nowSong != null) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                )
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.take(500) },
                modifier = Modifier.weight(1f),
                placeholder = { Text("发消息…") },
                maxLines = 4,
                shape = RoundedCornerShape(Radius.Sheet),
            )
            IconButton(
                onClick = { doSend(input) },
                enabled = input.isNotBlank(),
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

    // 长按自己的消息 → 确认撤回（服务端只允许 2 分钟内）
    recallTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { recallTarget = null },
            title = { Text("撤回这条消息？") },
            text = { Text("撤回后这条内容会从双方聊天里消失。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        recallTarget = null
                        // 先就地标成「已撤回」，失败再把内容放回来
                        val previous = messages
                        messages = messages.map {
                            if (it.key == target.key) it.copy(recalled = true, text = "", song = null) else it
                        }
                        scope.launch {
                            container.accountManager.recallChat(username, target.id)
                                .onSuccess { reloadLatest() }
                                .onFailure {
                                    messages = previous
                                    error = it.message ?: "撤回失败"
                                }
                        }
                    },
                ) {
                    Text("撤回")
                }
            },
            dismissButton = {
                TextButton(onClick = { recallTarget = null }) { Text("取消") }
            },
        )
    }
}

/** 按消息 id 合并（无 id 的老消息用时间戳兜底），后传入的列表覆盖旧状态。 */
private fun mergeMessages(
    base: List<PrivateChatMessage>,
    incoming: List<PrivateChatMessage>,
): List<PrivateChatMessage> {
    if (incoming.isEmpty()) return base
    val map = LinkedHashMap<String, PrivateChatMessage>(base.size + incoming.size)
    base.forEach { map[it.key] = it }
    incoming.forEach { map[it.key] = it }
    // 乐观回显的去重：服务端那条已经回来了，就丢掉同内容的本地气泡（120 秒内、同发送者同文案）
    val serverItems = incoming.filter { it.localTag == 0L }
    val deduped = map.values.filterNot { m ->
        m.localTag != 0L && !m.failed && serverItems.any { s ->
            s.fromUid == m.fromUid && s.text == m.text &&
                s.song?.id == m.song?.id && kotlin.math.abs(s.ts - m.ts) <= 120L
        }
    }
    return deduped.sortedWith(compareBy({ it.ts }, { it.id }))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(
    message: PrivateChatMessage,
    mine: Boolean,
    peerAvatar: String,
    peerName: String,
    onPlaySong: (Song) -> Unit,
    onRecall: (() -> Unit)? = null,
    onResend: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    // 撤回后只留一行灰字占位，双方都不再看到原内容
    if (message.recalled) {
        Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                text = if (mine) "你撤回了一条消息" else "对方撤回了一条消息",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
        return
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!mine) {
            Avatar(peerAvatar, peerName, 28.dp)
            Spacer(Modifier.width(8.dp))
        }
        Column(
            modifier = Modifier
                .widthIn(max = 280.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 16.dp,
                        bottomStart = if (mine) 16.dp else 4.dp,
                        bottomEnd = if (mine) 4.dp else 16.dp,
                    ),
                )
                .background(
                    if (mine) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                )
                .then(
                    if (onRecall != null) {
                        Modifier.combinedClickable(onClick = {}, onLongClick = onRecall)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            val song = message.song
            if (song != null) {
                SongShareCard(song = song, mine = mine, onPlay = { onPlaySong(song) })
                if (message.text.isNotBlank()) Spacer(Modifier.height(6.dp))
            }
            if (message.text.isNotBlank()) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = formatMessageClock(message.ts),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.align(Alignment.End),
            )
            if (message.failed) {
                Text(
                    text = "未发送，点击重试",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(top = 2.dp)
                        .clickable { onResend?.invoke() },
                )
            }
        }
    }
}

@Composable
private fun SongShareCard(song: Song, mine: Boolean, onPlay: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(Radius.Card))
            .background(if (mine) MaterialTheme.colorScheme.surface.copy(alpha = 0.7f) else MaterialTheme.colorScheme.surface)
            .clickable(onClick = onPlay)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (song.coverUrl != null) {
            AsyncImage(
                model = song.coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(Radius.Thumb)),
            )
            Spacer(Modifier.width(10.dp))
        } else {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(Radius.Thumb))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.MusicNote, contentDescription = null, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.widthIn(max = 190.dp)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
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
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.MusicNote,
                contentDescription = "播放",
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

private fun formatMessageClock(ts: Long): String =
    java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date(ts * 1000))

/** Compose 的 LocalView.context 常常是 ContextThemeWrapper，往里扒一层才是 Activity。 */
private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}







