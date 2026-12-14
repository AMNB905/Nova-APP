package com.am.music.ui.playlists

import com.am.music.ui.theme.Radius
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.am.music.AppContainer
import com.am.music.playback.PlaybackNotice
import com.am.music.data.db.PlaylistWithCount
import com.am.music.data.settings.PlaylistViewMode
import com.am.music.data.playlist.PlaylistCovers
import com.am.music.ui.components.DrawerOpenButton
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.SkeletonBlock
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.rememberCoverModel
import com.am.music.ui.components.rememberUriModel
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.playlistcover.CoverCropDialog
import com.am.music.ui.playlistcover.MediaPickerDialog
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressScale
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.am.music.ui.theme.Layout

@Composable
internal fun posterEnter(index: Int): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay((index.coerceIn(0, 11) * 55).toLong())
        progress.animateTo(1f, tween(durationMillis = Motion.SLOW, easing = Motion.EmphasizedDecel))
    }
    return Modifier.graphicsLayer {
        // 在 layer 里读 progress.value：每帧只重画这一层，不会让整个网格重组
        alpha = progress.value
        translationY = (1f - progress.value) * 24.dp.toPx()
        val s = 0.94f + 0.06f * progress.value
        scaleX = s
        scaleY = s
    }
}

/**
 * 墙上的一张海报。
 *
 * 封面优先级：**自定义封面 > 第一首歌的封面（在线 coverUrl / 本地 uri）> 图标占位**。
 * 三者都画在同一块方形里，所以墙的网格永远整齐，不会因为某个歌单没封面就塌一格。
 * 名字最多两行——一行放不下就省略，宁可少写字也别把墙拉得参差不齐。
 */
/** 歌单墙的骨架格：和真格子同尺寸（方版 + 两行字），读库那一下不至于先闪一屏空白。 */
@Composable
internal fun PosterSkeleton(index: Int, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(posterEnter(index)),
    ) {
        SkeletonBlock(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
            corner = Layout.ArtRadius,
        )
        SkeletonBlock(
            modifier = Modifier
                .padding(top = 7.dp)
                .fillMaxWidth(0.72f)
                .height(12.dp),
        )
        SkeletonBlock(
            modifier = Modifier
                .padding(top = 6.dp)
                .fillMaxWidth(0.34f)
                .height(9.dp),
        )
    }
}

@Composable
/**
 * 唱片架视图：整个歌单页换成一条斜着摆的架子，看的是同一批歌单。
 *
 * 和海报墙并存而不是替换——墙适合「找」，架子适合「翻」。
 * 两边的入口（我喜欢 / 最近播放）也一起进来，翻的时候不会在架子尽头断掉。
 */
internal fun PlaylistsShelfView(
    uiState: PlaylistsUiState,
    container: AppContainer,
    showRecent: Boolean,
    onFavoritesClick: () -> Unit,
    onRecentClick: () -> Unit,
    onShowRecent: () -> Unit,
    onPlaylistClick: (Long) -> Unit,
    onImport: () -> Unit,
    onCreate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val favoriteTint = MaterialTheme.colorScheme.onPrimary
    val favoriteBackground = MaterialTheme.colorScheme.primary
    val entries = remember(uiState, showRecent, favoriteTint, favoriteBackground) {
        buildList {
            add(
                ShelfEntry(
                    key = "favorites",
                    title = "我喜欢的音乐",
                    subtitle = "${uiState.favoriteCount} 首",
                    onOpen = onFavoritesClick,
                    placeholder = Icons.Default.Favorite,
                    placeholderTint = favoriteTint,
                    placeholderBackground = favoriteBackground,
                ),
            )
            if (showRecent) {
                add(
                    ShelfEntry(
                        key = "recent",
                        title = "最近播放",
                        subtitle = "${uiState.recentCount} 首",
                        onOpen = onRecentClick,
                        placeholder = Icons.Default.History,
                    ),
                )
            }
            uiState.playlists.forEach { playlist ->
                add(
                    ShelfEntry(
                        key = "playlist-${playlist.id}",
                        title = playlist.name,
                        subtitle = "${playlist.songCount} 首",
                        onOpen = { onPlaylistClick(playlist.id) },
                        coverPath = playlist.coverPath,
                        coverUrl = playlist.coverUrl,
                        coverUri = playlist.firstUri,
                    ),
                )
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 24.dp,
                    end = 24.dp,
                    top = statusBarTopPadding() + 20.dp,
                    bottom = 6.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "歌单",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onImport) {
                Text("导入", style = MaterialTheme.typography.labelLarge)
            }
            TextButton(onClick = onCreate) {
                Text("新建", style = MaterialTheme.typography.labelLarge)
            }
            DrawerOpenButton(container)
        }
        if (!uiState.isLoading && !showRecent) {
            RecentHiddenHint(
                onShow = onShowRecent,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }
        if (uiState.isLoading) {
            // 架子是从库里读出来的，读之前先给一句话，别让人对着一片空白滑
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = "正在读取歌单…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            PlaylistShelf(
                entries = entries,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 20.dp + bottomBarInset()),
            )
        }
    }
}

