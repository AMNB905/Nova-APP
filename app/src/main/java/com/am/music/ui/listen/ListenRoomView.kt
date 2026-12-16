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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

// ── 房间 ────────────────────────────────────────────────────

@Composable
internal fun RoomView(
    container: AppContainer,
    room: ListenRoom,
    message: String?,
    onMessage: (String?) -> Unit,
    onLeave: () -> Unit,
    onInviteFriends: () -> Unit,
    onAddSong: () -> Unit,
    onOpenChat: () -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    val playback by container.playbackManager.state.collectAsStateWithLifecycle()
    val session by container.accountManager.session.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val aliases = rememberAliases(container)
    // 房主判定：本地登录账号就是房主时，亮出上一首/下一首切歌按钮
    val isHost = session?.id == room.hostUid
    // 队列展开：收起正在播放大卡和成员区，把整屏高度让给队列
    // （原来卡＋成员＋按钮吃掉大半屏，队列只剩三四行，翻着很难受）
    var queueExpanded by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
    ) {
        // ── 头部：房名 + 房主徽标；右侧复制码 / 退出 ──
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = room.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    if (isHost) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "房主",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "房间码 ${room.code} · ${room.members.size} 人正在听",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onOpenChat) {
                Text("聊天")
                if (room.chat.isNotEmpty()) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = room.chat.size.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton(onClick = { clipboard.setText(AnnotatedString(room.code)) }) { Text("复制码") }
            TextButton(onClick = onLeave) { Text("退出", color = MaterialTheme.colorScheme.error) }
        }

        // ── 正在播放大卡：大封面 + 状态 + 进度 + 控制条，一眼读全 ──
        AnimatedVisibility(
            visible = !queueExpanded,
            enter = fadeIn(tween(Motion.EXIT)) + expandVertically(tween(Motion.SWAP, easing = Motion.EmphasizedDecel)),
            exit = fadeOut(tween(Motion.FAST)) + shrinkVertically(tween(Motion.EXIT, easing = Motion.EmphasizedAccel)),
        ) {
        Column {
        val song = room.song
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
                .clip(RoundedCornerShape(Radius.Sheet))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.08f),
                    RoundedCornerShape(Radius.Sheet),
                )
                .padding(14.dp)
                .animateContentSize(animationSpec = Motion.settle()),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (song != null && song.artworkUri != null) {
                    AsyncImage(
                        model = song.artworkUri,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(76.dp)
                            .clip(RoundedCornerShape(Radius.Sheet)),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clip(RoundedCornerShape(Radius.Sheet))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    if (song == null) {
                        Text(
                            "还没有人在放歌",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "点下面的「加歌」开个头，加的第一首直接开播",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (room.playing) {
                                PlayingBars(MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = if (room.playing) "正在播放" else "已暂停",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (room.playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (room.queue.isNotEmpty()) {
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "队列 ${room.currentIndex + 1}/${room.queue.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = song.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = song.artist,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (song != null) {
                // 进度条：本地就是这首、而且真的在放，就用本机位置（更顺）；
                // 其余情况（本地还没对齐、被暂停、或这首本地根本没有）一律按房主进度外推，
                // 不然房间里会出现「一直在放、进度条却定住不动」。
                val localSong = playback.currentSong?.key == song.key
                val shownMs = if (localSong && playback.playWhenReady) {
                    playback.positionMs
                } else {
                    room.projectedPositionMs()
                }
                // 房间里的 song 是房主上行时那份元数据，很多曲目本来就带 0；
                // 本机播放器已经拿到真实长度时先用它兜底，别让总时长一直显示 0。
                val totalMs = song.durationMs.takeIf { it > 0L }
                    ?: playback.durationMs.takeIf { localSong && it > 0L }
                    ?: 0L
                val fraction = animateFloatAsState(
                    targetValue = if (totalMs > 0L) (shownMs.toFloat() / totalMs).coerceIn(0f, 1f) else 0f,
                    animationSpec = tween(Motion.ENTER),
                    label = "listenProgress",
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction.value)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = formatMs(shownMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = if (totalMs > 0L) "-${formatMs((totalMs - shownMs).coerceAtLeast(0))}" else formatMs(0L),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // 播放控制：上一首/下一首只有房主能按——切歌推给服务端，全员跟跳；
                // 中间大按钮：本机在放房间的歌时是播放/暂停，不在时按一下加入当前歌
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isHost) {
                        val prevIndex = (room.currentIndex - 1).takeIf { it >= 0 && room.queue.isNotEmpty() }
                        MotionIconButton(
                            onClick = {
                                prevIndex?.let { idx ->
                                    // 先切标题/进度再打接口：点下去立刻有反应
                                    container.accountManager.optimisticSkip(room.code, idx)
                                    // 本机播放器一起换：房主的界面就是权威，
                                    // 只改房间不动播放器会让下一轮 push 把全房推回上一首
                                    container.playbackManager.playContext(room.queue, idx)
                                    scope.launch {
                                        runCatching { container.accountManager.listenSkip(room.code, idx) }
                                        container.listenSync.pokeNow()
                                    }
                                }
                            },
                            enabled = prevIndex != null,
                        ) {
                            Icon(
                                imageVector = Icons.Default.SkipPrevious,
                                contentDescription = "上一首",
                                tint = if (prevIndex != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                            )
                        }
                        Spacer(Modifier.width(24.dp))
                    }
                    val playingRoomSong = playback.currentSong?.key == song.key
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(
                                if (playingRoomSong) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                            )
                            .pressFeedback(scale = 0.92f, dim = 0.06f)
                            .clickable {
                                if (container.accountManager.session.value == null) {
                                    onMessage("登录后才能播放歌曲")
                                } else if (isHost) {
                                    // 房主：在放房间这首就是播放/暂停（上行会把全房对齐），
                                    // 不在放就先本地接上当前歌
                                    if (playingRoomSong) {
                                        container.playbackManager.togglePlayPause()
                                    } else {
                                        container.listenSync.joinCurrent()
                                    }
                                } else {
                                    // 成员：播放权在房主，这个键只做「立刻对齐到房主进度」，
                                    // 不提供暂停——暂停会让本地脱离房间，正是「切歌不跟」的老毛病
                                    container.listenSync.joinCurrent()
                                    onMessage("已对齐房主进度")
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isHost) {
                            Icon(
                                imageVector = if (playingRoomSong && playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (playingRoomSong && playback.isPlaying) "暂停" else "播放",
                                tint = if (playingRoomSong) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(26.dp),
                            )
                        } else {
                            // 成员看到的是「对齐」而不是「播放/暂停」：按钮不会骗人
                            Icon(
                                imageVector = Icons.Default.Sync,
                                contentDescription = "对齐房主进度",
                                tint = if (playingRoomSong) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    if (isHost) {
                        Spacer(Modifier.width(24.dp))
                        val nextIndex = (room.currentIndex + 1).takeIf { it < room.queue.size }
                        MotionIconButton(
                            onClick = {
                                nextIndex?.let { idx ->
                                    container.accountManager.optimisticSkip(room.code, idx)
                                    // 本机播放器一起换：房主的界面就是权威，
                                    // 只改房间不动播放器会让下一轮 push 把全房推回上一首
                                    container.playbackManager.playContext(room.queue, idx)
                                    scope.launch {
                                        runCatching { container.accountManager.listenSkip(room.code, idx) }
                                        container.listenSync.pokeNow()
                                    }
                                }
                            },
                            enabled = nextIndex != null,
                        ) {
                            Icon(
                                imageVector = Icons.Default.SkipNext,
                                contentDescription = "下一首",
                                tint = if (nextIndex != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                            )
                        }
                    }
                }
            }
        }

        // ── 成员与跟听 ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "在房间的人（${room.members.size}）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (isHost) "你是房主，切歌和排序都由你定" else "房主切歌，你只会跟听，想加歌点下面「加歌」",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            // 0.7.76：跟听不再是开关——所有人都跟房主（进度差 10 秒内算同步），
            // 这里只留一个状态标，不再有「强制/不强制」两套口径。
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Sync,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = if (isHost) "全场跟你" else "跟随房主",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 8.dp),
        ) {
            itemsIndexed(room.members, key = { _, it -> it.id }) { _, member ->
                MemberChip(
                    member = member,
                    isHost = member.id == room.hostUid,
                    displayName = aliases.nameOf(member.id, member.displayName, member.username),
                    onClick = { if (member.username.isNotBlank()) onOpenProfile(member.username) },
                )
            }
        }

        // ── 本房统计（0.7.77）：累计时长/切歌次数 + 热门排行，只有真有过记录才显示 ──
        if (room.stats.hasAny) {
            ListenStatsCard(
                stats = room.stats,
                modifier = Modifier.padding(top = 12.dp),
            )
        }

        message?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }

        }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TextButton(onClick = onInviteFriends) {
                Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("邀请好友")
            }
            TextButton(onClick = onAddSong) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("加歌")
            }
        }

        QueueSection(
            container = container,
            room = room,
            isHost = isHost,
            onMessage = onMessage,
            onAddSong = onAddSong,
            expanded = queueExpanded,
            onToggleExpand = { queueExpanded = !queueExpanded },
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.height(bottomBarInset() + 24.dp))
    }
}

/** 「正在播放」小均衡器：三根跳动的竖条，一眼看出歌在走。 */
