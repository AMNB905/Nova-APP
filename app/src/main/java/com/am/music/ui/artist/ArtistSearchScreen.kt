package com.am.music.ui.artist

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.model.OnlinePlatform
import com.am.music.ui.components.Chip
import com.am.music.ui.components.EmptyState
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.SearchField
import com.am.music.ui.components.SongListSkeleton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.Motion
import kotlinx.coroutines.delay

/**
 * 歌手搜索页。
 *
 * 两个入口共用：侧边栏「歌手」进来是空白搜索；点某首歌的歌手名进来带着名字，
 * 这时先搜一遍，能唯一定位就直接落到歌手主页，不必让用户再从列表里挑一次。
 */
@Composable
fun ArtistSearchScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenArtist: (OnlinePlatform, String, String) -> Unit,
    initialQuery: String = "",
    initialPlatform: OnlinePlatform? = null,
    /** 名字自动命中时的打开方式：默认和手动点选一样，导航层可以在这里把搜索页摘出返回栈。 */
    onAutoOpenArtist: ((OnlinePlatform, String, String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    viewModel: ArtistSearchViewModel = viewModel { ArtistSearchViewModel(container, initialPlatform) },
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val openAuto = onAutoOpenArtist ?: onOpenArtist

    // 首搜与「自动落到主页」各只做一次。两个标记都放在 ViewModel 里：
    // 从主页返回时这一页会重新组合，remember 早没了，之前就是因为这个又被弹回主页，
    // 表现就是「进了歌手页出不来」。
    LaunchedEffect(Unit) {
        if (viewModel.entered) return@LaunchedEffect
        viewModel.markEntered()
        if (initialQuery.isNotBlank()) {
            viewModel.searchNow(initialQuery)
        } else {
            delay(120)
            focus.requestFocus()
        }
    }

    // 唯一定位：同名（去空格标点后相等）或全场只有一个人，就直接进主页；否则让用户选
    LaunchedEffect(ui.searched, ui.total) {
        if (viewModel.autoOpenDone || !ui.searched || ui.total == 0) return@LaunchedEffect
        if (initialQuery.isBlank()) return@LaunchedEffect
        val all = ui.qq + ui.netease + ui.bodian + ui.kugou + ui.qishui
        val preferred = initialPlatform?.unified()
        // 从某首歌点进来时优先落到同音源的歌手主页，别把酷狗的歌跳去 QQ 歌手页
        val best = all.firstOrNull {
            it.platform.unified() == preferred && it.name.normalize() == initialQuery.normalize()
        } ?: all.firstOrNull { it.name.normalize() == initialQuery.normalize() }
            ?: all.singleOrNull()
            ?: all.firstOrNull {
                preferred != null && it.platform.unified() == preferred &&
                    all.count { s -> s.name == it.name } == 1
            }
        if (best != null) {
            viewModel.markAutoOpenDone()
            openAuto(best.platform, best.id, best.name)
        }
    }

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

        SearchField(
            query = ui.query,
            onQueryChange = viewModel::setQuery,
            placeholder = "搜歌手，多个音源一起搜",
            onClear = { viewModel.setQuery("") },
            onSearch = { viewModel.searchNow() },
            focusRequester = focus,
            modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
        )

        val phase = when {
            ui.loading && ui.total == 0 -> 0
            ui.failed -> 1
            ui.query.isBlank() -> 2
            ui.total == 0 && ui.searched -> 3
            else -> 4
        }
        Crossfade(targetState = phase, animationSpec = tween(Motion.SWAP), label = "artistSearchPhase") { stage ->
            when (stage) {
                0 -> Column(Modifier.fillMaxSize()) { SongListSkeleton(rows = 6) }
                1 -> EmptyState(
                    title = "没搜到，网络也不太顺",
                    modifier = Modifier.fillMaxSize(),
                )
                2 -> SearchStart(history = ui.history, onPick = viewModel::searchNow, onClearHistory = viewModel::clearHistory)
                3 -> EmptyState(
                    title = "没有叫「${ui.query.trim()}」的歌手",
                    modifier = Modifier.fillMaxSize(),
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = bottomBarInset().plus(12.dp)),
                ) {
                    if (ui.qq.isNotEmpty()) {
                        item(key = "hdr-qq") { ArtistSectionHeader("QQ音乐", "${ui.qq.size} 位") }
                        items(ui.qq, key = { "qq-${it.id}" }) { singer ->
                            SingerRow(singer = singer, onClick = { onOpenArtist(singer.platform, singer.id, singer.name) })
                        }
                    }
                    if (ui.netease.isNotEmpty()) {
                        item(key = "hdr-wy") { ArtistSectionHeader("网易云", "${ui.netease.size} 位") }
                        items(ui.netease, key = { "wy-${it.id}" }) { singer ->
                            SingerRow(singer = singer, onClick = { onOpenArtist(singer.platform, singer.id, singer.name) })
                        }
                    }
                    if (ui.bodian.isNotEmpty()) {
                        item(key = "hdr-bd") { ArtistSectionHeader("波点", "${ui.bodian.size} 位") }
                        items(ui.bodian, key = { "bd-${it.id}" }) { singer ->
                            SingerRow(singer = singer, onClick = { onOpenArtist(singer.platform, singer.id, singer.name) })
                        }
                    }
                    if (ui.kugou.isNotEmpty()) {
                        item(key = "hdr-kg") {
                            ArtistSectionHeader(ui.kugou.first().platform.label, "${ui.kugou.size} 位")
                        }
                        items(ui.kugou, key = { "kg-${it.platform.key}-${it.id}" }) { singer ->
                            SingerRow(singer = singer, onClick = { onOpenArtist(singer.platform, singer.id, singer.name) })
                        }
                    }
                    if (ui.qishui.isNotEmpty()) {
                        item(key = "hdr-qs") { ArtistSectionHeader("汽水音乐", "${ui.qishui.size} 位") }
                        items(ui.qishui, key = { "qs-${it.id}" }) { singer ->
                            SingerRow(singer = singer, onClick = { onOpenArtist(singer.platform, singer.id, singer.name) })
                        }
                    }
                }
            }
        }

        if (ui.failed) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = viewModel::retry) { Text("重试") }
            }
        }
    }
}

/** 空白态：最近搜过的歌手名，点一下直接搜。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchStart(
    history: List<String>,
    onPick: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    if (history.isEmpty()) {
        EmptyState(
            title = "搜歌手",
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "最近搜过",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onClearHistory) {
                Text("清空", style = MaterialTheme.typography.labelLarge)
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            history.forEach { word ->
                Chip(text = word, selected = false, onClick = { onPick(word) })
            }
        }
    }
}

/** 比对歌手名时忽略大小写、空格和常见标点：「周杰伦」=「周 杰伦」。 */
private fun String.normalize(): String =
    lowercase().filter { it.isLetterOrDigit() }