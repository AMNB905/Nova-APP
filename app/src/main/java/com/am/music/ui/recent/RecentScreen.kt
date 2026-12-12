package com.am.music.ui.recent

import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.animateListItem
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.model.Song
import com.am.music.data.recent.PlayedSong
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.EmptyState
import com.am.music.ui.components.InlineLoading
import com.am.music.ui.components.SongActionsDialog
import com.am.music.ui.components.SongItem
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.SongListSkeleton
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.SearchField
import com.am.music.ui.components.rememberPlayAction
import com.am.music.ui.playlists.filterPlaylistSongs
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun RecentScreen(
    container: AppContainer,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: RecentViewModel = viewModel { RecentViewModel(container) },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val playbackState by container.playbackManager.state.collectAsStateWithLifecycle()
    var actionSong by remember { mutableStateOf<Song?>(null) }
    val playAction = rememberPlayAction(container)

    // 页内搜索：展开/收起有动画，筛选走 120ms 防抖 + 后台线程
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<Song>()) }
    var computing by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    LaunchedEffect(searching) {
        if (searching) {
            delay(80)
            searchFocus.requestFocus()
        } else {
            query = ""
            computing = false
            focusManager.clearFocus()
        }
    }

    LaunchedEffect(query, uiState.entries, searching) {
        if (!searching || query.isBlank()) {
            results = uiState.entries.map { it.song }
            computing = false
            return@LaunchedEffect
        }
        computing = true
        delay(120)
        val flat = uiState.entries.map { it.song }
        results = withContext(Dispatchers.Default) { filterPlaylistSongs(flat, query) }
        computing = false
    }

    Column(modifier.fillMaxSize().statusBarsPadding()) {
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
                text = "最近播放",
                style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
modifier = Modifier.weight(1f),
            )
            if (uiState.entries.isNotEmpty()) {
                MotionIconButton(onClick = {
                    searching = !searching
                }) {
                    Icon(
                        imageVector = if (searching) Icons.Default.Close else Icons.Default.Search,
                        contentDescription = if (searching) "关闭搜索" else "在最近播放里搜索",
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                }
                TextButton(onClick = viewModel::clear) {
                    Text("清空", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        // 搜索条从标题栏下面展开：高度和透明度一起动，与歌单详情页同一套手感
        AnimatedVisibility(
            visible = searching,
            enter = fadeIn(tween(Motion.EXIT)) +
                expandVertically(
                    animationSpec = tween(Motion.ENTER, easing = Motion.EmphasizedDecel),
                    expandFrom = Alignment.Top,
                ),
            exit = fadeOut(tween(Motion.FAST)) +
                shrinkVertically(
                    animationSpec = tween(Motion.EXIT, easing = Motion.EmphasizedAccel),
                    shrinkTowards = Alignment.Top,
                ),
        ) {
            Column {
                Spacer(Modifier.height(4.dp))
                SearchField(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = "搜歌名、歌手、专辑",
                    onClear = { query = "" },
                    focusRequester = searchFocus,
                )
                val progressAlpha by animateFloatAsState(
                    targetValue = if (computing) 1f else 0f,
                    animationSpec = tween(Motion.FAST),
                    label = "recentSearchProgress",
                )
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 5.dp)
                        .height(1.dp)
                        .alpha(progressAlpha),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        // 骨架 → 空态 → 列表：三种状态之间淡入淡出，别让整屏内容硬替换
        val phase = when {
            uiState.isLoading -> 0
            uiState.entries.isEmpty() -> 1
            else -> 2
        }
        Crossfade(targetState = phase, animationSpec = tween(Motion.SWAP), label = "recentPhase") { stage ->
        when (stage) {
            0 -> Column(Modifier.fillMaxSize()) {
                InlineLoading("正在读取播放记录…")
                SongListSkeleton(rows = 5)
            }
            1 -> EmptyState(
                title = "还没有播放记录",
                subtitle = "听过的歌会出现在这",
            )
            else -> {
                // 记录不设上限之后，光按时间倒序会变成一条读不完的长河；
                // 按「今天 / 昨天 / 最近 7 天 / 最近 30 天 / 更早」分段，翻旧歌才有着力点
                val flatSongs = remember(uiState.entries) { uiState.entries.map { it.song } }
                val sections = remember(uiState.entries) { groupRecentByDay(uiState.entries) }
                val searchActive = searching && query.isNotBlank()
                val searchList = if (searchActive) results else flatSongs
                if (searchActive && !computing && results.isEmpty()) {
                    EmptyState(
                        title = "没找到「$query」",
                        subtitle = "换个词试试",
                        modifier = Modifier.fillMaxSize(),
                    )
                } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomBarInset())) {
                    if (searchActive) {
                        itemsIndexed(
                            searchList,
                            key = { _, song -> "search-" + song.key },
                        ) { index, song ->
                            SongItem(
                                song = song,
                                isCurrent = playbackState.currentSong?.key == song.key,
                                onClick = { playAction(searchList, index) },
                                onMoreClick = { actionSong = song },
                                modifier = animateListItem(),
                            )
                        }
                    }
                    sections.takeUnless { searchActive }?.forEach { section ->
                        item(key = "recent-hdr-${section.label}") {
                            RecentSectionHeader(section)
                        }
                        items(section.entries, key = { "${section.label}-${it.song.key}" }) { entry ->
                            val index = flatSongs.indexOfFirst { it.key == entry.song.key }
                            // animateItem：删掉一首时下面的行滑上来补位，而不是「啪」地跳一格
                            SongItem(
                                song = entry.song,
                                isCurrent = playbackState.currentSong?.key == entry.song.key,
                                onClick = { if (index >= 0) playAction(flatSongs, index) },
                                onMoreClick = { actionSong = entry.song },
                                modifier = animateListItem(),
                            )
                        }
                    }
                }
            }
        }
        }
    }

    actionSong?.let { song ->
        SongActionsDialog(
            song = song,
            container = container,
            onDismiss = { actionSong = null },
        )
    }
}

/** 最近页的分段：一段一个标题，条目保持原顺序（新→旧）。 */
private data class RecentSection(val label: String, val entries: List<PlayedSong>)

private fun groupRecentByDay(entries: List<PlayedSong>): List<RecentSection> {
    if (entries.isEmpty()) return emptyList()
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    // LinkedHashMap：分段顺序跟着记录顺序走，不会出现「更早」跑到「今天」前面
    val groups = LinkedHashMap<String, MutableList<PlayedSong>>()
    entries.forEach { entry ->
        val day = Instant.ofEpochMilli(entry.playedAt).atZone(zone).toLocalDate()
        val label = when {
            day == today -> "今天"
            day == today.minusDays(1) -> "昨天"
            day.isAfter(today.minusDays(7)) -> "最近 7 天"
            day.isAfter(today.minusDays(30)) -> "最近 30 天"
            else -> "更早"
        }
        groups.getOrPut(label) { mutableListOf() }.add(entry)
    }
    return groups.map { (label, list) -> RecentSection(label, list) }
}

@Composable
private fun RecentSectionHeader(section: RecentSection) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(top = 12.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = section.label,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${section.entries.size} 首",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}






