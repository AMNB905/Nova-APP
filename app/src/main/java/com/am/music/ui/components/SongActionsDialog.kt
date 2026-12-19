package com.am.music.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlaylistRemove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.ui.artist.ArtistNavigator
import com.am.music.ui.listen.rememberListenQuickAdd
import com.am.music.ui.listen.rememberListenRoom
import com.am.music.ui.theme.pressFeedback

@Composable
fun SongActionsDialog(
    song: Song,
    container: AppContainer,
    onDismiss: () -> Unit,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    viewModel: SongActionsViewModel = viewModel { SongActionsViewModel(container) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(song.key) { viewModel.open(song.key) }

    // 两个新入口（相似歌曲 / 歌曲资料）：点开是满屏纸面，不占常驻界面
    var overlay by remember(song.key) { mutableStateOf(0) }

    // 这几个都得在 LazyColumn 外面读：它们决定要放哪些行
    val room = rememberListenRoom(container)
    val quickAdd = rememberListenQuickAdd(container)
    val folder by container.settingsRepository.downloadFolder.collectAsStateWithLifecycle()

    AmAlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        title = {
            Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        text = {
            // 整块只有一个可滚动列表：以前固定行 + 嵌套 LazyColumn 超过 360dp 后，
            // 下半段（添加到歌单 / 我喜欢的音乐 / 自建歌单）直接被裁掉，看起来像「点了没反应」。
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item {
                    ActionRow(
                        icon = if (state.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        label = if (state.isFavorite) "取消收藏" else "收藏",
                        tint = if (state.isFavorite) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                        onClick = { viewModel.toggleFavorite(song) },
                    )
                }
                item {
                    ActionRow(
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        label = "下一首播放",
                        onClick = {
                            container.playbackManager.playNext(song)
                            onDismiss()
                        },
                    )
                }
                // 相似歌曲两个平台都支持；QQ 缺数字 songid 时进页面再补，
                // 不再因为「歌单里的歌没带 sourceId」就把入口藏掉。
                if (song.platform == OnlinePlatform.NETEASE || song.platform == OnlinePlatform.QQ) {
                    item {
                        ActionRow(
                            icon = Icons.Default.Search,
                            label = "相似歌曲",
                            onClick = { overlay = 1 },
                        )
                    }
                }
                // 看歌手：覆盖所有带 ⋮ 菜单的列表（榜单 / 歌单 / 搜索结果 / 队列…）
                if (ArtistNavigator.canOpen(song.platform, song.artist)) {
                    item {
                        ActionRow(
                            icon = Icons.Default.Person,
                            label = "查看歌手",
                            onClick = {
                                onDismiss()
                                ArtistNavigator.open(song.platform, song.artist)
                            },
                        )
                    }
                }
                // 正在一起听：不用先回房间页，任何列表里点开一首歌都能直接进房间队列
                if (room != null && quickAdd != null && song.isOnline) {
                    item {
                        ActionRow(
                            icon = Icons.Default.Group,
                            label = "加入一起听 · ${room.name}",
                            onClick = {
                                quickAdd(listOf(song))
                                onDismiss()
                            },
                        )
                    }
                }
                if (song.platform == OnlinePlatform.NETEASE || song.platform == OnlinePlatform.QQ) {
                    item {
                        ActionRow(
                            icon = Icons.Default.Info,
                            label = "歌曲资料",
                            onClick = { overlay = 2 },
                        )
                    }
                }
                if (song.isOnline) {
                    item {
                        ActionRow(
                            icon = Icons.Default.Download,
                            label = "下载",
                            onClick = { overlay = 3 },
                        )
                    }
                    // 存到公共音乐文件夹：能被系统音乐、车机、别的播放器看到（和「下载」的离线缓存不同）
                    item {
                        ActionRow(
                            icon = Icons.Default.Folder,
                            label = "保存到手机 · Music/$folder",
                            onClick = {
                                container.mediaExporter.exportAll(listOf(song), "320", folder)
                                onDismiss()
                            },
                        )
                    }
                }
                if (onRemoveFromPlaylist != null) {
                    item {
                        ActionRow(
                            icon = Icons.Default.PlaylistRemove,
                            label = "从歌单移除",
                            onClick = {
                                onRemoveFromPlaylist()
                                onDismiss()
                            },
                        )
                    }
                }
                item {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                }
                item {
                    Text(
                        text = "添加到歌单",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                    )
                }
                // 「我喜欢」不是数据库里的歌单，是收藏的虚拟视图；
                // 以前这里只列自建歌单，用户找不到「我喜欢」这个默认歌单。
                item {
                    ActionRow(
                        icon = if (state.isFavorite) Icons.Default.Check else Icons.Default.Favorite,
                        label = "我喜欢的音乐",
                        tint = if (state.isFavorite) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                        onClick = { viewModel.toggleFavorite(song) },
                    )
                }
                if (state.playlists.isEmpty()) {
                    item {
                        Text(
                            text = "还没有自建歌单",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                } else {
                    items(state.playlists, key = { it.id }) { playlist ->
                        val isMember = playlist.id in state.memberPlaylistIds
                        ActionRow(
                            icon = if (isMember) Icons.Default.Check else Icons.AutoMirrored.Filled.QueueMusic,
                            label = playlist.name,
                            tint = if (isMember) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                            onClick = { viewModel.toggleMembership(song, playlist.id) },
                        )
                    }
                }
            }
        },
    )

    if (overlay == 1) {
        SimilarSongsDialog(song = song, container = container, onDismiss = { overlay = 0 })
    }
    if (overlay == 2) {
        SongFactsDialog(song = song, container = container, onDismiss = { overlay = 0 })
    }
    if (overlay == 3) {
        DownloadDialog(song = song, container = container, onDismiss = { overlay = 0 })
    }
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = LocalContentColor.current,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressFeedback(scale = 1f, dim = 0.06f)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
