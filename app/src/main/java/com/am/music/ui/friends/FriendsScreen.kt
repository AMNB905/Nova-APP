package com.am.music.ui.friends

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.am.music.AppContainer
import com.am.music.data.account.AccountException
import com.am.music.data.account.UserSummary
import com.am.music.ui.components.DialogImmersive
import com.am.music.ui.components.EmptyState
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius
import com.am.music.ui.theme.pressFeedback
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 删除好友后的撤回窗口：这段时间内还没真正提交到服务端。 */
private const val UNDO_WINDOW_MS = 5_000L

/**
 * 好友管理：加好友、好友申请、好友列表。
 *
 * 列表按 Apple Inset Grouped 的分组方式呈现：同一组共用一整块圆角底板、
 * 行间用内缩的细分隔线，按下即时给反馈；删除好友提供确认弹窗与 5 秒撤回条。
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
    var deleteTarget by remember { mutableStateOf<UserSummary?>(null) }
    var requests by remember { mutableStateOf(container.friendsCache.cachedRequests()) }
    var loading by remember { mutableStateOf(friends.isEmpty()) }
    var keyword by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<UserSummary>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // 正处于「已删除、可撤回」窗口里的用户名：刷新时先把他们滤掉，避免 20 秒轮询把行又刷回来
    var hiddenUsernames by remember { mutableStateOf<Set<String>>(emptySet()) }
    var undoFriend by remember { mutableStateOf<UserSummary?>(null) }
    // 退出动画期间 undoFriend 已经清空，文案还要继续用最后删除的那位
    var undoBannerFriend by remember { mutableStateOf<UserSummary?>(null) }
    var undoJob by remember { mutableStateOf<Job?>(null) }
    var undoNonce by remember { mutableStateOf(0) }
    // 同一个关键词 60 秒内不再打网络：输入框式搜索经常反复搜同一个人
    val searchCache = remember { mutableMapOf<String, Pair<Long, List<UserSummary>>>() }

    fun updateFriendsCacheWithout(username: String) {
        container.friendsCache.save(
            container.friendsCache.cached().filterNot { it.username == username },
        )
    }

    /** 撤回窗口结束 / 离开页面：立刻提交这次删除；失败把好友放回列表。 */
    fun commitRemovalNow(friend: UserSummary) {
        hiddenUsernames = hiddenUsernames + friend.username
        container.accountManager.removeFriendDeferred(friend.username, 0L) { result ->
            hiddenUsernames = hiddenUsernames - friend.username
            if (result.isSuccess) {
                updateFriendsCacheWithout(friend.username)
            } else {
                friends = (friends + friend).distinctBy { it.id }
                message = (result.exceptionOrNull() as? AccountException)?.message ?: "删除失败，已恢复好友"
            }
        }
    }

    fun deleteFriend(friend: UserSummary) {
        // 前一个还在撤回窗口里：立即提交，不把上一次的删除吞掉
        undoFriend?.let { previous ->
            undoJob?.cancel()
            undoJob = null
            undoFriend = null
            undoNonce++
            commitRemovalNow(previous)
        }
        undoNonce++
        val nonce = undoNonce
        hiddenUsernames = hiddenUsernames + friend.username
        friends = friends.filterNot { it.id == friend.id }
        undoBannerFriend = friend
        undoFriend = friend
        undoJob = container.accountManager.removeFriendDeferred(
            username = friend.username,
            delayMs = UNDO_WINDOW_MS,
            onCommitStart = {
                if (nonce == undoNonce) {
                    // 请求真正发出后就不能再撤回了：先收起撤回条，避免和服务端结果打架
                    undoFriend = null
                    undoJob = null
                }
            },
            onResult = { result ->
                hiddenUsernames = hiddenUsernames - friend.username
                if (result.isSuccess) {
                    updateFriendsCacheWithout(friend.username)
                } else {
                    friends = (friends + friend).distinctBy { it.id }
                    message = (result.exceptionOrNull() as? AccountException)?.message ?: "删除失败，已恢复好友"
                }
            },
        )
    }

    fun undoDelete() {
        if (undoFriend == null) return
        undoJob?.cancel()
        undoJob = null
        undoNonce++
        val friend = undoFriend
        undoFriend = null
        if (friend != null) {
            hiddenUsernames = hiddenUsernames - friend.username
            friends = (friends + friend).distinctBy { it.id }
        }
    }

    // 好友页在前台时，新申请直接进列表，不再重复弹系统通知
    DisposableEffect(Unit) {
        container.socialWatcher.onFriendsScreenOpened()
        onDispose {
            container.socialWatcher.onFriendsScreenClosed()
            // 离开页面时撤回窗口直接结束：挂着的删除立刻提交，避免跟着页面协程一起被取消
            val pending = undoFriend
            val job = undoJob
            if (pending != null) {
                job?.cancel()
                undoJob = null
                undoFriend = null
                undoNonce++
                commitRemovalNow(pending)
            }
        }
    }
    // 预热连接：空关键词服务端直接返回空，不查库，但能把 TLS 先握好，
    // 第一次真正搜索少掉 1 秒左右的握手时间。
    LaunchedEffect(Unit) {
        runCatching { container.accountManager.searchUsers("") }
    }

    suspend fun reload() {
        container.accountManager.friends().onSuccess {
            val hidden = hiddenUsernames
            friends = if (hidden.isEmpty()) it else it.filterNot { friend -> friend.username in hidden }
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

    fun submitSearch() {
        val query = keyword.trim()
        if (query.isEmpty() || searching) return
        val cacheKey = query.lowercase()
        val cached = searchCache[cacheKey]
        if (cached != null && System.currentTimeMillis() - cached.first < 60_000L) {
            results = cached.second
            message = if (cached.second.isEmpty()) "没找到" else null
            return
        }
        scope.launch {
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
    }

    // 排序口径：置顶永远最前 → 备注名/昵称按中文拼音 Collator 排；在线状态只点亮圆点，不改变排序。
    val collator = remember { Collator.getInstance(Locale.CHINA) }
    fun sortKey(friend: UserSummary): String = friendMeta.aliases[friend.id] ?: friend.displayName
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
    val sortedFriends = friends.sortedWith(
        compareBy<UserSummary> { it.id !in pinnedSet }
            .thenBy { firstCharBucket(sortKey(it)) }
            .thenComparator { a, b -> collator.compare(sortKey(a), sortKey(b)) },
    )
    val undoAccent = if (MaterialTheme.colorScheme.inverseSurface.luminance() < 0.5f) {
        Color(0xFF64D2FF)
    } else {
        Color(0xFF007AFF)
    }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(statusBarTopPadding()))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 20.dp, top = 8.dp),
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
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PresenceDot(online = friends.any { it.online })
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${friends.count { it.online }} 在线 / ${friends.size}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 搜索加好友：Apple 风格的填充式搜索框 + 文字操作
            Row(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp),
                    decorationBox = { inner ->
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(Radius.Panel))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (keyword.isEmpty()) {
                                    Text(
                                        text = "搜索用户名 / 昵称",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                        maxLines = 1,
                                    )
                                }
                                inner()
                            }
                            if (keyword.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .clickable { keyword = "" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "清空",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            }
                        }
                    },
                )
                Spacer(Modifier.width(8.dp))
                val searchEnabled = keyword.isNotBlank() && !searching
                Text(
                    text = "搜索",
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = if (searchEnabled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(Radius.Control))
                        .clickable(enabled = searchEnabled) { submitSearch() }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                )
            }

            message?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, letterSpacing = 0.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
                )
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = 2.dp,
                    bottom = 24.dp + bottomBarInset(),
                ),
            ) {
                if (results.isNotEmpty()) {
                    item(key = "search-header") { SectionTitle("搜索结果", results.size) }
                    itemsIndexed(
                        items = results,
                        key = { _, user -> "s-" + user.id },
                    ) { index, user ->
                        UserRow(
                            modifier = Modifier.animateItem(
                                placementSpec = Motion.place(),
                                fadeInSpec = tween(Motion.LIST_ENTER),
                                fadeOutSpec = tween(Motion.LIST_EXIT),
                            ),
                            user = user,
                            shape = groupedShape(index, results.size),
                            showDivider = index < results.lastIndex,
                            trailing = {
                                val alreadyFriends = user.friendStatus == "friends"
                                val requested = user.friendStatus == "pending_out"
                                TextButton(
                                    enabled = !alreadyFriends && !requested,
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
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                ) {
                                    Text(
                                        text = if (alreadyFriends) "已是好友" else if (requested) "已申请" else "加好友",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    )
                                }
                            },
                        )
                    }
                }

                if (requests.isNotEmpty()) {
                    item(key = "req-header") { SectionTitle("好友申请", requests.size) }
                    itemsIndexed(
                        items = requests,
                        key = { _, request -> "r-" + request.fromUid },
                    ) { index, request ->
                        InsetGroupRow(
                            modifier = Modifier.animateItem(
                                placementSpec = Motion.place(),
                                fadeInSpec = tween(Motion.LIST_ENTER),
                                fadeOutSpec = tween(Motion.LIST_EXIT),
                            ),
                            shape = groupedShape(index, requests.size),
                            showDivider = index < requests.lastIndex,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            MiniAvatar(
                                container.avatarCache.displayModel(request.fromUid, request.avatar),
                                request.nickname.ifBlank { request.username },
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = request.nickname.ifBlank { request.username },
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "@${request.username} 想加你好友",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 12.sp,
                                        letterSpacing = 0.sp,
                                        fontWeight = FontWeight.Normal,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            FilledTonalButton(
                                onClick = {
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
                                },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp),
                            ) { Text("接受", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)) }
                            TextButton(
                                onClick = {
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
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Text(
                                    text = "忽略",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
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
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                        )
                    }
                } else if (sortedFriends.isEmpty()) {
                    item(key = "empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(Radius.Sheet))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow),
                            contentAlignment = Alignment.Center,
                        ) {
                            EmptyState(
                                title = "还没有好友",
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                    }
                } else {
                    itemsIndexed(
                        items = sortedFriends,
                        key = { _, friend -> friend.id },
                    ) { index, friend ->
                        UserRow(
                            modifier = Modifier.animateItem(
                                placementSpec = Motion.place(),
                                fadeInSpec = tween(Motion.LIST_ENTER),
                                fadeOutSpec = tween(Motion.LIST_EXIT),
                            ),
                            user = friend,
                            alias = friendMeta.aliases[friend.id].orEmpty(),
                            pinned = friend.id in pinnedSet,
                            avatarModel = container.avatarCache.displayModel(friend.id, friend.avatar),
                            shape = groupedShape(index, sortedFriends.size),
                            showDivider = index < sortedFriends.lastIndex,
                            onClick = { metaTarget = friend },
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    PresenceDot(online = friend.online)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = friend.presenceText,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontSize = 12.sp,
                                            letterSpacing = 0.sp,
                                            fontWeight = FontWeight.Medium,
                                        ),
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

        // 撤回条：延迟到服务端提交前都可以点撤回，弹簧从底部浮上来
        AnimatedVisibility(
            visible = undoFriend != null,
            enter = slideInVertically(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
                initialOffsetY = { it },
            ) + fadeIn(tween(Motion.FAST)),
            exit = slideOutVertically(
                animationSpec = tween(Motion.EXIT),
                targetOffsetY = { it / 2 },
            ) + fadeOut(tween(Motion.FAST)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 20.dp, end = 20.dp, bottom = 18.dp + bottomBarInset()),
        ) {
            undoBannerFriend?.let { friend ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.inverseSurface)
                        .padding(start = 18.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "已删除「${friend.displayName}」",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "撤回",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = undoAccent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(Radius.Panel))
                            .pressFeedback(scale = 0.94f)
                            .clickable(enabled = undoFriend != null) { undoDelete() }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                    )
                }
            }
        }
    }

    // 备注、置顶与删除入口：点好友行弹出，改动即时生效并驱动列表重排
    metaTarget?.let { friend ->
        FriendMetaDialog(
            friend = friend,
            store = container.friendMetaStore,
            avatarModel = container.avatarCache.displayModel(friend.id, friend.avatar),
            onDismiss = { metaTarget = null },
            onOpenProfile = { metaTarget = null; onOpenProfile(friend.username) },
            onOpenChat = { metaTarget = null; onOpenChat(friend.username) },
            onDelete = {
                metaTarget = null
                deleteTarget = friend
            },
        )
    }

    deleteTarget?.let { friend ->
        DeleteFriendDialog(
            friend = friend,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                deleteFriend(friend)
            },
        )
    }
}

