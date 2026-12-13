package com.am.music.ui.artist

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.am.music.AppContainer
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.data.online.SingerAlbum
import com.am.music.ui.components.EmptyState
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.SongActionsDialog
import com.am.music.ui.components.SongItem
import com.am.music.ui.components.SongListSkeleton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.rememberPlayAction
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius
import com.am.music.ui.components.SkeletonBlock
import com.am.music.ui.theme.animateListItem

/**
 * 歌手主页。
 *
 * 版面顺序是按「进来最想干什么」排的：先认人（头像 / 名字 / 量级），
 * 再一键开播，然后才是歌与专辑——所以操作行紧贴头部，不压在大封面下面。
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
    val playbackState by container.playbackManager.state.collectAsStateWithLifecycle()
    val playAction = rememberPlayAction(container)
    var actionSong by remember { mutableStateOf<Song?>(null) }
    var briefExpanded by remember { mutableStateOf(false) }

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
                text = "歌手",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        when {
            ui.loading -> Column(Modifier.fillMaxSize()) {
                ArtistHeaderSkeleton()
                SongListSkeleton(rows = 6)
            }
            ui.failed -> EmptyState(
                title = "没打开这位歌手",
                subtitle = "网络有点问题，回去再试一次",
                modifier = Modifier.fillMaxSize(),
            )
            else -> {
                val singer = ui.singer
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = bottomBarInset().plus(12.dp)),
                ) {
                    item(key = "header") {
                        if (singer != null) {
                            Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SingerAvatar(url = singer.avatar, size = 96.dp)
                                    Spacer(Modifier.width(16.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = singer.name,
                                            style = MaterialTheme.typography.headlineSmall,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (singer.alias.isNotBlank()) {
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = singer.alias,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = artistStats(platform, singer.fansCount, singer.albumCount, singer.songCount),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }

                                if (singer.brief.isNotBlank()) {
                                    Spacer(Modifier.height(12.dp))
                                    // 展开/收起时高度跟着字数走：没有这一步，三行直接跳成十行，
                                    // 下面的歌曲列表会在一帧里被顶走
                                    Text(
                                        text = singer.brief,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = if (briefExpanded) Int.MAX_VALUE else 3,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .animateContentSize(
                                                animationSpec = tween(Motion.SWAP, easing = Motion.EmphasizedDecel),
                                            )
                                            .clickable { briefExpanded = !briefExpanded },
                                    )
                                }

                                Spacer(Modifier.height(14.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Button(
                                        onClick = { if (ui.songs.isNotEmpty()) playAction(ui.songs, 0) },
                                        enabled = ui.songs.isNotEmpty(),
                                        modifier = Modifier.weight(1f).height(44.dp),
                                    ) {
                                        Text("播放")
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    TextButton(
                                        onClick = {
                                            if (ui.songs.isEmpty()) return@TextButton
                                            container.playbackManager.setPlayMode(
                                                com.am.music.playback.PlayMode.SHUFFLE,
                                            )
                                            playAction(ui.songs, ui.songs.indices.random())
                                        },
                                        enabled = ui.songs.isNotEmpty(),
                                        modifier = Modifier.height(44.dp),
                                    ) {
                                        Text("随机播放")
                                    }
                                }
                            }
                        }
                    }

                    item(key = "hdr-songs") {
                        ArtistSectionHeader(
                            title = "歌曲",
                            trailing = ui.songsTotal?.let { "${formatCount(it.toLong())} 首" },
                        )
                    }
                    if (ui.songs.isEmpty()) {
                        item(key = "songs-empty") {
                            Text(
                                text = "这位歌手暂时没有可播放的歌曲",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                            )
                        }
                    }
                    itemsIndexed(ui.songs, key = { _, song -> song.key }) { index, song ->
                        SongItem(
                            song = song,
                            isCurrent = playbackState.currentSong?.key == song.key,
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

                    item(key = "hdr-albums") {
                        ArtistSectionHeader(
                            title = "专辑",
                            trailing = ui.albumsTotal?.let { "${formatCount(it.toLong())} 张" },
                        )
                    }
                    item(key = "albums") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(ui.albums, key = { it.id }) { album ->
                                AlbumCard(album = album)
                            }
                            if (ui.albumsHasMore) {
                                item(key = "albums-more") {
                                    MoreCard(loading = ui.loadingAlbums, onClick = viewModel::loadMoreAlbums)
                                }
                            }
                        }
                    }
                    item(key = "albums-bottom") { Spacer(Modifier.height(8.dp)) }
                }
            }
        }
    }

    actionSong?.let { song ->
        SongActionsDialog(song = song, container = container, onDismiss = { actionSong = null })
    }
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

/** 专辑卡：只有封面 / 名 / 时间，没有专辑详情接口，就不做点了会空转的入口。 */
@Composable
private fun AlbumCard(album: SingerAlbum) {
    Column(Modifier.width(108.dp)) {
        Box(
            modifier = Modifier
                .size(108.dp)
                .clip(RoundedCornerShape(Radius.Card)),
        ) {
            if (!album.cover.isNullOrBlank()) {
                AsyncImage(
                    model = album.cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = album.name,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (album.publishDate.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = album.publishDate,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

/** 专辑区末尾的「更多」：点了分页，载入中转圈。 */
@Composable
private fun MoreCard(loading: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(108.dp)
            .clip(RoundedCornerShape(Radius.Card))
            .clickable(enabled = !loading, onClick = onClick),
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
                text = "更多专辑",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** 首屏骨架：头像块 + 两行字，跟着列表骨架一起出现，别先闪一片空白。 */
@Composable
private fun ArtistHeaderSkeleton() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .clip(RoundedCornerShape(Radius.Control)),
        ) {
            SkeletonBlock(Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            SkeletonBlock(Modifier.fillMaxWidth(0.6f).height(20.dp))
            Spacer(Modifier.height(8.dp))
            SkeletonBlock(Modifier.fillMaxWidth(0.4f).height(12.dp))
        }
    }
}