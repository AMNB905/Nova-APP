package com.am.music.ui.online

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.AppContainer
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.data.online.OnlinePlaylist
import com.am.music.ui.components.AlbumArt
import com.am.music.ui.components.DrawerOpenButton
import com.am.music.ui.components.FadingImage
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.SkeletonBlock
import com.am.music.ui.components.rememberCoverModel
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressScale

/**
 * 推荐页（原在线页）的 Coda 风格部件。
 *
 * 版式对齐 Coda 的 iPhone 推荐页：大标题、专属精选推荐大卡片（下沿带封面模糊倒影）、
 * 平台徽标区块标题、三行横向歌曲栏，以及两行竖向卡片组成的横向歌单封面墙。
 * 颜色沿用 Nova 的主题色，只有平台徽标保留品牌色。
 */

private val PageInset = 20.dp
internal val CodaCoverRadius = 22.dp
private val CodaCoverGap = 16.dp
private val CodaColumnGap = 24.dp
private val CodaSongRowHeight = 58.dp

internal data class CodaFeaturedItem(
    val key: String,
    val coverUrl: String?,
    val title: String,
    val detail: String,
    val platform: OnlinePlatform,
    val onClick: () -> Unit,
)

private fun OnlinePlatform.markGlyph(): String = when (this) {
    OnlinePlatform.QQ -> "Q"
    OnlinePlatform.NETEASE -> "云"
    OnlinePlatform.QISHUI -> "汽"
    OnlinePlatform.BODIAN -> "波"
    OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> "酷"
}

private fun OnlinePlatform.markColor(): Color = when (this) {
    OnlinePlatform.QQ -> Color(0xFF2DBE75)
    OnlinePlatform.NETEASE -> Color(0xFFE13B3B)
    OnlinePlatform.QISHUI -> Color(0xFF11A88B)
    OnlinePlatform.BODIAN -> Color(0xFF6B5BFF)
    OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> Color(0xFF2F7DFF)
}

@Composable
internal fun CodaPlatformMark(
    platform: OnlinePlatform,
    size: Dp = 22.dp,
    modifier: Modifier = Modifier,
) {
    val unified = platform.unified()
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.30f))
            .background(unified.markColor()),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = unified.markGlyph(),
            color = Color.White,
            fontSize = (size.value * 0.50f).sp,
            lineHeight = (size.value * 0.62f).sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
internal fun CodaRecommendHeader(
    reachable: Boolean?,
    searchExpanded: Boolean,
    onToggleSearch: () -> Unit,
    onRecognize: () -> Unit,
    container: AppContainer,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PageInset)
            .padding(top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "推荐",
            style = TextStyle(
                fontSize = 30.sp,
                lineHeight = 36.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.6).sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (reachable == false) {
            Text(
                text = "离线",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 6.dp),
            )
        }
        MotionIconButton(
            onClick = onToggleSearch,
            modifier = Modifier.size(38.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = if (searchExpanded) "收起搜索" else "搜索",
                modifier = Modifier.size(19.dp),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.width(2.dp))
        RecognizePill(onClick = onRecognize)
        Spacer(Modifier.width(2.dp))
        DrawerOpenButton(container)
    }
}