@Composable
internal fun PosterTile(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverPath: String? = null,
    coverUrl: String? = null,
    coverUri: String? = null,
    placeholder: ImageVector = Icons.AutoMirrored.Filled.QueueMusic,
    placeholderTint: Color = MaterialTheme.colorScheme.secondary,
    placeholderBackground: Color = MaterialTheme.colorScheme.surfaceVariant,
    onPickCover: (() -> Unit)? = null,
    onClearCover: (() -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    // 「最近播放」这类固定入口没有改名/删除，但可以收起：给角上的 ⋮ 一条自己的菜单项
    onHide: (() -> Unit)? = null,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    // 按下去整张海报缩一点，松手弹回来——比只闪一下水波纹更像「拿起来又放下」
    Column(modifier = modifier.fillMaxWidth().pressScale()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(Layout.ArtRadius))
                .background(placeholderBackground)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = placeholder,
                contentDescription = null,
                modifier = Modifier.size(26.dp),
                tint = placeholderTint,
            )
            // 自定义封面是私有目录里的文件；文件被清理掉就当没设过，继续走兜底
            val custom = coverPath?.takeIf { File(it).isFile }?.let { Uri.fromFile(File(it)) }
            val model = rememberUriModel(custom)
                ?: rememberCoverModel(coverUrl)
                ?: rememberUriModel(coverUri?.let { Uri.parse(it) })
            if (model != null) {
                // 封面解码完再淡上来，别让墙在入场动画末尾「啪」地贴满一张图
                val context = LocalContext.current
                val request = remember(model) {
                    ImageRequest.Builder(context).data(model).crossfade(220).build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onClick),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (onPickCover != null || onRename != null || onDelete != null || onHide != null) {
                Box {
                    MotionIconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "更多操作",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        if (onPickCover != null) {
                            DropdownMenuItem(
                                text = { Text("设置封面") },
                                onClick = {
                                    menuExpanded = false
                                    onPickCover()
                                },
                            )
                        }
                        if (onClearCover != null) {
                            DropdownMenuItem(
                                text = { Text("恢复默认封面") },
                                onClick = {
                                    menuExpanded = false
                                    onClearCover()
                                },
                            )
                        }
                        if (onRename != null) {
                            DropdownMenuItem(
                                text = { Text("重命名") },
                                onClick = {
                                    menuExpanded = false
                                    onRename()
                                },
                            )
                        }
                        if (onDelete != null) {
                            DropdownMenuItem(
                                text = { Text("删除") },
                                onClick = {
                                    menuExpanded = false
                                    onDelete()
                                },
                            )
                        }
                        if (onHide != null) {
                            DropdownMenuItem(
                                text = { Text("隐藏「最近播放」") },
                                onClick = {
                                    menuExpanded = false
                                    onHide()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 「最近播放」被收起时的一行提示：入口不见了但记录还在，顺手给一条恢复的路。 */
@Composable
internal fun RecentHiddenHint(onShow: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "「最近播放」已隐藏，听歌记录照常保留",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onShow) {
            Text("恢复显示", style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** 「新建」也用一格方版：墙上的空位就是入口，比藏在标题栏里的按钮好找。 */
@Composable
internal fun NewPlaylistTile(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier = modifier.fillMaxWidth().pressScale()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(Layout.ArtRadius))
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline,
                    shape = RoundedCornerShape(Layout.ArtRadius),
                )
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = null,
                modifier = Modifier.size(26.dp),
                tint = MaterialTheme.colorScheme.secondary,
            )
        }
        Text(
            text = "新建歌单",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
internal fun PlaylistNameDialog(
    title: String,
    initialName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    AmAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(title)
        },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                placeholder = { Text("歌单名称") },
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.trim()) },
                enabled = name.isNotBlank(),
            ) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}







