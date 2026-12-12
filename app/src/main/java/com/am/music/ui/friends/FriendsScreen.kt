package com.am.music.ui.friends
import com.am.music.ui.theme.Radius

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.tween
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.am.music.AppContainer
import com.am.music.data.account.AccountException
import com.am.music.data.account.FriendRequest
import com.am.music.data.account.UserSummary
import java.text.Collator
import java.util.Locale
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.EmptyState
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressFeedback
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 好友管理（0.7.28 视觉升级）。
 *
 * 三段结构不变：加好友（搜用户名/昵称）、好友申请（待我处理）、好友列表。
 * 升级点：行卡片化 + 按压反馈、分段标题药丸化、在线点亮圈头像、
 * 列表出入场 / 重排全走 Motion 统一口径（animateItem），在线状态点颜色渐变。
 */
@Composable
fun FriendsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit = {},
    onOpenChat: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val friendMeta by container.friendMetaStore.meta.collectAsState()
    // 秒开：先铺进程内快照（启动时已从磁盘预热好），首帧就有列表；网络回来再覆盖
    var friends by remember { mutableStateOf(container.friendsCache.cached()) }
    var metaTarget by remember { mutableStateOf<UserSummary?>(null) }
    var requests by remember { mutableStateOf(container.friendsCache.cachedRequests()) }
    var loading by remember { mutableStateOf(friends.isEmpty()) }
    var keyword by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<UserSummary>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // 同一个关键词 60 秒内不再打网络：输入框式搜索经常反复搜同一个人
    val searchCache = remember { mutableMapOf<String, Pair<Long, List<UserSummary>>>() }

    // 好友页在前台时，新申请直接进列表，不再重复弹系统通知
    DisposableEffect(Unit) {
        container.socialWatcher.onFriendsScreenOpened()
        onDispose { container.socialWatcher.onFriendsScreenClosed() }
    }
    // 预热连接：空关键词服务端直接返回空，不查库，但能把 TLS 先握好，
    // 第一次真正搜索少掉 1 秒左右的握手时间。
    LaunchedEffect(Unit) {
        runCatching { container.accountManager.searchUsers("") }
    }

    suspend fun reload() {
        container.accountManager.friends().onSuccess {
            friends = it
            container.friendsCache.save(it)
            // 顺手把缺的头像落盘：这次可能还在等，下次（以及下次启动）就是本地现成的
            scope.launch { container.avatarCache.prefetchAll(it) }
        }
        container.accountManager.friendRequests().onSuccess {
            requests = it
            container.friendsCache.saveRequests(it)
            scope.launch {
                container.avatarCache.prefetchPairs(it.map { req -> req.fromUid to req.avatar })
            }
        }
        loading = false
    }

    // 在线状态 / 正在听是「活的」：进页面先拉一次，之后每 20 秒静默刷一遍，
    // 对方上下线、换歌都会自己跟上，不用退出重进
    LaunchedEffect(Unit) {
        while (true) {
            reload()
            delay(20_000)
        }
    }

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
                text = "好友",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PresenceDot(online = friends.any { it.online })
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${friends.count { it.online }} 在线 / ${friends.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 搜索加好友：圆角一体框 + 发送按钮
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                singleLine = true,
                label = { Text("搜用户名 / 昵称") },
                shape = RoundedCornerShape(Radius.Panel),
                colors = OutlinedTextFieldDefaults.colors(),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(
                enabled = keyword.isNotBlank() && !searching,
                onClick = {
                    scope.launch {
                        val query = keyword.trim()
                        val cacheKey = query.lowercase()
                        val cached = searchCache[cacheKey]
                        if (cached != null && System.currentTimeMillis() - cached.first < 60_000L) {
                            results = cached.second
                            message = if (cached.second.isEmpty()) "没找到" else null
                            return@launch
                        }
                        searching = true
                        message = "搜索中…"
                        container.accountManager.searchUsers(query)
                            .onSuccess {
                                results = it
                                searchCache[cacheKey] = System.currentTimeMillis() to it
                                message = if (it.isEmpty()) "没找到" else null
                            }
                            .onFailure { message = "搜索失败" }
                        searching = false
                    }
                },
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        message?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp + bottomBarInset()),
        ) {
            if (results.isNotEmpty()) {
                item(key = "search-header") { SectionTitle("搜索结果", results.size) }
                items(results, key = { "s-" + it.id }) { user ->
                    UserCard(
                        modifier = Modifier.animateItem(
                            placementSpec = Motion.place(),
                        ),
                        user = user,
                        trailing = {
                            TextButton(
                                enabled = user.friendStatus != "friends",
                                onClick = {
                                    // 先把自己这一行改成「已申请」，接口回来看结果再纠正
                                    val previous = results
                                    results = results.map {
                                        if (it.id == user.id) it.copy(friendStatus = "pending_out") else it
                                    }
                                    scope.launch {
                                        container.accountManager.requestFriend(user.username)
                                            .onSuccess { status ->
                                                results = results.map {
                                                    if (it.id == user.id) it.copy(friendStatus = status) else it
                                                }
                                                message = if (status == "friends") "已成为好友" else "已发送申请"
                                                reload()
                                            }
                                            .onFailure {
                                                results = previous
                                                message = (it as? AccountException)?.message ?: "发送失败"
                                            }
                                    }
                                },
                            ) { Text(if (user.friendStatus == "friends") "已是好友" else if (user.friendStatus == "pending_out") "已申请" else "加好友") }
                        },
                    )
                }
            }

            if (requests.isNotEmpty()) {
                item(key = "req-header") { SectionTitle("好友申请", requests.size) }
                items(requests, key = { "r-" + it.fromUid }) { request ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem(
                                placementSpec = Motion.place(),
                            )
                            .clip(RoundedCornerShape(Radius.Panel))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .pressFeedback(scale = 1f, dim = 0.06f)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MiniAvatar(container.avatarCache.displayModel(request.fromUid, request.avatar), request.nickname.ifBlank { request.username })
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(request.nickname.ifBlank { request.username }, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = "@${request.username} 想加你好友",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(onClick = {
                            // 先把这条申请撤掉（列表动画立刻反应），失败再放回来
                            val previous = requests
                            requests = requests.filterNot { it.fromUid == request.fromUid }
                            scope.launch {
                                container.accountManager.handleFriend(request.username, accept = true)
                                    .onFailure {
                                        requests = previous
                                        message = (it as? AccountException)?.message ?: "操作失败"
                                    }
                                reload()
                            }
                        }) { Text("接受") }
                        Spacer(Modifier.width(4.dp))
                        TextButton(onClick = {
                            val previous = requests
                            requests = requests.filterNot { it.fromUid == request.fromUid }
                            scope.launch {
                                container.accountManager.handleFriend(request.username, accept = false)
                                    .onFailure {
                                        requests = previous
                                        message = (it as? AccountException)?.message ?: "操作失败"
                                    }
                                reload()
                            }
                        }) { Text("忽略", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }

            item(key = "friends-header") { SectionTitle("我的好友", friends.size) }
            if (loading) {
                item(key = "loading") {
                    Text(
                        text = "加载中…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                    )
                }
            } else if (friends.isEmpty()) {
                item(key = "empty") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        EmptyState(
                            title = "还没有好友",
                            subtitle = "搜用户名就能加",
                            modifier = Modifier.padding(top = 24.dp),
                        )
                    }
                }
            } else {
                // 排序口径：置顶永远最前 → 备注名/昵称按中文拼音 Collator 排
                // （数字、字母在汉字前面，天然有序）；符号开头的垫底。在线状态只点亮圆点，不改变排序。
                val collator = Collator.getInstance(Locale.CHINA)
                fun sortKey(friend: UserSummary): String =
                    (friendMeta.aliases[friend.id] ?: friend.displayName)
                fun firstCharBucket(name: String): Int {
                    val c = name.trim().firstOrNull() ?: return 2
                    return when {
                        c.isDigit() -> 0
                        c.isLetter() -> 0
                        c.code in 0x4E00..0x9FFF -> 0
                        else -> 1
                    }
                }
                val pinnedSet = friendMeta.pinned
                val sorted = friends.sortedWith(
                    compareBy<UserSummary> { it.id !in pinnedSet }
                        .thenBy { firstCharBucket(sortKey(it)) }
                        .thenComparator { a, b -> collator.compare(sortKey(a), sortKey(b)) },
                )
                items(sorted, key = { it.id }) { friend ->
                    UserCard(
                        modifier = Modifier.animateItem(
                            placementSpec = Motion.place(),
                        ),
                        user = friend,
                        alias = friendMeta.aliases[friend.id].orEmpty(),
                        pinned = friend.id in pinnedSet,
                        avatarModel = container.avatarCache.displayModel(friend.id, friend.avatar),
                        onClick = { metaTarget = friend },
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                PresenceDot(online = friend.online)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = friend.presenceText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (friend.online) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                    )
                }
            }
        }
    }

    // 备注与置顶：点好友行弹出，改动即时生效并驱动列表重排
    metaTarget?.let { friend ->
        FriendMetaDialog(
            friend = friend,
            store = container.friendMetaStore,
            onDismiss = { metaTarget = null },
            onOpenProfile = { metaTarget = null; onOpenProfile(friend.username) },
            onOpenChat = { metaTarget = null; onOpenChat(friend.username) },
        )
    }
}

/** 备注与置顶弹窗：改显示名 + 置顶开关，保存即回列表看新顺序。 */
@Composable
private fun FriendMetaDialog(
    friend: UserSummary,
    store: com.am.music.data.account.FriendMetaStore,
    onDismiss: () -> Unit,
    onOpenProfile: () -> Unit = {},
    onOpenChat: () -> Unit = {},
) {
    var alias by remember(friend.id) { mutableStateOf(store.aliasOf(friend.id)) }
    var pinned by remember(friend.id) { mutableStateOf(store.isPinned(friend.id)) }

    AmAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("好友设置") },
        text = {
            Column {
                Text(
                    text = "@${friend.username}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = alias,
                    onValueChange = { alias = it },
                    singleLine = true,
                    label = { Text("备注名") },
                    placeholder = { Text("留空则显示昵称") },
                    shape = RoundedCornerShape(Radius.Panel),
                    colors = OutlinedTextFieldDefaults.colors(),
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "置顶好友",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = pinned, onCheckedChange = { pinned = it })
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = onOpenProfile, modifier = Modifier.weight(1f)) {
                        Text("看主页")
                    }
                    TextButton(onClick = onOpenChat, modifier = Modifier.weight(1f)) {
                        Text("发消息")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                store.setAlias(friend.id, alias)
                if (pinned != store.isPinned(friend.id)) store.togglePin(friend.id)
                onDismiss()
            }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/** 在线状态点：颜色平滑过渡，别在刷新瞬间硬跳。 */
@Composable
private fun PresenceDot(online: Boolean) {
    val color by animateColorAsState(
        targetValue = if (online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        animationSpec = tween(Motion.SWAP),
        label = "presenceDot",
    )
    Box(
        modifier = Modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
private fun SectionTitle(text: String, count: Int? = null) {
    Row(
        modifier = Modifier.padding(start = 8.dp, top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        count?.let {
            Spacer(Modifier.width(6.dp))
            Text(
                text = "$it",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 8.dp, vertical = 1.dp),
            )
        }
    }
}

/** 好友 / 搜索结果行：卡片化 + 整行按压泛色；好友行可点开备注/置顶。 */
@Composable
private fun UserCard(
    user: UserSummary,
    modifier: Modifier = Modifier,
    alias: String = "",
    pinned: Boolean = false,
    /** 头像图片源：好友行走 AvatarCache 本地文件（秒开），不传退回远端 URL。 */
    avatarModel: Any? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.Panel))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .pressFeedback(scale = 1f, dim = 0.06f)
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MiniAvatar(avatarModel ?: user.avatar, user.displayName, online = user.online)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pinned) {
                    Text(
                        text = "📌",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = alias.ifBlank { user.displayName },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (user.online) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
            Text(
                text = buildString {
                    append("@").append(user.username)
                    if (alias.isNotBlank()) append(" · ").append(user.displayName)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // 「正在听」单独一行：好友刚发的在听状态直接能看见，不用点进主页
            val listening = user.listeningText
            if (listening.isNotBlank()) {
                Text(
                    text = user.statusEmoji + listening,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (user.online) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
    }
}

/** 头像：在线时外面套一圈主题色亮环，一眼分清谁能立刻约一起听。
 *  model 可以是远端 URL，也可以是本地缓存文件（好友头像走 AvatarCache，秒开零流量）。 */
@Composable
private fun MiniAvatar(model: Any?, name: String, online: Boolean = false) {
    val ringColor = if (online) MaterialTheme.colorScheme.primary else Color.Transparent
    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(ringColor)
            .padding(2.dp),
        contentAlignment = Alignment.Center,
    ) {
        val hasImage = when (model) {
            is String -> model.isNotBlank()
            is java.io.File -> model.exists()
            null -> false
            else -> true
        }
        if (hasImage) {
            AsyncImage(
                // 头像不淡入：本地文件/内存命中时第一帧就直接是图，不再「等一下才浮出来」。
                model = ImageRequest.Builder(LocalContext.current)
                    .data(model)
                    .crossfade(false)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = name.firstOrNull()?.toString() ?: "?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}