/** 同一组里的第 index 行（共 count 行）取外轮廓：首行圆上角、末行圆下角、中间直角拼成整块。 */
private fun groupedShape(index: Int, count: Int): Shape {
    val r = Radius.Sheet
    return when {
        count <= 1 -> RoundedCornerShape(r)
        index == 0 -> RoundedCornerShape(topStart = r, topEnd = r)
        index == count - 1 -> RoundedCornerShape(bottomStart = r, bottomEnd = r)
        else -> RoundedCornerShape(0.dp)
    }
}

/** Apple Inset Grouped 的行容器：整块底色 + 行内细分隔线 + 可选的即时按压反馈。 */
@Composable
private fun InsetGroupRow(
    shape: Shape,
    showDivider: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val interactive = if (onClick != null) {
        Modifier
            .pressFeedback(scale = 1f, dim = 0.055f, dimColor = MaterialTheme.colorScheme.onSurface)
            .clickable(onClick = onClick)
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .then(interactive)
            .drawBehind {
                if (showDivider) {
                    val stroke = 0.5.dp.toPx()
                    val y = size.height - stroke / 2f
                    drawLine(
                        color = dividerColor,
                        start = Offset(72.dp.toPx(), y),
                        end = Offset(size.width, y),
                        strokeWidth = stroke,
                    )
                }
            }
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** 好友 / 搜索结果行：分组底板里的单行，头像 + 名称 + 在线与正在听，整行可点。 */
@Composable
private fun UserRow(
    user: UserSummary,
    shape: Shape,
    showDivider: Boolean,
    modifier: Modifier = Modifier,
    alias: String = "",
    pinned: Boolean = false,
    /** 头像图片源：好友行走 AvatarCache 本地文件（秒开），不传退回远端 URL。 */
    avatarModel: Any? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit,
) {
    InsetGroupRow(
        modifier = modifier,
        shape = shape,
        showDivider = showDivider,
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
    ) {
        MiniAvatar(avatarModel ?: user.avatar, user.displayName, online = user.online)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pinned) {
                    Text(
                        text = "📌",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = alias.ifBlank { user.displayName },
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 21.sp),
                    fontWeight = if (user.online) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = buildString {
                    append("@").append(user.username)
                    if (alias.isNotBlank()) append(" · ").append(user.displayName)
                },
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    letterSpacing = 0.sp,
                    fontWeight = FontWeight.Normal,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 「正在听」单独一行：好友刚发的在听状态直接能看见，不用点进主页
            val listening = user.listeningText
            if (listening.isNotBlank()) {
                Text(
                    text = user.statusEmoji + listening,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.sp,
                        letterSpacing = 0.sp,
                        fontWeight = FontWeight.Medium,
                    ),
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

@Composable
private fun SectionTitle(text: String, count: Int? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 18.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.sp,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        count?.let {
            Spacer(Modifier.width(6.dp))
            Text(
                text = it.toString(),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.sp,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            )
        }
    }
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
private fun destructiveRed(): Color = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
    Color(0xFFFF453A)
} else {
    Color(0xFFFF3B30)
}

/**
 * Apple 风格居中弹窗：半透明遮罩 + 轻微缩放淡入 + 细描边材质面板；
 * 点遮罩关闭，面板自身吃掉点击不误关。
 */
@Composable
private fun AppleDialog(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        DialogImmersive()
        // 关闭系统自带的整窗变暗，让下面这层可随淡入动画变化的遮罩来控制观感
        val localView = LocalView.current
        SideEffect {
            var parent = localView.parent
            while (parent != null && parent !is DialogWindowProvider) parent = parent.parent
            (parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        }
        var appeared by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { appeared = true }
        val alpha by animateFloatAsState(
            targetValue = if (appeared) 1f else 0f,
            animationSpec = tween(Motion.FAST),
            label = "appleDialogAlpha",
        )
        val scale by animateFloatAsState(
            targetValue = if (appeared) 1f else 0.92f,
            animationSpec = spring(dampingRatio = 0.86f, stiffness = 440f),
            label = "appleDialogScale",
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
        ) {
            val maxDialogHeight = maxHeight
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.36f * alpha))
                    .pointerInput(onDismiss) {
                        detectTapGestures { onDismiss() }
                    },
            )
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp)
                    .widthIn(max = 320.dp)
                    .fillMaxWidth()
                    .heightIn(max = maxDialogHeight)
                    .graphicsLayer {
                        this.alpha = alpha
                        scaleX = scale
                        scaleY = scale
                    }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) awaitPointerEvent()
                        }
                    },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
                shadowElevation = 24.dp,
                border = BorderStroke(
                    width = 0.5.dp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                ),
            ) {
                Column(
                    modifier = modifier.verticalScroll(rememberScrollState()),
                    content = content,
                )
            }
        }
    }
}

