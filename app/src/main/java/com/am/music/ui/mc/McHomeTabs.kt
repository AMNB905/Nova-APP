package com.am.music.ui.mc

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.AppContainer
import com.am.music.data.mc.McBook
import com.am.music.data.mc.ReadingRecord
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.theme.pressScale

/** 热门 tab：热门小说 + 热门漫画两组横向封面，一次请求后端聚合好的 /mc/api/hot。 */
@Composable
internal fun McHotTab(
    container: AppContainer,
    onOpenBook: (McBook) -> Unit,
    modifier: Modifier = Modifier,
) {
    val api = container.mcApi
    var tick by remember { mutableIntStateOf(0) }
    var novels by remember { mutableStateOf<List<McBook>?>(null) }
    var manga by remember { mutableStateOf<List<McBook>?>(null) }
    var error by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(tick) {
        loading = true
        error = false
        novels = null
        manga = null
        val hot = api.hot()
        if (hot == null) {
            error = true
        } else {
            novels = hot.novels
            manga = hot.manga
        }
        loading = false
    }

    when {
        error -> McMessage(
            text = "热门内容加载失败，请检查网络后重试",
            actionText = "重试",
            onAction = { tick++ },
            modifier = modifier,
        )
        loading && novels == null && manga == null -> McLoadingBox(modifier, height = 120.dp)
        else -> LazyColumn(
            modifier = modifier,
            contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp + bottomBarInset()),
        ) {
            item {
                McSectionHeader(
                    title = "热门小说",
                    trailing = if (novels != null) "${novels?.size ?: 0} 本" else "",
                )
            }
            item {
                when {
                    novels == null -> McLoadingBox(height = 18.dp)
                    novels.isNullOrEmpty() -> Text(
                        text = "暂时没有找到热门小说",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                    else -> LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(novels.orEmpty(), key = { it.key }) { book ->
                            McBookCard(
                                book = book,
                                onClick = { onOpenBook(book) },
                                modifier = Modifier.width(116.dp),
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(14.dp)) }
            item {
                McSectionHeader(
                    title = "热门漫画",
                    trailing = if (manga != null) "${manga?.size ?: 0} 部" else "",
                )
            }
            item {
                when {
                    manga == null -> McLoadingBox(height = 18.dp)
                    manga.isNullOrEmpty() -> Text(
                        text = "暂时没有找到热门漫画",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                    else -> LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(manga.orEmpty(), key = { it.key }) { book ->
                            McBookCard(
                                book = book,
                                onClick = { onOpenBook(book) },
                                modifier = Modifier.width(116.dp),
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
            item {
                Text(
                    text = "热门结果来自笔趣阁与 MangaDex；搜索已接入书海阁、笔趣阁5、拷贝漫画等更多小说漫画源。",
                    style = MaterialTheme.typography.labelSmall.copy(lineHeight = 17.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        }
    }
}

/** 小说 / 漫画分类页：按 kind 展示同组热门书籍的纵向列表。 */
@Composable
internal fun McKindTab(
    container: AppContainer,
    kind: String,
    onOpenBook: (McBook) -> Unit,
    modifier: Modifier = Modifier,
) {
    val api = container.mcApi
    val isManga = kind == "manga"
    var tick by remember { mutableIntStateOf(0) }
    var books by remember { mutableStateOf<List<McBook>?>(null) }
    var error by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(kind, tick) {
        loading = true
        error = false
        books = null
        val hot = api.hot()
        val loaded = when {
            hot == null -> null
            isManga -> hot.manga
            else -> hot.novels
        }
        if (loaded == null) error = true else books = loaded
        loading = false
    }

    when {
        error -> McMessage(
            text = if (isManga) "漫画加载失败，请检查网络后重试" else "小说加载失败，请检查网络后重试",
            actionText = "重试",
            onAction = { tick++ },
            modifier = modifier,
        )
        loading && books == null -> McLoadingBox(modifier, height = 110.dp)
        else -> LazyColumn(
            modifier = modifier,
            contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp + bottomBarInset()),
        ) {
            item {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                    Text(
                        text = if (isManga) "热门漫画" else "热门小说",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.2).sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (isManga) {
                            "来自 MangaDex 的近期热门作品，打开即可按话翻页阅读。"
                        } else {
                            "来自笔趣阁等书源的近期热门作品，支持整本目录与正文阅读。"
                        },
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
            val list = books.orEmpty()
            if (list.isEmpty()) {
                item { McMessage("暂时没有热门内容") }
            } else {
                items(list, key = { it.key }) { book ->
                    McBookRow(book = book, onClick = { onOpenBook(book) })
                }
            }
        }
    }
}

/** 书架 tab：阅读历史 + 断点续读进度。 */
@Composable
internal fun McShelfTab(
    records: List<ReadingRecord>,
    onContinue: (ReadingRecord) -> Unit,
    onOpenDetail: (ReadingRecord) -> Unit,
    onRemove: (ReadingRecord) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmClear by remember { mutableStateOf(false) }
    if (records.isEmpty()) {
        McMessage("还没有阅读记录\n去热门里找一本开始阅读吧", modifier)
        return
    }
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 2.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "书架 · ${records.size} 本",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            McChip(text = "清空", onClick = { confirmClear = true })
        }
        LazyColumn(
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = 4.dp,
                bottom = 28.dp + bottomBarInset(),
            ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(records, key = { it.key }) { record ->
                ShelfRow(
                    record = record,
                    onClick = { onContinue(record) },
                    onDetail = { onOpenDetail(record) },
                    onRemove = { onRemove(record) },
                )
            }
        }
    }
    if (confirmClear) {
        AmAlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空书架") },
            text = { Text("清空后所有阅读记录和进度都会丢失，确定继续？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClear()
                    },
                ) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun ShelfRow(
    record: ReadingRecord,
    onClick: () -> Unit,
    onDetail: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(0.985f)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = 58.dp, height = 78.dp)
                .shadow(
                    elevation = 4.dp,
                    shape = RoundedCornerShape(10.dp),
                    ambientColor = Color.Black.copy(alpha = 0.14f),
                    spotColor = Color.Black.copy(alpha = 0.16f),
                ),
        ) {
            McBookCover(
                coverUrl = record.cover,
                title = record.title,
                modifier = Modifier.matchParentSize().clip(RoundedCornerShape(10.dp)),
                shape = RoundedCornerShape(10.dp),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(Color.Black.copy(alpha = 0.35f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(record.progress.coerceIn(0f, 1f))
                        .height(3.dp)
                        .background(MaterialTheme.colorScheme.onSurface),
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = record.title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val chapterLabel = buildString {
                append("第 ${record.chapterIndex} 章")
                if (record.chapterCount > 0) append(" / 共 ${record.chapterCount} 章")
                if (record.chapterTitle.isNotBlank()) append(" · ${record.chapterTitle}")
            }
            Text(
                text = chapterLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
            Text(
                text = "${if (record.isManga) "看到" else "读到"} ${(record.progress * 100).toInt().coerceIn(0, 100)}% · ${mcKindLabel(record.kind)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(modifier = Modifier.padding(top = 2.dp)) {
                TextButton(onClick = onDetail, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("详情", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = onRemove, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("移除", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
