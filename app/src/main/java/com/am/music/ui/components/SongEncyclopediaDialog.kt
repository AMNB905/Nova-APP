package com.am.music.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.am.music.AppContainer
import com.am.music.data.model.EncyclopediaArtist
import com.am.music.data.model.EncyclopediaPlaylist
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.data.model.SongEncyclopedia
import com.am.music.data.online.OnlinePlaylist
import com.am.music.data.stats.SongListenSummary
import com.am.music.ui.online.PlaylistDrawer
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius
import com.am.music.util.formatDuration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * 歌曲信息（歌曲百科）。
 *
 * 版式对齐 NeriPlayer 的 SongEncyclopedia：满屏纸面里按「歌曲详情 → 听歌记录 → 关于歌手 →
 * 相似歌曲 → 相关歌单 → 创作团队 → 获奖与收录 → 简介」的顺序排布；每个分区独立成卡，
 * 拿不到数据的分区整段隐藏，不拿空壳占位。
 */
@Composable
fun SongEncyclopediaDialog(
    song: Song,
    container: AppContainer,
    onDismiss: () -> Unit,
) {
    var data by remember(song.key) { mutableStateOf<SongEncyclopedia?>(null) }
    var loaded by remember(song.key) { mutableStateOf(false) }
    var listen by remember(song.key) { mutableStateOf<SongListenSummary?>(null) }
    var openedPlaylist by remember { mutableStateOf<OnlinePlaylist?>(null) }
    var playlistSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var playlistLoading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val play = rememberPlayAction(container)
    val currentSongKey by container.playbackManager.currentSongKey.collectAsStateWithLifecycle()

    LaunchedEffect(song.key) {
        data = runCatching { container.onlineMusicRepository.songEncyclopedia(song) }.getOrNull()
        loaded = true
    }
    LaunchedEffect(song.key) {
        listen = runCatching { container.listeningStatsRepository.summaryFor(song.key) }.getOrNull()
    }

    ExtrasShell(title = "歌曲信息", subtitle = song.title, onDismiss = onDismiss) {
        Box(Modifier.fillMaxSize()) {
            PhaseTransition(
                targetState = when {
                    !loaded -> 0
                    data == null -> 1
                    else -> 2
                },
                modifier = Modifier.fillMaxSize(),
                label = "encyclopediaPhase",
            ) { stage ->
                when (stage) {
                    0 -> Column(Modifier.fillMaxSize()) {
                        RotatingLoadingHint(
                            messages = listOf("正在翻歌本…", "整理歌手资料…", "马上就好…"),
                            modifier = Modifier.padding(top = 10.dp, bottom = 8.dp),
                        )
                        SongListSkeleton(rows = 5)
                    }

                    1 -> EmptyState(
                        title = "这首歌的信息暂时取不到",
                        modifier = Modifier.padding(top = 8.dp),
                    )

                    else -> {
                        val info = data ?: return@PhaseTransition
                        SongEncyclopediaBody(
                            info = info,
                            listen = listen,
                            currentSongKey = currentSongKey.orEmpty(),
                            onPlaySimilar = { index, list ->
                                play(list, index)
                                onDismiss()
                            },
                            onOpenArtist = { artist ->
                                container.openArtist(artist.platform, artist.id, artist.name)
                                onDismiss()
                            },
                            onOpenMemory = {
                                container.openMemoryCoordinates(song.key)
                                onDismiss()
                            },
                            onOpenPlaylist = { item ->
                                val target = OnlinePlaylist(
                                    id = item.id,
                                    name = item.name,
                                    coverUrl = item.cover,
                                    playCount = item.playCount,
                                    trackCount = 0,
                                    creator = "",
                                    platform = item.platform,
                                )
                                openedPlaylist = target
                                playlistSongs = emptyList()
                                playlistLoading = true
                                scope.launch {
                                    val songs = runCatching {
                                        container.onlineMusicRepository.playlistSongs(item.id, item.platform)
                                    }.getOrDefault(emptyList())
                                    if (openedPlaylist?.id == item.id) {
                                        playlistSongs = songs
                                        playlistLoading = false
                                    }
                                }
                            },
                        )
                    }
                }
            }

            PlaylistDrawer(
                playlist = openedPlaylist,
                songs = playlistSongs,
                loading = playlistLoading,
                currentKey = currentSongKey,
                onPlayAll = {
                    if (playlistSongs.isNotEmpty()) {
                        play(playlistSongs, 0)
                        openedPlaylist = null
                        onDismiss()
                    }
                },
                onPlayAt = { index ->
                    if (index in playlistSongs.indices) {
                        play(playlistSongs, index)
                        openedPlaylist = null
                        onDismiss()
                    }
                },
                onDismiss = { openedPlaylist = null },
            )
        }
    }
}