/** 弹窗底部整行操作：按下即时泛色，文字居中。 */
@Composable
private fun AppleDialogButton(
    text: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Medium,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .pressFeedback(
                scale = 1f,
                dim = if (enabled) 0.055f else 0f,
                dimColor = MaterialTheme.colorScheme.onSurface,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontSize = 16.sp,
                fontWeight = fontWeight,
            ),
            color = if (enabled) color else color.copy(alpha = 0.4f),
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

/** 备注与置顶弹窗：改显示名 + 置顶开关，保存即回列表看新顺序；底部带删除好友入口。 */
@Composable
private fun FriendMetaDialog(
    friend: UserSummary,
    store: com.am.music.data.account.FriendMetaStore,
    avatarModel: Any? = null,
    onDismiss: () -> Unit,
    onOpenProfile: () -> Unit = {},
    onOpenChat: () -> Unit = {},
    onDelete: () -> Unit = {},
) {
    var alias by remember(friend.id) { mutableStateOf(store.aliasOf(friend.id)) }
    var pinned by remember(friend.id) { mutableStateOf(store.isPinned(friend.id)) }
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)

    AppleDialog(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MiniAvatar(avatarModel, friend.displayName, online = friend.online, size = 56.dp)
            Spacer(Modifier.height(10.dp))
            Text(
                text = friend.displayName,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "@${friend.username}",
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 13.sp,
                    letterSpacing = 0.sp,
                    fontWeight = FontWeight.Normal,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        Column(modifier = Modifier.padding(14.dp)) {
            OutlinedTextField(
                value = alias,
                onValueChange = { alias = it },
                singleLine = true,
                placeholder = {
                    Text(
                        "备注名（留空显示昵称）",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    )
                },
                shape = RoundedCornerShape(Radius.Panel),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    disabledBorderColor = Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    cursorColor = MaterialTheme.colorScheme.primary,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.Panel))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "置顶好友",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = pinned,
                    onCheckedChange = { pinned = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        checkedBorderColor = MaterialTheme.colorScheme.primary,
                        uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    ),
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        Row(modifier = Modifier.height(48.dp)) {
            AppleDialogButton(
                text = "看主页",
                color = MaterialTheme.colorScheme.primary,
                onClick = onOpenProfile,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .width(0.5.dp)
                    .fillMaxHeight()
                    .background(dividerColor),
            )
            AppleDialogButton(
                text = "发消息",
                color = MaterialTheme.colorScheme.primary,
                onClick = onOpenChat,
                modifier = Modifier.weight(1f),
            )
        }
        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        AppleDialogButton(
            text = "删除好友",
            color = destructiveRed(),
            onClick = onDelete,
        )
        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        Row(modifier = Modifier.height(48.dp)) {
            AppleDialogButton(
                text = "取消",
                color = MaterialTheme.colorScheme.primary,
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .width(0.5.dp)
                    .fillMaxHeight()
                    .background(dividerColor),
            )
            AppleDialogButton(
                text = "保存",
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                onClick = {
                    store.setAlias(friend.id, alias)
                    if (pinned != store.isPinned(friend.id)) store.togglePin(friend.id)
                    onDismiss()
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 删除好友确认：Apple 风格居中弹窗，红色破坏性操作，说明可 5 秒内撤回。 */
@Composable
private fun DeleteFriendDialog(
    friend: UserSummary,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    AppleDialog(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "删除好友？",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "将从好友列表中移除「${friend.displayName}」。\n删除后 5 秒内可撤回。",
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 19.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        AppleDialogButton(
            text = "删除好友",
            color = destructiveRed(),
            onClick = onConfirm,
        )
        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        AppleDialogButton(
            text = "取消",
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            onClick = onDismiss,
        )
    }
}

/** 头像：在线时外面套一圈主题色亮环，一眼分清谁能立刻约一起听。
 *  model 可以是远端 URL，也可以是本地缓存文件（好友头像走 AvatarCache，秒开零流量）。 */
@Composable
private fun MiniAvatar(
    model: Any?,
    name: String,
    online: Boolean = false,
    size: Dp = 46.dp,
) {
    val ringColor = if (online) MaterialTheme.colorScheme.primary else Color.Transparent
    val innerSize = size - 4.dp
    Box(
        modifier = Modifier
            .size(size)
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
                    .size(innerSize)
                    .clip(CircleShape),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(innerSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = name.firstOrNull()?.toString() ?: "?",
                    style = if (size > 50.dp) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}
