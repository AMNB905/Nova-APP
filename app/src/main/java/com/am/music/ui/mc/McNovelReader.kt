package com.am.music.ui.mc

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.data.mc.McBook
import com.am.music.data.mc.McChapterContent
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.statusBarTopPadding
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * 小说阅读器：按段落懒加载渲染正文（兼容公版书超长章节），
 * 顶栏与底栏使用半透明材质压在正文之上；滚动时持续记录章节内进度。
 */
@Composable
fun McNovelReader(
    book: McBook,
    content: McChapterContent,
    chapterIndex: Int,
    initialProgress: Float,
    onBack: () -> Unit,
    onPrev: (() -> Unit)?,
    onNext: (() -> Unit)?,
    onProgress: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val chapterTitle = content.chapter?.title?.takeIf { it.isNotBlank() }
        ?: book.chapters.getOrNull(chapterIndex)?.title
        ?: "第 ${chapterIndex + 1} 章"
    val paragraphs = remember(content) {
        content.text.replace("\r\n", "\n")
            .split(Regex("\\n+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }
    val listState = rememberLazyListState()
    var fontSize by rememberSaveable { mutableStateOf(18f) }
    val latestProgress = remember { mutableFloatStateOf(initialProgress.coerceIn(0f, 1f)) }
    val progressCallback by rememberUpdatedState(onProgress)

    // 进入章节时按上次进度定位（同章继续读时恢复位置）
    LaunchedEffect(content) {
        if (paragraphs.isNotEmpty() && initialProgress > 0.01f) {
            val target = ((paragraphs.size - 1) * initialProgress.coerceIn(0f, 1f)).toInt()
            listState.scrollToItem(target.coerceIn(0, paragraphs.lastIndex))
        } else {
            listState.scrollToItem(0)
        }
    }

    LaunchedEffect(listState, paragraphs.size) {
        if (paragraphs.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            if (total <= 1) 1f else {
                (listState.firstVisibleItemIndex.toFloat() / (total - 1).toFloat()).coerceIn(0f, 1f)
            }
        }.collectLatest { value ->
            latestProgress.floatValue = value
            delay(240)
            progressCallback(value)
        }
    }

    // 退出页面时把最后位置再写一次，避免防抖窗口内退出丢进度
    DisposableEffect(Unit) {
        onDispose { progressCallback(latestProgress.floatValue) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 24.dp,
                end = 24.dp,
                top = statusBarTopPadding() + 66.dp,
                bottom = 104.dp + 24.dp,
            ),
        ) {
            item(key = "title") {
                Text(
                    text = chapterTitle,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 24.sp,
                        lineHeight = 32.sp,
                        letterSpacing = (-0.4).sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            item(key = "meta") {
                Text(
                    text = buildString {
                        append("第 ${chapterIndex + 1} 章")
                        if (book.chapters.isNotEmpty()) append(" / 共 ${book.chapters.size} 章")
                        if (book.title.isNotBlank()) append(" · ${book.title}")
                    },
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.1.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp, bottom = 22.dp),
                )
            }
            if (paragraphs.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = "本章暂无正文",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                itemsIndexed(paragraphs) { index, paragraph ->
                    Text(
                        text = paragraph,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = fontSize.sp,
                            lineHeight = (fontSize * 1.78f).sp,
                            letterSpacing = 0.2.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f),
                        modifier = Modifier.padding(bottom = 14.dp),
                    )
                }
            }
        }

        // 顶部材质栏：正文从下面穿过，顶部渐隐过渡（Apple scroll edge 效果）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.surface,
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            MaterialTheme.colorScheme.surface.copy(alpha = 0f),
                        ),
                    ),
                )
                .padding(top = statusBarTopPadding(), bottom = 16.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 16.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MotionIconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 4.dp),
                ) {
                    Text(
                        text = book.title.ifBlank { chapterTitle },
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.1).sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = chapterTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                }
            }
        }

        // 底部材质操作栏：上一章 / 字号 / 下一章
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.surface.copy(alpha = 0f),
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            MaterialTheme.colorScheme.surface,
                        ),
                    ),
                )
                .navigationBarsPadding()
                .padding(top = 18.dp, bottom = 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                McChip(
                    text = "上一章",
                    enabled = onPrev != null,
                    onClick = onPrev,
                )
                Spacer(Modifier.weight(1f))
                McChip(
                    text = "A−",
                    enabled = fontSize > 14f,
                    onClick = { fontSize = (fontSize - 1.5f).coerceAtLeast(14f) },
                )
                Spacer(Modifier.width(8.dp))
                McChip(
                    text = "A+",
                    enabled = fontSize < 26f,
                    onClick = { fontSize = (fontSize + 1.5f).coerceAtMost(26f) },
                )
                Spacer(Modifier.weight(1f))
                McChip(
                    text = "下一章",
                    selected = true,
                    enabled = onNext != null,
                    onClick = onNext,
                )
            }
        }
    }
}
