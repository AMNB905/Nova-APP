package com.am.music.ui.social
import com.am.music.ui.theme.Radius

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.am.music.AppContainer
import com.am.music.data.account.AccountException
import com.am.music.data.account.PublicHistoryItem
import com.am.music.data.account.PublicProfile
import com.am.music.data.account.UserStats
import com.am.music.data.account.formatLastSeen
import com.am.music.data.account.toPlayableSong
import com.am.music.ui.components.FadingImage
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.Motion
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 他人主页（0.7.35）。
 *
 * 数据全部来自账户服务的老数据：public-profile（banner / 统计 / 公开歌单 / 访客）+
 * profile-stats-public（徽章 / 常听）+ history-public（最近在听，受对方开关约束）。
 * 进页即记一次访客（visit），已登录可点赞 / 加好友 / 发私聊。
 */
@Composable
fun UserProfileScreen(
    container: AppContainer,
    username: String,
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var profile by remember(username) { mutableStateOf<PublicProfile?>(null) }
    var stats by remember(username) { mutableStateOf<UserStats?>(null) }
    var history by remember(username) { mutableStateOf<List<PublicHistoryItem>>(emptyList()) }
    var loading by remember(username) { mutableStateOf(true) }
    var message by remember(username) { mutableStateOf<String?>(null) }
    var liked by remember(username) { mutableStateOf(false) }
    var likeCount by remember(username) { mutableStateOf(0) }
    var friendStatus by remember(username) { mutableStateOf("none") }
    var busy by remember(username) { mutableStateOf(false) }

    val loggedIn = container.accountManager.isLoggedIn

    LaunchedEffect(username) {
        loading = true
        container.accountManager.publicProfile(username)
            .onSuccess {
                profile = it
                liked = it.isLiked
                likeCount = it.likesCount
                friendStatus = it.friendStatus
                // 头像只在进主页时刷新一次并落盘：好友列表之后复用本地缓存，不再反复拉
                scope.launch { container.avatarCache.refresh(it.id, it.avatar) }
            }
            .onFailure { message = (it as? AccountException)?.message ?: "主页加载失败" }
        container.accountManager.profileStatsOf(username).onSuccess {
            stats = it
            message = null
        }
        container.accountManager.publicHistoryOf(username).onSuccess { history = it }
        // 记访客（未登录也算游客，服务端去重同一访客）
        container.accountManager.visitProfile(username)
        loading = false
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        // 顶部条：悬浮在 banner 上（有 banner 时白字）
        val hasBanner = (profile?.banner ?: "").isNotBlank()
        Box(modifier = Modifier.fillMaxWidth()) {
            if (hasBanner) {
                FadingImage(
                    model = profile!!.banner,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp),
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.15f),
                                0.55f to Color.Black.copy(alpha = 0.25f),
                                1f to MaterialTheme.colorScheme.background,
                            ),
                        ),
                )
            } else {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                    MaterialTheme.colorScheme.background,
                                ),
                            ),
                        ),
                )
            }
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
                        tint = if (hasBanner) Color.White else MaterialTheme.colorScheme.onSurface,
                    )
                }
                Spacer(Modifier.weight(1f))
            }
        }

        val p = profile
        if (p == null) {
            Text(
                text = if (loading) "正在加载主页…" else (message ?: "找不到这个用户"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            )
            return@Column
        }

        // 主页浮现：数据落位后整块从下方 40px 轻推上来并淡入，与导航转场同一手感。
        // remember(p.username)：切到另一个人的主页时重新播一次。
        val appear = remember(p.username) { Animatable(0f) }
        LaunchedEffect(appear) {
            appear.animateTo(1f, tween(Motion.ENTER, easing = Motion.EmphasizedDecel))
        }

        Column(
            Modifier
                .padding(horizontal = 24.dp)
                .graphicsLayer {
                    alpha = appear.value
                    translationY = (1f - appear.value) * 40.dp.toPx()
                },
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Avatar(p.avatar, p.displayName, 72.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = p.displayName,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "@${p.username}" + if (p.online) "  ·  在线" else "  ·  " + formatLastSeen(p.lastActiveAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (p.bio.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = p.bio,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 正在听
            val nowPlaying = p.statusSong
            if (nowPlaying != null) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.Card))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.07f))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (nowPlaying.coverUrl != null) {
                        FadingImage(
                            model = nowPlaying.coverUrl,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(Radius.Thumb)),
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "正在听  ${nowPlaying.title}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = nowPlaying.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 统计：播放 / 时长 / 歌曲 / 好友 / 访客 / 赞
            val listen = stats?.listen
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                MiniStat("播放", listen?.playCount?.toString() ?: p.listenPlayCount.toString())
                MiniStat("时长", formatHours(listen?.listenSec ?: p.listenSec))
                MiniStat("歌曲", listen?.totalSongs?.toString() ?: p.listenSongs.toString())
                MiniStat("好友", (stats?.counts?.friendsCount ?: p.friendsCount).toString())
                MiniStat("访客", (stats?.counts?.visits ?: p.visitsCount).toString())
                MiniStat("赞", likeCount.toString())
            }

            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (friendStatus == "friends") {
                    FilledTonalButton(onClick = { onOpenChat(p.username) }) { Text("发消息") }
                } else if (friendStatus == "pending_out") {
                    FilledTonalButton(onClick = {}, enabled = false) { Text("已申请") }
                } else {
                    Button(
                        onClick = {
                            if (!loggedIn) { message = "登录后才能加好友"; return@Button }
                            scope.launch {
                                busy = true
                                container.accountManager.requestFriend(p.username)
                                    .onSuccess { friendStatus = it; message = if (it == "friends") "已互为好友" else "好友申请已发送" }
                                    .onFailure { message = (it as? AccountException)?.message ?: "操作失败" }
                                busy = false
                            }
                        },
                        enabled = !busy,
                    ) { Text(if (busy) "处理中…" else "加好友") }
                }
                FilledTonalButton(
                    onClick = {
                        if (!loggedIn) { message = "登录后才能点赞"; return@FilledTonalButton }
                        scope.launch {
                            container.accountManager.likeProfile(p.username)
                                .onSuccess { (nowLiked, total) -> liked = nowLiked; likeCount = total }
                                .onFailure { message = (it as? AccountException)?.message ?: "操作失败" }
                        }
                    },
                ) {
                    Icon(
                        imageVector = if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (liked) "已赞" else "点赞")
                }
            }

            AnimatedVisibility(
                visible = message != null,
                enter = expandVertically(
                    animationSpec = spring(dampingRatio = 0.9f, stiffness = 380f), expandFrom = Alignment.Top,
                ) + fadeIn(tween(Motion.EXIT)),
                exit = shrinkVertically(animationSpec = tween(Motion.EXIT), shrinkTowards = Alignment.Top) +
                    fadeOut(tween(Motion.FAST)),
            ) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = message.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            Spacer(Modifier.height(12.dp))

            // 徽章
            val st = stats
            if (st == null || !st.historyPublic || st.listen == null) {
                Text(
                    text = "对方未公开听歌成就",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = "听歌成就  ·  已解锁 ${st.unlockedCount}/${st.badges.size}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(8.dp))
                for (row in st.badges.chunked(4)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (badge in row) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(Radius.Card))
                                    .background(
                                        if (badge.unlocked) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f),
                                    )
                                    .padding(vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(text = badge.emoji, fontSize = 20.sp)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = badge.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (badge.unlocked) MaterialTheme.colorScheme.onSurface
                                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                )
                            }
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                if (st.topArtists.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "常听歌手",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = st.topArtists.take(3).joinToString(" · ") { it.artist },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            // 公开歌单
            if (p.publicPlaylists.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "公开歌单",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                p.publicPlaylists.take(6).forEach { list ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (list.cover.isNotBlank()) {
                            FadingImage(
                                model = list.cover,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(Radius.Card)),
                            )
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(
                            text = list.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${list.songCount} 首",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 最近在听（受对方开关约束）
            if (history.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "最近在听",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                val songs = history.mapNotNull { it.toPlayableSong() }
                history.take(5).forEach { item ->
                    val index = songs.indexOfFirst { it.id == item.id && it.platform?.key == item.source }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Radius.Card))
                            .clickable(enabled = index >= 0) {
                                if (index >= 0) container.playbackManager.playContext(songs, index)
                            }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.cover.isNotBlank()) {
                            FadingImage(
                                model = item.cover,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(Radius.Thumb)),
                            )
                            Spacer(Modifier.width(10.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = item.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            // 访客墙
            if (p.visitors.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "最近访客",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    p.visitors.take(6).forEach { v ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Avatar(v.visitorAvatar, v.visitorName, 40.dp)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = v.visitorName.take(4),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = "加入于 " + formatJoinDate(p.createdAt),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(bottomBarInset() + 24.dp))
    }
}

@Composable
private fun MiniStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Avatar(url: String, name: String, size: androidx.compose.ui.unit.Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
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

private fun formatHours(sec: Long): String {
    if (sec <= 0) return "0"
    val hours = sec / 3600.0
    return if (hours >= 1) String.format(Locale.US, "%.0f", hours) + "h" else "${sec / 60}m"
}

private fun formatJoinDate(iso: String): String = runCatching {
    val ts = java.time.OffsetDateTime.parse(iso.replace(" ", "T")).toInstant().toEpochMilli()
    SimpleDateFormat("yyyy 年 M 月", Locale.CHINA).format(Date(ts))
}.getOrDefault("—")
