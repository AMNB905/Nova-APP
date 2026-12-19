package com.am.music.ui.listen
import com.am.music.ui.theme.Radius

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.am.music.AppContainer
import com.am.music.data.account.UserSummary
import com.am.music.data.db.PlaylistEntity
import com.am.music.data.db.toSong
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.ui.social.nameOf
import com.am.music.ui.social.rememberAliases
import com.am.music.ui.theme.pressFeedback
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// ── 弹层 ────────────────────────────────────────────────────

/** 邀请好友：列出全部好友，一键发邀请（1 小时内有效）。 */
@Composable
internal fun InviteFriendsDialog(
    container: AppContainer,
    code: String,
    roomName: String = "",
    onDismiss: () -> Unit,
    onMessage: (String?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val aliases = rememberAliases(container)
    // 秒开：先铺好友快照，网络回来再覆盖
    var friends by remember { mutableStateOf<List<UserSummary>?>(container.friendsCache.cached().ifEmpty { null }) }
    var invited by remember { mutableStateOf(setOf<String>()) }
    LaunchedEffect(Unit) {
        container.accountManager.friends().onSuccess {
            friends = it
            container.friendsCache.save(it)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("邀请好友") },
        text = {
            when (val list = friends) {
                null -> Text("读取好友中…")
                else -> if (list.isEmpty()) Text("还没有好友，先去好友页加一个")
                else LazyColumn {
                    itemsIndexed(list, key = { _, it -> it.id }) { _, friend ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    aliases.nameOf(friend.id, friend.displayName, friend.username),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = "@${friend.username}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            val done = friend.username in invited
                            TextButton(enabled = !done, onClick = {
                                // 先亮成「已邀请」，失败再退回可点
                                val previous = invited
                                invited = invited + friend.username
                                scope.launch {
                                    runCatching { container.accountManager.listenInvite(code, friend.username, roomName) }
                                        .onSuccess {
                                            onMessage("已邀请 ${aliases.nameOf(friend.id, friend.displayName, friend.username)}")
                                        }
                                        .onFailure {
                                            invited = previous
                                            onMessage("邀请失败")
                                        }
                                }
                            }) { Text(if (done) "已邀请" else "邀请") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}

/**
 * 加歌弹窗：两个页签。
 * - 搜索：在线搜（默认 QQ），点行勾选；
 * - 从歌单：选一个本地歌单，多选里面的歌；
 * 两边都是先勾选、底部「加入 N 首」批量顺序入队（服务端逐条追加到队尾）。
 */
@Composable
internal fun AddSongDialog(
    container: AppContainer,
    code: String,
    onDismiss: () -> Unit,
    onMessage: (String?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(0) } // 0=搜索 1=从歌单
    var adding by remember { mutableStateOf(false) }

    // 搜索态
    var keyword by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    // 多源搜索：每个源各返回多少条，点源标签可只看那一源
    var counts by remember { mutableStateOf<Map<OnlinePlatform, Int>>(emptyMap()) }
    var sourceFilter by remember { mutableStateOf<OnlinePlatform?>(null) }

    // 歌单态
    var playlists by remember { mutableStateOf<List<PlaylistEntity>?>(null) }
    var openPlaylist by remember { mutableStateOf<PlaylistEntity?>(null) }
    var playlistSongs by remember { mutableStateOf<List<Song>?>(null) }
    // 「我喜欢」是收藏的虚拟歌单，不在 playlist 表里，单独取
    var openFavorites by remember { mutableStateOf(false) }
    var favoritesSongs by remember { mutableStateOf<List<Song>?>(null) }

    // 勾选集合（两个页签共用）：key -> Song
    var picked by remember { mutableStateOf(LinkedHashMap<String, Song>()) }

    fun toggle(song: Song) {
        val next = LinkedHashMap(picked)
        if (song.key in next) next.remove(song.key) else next[song.key] = song
        picked = next
    }

    fun doSearch() {
        val query = keyword.trim()
        if (query.isEmpty()) return
        scope.launch {
            searching = true
            // 五个音源一起搜：只搜一个源时冷门歌、翻唱、现场版容易一条都不出来，
            // 多源并发 + 结果合并，谁有就显示谁。
            val found = coroutineScope {
                OnlinePlatform.primaryEntries
                    .map { platform ->
                        async {
                            platform to runCatching {
                                container.onlineMusicRepository.search(query, platform)
                            }.getOrDefault(emptyList())
                        }
                    }
                    .awaitAll()
            }
            counts = found.associate { it.first to it.second.size }
            results = found.flatMap { it.second }.distinctBy { it.key }
            sourceFilter = null
            searching = false
        }
    }

    fun loadPlaylists() {
        if (playlists != null) return
        scope.launch {
            playlists = runCatching { container.playlistRepository.playlistsOnce() }.getOrDefault(emptyList())
        }
    }

    fun openPlaylistSongs(entity: PlaylistEntity) {
        openPlaylist = entity
        playlistSongs = null
        scope.launch {
            playlistSongs = runCatching {
                // 0.7.33：用歌单详情页同款 toSong 解析——本地曲库只兜底本地文件的 uri，
                // 在线歌（qq/netease/qs/bodian）靠行内元数据直接还原；
                // 之前只按 library[songId] 映射，在线歌全被过滤成空列表。
                val library = container.localMusicRepository.ensureLibrary()
                container.playlistRepository.songsOnce(entity.id)
                    .mapNotNull { it.toSong(library) }
            }.getOrDefault(emptyList())
        }
    }

    /** 「我喜欢」不是 playlist 表里的行，走收藏仓库单独取一次。 */
    fun openFavoritesSongs() {
        openFavorites = true
        favoritesSongs = null
        scope.launch {
            favoritesSongs = runCatching {
                // 曲库有缓存就用缓存，没扫过才扫一次：别为了加歌再等一次媒体库全量扫描
                val library = container.localMusicRepository.ensureLibrary()
                container.favoritesRepository.observeSongs(library).first()
            }.getOrDefault(emptyList())
        }
    }

    fun commit() {
        if (picked.isEmpty() || adding) return
        val songs = picked.values.toList()
        // 乐观加歌：队列先长出来（空房的第一首当场变成「正在播放」），接口在后台跑
        container.accountManager.optimisticQueueAppend(code, songs)
        picked = LinkedHashMap()
        scope.launch {
            adding = true
            var ok = 0
            for (song in songs) {
                val done = runCatching { container.accountManager.listenAddSong(code, song) }.isSuccess
                if (done) ok++
            }
            adding = false
            // 有失败的就按服务端真值重新对齐一次，别让乐观的队列留在那儿骗人
            if (ok != songs.size) runCatching { container.accountManager.listenState(code) }
            // 加完立刻同步一轮：空房间的第一首要当场开播，别等 5 秒轮询
            container.listenSync.pokeNow()
            onMessage(if (ok == songs.size) "已加入 $ok 首到队列" else "已加入 $ok/${songs.size} 首（其余失败）")
        }
    }

    AlertDialog(
        onDismissRequest = { if (!adding) onDismiss() },
        title = { Text("给房间加歌") },
        text = {
            Column {
                // 页签：搜索 / 从歌单
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.Card))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(3.dp),
                ) {
                    listOf("搜索", "从歌单").forEachIndexed { index, label ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(Radius.Card))
                                .background(if (mode == index) MaterialTheme.colorScheme.surface else Color.Transparent)
                                .selectable(selected = mode == index) { mode = index }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (mode == index) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (mode == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))

                if (mode == 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = keyword,
                            onValueChange = { keyword = it },
                            singleLine = true,
                            label = { Text("搜索歌曲（多个音源一起搜）") },
                            shape = RoundedCornerShape(Radius.Card),
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                imeAction = androidx.compose.ui.text.input.ImeAction.Search,
                            ),
                            keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                                onSearch = { doSearch() },
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { doSearch() }, enabled = keyword.isNotBlank() && !searching) {
                            Text(if (searching) "…" else "搜索")
                        }
                    }
                    // 源筛选：搜出来几十条时按源收窄；每源条数直接写标签上，一眼知道哪边有货
                    if (counts.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 8.dp),
                        ) {
                            item(key = "all") {
                                SourceChip(
                                    label = "全部 ${results.size}",
                                    selected = sourceFilter == null,
                                    onClick = { sourceFilter = null },
                                )
                            }
                            OnlinePlatform.primaryEntries.forEach { platform ->
                                val count = counts[platform] ?: 0
                                if (count > 0) {
                                    item(key = platform.key) {
                                        SourceChip(
                                            label = "${platform.label} $count",
                                            selected = sourceFilter == platform,
                                            onClick = { sourceFilter = platform },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    val shown = if (sourceFilter == null) results
                    else results.filter { it.platform?.unified() == sourceFilter }
                    when {
                        results.isEmpty() && !searching -> Text(
                            text = "输入歌名搜一下，QQ/网易/波点/汽水/酷狗 会一起搜，勾选后批量加入",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        results.isEmpty() -> Text("搜索中…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        shown.isEmpty() -> Text(
                            text = "这个音源没有搜到，切回「全部」看看别的源",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        else -> SongPickList(
                            songs = shown,
                            picked = picked,
                            onToggle = ::toggle,
                            emptyHint = null,
                            showSource = true,
                            listHeight = 268.dp,
                        )
                    }
                } else {
                    LaunchedEffect(Unit) { loadPlaylists() }
                    val list = playlists
                    when {
                        list == null -> Text("读取歌单中…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        openFavorites -> {
                            val songs = favoritesSongs
                            when {
                                songs == null -> Text("读取歌曲中…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                songs.isEmpty() -> Text("「我喜欢」里还没有歌", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                else -> SongPickList(
                                    songs = songs,
                                    picked = picked,
                                    onToggle = ::toggle,
                                    emptyHint = null,
                                )
                            }
                        }
                        openPlaylist == null -> {
                            LazyColumn(modifier = Modifier.height(300.dp)) {
                                // 「我喜欢」是收藏的虚拟歌单：不在 playlist 表里，
                                // 以前这里只列自建歌单，默认歌单就找不到了。
                                item(key = "favorites") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .pressFeedback(scale = 1f, dim = 0.05f)
                                            .clickable { openFavoritesSongs() }
                                            .padding(vertical = 10.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            "我喜欢的音乐",
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                                if (list.isEmpty()) {
                                    item(key = "empty") {
                                        Text(
                                            text = "还没有自建歌单，先去「我的」建一个",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                                        )
                                    }
                                }
                                itemsIndexed(list, key = { _, it -> it.id }) { _, entity ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .pressFeedback(scale = 1f, dim = 0.05f)
                                            .clickable { openPlaylistSongs(entity) }
                                            .padding(vertical = 10.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(entity.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                        else -> {
                            val songs = playlistSongs
                            when {
                                songs == null -> Text("读取歌曲中…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                songs.isEmpty() -> Text("这个歌单还没有可播放的歌", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                else -> SongPickList(
                                    songs = songs,
                                    picked = picked,
                                    onToggle = ::toggle,
                                    emptyHint = null,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (picked.isNotEmpty() || adding) {
                TextButton(enabled = !adding, onClick = { commit() }) {
                    Text(if (adding) "加入中…" else "加入 ${picked.size} 首")
                }
            } else {
                TextButton(onClick = onDismiss) { Text("完成") }
            }
        },
        dismissButton = {
            if (picked.isNotEmpty()) {
                TextButton(enabled = !adding, onClick = { picked = LinkedHashMap() }) { Text("清空") }
            } else if (openPlaylist != null || openFavorites) {
                TextButton(enabled = !adding, onClick = {
                    openPlaylist = null
                    playlistSongs = null
                    openFavorites = false
                    favoritesSongs = null
                }) { Text("返回") }
            }
        },
    )
}

/** 勾选列表：行点击切换勾选，勾过的行右侧打勾；[showSource] 时在歌手后面标出音源。 */
@Composable
internal fun SongPickList(
    songs: List<Song>,
    picked: Map<String, Song>,
    onToggle: (Song) -> Unit,
    @Suppress("UNUSED_PARAMETER") emptyHint: String?,
    showSource: Boolean = false,
    // 搜索页签上面多了源筛选一行，列表相应矮一点，小屏上弹窗才不会顶到按钮
    listHeight: androidx.compose.ui.unit.Dp = 300.dp,
) {
    LazyColumn(modifier = Modifier.height(listHeight)) {
        itemsIndexed(songs, key = { _, it -> it.key }) { _, song ->
            val pickedNow = song.key in picked
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pressFeedback(scale = 1f, dim = 0.05f)
                    .clickable { onToggle(song) }
                    .padding(vertical = 6.dp, horizontal = 4.dp),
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
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (pickedNow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    Text(
                        text = song.artist,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    if (showSource) {
                        song.platform?.let { platform ->
                            Text(
                                text = platform.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (pickedNow) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "已选",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/** 音源筛选胶囊：选中时实底，未选中时浅底。 */
@Composable
internal fun SourceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(Radius.Card))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

internal fun formatMs(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}
