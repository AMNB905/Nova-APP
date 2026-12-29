package com.am.music.ui.online

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.ui.components.CodaTrackListInset
import com.am.music.ui.components.CodaTrackRow
import com.am.music.ui.components.CodaTrackRowSkeleton
import com.am.music.ui.components.CodaTrackSeparator
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.theme.pressScale

/** 搜索页页边距（对齐 Coda Theme.Layout.contentInset = 20）。 */
internal val CodaSearchPageInset = 20.dp

/**
 * 移植 Coda SearchView / CollectionsView 的搜索范围选择：
 * 「综合」+ 各音源，横向滚动的 Coda 平台筛选胶囊——选中用强调色 14% 底 + 强调色字，
 * 未选中用 6% 中性底，按下缩到 94%。
 */
@Composable
internal fun CodaSearchScopeChips(
    columns: List<SearchColumn>,
    selected: OnlinePlatform?,
    onSelect: (OnlinePlatform?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = CodaSearchPageInset, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CodaScopeChip(
            label = "综合",
            platform = null,
            selected = selected == null,
            onClick = { onSelect(null) },
        )
        columns.forEach { column ->
            CodaScopeChip(
                label = column.platform.label,
                platform = column.platform,
                selected = selected == column.platform,
                onClick = { onSelect(column.platform) },
            )
        }
    }
}

@Composable
private fun CodaScopeChip(
    label: String,
    platform: OnlinePlatform?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val foreground = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val background = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    }
    Row(
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(50))
            .background(background)
            .pressScale(0.94f)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (platform != null) {
            CodaPlatformMark(platform = platform, size = 16.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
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

/**
 * 移植 Coda SearchView 的搜索结果列表（聚合模式）：
 * - 区块标题「单曲」21sp semibold + 结果数（等宽数字）
 * - 每条结果是 Coda TrackRow：48dp 封面、15sp 歌名、12sp 歌手、右侧时长；综合态在歌手前带音源徽标
 * - 单曲结果按当前范围（综合 / 单个音源）切换；失败音源给一行「重试」胶囊，不影响其它音源
 * - 加载中用与真实行同尺寸的 Coda 列表骨架；空结果显示搜索空态
 */
@Composable
internal fun CodaSearchResultList(
    columns: List<SearchColumn>,
    selectedScope: OnlinePlatform?,
    isSearching: Boolean,
    currentKey: String?,
    isPlaying: Boolean,
    onPlayAt: (Int) -> Unit,
    onRetry: (OnlinePlatform) -> Unit,
    onMore: (Song) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scopeColumn = selectedScope?.let { scope -> columns.firstOrNull { it.platform == scope } }
    val doneColumns = columns.filter { it.status == SearchColumnStatus.Done }
    val songs: List<Song> = if (selectedScope == null) {
        doneColumns.flatMap { it.songs }
    } else {
        scopeColumn?.songs.orEmpty()
    }
    // 综合顺序 = 列序里已回源的那些展开；单音源列表的下标要加上前面已回源音源的条数才是播放下标。
    val baseOffset = if (selectedScope == null) {
        0
    } else {
        columns.takeWhile { it.platform != selectedScope }
            .filter { it.status == SearchColumnStatus.Done }
            .sumOf { it.songs.size }
    }
    val failedColumns = if (selectedScope == null) {
        columns.filter { it.status == SearchColumnStatus.Failed }
    } else {
        listOfNotNull(scopeColumn?.takeIf { it.status == SearchColumnStatus.Failed })
    }
    val loading = if (selectedScope == null) {
        isSearching || columns.any { it.status == SearchColumnStatus.Loading }
    } else {
        scopeColumn?.status == SearchColumnStatus.Loading
    }
    val showSkeleton = songs.isEmpty() && loading
    val showEmpty = songs.isEmpty() && !loading && failedColumns.isEmpty()

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(bottom = 24.dp + bottomBarInset()),
    ) {
        item(key = "coda-search-header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CodaSearchPageInset)
                    .padding(top = 18.dp, bottom = 8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = "单曲",
                    style = TextStyle(
                        fontSize = 21.sp,
                        lineHeight = 27.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.2).sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                when {
                    songs.isNotEmpty() -> Text(
                        text = "${songs.size} 首",
                        style = TextStyle(
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontFeatureSettings = "tnum",
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    loading -> Text(
                        text = "搜索中…",
                        style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (failedColumns.isNotEmpty()) {
            item(key = "coda-search-failures") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = CodaSearchPageInset)
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    failedColumns.forEach { column ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${column.platform.label}搜索失败",
                                style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "重试",
                                style = TextStyle(
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                    .pressScale(0.94f)
                                    .clickable { onRetry(column.platform) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }

        if (showSkeleton) {
            items(6) { index ->
                Box(Modifier.padding(horizontal = CodaTrackListInset)) {
                    CodaTrackRowSkeleton()
                    if (index < 5) {
                        CodaTrackSeparator(modifier = Modifier.align(Alignment.BottomStart))
                    }
                }
            }
        } else if (showEmpty) {
            item(key = "coda-search-empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = CodaSearchPageInset)
                        .padding(top = 28.dp, bottom = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        modifier = Modifier.size(34.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "没有找到相关结果",
                        style = TextStyle(
                            fontSize = 16.sp,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = "换个关键词，或切换上面的音源范围试试",
                        style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else if (songs.isNotEmpty()) {
            itemsIndexed(
                songs,
                key = { index, song ->
                    "${selectedScope?.key ?: "all"}-${song.platform?.key ?: ""}-${song.key}@$index"
                },
            ) { index, song ->
                Box(Modifier.padding(horizontal = CodaTrackListInset)) {
                    CodaTrackRow(
                        song = song,
                        isCurrent = currentKey != null && currentKey == song.key,
                        isPlaying = isPlaying,
                        showPlatformMark = selectedScope == null,
                        onClick = { onPlayAt(baseOffset + index) },
                        onLongClick = { onMore(song) },
                        separator = index < songs.lastIndex,
                    )
                }
            }
        }

        if (selectedScope == null && loading && songs.isNotEmpty()) {
            item(key = "coda-search-more-loading") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = CodaSearchPageInset)
                        .padding(top = 12.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 1.8.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "正在搜索其他音源…",
                        style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}