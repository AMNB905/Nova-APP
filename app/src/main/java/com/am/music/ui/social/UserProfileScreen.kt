package com.am.music.ui.social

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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.data.account.AccountException
import com.am.music.data.account.PublicHistoryItem
import com.am.music.data.account.PublicPlaylistBrief
import com.am.music.data.account.PublicProfile
import com.am.music.data.account.UserStats
import com.am.music.data.account.accountUserProfile
import com.am.music.data.account.withAccountIdentity
import com.am.music.data.account.formatLastSeen
import com.am.music.data.account.toPlayableSong
import com.am.music.data.model.Song
import com.am.music.ui.account.AchievementSection
import com.am.music.ui.components.BannerBackdrop
import com.am.music.ui.components.FadingImage
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.Layout
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 个人主页（0.7.80 版式重做）。
 *
 * 同一个页面既是「我的账户」，也是别人看到的「对外主页」，所以版式只有一套：
 * 封面 → 头像与名字（压在封面上）→ 简介 → 正在听 → 统计条 → 社交按钮 →
 * 听歌成就 → 公开歌单 → 最近在听 → 最近访客 → 加入时间；自己看时底部接账户设置。
 *
 * 数据全部来自账户服务：public-profile（封面 / 统计 / 公开歌单 / 访客）+
 * profile-stats-public（徽章 / 常听）+ history-public（最近在听，受对方开关约束）。
 * 进页即记一次访客（visit），已登录可点赞 / 加好友 / 发私聊。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserProfileScreen(
    container: AppContainer,
    username: String,
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val aliases = rememberAliases(container)
    // 持续观察登录会话：在「主页设置」里改签名/封面/头像后，返回自己主页立即生效
    val session by container.accountManager.session.collectAsStateWithLifecycle()
    val isSelf = session?.username?.equals(username, ignoreCase = true) == true
    // 秒开：先用本地快照铺满首帧；自己的主页还能拿登录资料兜底（第一次进也不等接口）。
    val initialProfile = remember(username) {
        val self = session?.takeIf { it.username.equals(username, ignoreCase = true) }
        val snapshot = container.profileSnapshot.load(username)
        when {
            // 自己的主页：快照给统计，昵称/头像/简介用最新的登录资料
            self != null && snapshot != null -> snapshot.withAccountIdentity(self)
            self != null -> accountUserProfile(self)
            else -> snapshot
        }
    }
    var profile by remember(username) { mutableStateOf(initialProfile) }
    var stats by remember(username) { mutableStateOf<UserStats?>(null) }
    // 先摆上次拉到的「最近在听」：进页面就有 40 张封面，网络回来再覆盖
    var history by remember(username) { mutableStateOf(container.historySnapshot.load(username)) }
    var loading by remember(username) { mutableStateOf(initialProfile == null) }
    var message by remember(username) { mutableStateOf<String?>(null) }
    var liked by remember(username) { mutableStateOf(initialProfile?.isLiked ?: false) }
    var likeCount by remember(username) { mutableStateOf(initialProfile?.likesCount ?: 0) }
    var friendStatus by remember(username) { mutableStateOf(initialProfile?.friendStatus ?: "none") }
    var busy by remember(username) { mutableStateOf(false) }

    // 公开歌单：点开看曲目，也能整份克隆到本地（0.7.81）
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var openedPlaylist by remember(username) { mutableStateOf<PublicPlaylistBrief?>(null) }
    var openedSongs by remember(username) { mutableStateOf<List<Song>?>(null) }
    var opening by remember(username) { mutableStateOf(false) }
    var clonedNotice by remember(username) { mutableStateOf<String?>(null) }

    val loggedIn = session != null
    // 封面墙要标出「正在播放」的那张；只订阅换歌，不被 500ms 进度更新带着重组
    val currentSong by container.playbackManager.currentSong.collectAsStateWithLifecycle()

    LaunchedEffect(username) {
        loading = profile == null
        container.accountManager.publicProfile(username)
            .onSuccess {
                profile = it
                liked = it.isLiked
                likeCount = it.likesCount
                friendStatus = it.friendStatus
                // 落一份快照：下次进这个主页首帧就有内容，不用再等接口
                container.profileSnapshot.save(username, it)
                // 头像按 URL 校验刷新并落盘：好友列表/账户页之后复用本地文件
                scope.launch { container.avatarCache.refresh(it.id, it.avatar) }
            }
            .onFailure { message = (it as? AccountException)?.message ?: "主页加载失败" }
        container.accountManager.profileStatsOf(username).onSuccess {
            stats = it
            message = null
        }
        container.accountManager.publicHistoryOf(username).onSuccess {
            history = it
            // 落一份快照：下次进这个主页，封面墙不用等接口
            container.historySnapshot.save(username, it)
        }
        // 记访客（未登录也算游客，服务端去重同一访客）
        container.accountManager.visitProfile(username)
        loading = false
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        val p = (profile ?: session?.takeIf { isSelf }?.let { accountUserProfile(it) })?.let { base ->
            session?.takeIf { isSelf }?.let { base.withAccountIdentity(it) } ?: base
        }
        // 备注优先（和好友页同一份本地备注），头像首字母也跟着用
        val shownName = aliases.nameOf(p?.id.orEmpty(), p?.displayName.orEmpty(), username)

        ProfileHeader(
            profile = p,
            shownName = shownName,
            avatar = p?.let { container.avatarCache.localFile(it.id) ?: it.avatar },
            onBack = onBack,
        )

        if (p == null) {
            Text(
                text = if (loading) "正在加载主页…" else (message ?: "找不到这个用户"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Layout.Gutter, vertical = 20.dp),
            )
            return@Column
        }

        // 主页浮现：数据落位后整块从下方 40px 轻推上来并淡入，与导航转场同一手感。
        // 本地快照直接铺满时不播「浮现」，首帧就是最终样式（秒开）。
        val appear = remember(p.username) { Animatable(if (initialProfile != null) 1f else 0f) }
        LaunchedEffect(appear) {
            if (appear.value < 1f) {
                appear.animateTo(1f, tween(Motion.ENTER, easing = Motion.EmphasizedDecel))
            }
        }

        Column(
            Modifier
                .padding(horizontal = Layout.Gutter)
                .graphicsLayer {
                    alpha = appear.value
                    translationY = (1f - appear.value) * 40.dp.toPx()
                },
        ) {
            // 简介
            if (p.bio.isNotBlank()) {
                Text(
                    text = p.bio,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                )
            }

            // 正在听
            val nowPlaying = p.statusSong
            if (nowPlaying != null) {
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.Card))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.07f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (nowPlaying.coverUrl != null) {
                        FadingImage(
                            model = nowPlaying.coverUrl,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(Radius.Thumb)),
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "正在听",
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.6.sp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(1.dp))
                        Text(
                            text = nowPlaying.title,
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
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // 统计条
            Spacer(Modifier.height(18.dp))
            val listen = stats?.listen
            ProfileStatStrip(
                items = listOf(
                    "播放" to (listen?.playCount?.toString() ?: p.listenPlayCount.toString()),
                    "时长" to formatHours(listen?.listenSec ?: p.listenSec),
                    "歌曲" to (listen?.totalSongs?.toString() ?: p.listenSongs.toString()),
                    "好友" to (stats?.counts?.friendsCount ?: p.friendsCount).toString(),
                    "访客" to (stats?.counts?.visits ?: p.visitsCount).toString(),
                    "赞" to likeCount.toString(),
                ),
            )

            // 社交按钮：自己的主页没有「加好友」这回事
            if (!isSelf) {
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (friendStatus) {
                        "friends" -> FilledTonalButton(
                            onClick = { onOpenChat(p.username) },
                            modifier = Modifier.weight(1f),
                        ) { Text("发消息") }

                        "pending_out" -> FilledTonalButton(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.weight(1f),
                        ) { Text("已申请") }

                        else -> Button(
                            onClick = {
                                if (!loggedIn) { message = "登录后才能加好友"; return@Button }
                                // 先亮成「已申请」再打接口：请求成功才变状态会让人觉得没点上
                                val previous = friendStatus
                                friendStatus = "pending_out"
                                scope.launch {
                                    container.accountManager.requestFriend(p.username)
                                        .onSuccess { friendStatus = it; message = if (it == "friends") "已互为好友" else "好友申请已发送" }
                                        .onFailure {
                                            friendStatus = previous
                                            message = (it as? AccountException)?.message ?: "操作失败"
                                        }
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                        ) { Text(if (busy) "处理中…" else "加好友") }
                    }

                    FilledTonalButton(
                        onClick = {
                            if (!loggedIn) { message = "登录后才能点赞"; return@FilledTonalButton }
                            // 点赞先翻面：图标和数字立刻动，失败再退回去
                            val previousLiked = liked
                            val previousCount = likeCount
                            liked = !previousLiked
                            likeCount = (previousCount + if (previousLiked) -1 else 1).coerceAtLeast(0)
                            scope.launch {
                                container.accountManager.likeProfile(p.username)
                                    .onSuccess { (nowLiked, total) -> liked = nowLiked; likeCount = total }
                                    .onFailure {
                                        liked = previousLiked
                                        likeCount = previousCount
                                        message = (it as? AccountException)?.message ?: "操作失败"
                                    }
                            }
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (liked) "已赞 $likeCount" else "点赞 $likeCount")
                    }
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
                Spacer(Modifier.height(8.dp))
                Text(
                    text = message.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            // 听歌成就：自己的走完整版（本地快照 + 公开开关），别人的用公开数据只读
            Spacer(Modifier.height(ProfileSpace.Section))
            val st = stats
            if (isSelf) {
                AchievementSection(container = container, showOverview = false)
            } else if (st == null) {
                ProfileSection(title = "听歌成就") {
                    Text(
                        text = "正在加载…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (!st.historyPublic || st.listen == null) {
                ProfileSection(title = "听歌成就") {
                    Text(
                        text = "对方没有公开听歌成就",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                AchievementSection(
                    container = container,
                    external = st,
                    showVisibilitySwitch = false,
                    showOverview = false,
                )
            }

            // 公开歌单
            if (p.publicPlaylists.isNotEmpty()) {
                Spacer(Modifier.height(ProfileSpace.Section))
                ProfileSection(title = "公开歌单", trailing = "${p.publicPlaylists.size} 个") {
                    ProfileCard {
                        p.publicPlaylists.take(6).forEachIndexed { index, list ->
                            if (index > 0) ProfileDivider()
                            ProfileRow(
                                title = list.name,
                                cover = list.cover.takeIf { it.isNotBlank() },
                                fallback = list.name,
                                trailing = "${list.songCount} 首 ›",
                                onClick = {
                                    openedPlaylist = list
                                    openedSongs = null
                                    clonedNotice = null
                                    opening = true
                                    scope.launch {
                                        openedSongs = container.accountManager
                                            .publicPlaylistSongs(profile?.username ?: username, list.id)
                                            .getOrDefault(emptyList())
                                        opening = false
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // 最近在听：三维星群封面墙（受对方开关约束）
            if (history.isNotEmpty()) {
                Spacer(Modifier.height(ProfileSpace.Section))
                // 一屏摆 40 张，不再单独设「全部」页
                val wallEntries = remember(history) {
                    history.take(40).map {
                        CoverWallEntry(
                            id = it.id,
                            name = it.name,
                            artist = it.artist,
                            cover = it.cover,
                            source = it.source,
                        )
                    }
                }
                val wallSongs = remember(history) { history.mapNotNull { it.toPlayableSong() } }
                fun playEntry(entry: CoverWallEntry) {
                    val playIndex = wallSongs.indexOfFirst {
                        it.id == entry.id && it.platform?.key == entry.source
                    }
                    if (playIndex >= 0) container.playbackManager.playContext(wallSongs, playIndex)
                }
                val nowId = currentSong?.id
                val nowSource = currentSong?.platform?.key

                CoverWall(
                    entries = wallEntries,
                    nowPlayingId = nowId,
                    nowPlayingSource = nowSource,
                    onPlay = { index -> wallEntries.getOrNull(index)?.let { playEntry(it) } },
                )
            }

            // 访客墙：一人一格（头像在上、名字在下），最多 5 个，多的折成「+N」
            if (p.visitors.isNotEmpty()) {
                Spacer(Modifier.height(ProfileSpace.Section))
                ProfileSection(title = "最近访客", trailing = "${p.visitsCount} 次访问") {
                    // 一人一格：头像在上、名字在下（名字居中、单行省略），
                    // 不再把头像叠起来再在旁边塞一串名字——那种排法名字会飘到头像右侧。
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        p.visitors.take(5).forEach { v ->
                            Column(
                                modifier = Modifier.width(56.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                ProfileAvatar(
                                    model = v.visitorAvatar,
                                    name = v.visitorName,
                                    size = 48.dp,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = v.visitorName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        if (p.visitors.size > 5) {
                            Column(
                                modifier = Modifier.width(56.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "+${p.visitors.size - 5}",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "更多",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(ProfileSpace.Section))
            Text(
                text = "加入于 " + formatJoinDate(p.createdAt),
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.6.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
        }

        // 自己的主页＝账户页：编辑、隐私、云同步全收在「主页设置」里，主页只负责展示
        if (isSelf) {
            Spacer(Modifier.height(ProfileSpace.Section))
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = Layout.Gutter),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline,
            )
            Spacer(Modifier.height(ProfileSpace.Section))
            ProfileSection(
                title = "主页设置",
                modifier = Modifier.padding(horizontal = Layout.Gutter),
            ) {
                ProfileCard(contentPadding = 2.dp) {
                    ProfileRow(
                        title = "编辑资料与隐私",
                        trailing = "›",
                        onClick = onOpenSettings,
                        modifier = Modifier.padding(horizontal = 10.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(bottomBarInset() + 24.dp))
    }

    // 公开歌单：先看曲目，再决定要不要整份克隆
    openedPlaylist?.let { list ->
        ModalBottomSheet(
            onDismissRequest = { openedPlaylist = null },
            sheetState = sheetState,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Layout.Gutter)
                    .padding(bottom = bottomBarInset() + 16.dp),
            ) {
                Text(
                    text = list.name,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${list.songCount} 首 · 来自 @$username",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))

                val songs = openedSongs
                when {
                    opening || songs == null -> Text(
                        text = "正在加载曲目…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    songs.isEmpty() -> Text(
                        text = "这个歌单暂时没有可查看的曲目",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    else -> LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(songs, key = { it.key }) { song ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = song.title,
                                        style = MaterialTheme.typography.bodyMedium,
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
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                clonedNotice?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Button(
                    onClick = {
                        if (!loggedIn) { clonedNotice = "登录后才能克隆歌单"; return@Button }
                        scope.launch {
                            container.accountManager.clonePublicPlaylist(profile?.username ?: username, list.id, list.name)
                                .onSuccess { clonedNotice = "已克隆到我的歌单" }
                                .onFailure {
                                    clonedNotice = (it as? AccountException)?.message ?: "克隆失败"
                                }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                ) {
                    Text("克隆到我的歌单")
                }
            }
        }
    }
}

/**
 * 页头：封面 + 压在封面下沿的头像与名字。
 *
 * 头像下沿比封面低 36dp，名字与用户名贴在头像右侧、底对齐，
 * 这样封面不是「贴一张图就完」，而是和身份块连成一体。
 */
@Composable
private fun ProfileHeader(
    profile: PublicProfile?,
    shownName: String,
    avatar: Any?,
    onBack: () -> Unit,
) {
    val avatarSize = 76.dp
    val overlap = 36.dp
    val banner = profile?.banner.orEmpty()
    val hasBanner = banner.isNotBlank()
    // 按封面真实宽高比定高度（4:3、21:9 等视频不再被强行裁成 16:9 后放大变形）。
    var bannerAspect by remember(banner) { mutableStateOf(16f / 9f) }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val targetBannerHeight = maxWidth / bannerAspect.coerceIn(1.2f, 2.4f)
        val bannerHeight by animateDpAsState(
            targetValue = targetBannerHeight,
            animationSpec = tween(220),
            label = "profileBannerHeight",
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(bannerHeight + avatarSize - overlap),
        ) {
        // 封面：支持图片或横屏视频（静音循环）；没图用主题色渐隐，都收在同一高度里
        if (hasBanner) {
            BannerBackdrop(
                model = banner,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(bannerHeight),
                onNaturalAspect = { aspect ->
                    if (aspect > 0f && kotlin.math.abs(aspect - bannerAspect) > 0.01f) {
                        bannerAspect = aspect
                    }
                },
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(bannerHeight)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.10f),
                            0.6f to Color.Black.copy(alpha = 0.18f),
                            1f to MaterialTheme.colorScheme.background,
                        ),
                    ),
            )
        } else {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(bannerHeight)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.surfaceContainer,
                                MaterialTheme.colorScheme.background,
                            ),
                        ),
                    ),
            )
        }

        // 返回：悬浮在封面上，有图时白字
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
        }

        // 身份块：头像带一圈和背景同色的描边，压在封面上不糊
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = Layout.Gutter, end = Layout.Gutter),
            verticalAlignment = Alignment.Bottom,
        ) {
            // 头像压住封面：外圈留一道背景色的环，图片边界不会和封面糊在一起
            Box(
                modifier = Modifier
                    .size(avatarSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.background)
                    .padding(3.dp),
            ) {
                ProfileAvatar(
                    model = avatar,
                    name = shownName,
                    size = avatarSize - 6.dp,
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.padding(bottom = 4.dp)) {
                Text(
                    text = shownName,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "@${profile?.username.orEmpty()}" +
                        if (profile?.online == true) " · 在线" else " · " + formatLastSeen(profile?.lastActiveAt ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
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
