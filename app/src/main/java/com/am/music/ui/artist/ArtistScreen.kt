package com.am.music.ui.artist

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.am.music.AppContainer
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.data.online.Singer
import com.am.music.data.online.SingerAlbum
import com.am.music.ui.components.EmptyState
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.SkeletonBlock
import com.am.music.ui.components.SongActionsDialog
import com.am.music.ui.components.SongItem
import com.am.music.ui.components.SongListSkeleton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.rememberPlayAction
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius
import com.am.music.ui.theme.animateListItem

/**
 * 歌手主页（版式对齐 NeriPlayer 的 ArtistDetail）：
 * 大图 Hero 卡片压暗放名字 / 别名 / 数据，右下角一颗播放键直接开播热门歌曲；
 * 卡片下方是可展开简介；作品区改用「歌曲 / 专辑」双分段切换，一次只专注看一种内容。
 */
@Composable
fun ArtistScreen(
    container: AppContainer,
    platform: OnlinePlatform,
    singerId: String,
    singerName: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ArtistViewModel = viewModel(key = "artist-$platform-$singerId") {
        ArtistViewModel(container, platform, singerId, singerName)
    },
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val currentSongKey by container.playbackManager.currentSongKey.collectAsStateWithLifecycle()
    val playAction = rememberPlayAction(container)
    var actionSong by remember { mutableStateOf<Song?>(null) }
    var briefExpanded by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableIntStateOf(0) }

    Column(modifier.fillMaxSize().padding(top = statusBarTopPadding())) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 8.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MotionIconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Text(
                text = ui.singer?.name?.takeIf { it.isNotBlank() } ?: "歌手",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        when {
            ui.loading -> Column(Modifier.fillMaxSize()) {
                ArtistHeroSkeleton()
                SongListSkeleton(rows = 5)
            }
            ui.failed -> EmptyState(
                title = "没打开这位歌手",
                modifier = Modifier.fillMaxSize(),
            )
            else -> {
                val singer = ui.singer
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = bottomBarInset().plus(12.dp)),
                ) {
                    item(key = "hero") {
                        singer?.let {
                            ArtistHero(
                                singer = it,
                                hasSongs = ui.songs.isNotEmpty(),
                                onPlay = { if (ui.songs.isNotEmpty()) playAction(ui.songs, 0) },
                            )
                        }
                    }

                    if (singer != null && singer.brief.isNotBlank()) {
                        item(key = "brief") {
                            Column(Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) {
                                Text(
                                    text = singer.brief,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = if (briefExpanded) Int.MAX_VALUE else 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(Radius.Control))
                                        .clickable { briefExpanded = !briefExpanded }
                                        .animateContentSize(
                                            animationSpec = tween(Motion.SWAP, easing = Motion.EmphasizedDecel),
                                        ),
                                )
                                if (singer.brief.length > 60) {
                                    Text(
                                        text = if (briefExpanded) "收起" else "展开简介",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .padding(top = 4.dp)
                                            .clip(RoundedCornerShape(Radius.Control))
                                            .clickable { briefExpanded = !briefExpanded }
                                            .padding(vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }

                    if (ui.songs.isNotEmpty()) {
                        item(key = "shuffle") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.Start,
                            ) {
                                TextButton(
                                    onClick = {
                                        container.playbackManager.setPlayMode(
                                            com.am.music.playback.PlayMode.SHUFFLE,
                                        )
                                        playAction(ui.songs, ui.songs.indices.random())
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Shuffle,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("随机播放", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }

                    item(key = "tabs") {
                        ArtistWorkTabs(
                            selected = selectedTab,
                            onSelect = { selectedTab = it },
                            songCount = ui.songsTotal ?: ui.songs.size,
                            albumCount = ui.albumsTotal ?: ui.albums.size,
                        )
                    }

                    if (selectedTab == 0) {
                        if (ui.songs.isEmpty()) {
                            item(key = "songs-empty") {
                                ArtistEmptyHint("这位歌手暂时没有可播放的歌曲")
                            }
                        }
                        itemsIndexed(ui.songs, key = { _, song -> song.key }) { index, song ->
                            SongItem(
                                song = song,
                                isCurrent = currentSongKey == song.key,
                                onClick = { playAction(ui.songs, index) },
                                onMoreClick = { actionSong = song },
                                modifier = animateListItem(),
                            )
                        }
                        if (ui.songsHasMore || ui.loadingSongs) {
                            item(key = "songs-more") {
                                LoadMoreRow(loading = ui.loadingSongs, onClick = viewModel::loadMoreSongs)
                            }
                        }
                    } else {
                        if (ui.albums.isEmpty()) {
                            item(key = "albums-empty") {
                                ArtistEmptyHint("这位歌手暂时没有专辑")
                            }
                        }
                        itemsIndexed(ui.albums, key = { _, album -> album.id }) { _, album ->
                            ArtistAlbumRow(album)
                        }
                        if (ui.albumsHasMore || ui.loadingAlbums) {
                            item(key = "albums-more") {
                                LoadMoreRow(loading = ui.loadingAlbums, onClick = viewModel::loadMoreAlbums)
                            }
                        }
                    }

                    item(key = "bottom") { Spacer(Modifier.height(8.dp)) }
                }
            }
        }
    }

    actionSong?.let { song ->
        SongActionsDialog(song = song, container = container, onDismiss = { actionSong = null })
    }
}

/** NeriPlayer CreatorHeroBanner 的 Nova 纸面版：大图 + 底部压暗 + 右下角圆形播放键。 */
@Composable
private fun ArtistHero(singer: Singer, hasSongs: Boolean, onPlay: () -> Unit) {
    val image = singer.cover ?: singer.avatar
    val heroShape = RoundedCornerShape(32.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .heightIn(min = 300.dp)
            .clip(heroShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (!image.isNullOrBlank()) {
            AsyncImage(
                model = image,
                contentDescription = singer.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            Icon(
                Icons.Outlined.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(96.dp)
                    .align(Alignment.Center),
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.42f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.66f),
                    ),
                ),
        )
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = 20.dp, top = 56.dp, end = 16.dp, bottom = 18.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = singer.name,
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (singer.alias.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = singer.alias,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = artistStats(singer.platform, singer.fansCount, singer.albumCount, singer.songCount),
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hasSongs) {
                Spacer(Modifier.width(12.dp))
                IconButton(
                    onClick = onPlay,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                ) {
                    Icon(
                        Icons.Rounded.PlayArrow,
                        contentDescription = "播放热门歌曲",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        }
    }
}

/** 对应 NeriPlayer CreatorWorkTabs：胶囊底座里的「歌曲 / 专辑」双分段。 */
@Composable
private fun ArtistWorkTabs(
    selected: Int,
    onSelect: (Int) -> Unit,
    songCount: Int,
    albumCount: Int,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 6.dp)
            .height(40.dp)
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtistWorkTab(
            selected = selected == 0,
            icon = Icons.Outlined.MusicNote,
            label = "歌曲",
            count = songCount,
            onClick = { onSelect(0) },
            modifier = Modifier.weight(1f),
        )
        ArtistWorkTab(
            selected = selected == 1,
            icon = Icons.Outlined.Album,
            label = "专辑",
            count = albumCount,
            onClick = { onSelect(1) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ArtistWorkTab(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent,
        animationSpec = tween(Motion.SWAP),
        label = "artistTabBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(Motion.SWAP),
        label = "artistTabFg",
    )
    Box(
        modifier = modifier
            .fillMaxHeight()
            .padding(3.dp)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(5.dp))
            Text(
                text = if (count > 0) "$label $count" else label,
                style = MaterialTheme.typography.labelMedium,
                color = fg,
                maxLines = 1,
            )
        }
    }
}

/** 对应 NeriPlayer ArtistAlbumRow：竖向专辑行，封面 + 名称 + 发行信息。 */
@Composable
private fun ArtistAlbumRow(album: SingerAlbum) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                if (!album.cover.isNullOrBlank()) {
                    AsyncImage(
                        model = album.cover,
                        contentDescription = album.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        Icons.Outlined.Album,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = album.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                val subtitle = buildList {
                    if (album.publishDate.isNotBlank()) add(album.publishDate)
                    if (album.size > 0) add("${album.size} 首")
                    if (album.type.isNotBlank()) add(album.type)
                    if (isEmpty() && album.company.isNotBlank()) add(album.company)
                }.joinToString(" · ").ifBlank { "专辑" }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = 96.dp, end = 24.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.50f),
        )
    }
}

@Composable
private fun ArtistEmptyHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
    )
}

/** 头部统计一行：粉丝 / 专辑 / 歌曲，缺哪项就不写哪项。 */
private fun artistStats(
    platform: OnlinePlatform,
    fans: Long?,
    albums: Int?,
    songs: Int?,
): String {
    val parts = buildList {
        fans?.let { add("${formatCount(it)} 粉丝") }
        albums?.let { add("${formatCount(it.toLong())} 专辑") }
        songs?.let { add("${formatCount(it.toLong())} 歌曲") }
        add(platform.label)
    }
    return parts.joinToString(" · ")
}

/** 分页按钮：还有更多时显示「加载更多」，正在载入时原地转圈。 */
@Composable
private fun LoadMoreRow(loading: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !loading, onClick = onClick)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 1.6.dp,
                color = MaterialTheme.colorScheme.primary,
            )
        } else {
            Text(
                text = "加载更多",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** 首屏骨架：大图 Hero 卡片 + 一条简介占位。 */
@Composable
private fun ArtistHeroSkeleton() {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(300.dp)
                .clip(RoundedCornerShape(32.dp)),
        ) {
            SkeletonBlock(Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(14.dp))
        SkeletonBlock(Modifier.fillMaxWidth(0.42f).height(16.dp))
        Spacer(Modifier.height(8.dp))
        SkeletonBlock(Modifier.fillMaxWidth(0.88f).height(12.dp))
    }
}