@Composable
private fun SongEncyclopediaBody(
    info: SongEncyclopedia,
    listen: SongListenSummary?,
    currentSongKey: String,
    onPlaySimilar: (Int, List<Song>) -> Unit,
    onOpenArtist: (EncyclopediaArtist) -> Unit,
    onOpenPlaylist: (EncyclopediaPlaylist) -> Unit,
    onOpenMemory: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "hero") { EncyclopediaHero(info) }
        item(key = "detail") { EncyclopediaDetailSection(info) }
        listen?.let { summary ->
            item(key = "listen") { EncyclopediaListeningSection(summary, onOpenMemory) }
        }
        info.artist?.let { artist ->
            item(key = "artist") {
                EncyclopediaArtistSection(artist, onOpen = { onOpenArtist(artist) })
            }
        }
        if (info.similarSongs.isNotEmpty()) {
            item(key = "similar") {
                EncyclopediaSimilarSection(info.similarSongs, currentSongKey, onPlaySimilar)
            }
        }
        if (info.relatedPlaylists.isNotEmpty()) {
            item(key = "playlists") {
                EncyclopediaPlaylistSection(info.relatedPlaylists, onOpenPlaylist)
            }
        }
        if (info.credits.isNotEmpty()) {
            item(key = "credits") { EncyclopediaCreditsSection(info) }
        }
        if (info.tags.isNotEmpty() || info.awards.isNotEmpty() || info.appearances.isNotEmpty()) {
            item(key = "tags") { EncyclopediaTagsSection(info) }
        }
        info.description?.takeIf { it.isNotBlank() }?.let { desc ->
            item(key = "description") { EncyclopediaDescriptionSection(desc) }
        }
        item(key = "source") { EncyclopediaSourceNote(info) }
    }
}