@Composable
private fun RecognizePill(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
            .pressScale(0.94f)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.GraphicEq,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "识曲",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
internal fun CodaPlatformSelector(
    selected: OnlinePlatform,
    onSelect: (OnlinePlatform) -> Unit,
    modifier: Modifier = Modifier,
) {
    val current = selected.unified()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = PageInset)
            .padding(top = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OnlinePlatform.primaryEntries.forEachIndexed { index, platform ->
                if (index > 0) Spacer(Modifier.width(22.dp))
                val active = platform == current
                Column(
                    modifier = Modifier
                        .pressScale(0.95f)
                        .clickable { onSelect(platform) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = platform.label,
                        style = TextStyle(
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (active) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .height(2.dp)
                            .width(if (active) 18.dp else 0.dp)
                            .clip(RoundedCornerShape(1.dp))
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
    }
}

@Composable
internal fun CodaSearchSuggestions(
    history: List<String>,
    hotKeywords: List<String>,
    onClearHistory: () -> Unit,
    onWordClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (history.isEmpty() && hotKeywords.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp)) {
        if (history.isNotEmpty()) {
            CodaSuggestionRow(
                title = "最近搜索",
                action = "清空",
                words = history,
                onAction = onClearHistory,
                onWordClick = onWordClick,
            )
        }
        if (hotKeywords.isNotEmpty()) {
            if (history.isNotEmpty()) Spacer(Modifier.height(6.dp))
            CodaSuggestionRow(
                title = "热门搜索",
                words = hotKeywords,
                onWordClick = onWordClick,
            )
        }
    }
}

@Composable
private fun CodaSuggestionRow(
    title: String,
    words: List<String>,
    onWordClick: (String) -> Unit,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PageInset)
                .padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (action != null && onAction != null) {
                Text(
                    text = action,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onAction)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = PageInset),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            words.forEach { word ->
                Text(
                    text = word,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
                        .pressScale(0.94f)
                        .clickable { onWordClick(word) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
internal fun CodaSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    platform: OnlinePlatform? = null,
    platforms: List<OnlinePlatform> = emptyList(),
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val marks = (if (platforms.isNotEmpty()) platforms else listOfNotNull(platform))
        .map { it.unified() }
        .distinct()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = PageInset)
            .padding(top = 30.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (marks.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                marks.forEach { mark -> CodaPlatformMark(platform = mark, size = 20.dp) }
            }
            Spacer(Modifier.width(9.dp))
        }
        Text(
            text = title,
            style = TextStyle(
                fontSize = 21.sp,
                lineHeight = 27.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.2).sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .pressScale(0.94f)
                    .clickable(onClick = onAction)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
internal fun CodaThemeChips(
    themes: List<RecommendTheme>,
    selectedTag: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = PageInset)
            .padding(bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        themes.forEach { theme ->
            val selected = theme.tag == selectedTag
            val foreground = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            val background = if (selected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
            }
            Box(
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(50))
                    .background(background)
                    .pressScale(0.94f)
                    .clickable {
                        if (!selected) onSelect(theme.tag)
                    }
                    .padding(horizontal = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = theme.label,
                    style = TextStyle(
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = foreground,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun CodaThemeSkeleton(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = PageInset),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(3) {
            SkeletonBlock(
                modifier = Modifier.width(116.dp).height(116.dp),
                corner = CodaCoverRadius,
            )
        }
    }
}

@Composable
internal fun CodaFeaturedShelf(
    items: List<CodaFeaturedItem>,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = PageInset, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(items, key = { it.key }) { item ->
            CodaFeaturedCard(item)
        }
    }
}

@Composable
private fun CodaFeaturedCard(item: CodaFeaturedItem) {
    val shape = RoundedCornerShape(CodaCoverRadius)
    val model = rememberCoverModel(item.coverUrl)
    val textShadow = Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 1f), 5f)
    Box(
        modifier = Modifier
            .width(250.dp)
            .height(334.dp)
            .shadow(
                elevation = 10.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.16f),
                spotColor = Color.Black.copy(alpha = 0.18f),
            )
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .pressScale(0.985f)
            .clickable(onClick = item.onClick),
    ) {
        if (model != null) {
            // 封面向下翻折、放大并虚化，形成 Coda 大卡片标志性的下沿倒影
            FadingImage(
                model = model,
                contentScale = ContentScale.Crop,
                alpha = 0.82f,
                modifier = Modifier
                    .size(250.dp)
                    .offset(y = 250.dp * 0.66f)
                    .graphicsLayer {
                        scaleX = 2.3f
                        scaleY = -2.3f
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                    }
                    .blur(18.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded),
            )
            FadingImage(
                model = model,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .size(250.dp),
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.48f to Color.Transparent,
                        0.63f to Color.Black.copy(alpha = 0.20f),
                        0.80f to Color.Black.copy(alpha = 0.56f),
                        1f to Color.Black.copy(alpha = 0.86f),
                    ),
                ),
        )
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 16.dp, top = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CodaPlatformMark(platform = item.platform, size = 20.dp)
            Spacer(Modifier.width(7.dp))
            Text(
                text = item.platform.unified().label,
                style = TextStyle(
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    shadow = textShadow,
                ),
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            Text(
                text = "专属精选推荐",
                style = TextStyle(
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White.copy(alpha = 0.88f),
                    shadow = textShadow,
                ),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = item.title,
                style = TextStyle(
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    shadow = textShadow,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = item.detail,
                style = TextStyle(
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = Color.White.copy(alpha = 0.92f),
                    shadow = textShadow,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun CodaSongShelf(
    songs: List<Song>,
    currentKey: String?,
    onPlayIndex: (Int) -> Unit,
    onLongClick: (Song) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (songs.isEmpty()) return
    val rowsPerColumn = 3
    val columns = songs.chunked(rowsPerColumn)
    val listState = rememberLazyListState()
    LaunchedEffect(songs.firstOrNull()?.key) {
        listState.scrollToItem(0)
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columnWidth = (maxWidth - PageInset * 2 - 20.dp).coerceAtLeast(220.dp)
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = PageInset),
            horizontalArrangement = Arrangement.spacedBy(CodaColumnGap),
        ) {
            items(columns.size, key = { index -> "${columns[index].first().key}#$index" }) { columnIndex ->
                val column = columns[columnIndex]
                Column(Modifier.width(columnWidth)) {
                    column.forEachIndexed { rowIndex, song ->
                        val songIndex = columnIndex * rowsPerColumn + rowIndex
                        CodaSongRow(
                            song = song,
                            isCurrent = currentKey != null && currentKey == song.key,
                            onClick = { onPlayIndex(songIndex) },
                            onLongClick = { onLongClick(song) },
                        )
                        if (rowIndex < column.lastIndex) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CodaSongRow(
    song: Song,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val titleColor by animateColorAsState(
        targetValue = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(Motion.SWAP),
        label = "codaSongTitle",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(CodaSongRowHeight)
            .pressScale(0.985f)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AlbumArt(
            uri = song.artworkUri,
            songKey = song.key,
            size = 44.dp,
            shape = RoundedCornerShape(10.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = TextStyle(
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = song.artist,
                style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun CodaPlaylistShelf(
    playlists: List<OnlinePlaylist>,
    onOpen: (OnlinePlaylist) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (playlists.isEmpty()) return
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val cardWidth = ((maxWidth - PageInset * 2 - CodaCoverGap) / 2)
            .coerceAtMost(178.dp)
            .coerceAtLeast(120.dp)
        val titleHeight = 40.dp
        val metaHeight = 16.dp
        val cardHeight = cardWidth + 8.dp + titleHeight + 3.dp + metaHeight
        val columns = playlists.chunked(2)
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = PageInset),
            horizontalArrangement = Arrangement.spacedBy(CodaCoverGap),
        ) {
            items(columns.size, key = { index -> "${columns[index].first().key}#$index" }) { columnIndex ->
                Column(
                    modifier = Modifier.width(cardWidth),
                    verticalArrangement = Arrangement.spacedBy(CodaColumnGap),
                ) {
                    columns[columnIndex].forEach { playlist ->
                        CodaPlaylistCard(
                            playlist = playlist,
                            width = cardWidth,
                            titleHeight = titleHeight,
                            onClick = { onOpen(playlist) },
                        )
                    }
                    if (columns[columnIndex].size == 1) {
                        Spacer(Modifier.height(cardHeight))
                    }
                }
            }
        }
    }
}

@Composable
private fun CodaPlaylistCard(
    playlist: OnlinePlaylist,
    width: Dp,
    titleHeight: Dp,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(CodaCoverRadius)
    Column(
        modifier = Modifier
            .width(width)
            .pressScale(0.97f)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .size(width)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f),
                modifier = Modifier.size(24.dp),
            )
            if (playlist.coverUrl != null) {
                FadingImage(
                    model = rememberCoverModel(playlist.coverUrl),
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(titleHeight),
        ) {
            Text(
                text = playlist.name,
                style = TextStyle(
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.1).sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = buildList {
                if (playlist.trackCount > 0) add("${playlist.trackCount} 首")
                if (playlist.playCount > 0) add("${formatCount(playlist.playCount)} 播放")
            }.joinToString(" · ").ifBlank { playlist.creator },
            style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun CodaEmptyState(
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = PageInset)
            .padding(top = 34.dp, bottom = 20.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = actionLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
                .pressScale(0.95f)
                .clickable(onClick = onAction)
                .padding(horizontal = 16.dp, vertical = 9.dp),
        )
    }
}

@Composable
internal fun CodaFeaturedSkeleton(modifier: Modifier = Modifier) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = PageInset, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(2) { index ->
            SkeletonBlock(
                modifier = Modifier
                    .width(if (index == 0) 250.dp else 140.dp)
                    .height(334.dp),
                corner = CodaCoverRadius,
            )
        }
    }
}

@Composable
internal fun CodaPlaylistSkeleton(modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val cardWidth = ((maxWidth - PageInset * 2 - CodaCoverGap) / 2)
            .coerceAtMost(178.dp)
            .coerceAtLeast(120.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PageInset),
            horizontalArrangement = Arrangement.spacedBy(CodaCoverGap),
        ) {
            repeat(2) {
                Column(Modifier.width(cardWidth)) {
                    repeat(2) { row ->
                        SkeletonBlock(
                            modifier = Modifier.size(cardWidth),
                            corner = CodaCoverRadius,
                        )
                        Spacer(Modifier.height(8.dp))
                        SkeletonBlock(
                            modifier = Modifier
                                .fillMaxWidth(0.88f)
                                .height(16.dp),
                            corner = 4.dp,
                        )
                        Spacer(Modifier.height(6.dp))
                        SkeletonBlock(
                            modifier = Modifier
                                .fillMaxWidth(0.58f)
                                .height(12.dp),
                            corner = 4.dp,
                        )
                        if (row == 0) Spacer(Modifier.height(18.dp))
                    }
                }
            }
        }
    }
}