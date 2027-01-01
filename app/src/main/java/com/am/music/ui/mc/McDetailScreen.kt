@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.am.music.ui.mc

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.data.mc.McBook
import com.am.music.data.mc.McChapter
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.theme.pressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * 书籍详情：封面资料、简介、标签、开始/继续阅读按钮与完整目录。
 * 目录用懒加载列表承载上千章，点击章节直接进入阅读器。
 */
@Composable
fun McDetailScreen(
    container: AppContainer,
    sourceId: String,
    bookId: String,
    onBack: () -> Unit,
    onOpenChapter: (chapterId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val api = container.mcApi
    var book by remember(sourceId, bookId) { mutableStateOf<McBook?>(null) }
    var sourceName by remember(sourceId, bookId) { mutableStateOf("") }
    var loading by remember(sourceId, bookId) { mutableStateOf(true) }
    var error by remember(sourceId, bookId) { mutableStateOf(false) }
    var tick by remember(sourceId, bookId) { mutableIntStateOf(0) }
    var showPredownloadDialog by remember(sourceId, bookId) { mutableStateOf(false) }
    val history by container.readingHistoryRepository.records.collectAsStateWithLifecycle()
    val predownloadStates by container.mcPredownloadManager.states.collectAsStateWithLifecycle()

    LaunchedEffect(sourceId, bookId, tick) {
        loading = true
        error = false
        coroutineScope {
            val b = async { api.book(sourceId, bookId) }
            val s = async { api.sources() }
            val loaded = b.await()
            book = loaded
            val all = s.await().orEmpty()
            sourceName = all.firstOrNull { it.id == (loaded?.sourceId ?: sourceId) }?.name.orEmpty()
            error = loaded == null
        }
        loading = false
    }

    val current = book
    val record = history.firstOrNull { it.sourceId == sourceId && it.bookId == bookId }
    val chapters = current?.chapters.orEmpty()
    val downloadState = current?.let { predownloadStates[it.key] }
    var cachedChapters by remember(sourceId, bookId) { mutableIntStateOf(0) }

    // 重新进详情页（包括杀进程重开）时把本地已预下载的章节数读回来；下载中不反复扫盘。
    LaunchedEffect(
        sourceId,
        bookId,
        current?.key,
        chapters.size,
        downloadState?.active,
        downloadState?.finished,
    ) {
        val b = current ?: return@LaunchedEffect
        cachedChapters = if (b.isManga) {
            0
        } else {
            withContext(Dispatchers.IO) {
                chapters.count { chapter ->
                    chapter.id.isNotBlank() && !chapter.locked &&
                        container.mcPredownloadStore.hasChapter(b.sourceId, b.id, chapter.id)
                }
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        McTopBar(
            title = current?.title?.takeIf { it.isNotBlank() } ?: "书籍详情",
            onBack = onBack,
        )
        when {
            loading && current == null -> McLoadingBox(height = 100.dp)
            error && current == null -> McMessage(
                text = "加载失败，请稍后重试",
                actionText = "重试",
                onAction = { tick++ },
            )
            current != null -> {
                val resumeChapter = record?.let { rec ->
                    chapters.firstOrNull { it.id == rec.chapterId } ?: chapters.firstOrNull()
                } ?: chapters.firstOrNull()
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = bottomBarInset() + 28.dp),
                ) {
                    item {
                        DetailHeader(
                            book = current,
                            sourceName = sourceName.ifBlank { mcSourceLabel(current.sourceId) },
                        )
                    }
                    item {
                        if (chapters.isNotEmpty()) {
                            val label = when {
                                record != null -> "继续阅读 · 第 ${record.chapterIndex} 章"
                                else -> "开始阅读 · 共 ${chapters.size} 章"
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 14.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(MaterialTheme.colorScheme.primary)
                                    .pressScale(0.97f)
                                    .clickable {
                                        resumeChapter?.let { onOpenChapter(it.id) }
                                    }
                                    .padding(vertical = 13.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 0.1.sp,
                                    ),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            }
                            if (!current.isManga) {
                                if (downloadState?.active == true) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp)
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                            .padding(horizontal = 16.dp, vertical = 13.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .pressScale(0.98f)
                                                .clickable {
                                                    container.mcPredownloadManager.cancel(current.key)
                                                },
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "取消预下载",
                                                style = MaterialTheme.typography.titleSmall.copy(
                                                    fontWeight = FontWeight.SemiBold,
                                                ),
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            Spacer(Modifier.weight(1f))
                                            Text(
                                                text = "${downloadState.done + downloadState.failed}/${downloadState.total} 章",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Spacer(Modifier.height(9.dp))
                                        val progress = if (downloadState.total > 0) {
                                            (downloadState.done + downloadState.failed).toFloat() /
                                                downloadState.total.toFloat()
                                        } else 0f
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(3.dp)
                                                .clip(RoundedCornerShape(50))
                                                .background(MaterialTheme.colorScheme.outlineVariant),
                                        ) {
                                            if (progress > 0f) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                                                        .height(3.dp)
                                                        .clip(RoundedCornerShape(50))
                                                        .background(MaterialTheme.colorScheme.primary),
                                                )
                                            }
                                        }
                                        if (downloadState.failed > 0) {
                                            Text(
                                                text = "${downloadState.failed} 章失败，完成后可重试",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(top = 8.dp),
                                            )
                                        }
                                    }
                                } else {
                                    val cachedTotal = maxOf(downloadState?.done ?: 0, cachedChapters)
                                    val buttonText = if (cachedTotal > 0) {
                                        "继续预下载 · 已缓存 $cachedTotal 章"
                                    } else {
                                        "预下载后续章节"
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                            .pressScale(0.97f)
                                            .clickable { showPredownloadDialog = true }
                                            .padding(vertical = 11.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = buttonText,
                                            style = MaterialTheme.typography.labelLarge.copy(
                                                fontWeight = FontWeight.Medium,
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                    if (downloadState?.finished == true && downloadState.failed > 0) {
                                        Text(
                                            text = "已预下载 ${downloadState.done} 章，${downloadState.failed} 章失败，可再次点击重试",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 7.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    item {
                        McSectionHeader(
                            title = "目录",
                            trailing = if (chapters.isNotEmpty()) "${chapters.size} 章" else "",
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    if (chapters.isEmpty()) {
                        item {
                            Text(
                                text = "暂无目录",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                            )
                        }
                    } else {
                        itemsIndexed(
                            chapters,
                            key = { index, chapter -> "${chapter.id}-$index" },
                        ) { index, chapter ->
                            ChapterRow(
                                index = index,
                                chapter = chapter,
                                current = record?.chapterId == chapter.id,
                                onClick = { onOpenChapter(chapter.id) },
                            )
                        }
                    }
                }
                if (showPredownloadDialog) {
                    val startIdx = record?.chapterId
                        ?.let { id -> chapters.indexOfFirst { it.id == id } }
                        ?.takeIf { it >= 0 } ?: 0
                    val candidates = chapters.drop(startIdx).filter { it.id.isNotBlank() && !it.locked }
                    val options = buildList {
                        if (candidates.size > 30) add(30)
                        if (candidates.size > 100) add(100)
                        if (candidates.isNotEmpty()) add(candidates.size)
                    }.distinct()
                    AmAlertDialog(
                        onDismissRequest = { showPredownloadDialog = false },
                        title = {
                            Text("预下载小说", style = MaterialTheme.typography.titleMedium)
                        },
                        text = {
                            Column {
                                Text(
                                    text = if (candidates.isEmpty()) {
                                        "没有可预下载的章节。"
                                    } else {
                                        val cachedTotal = maxOf(downloadState?.done ?: 0, cachedChapters)
                                        if (cachedTotal > 0) {
                                            "从第 ${startIdx + 1} 章开始，已缓存的 $cachedTotal 章会自动跳过。"
                                        } else {
                                            "从第 ${startIdx + 1} 章开始，已下载的章节会自动跳过。"
                                        }
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(10.dp))
                                options.forEach { count ->
                                    val label = if (count == candidates.size) {
                                        "全部剩余 $count 章"
                                    } else {
                                        "后续 $count 章"
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                            .pressScale(0.98f)
                                            .clickable {
                                                container.mcPredownloadManager.start(
                                                    current,
                                                    candidates.take(count),
                                                )
                                                showPredownloadDialog = false
                                            }
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showPredownloadDialog = false }) {
                                Text("关闭")
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailHeader(book: McBook, sourceName: String) {
    Column(modifier = Modifier.padding(horizontal = 20.dp)) {
        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Box(
                modifier = Modifier
                    .size(width = 108.dp, height = 150.dp)
                    .shadow(
                        elevation = 12.dp,
                        shape = McCoverShape,
                        ambientColor = Color.Black.copy(alpha = 0.18f),
                        spotColor = Color.Black.copy(alpha = 0.2f),
                    ),
            ) {
                McBookCover(
                    coverUrl = book.coverUrl,
                    title = book.title,
                    modifier = Modifier.matchParentSize(),
                )
            }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.2).sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (book.author.isNotBlank()) {
                    Text(
                        text = book.author,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 5.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                val meta = buildList {
                    add(mcKindLabel(book.kind))
                    val status = mcStatusLabel(book)
                    if (status.isNotBlank()) add(status)
                    if (sourceName.isNotBlank()) add(sourceName)
                    if (book.language.isNotBlank()) add(book.language)
                }.joinToString(" · ")
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (book.chapters.isNotEmpty()) {
                    Text(
                        text = "共 ${book.chapters.size} 章",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        if (book.tags.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                book.tags.take(12).forEach { tag -> McChip(text = tag) }
            }
        }
        if (book.description.isNotBlank()) {
            Text(
                text = book.description,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 23.sp),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                modifier = Modifier.padding(top = 14.dp),
            )
        }
    }
}

@Composable
private fun ChapterRow(
    index: Int,
    chapter: McChapter,
    current: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(0.99f)
            .clickable(enabled = !chapter.locked, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = (index + 1).toString(),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = if (current) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.66f)
            },
            modifier = Modifier.width(34.dp),
        )
        Text(
            text = buildString {
                if (chapter.volume.isNotBlank()) append("${chapter.volume} · ")
                append(chapter.title.ifBlank { "第 ${index + 1} 章" })
            },
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = if (chapter.locked) {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (chapter.locked) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = "未开放",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            )
        } else if (current) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = "上次读到",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