@Composable
private fun EncyclopediaHero(info: SongEncyclopedia) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(88.dp)
                .clip(RoundedCornerShape(Radius.Card))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (!info.albumCover.isNullOrBlank()) {
                AsyncImage(
                    model = info.albumCover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    Icons.Outlined.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = info.title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (info.artists.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = info.artists.joinToString(" / "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (info.album.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "专辑 · ${info.album}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun EncyclopediaDetailSection(info: SongEncyclopedia) {
    val rows = buildList {
        if (info.album.isNotBlank()) add("专辑" to info.album)
        if (info.publishDate.isNotBlank()) add("发行时间" to info.publishDate)
        if (info.company.isNotBlank()) add("发行公司" to info.company)
        if (info.genres.isNotEmpty()) add("曲风" to info.genres.joinToString(" / "))
        if (info.language.isNotBlank()) add("语种" to info.language)
        info.bpm?.let { add("节奏" to "$it BPM") }
        if (info.durationMs > 0L) add("时长" to formatDuration(info.durationMs))
    }
    if (rows.isEmpty()) return
    var expanded by remember(info.id) { mutableStateOf(false) }
    val showExpand = rows.size > 10
    val visible = if (expanded) rows else rows.take(10)
    EncyclopediaSection(title = "歌曲详情", icon = Icons.Outlined.Info) {
        visible.forEach { (label, value) -> EncyclopediaRow(label, value) }
        if (showExpand) {
            Text(
                text = if (expanded) "收起" else "展开全部",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(top = 6.dp)
                    .clip(RoundedCornerShape(Radius.Control))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun EncyclopediaListeningSection(summary: SongListenSummary, onOpenMemory: () -> Unit) {
    if (summary.totalListenMs <= 0L && summary.playCount <= 0) return
    EncyclopediaSection(title = "听歌记录", icon = Icons.Outlined.Headphones) {
        EncyclopediaRow("首次聆听", formatListenDate(summary.firstPlayedAt))
        EncyclopediaRow(
            "累计播放",
            if (summary.playCount > 0) "${summary.playCount} 次" else "—",
        )
        EncyclopediaRow("累计收听", formatListenDuration(summary.totalListenMs))
        EncyclopediaRow("最近聆听", formatListenDate(summary.lastPlayedAt))
        Spacer(Modifier.height(10.dp))
        // 回忆坐标入口：把这几个数字展开成「这首歌和你的故事」
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.Control))
                .clickable(onClick = onOpenMemory)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "查看回忆坐标",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "来自听歌统计 · 云端同步",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EncyclopediaArtistSection(artist: EncyclopediaArtist, onOpen: () -> Unit) {
    var expanded by remember(artist.id) { mutableStateOf(false) }
    val longBrief = artist.brief.length > 56
    EncyclopediaSection(title = "关于歌手", icon = Icons.Outlined.Person) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.Control))
                .clickable(onClick = onOpen)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImageOrIcon(artist.avatar ?: artist.cover, size = 52.dp, circle = true)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = artist.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val stat = buildList {
                    artist.songCount?.let { add("$it 首歌曲") }
                    artist.albumCount?.let { add("$it 张专辑") }
                    add(artist.platform.label)
                }.joinToString(" · ")
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stat,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = "查看歌手主页",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        if (artist.brief.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = artist.brief,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.Control))
                    .clickable(enabled = longBrief) { expanded = !expanded }
                    .animateContentSize(tween(Motion.SWAP)),
            )
            if (longBrief) {
                Text(
                    text = if (expanded) "收起" else "展开简介",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .clip(RoundedCornerShape(Radius.Control))
                        .clickable { expanded = !expanded }
                        .padding(vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun EncyclopediaSimilarSection(
    songs: List<Song>,
    currentSongKey: String,
    onPlay: (Int, List<Song>) -> Unit,
) {
    EncyclopediaSection(
        title = "相似歌曲",
        icon = Icons.Outlined.GraphicEq,
        action = {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(Radius.Control))
                    .clickable { if (songs.isNotEmpty()) onPlay(0, songs) }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(2.dp))
                Text(
                    text = "播放全部",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            songs.forEachIndexed { index, item ->
                EncyclopediaSongRow(
                    index = index + 1,
                    song = item,
                    isCurrent = item.key == currentSongKey,
                    onClick = { onPlay(index, songs) },
                )
            }
        }
    }
}

@Composable
private fun EncyclopediaSongRow(index: Int, song: Song, isCurrent: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.Control))
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = index.toString(),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(32.dp),
        )
        AsyncImageOrIcon(song.coverUrl, size = 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = song.artist,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (song.durationMs > 0L) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = formatDuration(song.durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EncyclopediaPlaylistSection(
    playlists: List<EncyclopediaPlaylist>,
    onOpen: (EncyclopediaPlaylist) -> Unit,
) {
    EncyclopediaSection(title = "相关歌单", icon = Icons.Outlined.Album) {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(playlists, key = { "${it.platform.key}:${it.id}" }) { item ->
                Column(
                    modifier = Modifier
                        .width(132.dp)
                        .clip(RoundedCornerShape(Radius.Control))
                        .clickable { onOpen(item) },
                ) {
                    Box(
                        modifier = Modifier
                            .size(132.dp)
                            .clip(RoundedCornerShape(Radius.Card))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        if (!item.cover.isNullOrBlank()) {
                            AsyncImage(
                                model = item.cover,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        if (item.playCount > 0L) {
                            Text(
                                text = formatPlayCount(item.playCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.Black.copy(alpha = 0.45f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun EncyclopediaCreditsSection(info: SongEncyclopedia) {
    EncyclopediaSection(title = "创作团队", icon = Icons.Outlined.People) {
        info.credits.forEach { credit ->
            EncyclopediaRow(credit.role, credit.names.joinToString("、"))
        }
    }
}

@Composable
private fun EncyclopediaTagsSection(info: SongEncyclopedia) {
    EncyclopediaSection(title = "标签与收录", icon = Icons.Outlined.EmojiEvents) {
        if (info.tags.isNotEmpty()) {
            EncyclopediaRow("标签", info.tags.joinToString(" · "))
        }
        info.awards.forEach { award ->
            Column(Modifier.padding(vertical = 6.dp)) {
                Text(
                    text = award.title,
                    style = MaterialTheme.typography.bodyMedium,
                )
                award.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        info.appearances.forEach { appearance ->
            EncyclopediaRow("收录", appearance)
        }
    }
}

@Composable
private fun EncyclopediaDescriptionSection(description: String) {
    EncyclopediaSection(title = "简介", icon = Icons.Outlined.Article) {
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun EncyclopediaSourceNote(info: SongEncyclopedia) {
    val note = info.sourceNote ?: when (info.platform) {
        OnlinePlatform.NETEASE -> "歌曲信息来自网易云音乐百科"
        OnlinePlatform.QQ -> "歌曲信息来自 QQ 音乐"
        OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> "歌曲信息来自酷狗音乐"
        OnlinePlatform.BODIAN -> "歌曲信息来自波点音乐"
        OnlinePlatform.QISHUI -> "歌曲信息来自汽水音乐"
        else -> "歌曲信息来自当前音源"
    }
    Text(
        text = note,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 2.dp, bottom = 8.dp),
    )
}

@Composable
private fun EncyclopediaSection(
    title: String,
    icon: ImageVector,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(Radius.Sheet))
            .background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 10.dp, top = 13.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            action?.invoke()
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
            content = content,
        )
    }
}

@Composable
private fun EncyclopediaRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(68.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AsyncImageOrIcon(url: String?, size: androidx.compose.ui.unit.Dp, circle: Boolean = false) {
    val shape = if (circle) CircleShape else RoundedCornerShape(Radius.Card)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                Icons.Outlined.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size * 0.42f),
            )
        }
    }
}

private fun formatPlayCount(count: Long): String = when {
    count >= 100_000_000L -> String.format(Locale.CHINA, "%.1f亿", count / 100_000_000.0)
    count >= 10_000L -> String.format(Locale.CHINA, "%.1f万", count / 10_000.0)
    else -> count.toString()
}

private fun formatListenDate(ms: Long): String {
    if (ms <= 0L) return "未知"
    return runCatching {
        Instant.ofEpochMilli(ms)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("yyyy年M月d日"))
    }.getOrDefault("未知")
}

private fun formatListenDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSec / 3600L
    val minutes = (totalSec % 3600L) / 60L
    val seconds = totalSec % 60L
    return when {
        hours > 0L -> "${hours} 小时 ${minutes} 分钟"
        minutes > 0L -> "${minutes} 分钟 ${seconds} 秒"
        else -> "${seconds} 秒"
    }
}
