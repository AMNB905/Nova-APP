package com.am.music.ui.mc

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.data.mc.McBook
import com.am.music.data.mc.ReadingRecord
import com.am.music.ui.components.DrawerOpenButton
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.SearchField
import com.am.music.ui.components.SectionSwitchBarHeight
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 漫画小说首页：热门 / 小说 / 漫画 / 书架 四个 tab。
 *
 * 顶部搜索框和影视共用同一套交互，数据全部来自 Nova 后端 /mc/api；
 * 底部液态玻璃 Tab 栏由根布局提供，选中态由根布局持有并传入。
 */
@Composable
fun McHomeScreen(
    container: AppContainer,
    onOpenBook: (McBook) -> Unit,
    onContinueReading: (ReadingRecord) -> Unit,
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
    searchState: McSearchState = remember { McSearchState() },
    searchScope: CoroutineScope = rememberCoroutineScope(),
) {
    val api = container.mcApi
    val tab = selectedTab.coerceIn(0, 3)
    val records by container.readingHistoryRepository.records.collectAsStateWithLifecycle()

    // ---- 搜索会话由 AppNavGraph 持有，进详情/阅读器返回后仍停在搜索结果页 ----
    val state = searchState
    val focusRequester = remember { FocusRequester() }

    fun doSearch(keyword: String) {
        val kw = keyword.trim()
        if (kw.isEmpty()) return
        state.job?.cancel()
        state.keyword = kw
        state.items = null
        state.error = false
        state.loading = true
        state.kindFilter = 0
        state.job = searchScope.launch {
            val res = api.search(kw, limit = 30, totalLimit = 80)
            if (state.keyword != kw) return@launch
            if (res == null) {
                state.error = true
            } else {
                state.items = res.items
            }
            state.loading = false
        }
    }

    fun closeSearch() {
        state.reset()
    }

    LaunchedEffect(state.open, state.pendingFocus) {
        if (state.open && state.pendingFocus) {
            delay(160)
            runCatching { focusRequester.requestFocus() }
            state.pendingFocus = false
        }
    }

    BackHandler(enabled = state.open || state.active) {
        closeSearch()
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 顶部分区切换由根布局固定在壳层，这里留出切换条高度
        Spacer(Modifier.height(statusBarTopPadding() + SectionSwitchBarHeight))
        McTopBar(
            title = "漫画小说",
            applyTopInset = false,
            actions = {
                val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
                if (!landscape) DrawerOpenButton(container)
                MotionIconButton(
                    onClick = {
                        if (state.open) {
                            closeSearch()
                        } else {
                            state.open = true
                            state.pendingFocus = true
                        }
                    },
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = if (state.open) Icons.Default.Close else Icons.Default.Search,
                        contentDescription = if (state.open) "关闭搜索" else "搜索",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
            },
        )

        AnimatedVisibility(visible = state.open) {
            Column {
                SearchField(
                    query = state.query,
                    onQueryChange = { state.query = it },
                    placeholder = "搜索小说、漫画、作者",
                    onClear = { state.query = "" },
                    onSearch = { doSearch(state.query) },
                    focusRequester = focusRequester,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Spacer(Modifier.height(8.dp))
            }
        }

        if (state.active) {
            SearchResults(
                items = state.items,
                loading = state.loading,
                error = state.error,
                kindFilter = state.kindFilter,
                onKindFilter = { state.kindFilter = it },
                onRetry = { doSearch(state.keyword.ifEmpty { state.query }) },
                onOpen = onOpenBook,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.height(4.dp))
            AnimatedContent(
                targetState = tab,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                transitionSpec = {
                    val forward = targetState > initialState
                    val slideIn = spring<IntOffset>(dampingRatio = 1f, stiffness = 420f)
                    if (forward) {
                        (slideInHorizontally(slideIn) { it / 10 } + fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally(tween(160)) { -it / 12 } + fadeOut(tween(140)))
                    } else {
                        (slideInHorizontally(slideIn) { -it / 10 } + fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally(tween(160)) { it / 12 } + fadeOut(tween(140)))
                    }
                },
                label = "mcTabContent",
            ) { currentTab ->
                when (currentTab) {
                    0 -> McHotTab(
                        container = container,
                        onOpenBook = onOpenBook,
                        modifier = Modifier.fillMaxSize(),
                    )
                    1 -> McKindTab(
                        container = container,
                        kind = "novel",
                        onOpenBook = onOpenBook,
                        modifier = Modifier.fillMaxSize(),
                    )
                    2 -> McKindTab(
                        container = container,
                        kind = "manga",
                        onOpenBook = onOpenBook,
                        modifier = Modifier.fillMaxSize(),
                    )
                    else -> McShelfTab(
                        records = records,
                        onContinue = onContinueReading,
                        onOpenDetail = { r ->
                            onOpenBook(
                                McBook(
                                    sourceId = r.sourceId,
                                    id = r.bookId,
                                    kind = r.kind,
                                    title = r.title,
                                    author = r.author,
                                    coverUrl = r.cover,
                                ),
                            )
                        },
                        onRemove = { container.readingHistoryRepository.remove(it.sourceId, it.bookId) },
                        onClear = { container.readingHistoryRepository.clear() },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchResults(
    items: List<McBook>?,
    loading: Boolean,
    error: Boolean,
    kindFilter: Int,
    onKindFilter: (Int) -> Unit,
    onRetry: () -> Unit,
    onOpen: (McBook) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val novelCount = items?.count { !it.isManga } ?: 0
            val mangaCount = items?.count { it.isManga } ?: 0
            McChip(
                text = if (items != null) "全部 ${items.size}" else "全部",
                selected = kindFilter == 0,
                onClick = { onKindFilter(0) },
            )
            McChip(
                text = if (items != null) "小说 $novelCount" else "小说",
                selected = kindFilter == 1,
                onClick = { onKindFilter(1) },
            )
            McChip(
                text = if (items != null) "漫画 $mangaCount" else "漫画",
                selected = kindFilter == 2,
                onClick = { onKindFilter(2) },
            )
        }
        when {
            loading && items == null -> McLoadingBox(Modifier.fillMaxWidth(), height = 90.dp)
            error -> McMessage(
                text = "搜索失败，请检查网络后重试",
                actionText = "重试",
                onAction = onRetry,
            )
            items != null -> {
                val shown = when (kindFilter) {
                    1 -> items.filter { !it.isManga }
                    2 -> items.filter { it.isManga }
                    else -> items
                }.distinctBy { it.key }
                if (shown.isEmpty()) {
                    McMessage("没有找到可阅读的内容，换个关键词试试")
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(
                            top = 4.dp,
                            bottom = 28.dp + bottomBarInset(),
                        ),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(shown, key = { it.key }) { book ->
                            McBookRow(
                                book = book,
                                onClick = { onOpen(book) },
                            )
                        }
                    }
                }
            }
        }
    }
}
