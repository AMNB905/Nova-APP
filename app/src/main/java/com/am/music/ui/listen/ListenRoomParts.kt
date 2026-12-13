package com.am.music.ui.listen

import com.am.music.ui.theme.Radius
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.am.music.AppContainer
import com.am.music.data.account.AccountException
import com.am.music.data.account.ListenRoom
import com.am.music.data.account.ListenRoomStats
import com.am.music.data.account.UserSummary
import com.am.music.ui.components.EmptyState
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.keyedRows
import com.am.music.ui.social.nameOf
import com.am.music.ui.social.rememberAliases
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressFeedback
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
internal fun PlayingBars(color: Color) {
    val transition = rememberInfiniteTransition(label = "listenEq")
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        repeat(3) { i ->
            val h by transition.animateFloat(
                initialValue = 3f,
                targetValue = 11f,
                animationSpec = infiniteRepeatable(
                    tween(durationMillis = 380, delayMillis = i * 130, easing = LinearEasing),
                    RepeatMode.Reverse,
                ),
                label = "listenEqBar$i",
            )
            Box(
                modifier = Modifier
                    .size(3.dp, h.dp)
                    .clip(RoundedCornerShape(Radius.Control))
                    .background(color),
            )
        }
    }
}

@Composable
internal fun MemberChip(
    member: UserSummary,
    isHost: Boolean,
    displayName: String,
    onClick: () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(22.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (member.avatar.isNotBlank()) {
                    AsyncImage(
                        model = member.avatar,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                    )
                } else {
                    Text(displayName.firstOrNull()?.toString() ?: "?", style = MaterialTheme.typography.labelSmall)
                }
            }
            // 在线点在头像右下角：灰=离线，绿=在线（30 秒内有心跳）
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (member.online) OnlineDot else MaterialTheme.colorScheme.outline)
                    .border(1.5.dp, MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
            )
        }
        Spacer(Modifier.width(6.dp))
        Column {
            Text(
                text = displayName + if (isHost) "·房主" else "",
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
            )
            if (member.listenSeconds > 0) {
                Text(
                    text = "听了 " + formatListenSeconds(member.listenSeconds),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 在线点颜色：深色/浅色主题下都能看清的一档绿。 */
private val OnlineDot = Color(0xFF3DDC84)
/** 成员听歌时长：不足一分钟显示秒，超过显示「X 分」。 */
internal fun formatListenSeconds(seconds: Int): String {
    if (seconds <= 0) return "0秒"
    if (seconds < 60) return seconds.toString() + "秒"
    val minutes = seconds / 60
    if (minutes < 60) return minutes.toString() + "分"
    return (minutes / 60).toString() + "小时" + (minutes % 60).toString() + "分"
}

/** 队列：房主可点播 / 拖动排序；所有人可加歌、可移除「不是当前这首」的歌。 */
@Composable
internal fun QueueSection(
    container: AppContainer,
    room: ListenRoom,
    isHost: Boolean,
    onMessage: (String?) -> Unit,
    onAddSong: () -> Unit,
    /** 队列已展开成全屏：上面那张大卡已经收起，标题右侧的箭头变成「收起」。 */
    expanded: Boolean = false,
    onToggleExpand: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    // 本地队列镜像：拖动期间不让轮询刷新打断手感；拖完推服务端，新一轮房间数据回来再对齐
    var localQueue by remember { mutableStateOf(room.queue) }
    var dragging by remember { mutableStateOf(false) }
    // 松手后、服务端确认前，轮询可能先拿回旧顺序：这段时间不拿旧快照盖掉刚拖好的顺序。
    var pendingOrder by remember { mutableStateOf<List<String>?>(null) }
    // 队列变了就同步本地镜像：不只认 revision——服务端的加歌/删歌不会每次都翻 revision，
    // 只盯 revision 会出现「房间队列已经变了，页面还停在旧列表」。
    // 拖动途中不接刷新，免得手指还按着行就跳走；松手推完服务端那一轮自然会对齐。
    LaunchedEffect(room.revision, room.code, room.queue) {
        if (dragging) return@LaunchedEffect
        val pending = pendingOrder
        when {
            pending == null -> if (localQueue != room.queue) localQueue = room.queue
            // 服务端已经按新顺序回来了：收掉挂起标记，跟权威队列对齐
            room.queue.map { it.key } == pending -> {
                pendingOrder = null
                if (localQueue != room.queue) localQueue = room.queue
            }
            // 还是旧顺序：保留本地新顺序，等重排请求的结果
        }
    }

    val lazyListState = rememberLazyListState()
    val reorderableState = rememberReorderableLazyListState(lazyListState) { from, to ->
        localQueue = localQueue.toMutableList().apply {
            add(to.index, removeAt(from.index))
        }
    }

    // 松手提交一次。用拖动手柄的 onDragStopped 触发，比盯 isDragging 翻转可靠：
    // 行被挪走后那个 LaunchedEffect 不一定还有机会跑完，表现就是「拖了但没生效」。
    fun commitReorder() {
        dragging = false
        if (!isHost) return
        val reordered = localQueue
        // 没真的挪动（只是按了一下手柄）就别打接口
        if (reordered.map { it.key } == room.queue.map { it.key }) return
        pendingOrder = reordered.map { it.key }
        // 请求落地前先按住本地顺序，别被轮询拿回来的旧快照盖回去
        container.listenSync.holdLocalQueue()
        // 本地先落顺序：下一首、播完接歌立刻按新顺序走，不用干等服务端一轮
        val currentKey = container.playbackManager.state.value.currentSong?.key
        val currentAt = reordered.indexOfFirst { it.key == currentKey }.takeIf { it >= 0 }
            ?: reordered.indexOfFirst { it.key == room.currentSong?.key }
        if (currentAt >= 0) container.playbackManager.syncQueue(reordered, currentAt)
        scope.launch {
            val result = runCatching {
                // 服务端 songKey 是「id|source」；Song.key 是「source:id」，
                // 不能再拿 key 拼，否则每次拖动都会被服务端判定为队列不一致。
                container.accountManager.listenReorder(
                    room.code,
                    reordered.map { it.id + "|" + (it.platform?.key ?: "local") },
                )
            }
            if (result.isFailure) {
                // 服务端没接受：撤回本地顺序，回到权威队列
                container.accountManager.listenRoom.value?.queue?.let { localQueue = it }
            }
            // 成功时 AccountManager 已经把权威房间写回来了；统一收掉挂起标记，
            // 让上面的 LaunchedEffect 以服务端队列为准（顺序一致时是空操作）。
            pendingOrder = null
            container.listenSync.releaseLocalQueue()
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "队列（${localQueue.size}）",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        if (onToggleExpand != null) {
            // 队列想让出多少高度都给得出来：收起上面的正在播放卡，队列就能占满整屏
            MotionIconButton(onClick = onToggleExpand, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                    contentDescription = if (expanded) "收起队列" else "展开队列",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        TextButton(onClick = onAddSong) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("加歌")
        }
    }

    if (localQueue.isEmpty()) {
        EmptyState(
            title = "还没有歌",
            subtitle = "任何人都可以加歌，加完自动排在队尾",
            modifier = Modifier.fillMaxWidth(),
        )
        return
    }

    LazyColumn(
        state = lazyListState,
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(bottom = bottomBarInset()),
    ) {
        val rows = localQueue.keyedRows { it.key }
        itemsIndexed(rows, key = { _, row -> row.first }) { index, row ->
            val song = row.second
            ReorderableItem(
                reorderableState,
                key = song.key,
                modifier = Modifier.animateItem(
                    placementSpec = Motion.place(),
                    fadeInSpec = tween(Motion.LIST_ENTER, easing = Motion.EmphasizedDecel),
                    fadeOutSpec = tween(Motion.LIST_EXIT, easing = Motion.EmphasizedAccel),
                ),
            ) { isDragging ->
                val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                val isCurrent = room.currentSong?.key == song.key
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.Card))
                        .background(
                            when {
                                isDragging -> MaterialTheme.colorScheme.surfaceVariant
                                isCurrent -> MaterialTheme.colorScheme.surfaceContainerHigh
                                else -> Color.Transparent
                            },
                        )
                        .pressFeedback(scale = 1f, dim = 0.05f)
                        .clickable {
                            // 切歌是房主的活。以前任何人都能点一行就把全房跳走，
                            // 手滑/拖动脱手都会「歌自己乱跳」，这里收回权限。
                            if (!isHost) {
                                onMessage("房主才能切歌，你可以「加歌」到队列")
                            } else if (container.accountManager.session.value == null) {
                                onMessage("登录后才能播放歌曲")
                            } else {
                                val target = room.queue.indexOfFirst { it.key == song.key }
                                    .takeIf { it >= 0 } ?: index
                                container.accountManager.optimisticSkip(room.code, target)
                                container.playbackManager.playContext(room.queue, target)
                                scope.launch {
                                    runCatching { container.accountManager.listenSkip(room.code, target) }
                                    container.listenSync.pokeNow()
                                }
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (song.artworkUri != null) {
                        AsyncImage(
                            model = song.artworkUri,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(Radius.Card)),
                        )
                    } else {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(20.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = song.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isCurrent && room.playing) {
                                PlayingBars(MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(5.dp))
                            }
                            Text(
                                text = song.artist,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                    val serverIndex = room.queue.indexOfFirst { it.key == song.key }
                    MotionIconButton(
                        onClick = {
                            // 下标一定按服务端队列算：本地镜像拖动后行号已经和服务端错位了，
                            // 拿本地 index 删会删掉别人的歌。当前这首只有房主能删（删了全房要跟着跳）。
                            if (serverIndex < 0) {
                                onMessage("队列已经变了，刷新后再试")
                            } else if (isCurrent && !isHost) {
                                onMessage("正在放的这首只有房主能移除")
                            } else {
                                // 先从本地队列镜像里撤掉这一行（动画立刻反应），失败再放回
                                val previous = localQueue
                                localQueue = localQueue.filterNot { it.key == song.key }
                                scope.launch {
                                    container.accountManager.listenRemoveSong(room.code, serverIndex)
                                        .onFailure {
                                            localQueue = previous
                                            onMessage((it as? AccountException)?.message ?: "移除失败")
                                        }
                                    container.listenSync.pokeNow()
                                }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "从队列移除",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (isHost) {
                        Icon(
                            imageVector = Icons.Default.DragHandle,
                            contentDescription = "拖动排序",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .size(22.dp)
                                .draggableHandle(
                                    interactionSource = interactionSource,
                                    onDragStarted = { dragging = true },
                                    onDragStopped = { commitReorder() },
                                ),
                        )
                    }
                }
            }
        }
    }
}

/** 房间统计卡：累计收听时长、切歌次数与前几名热门曲目。 */
@Composable
internal fun ListenStatsCard(stats: ListenRoomStats, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.Sheet))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outline.copy(alpha = 0.08f),
                RoundedCornerShape(Radius.Sheet),
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Insights,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "本房统计",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column {
                Text(
                    text = stats.totalDurationText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "累计收听",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column {
                Text(
                    text = stats.totalCount.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "切歌次数",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (stats.rank.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            stats.rank.take(3).forEachIndexed { index, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = (index + 1).toString(),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (index == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(18.dp),
                    )
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = item.playCount.toString() + " 次",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
