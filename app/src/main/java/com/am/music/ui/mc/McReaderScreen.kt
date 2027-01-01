package com.am.music.ui.mc

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.data.mc.McBook
import com.am.music.data.mc.McChapterContent

private data class LoadedChapter(
    val id: String,
    val content: McChapterContent,
)

/**
 * 阅读器入口：拉取书籍目录与当前章节内容，按书籍类型分发到小说正文阅读器
 * 或漫画翻页阅读器；切章、翻下一话、记录进度都在这里统一处理。
 */
@Composable
fun McReaderScreen(
    container: AppContainer,
    sourceId: String,
    bookId: String,
    initialChapterId: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val api = container.mcApi
    val repo = container.readingHistoryRepository
    val novelFontSize by container.settingsRepository.novelFontSize.collectAsStateWithLifecycle()

    var book by remember(sourceId, bookId) { mutableStateOf<McBook?>(null) }
    var bookLoading by remember(sourceId, bookId) { mutableStateOf(true) }
    var bookError by remember(sourceId, bookId) { mutableStateOf(false) }
    var bookTick by remember(sourceId, bookId) { mutableIntStateOf(0) }

    var chapterId by rememberSaveable(sourceId, bookId) { mutableStateOf(initialChapterId) }
    var loadedChapter by remember(sourceId, bookId) { mutableStateOf<LoadedChapter?>(null) }
    var chapterLoading by remember(sourceId, bookId) { mutableStateOf(true) }
    var chapterError by remember(sourceId, bookId) { mutableStateOf(false) }
    var chapterTick by remember(sourceId, bookId) { mutableIntStateOf(0) }
    var restoredProgress by remember(sourceId, bookId) { mutableFloatStateOf(0f) }

    LaunchedEffect(sourceId, bookId, bookTick) {
        bookLoading = true
        bookError = false
        val loaded = api.book(sourceId, bookId)
        book = loaded
        bookError = loaded == null
        bookLoading = false
        if (loaded != null && chapterId.isBlank()) {
            chapterId = loaded.chapters.firstOrNull()?.id.orEmpty()
        }
    }

    LaunchedEffect(book?.id, chapterId, chapterTick) {
        val b = book ?: return@LaunchedEffect
        if (chapterId.isBlank()) {
            chapterError = true
            chapterLoading = false
            return@LaunchedEffect
        }
        chapterLoading = true
        chapterError = false
        loadedChapter = null
        val requestedId = chapterId
        val res = api.chapter(sourceId, bookId, requestedId)
        if (res == null) {
            chapterError = true
            chapterLoading = false
            return@LaunchedEffect
        }
        val idx = b.chapters.indexOfFirst { it.id == requestedId }.let { if (it >= 0) it else 0 }
        val existing = repo.recordFor(sourceId, bookId)
        val sameChapter = existing?.chapterId == requestedId
        restoredProgress = if (sameChapter) existing?.progress?.coerceIn(0f, 1f) ?: 0f else 0f
        val chapterTitle = res.chapter?.title?.takeIf { it.isNotBlank() }
            ?: b.chapters.getOrNull(idx)?.title.orEmpty()
        repo.saveProgress(
            sourceId = sourceId,
            bookId = bookId,
            kind = b.kind,
            title = b.title,
            author = b.author,
            cover = b.coverUrl,
            chapterId = requestedId,
            chapterIndex = idx + 1,
            chapterTitle = chapterTitle,
            chapterCount = b.chapters.size,
            progress = restoredProgress,
        )
        loadedChapter = LoadedChapter(requestedId, res)
        chapterLoading = false
    }

    val chapters = book?.chapters.orEmpty()
    val index = chapters.indexOfFirst { it.id == chapterId }
    val prevId = if (index > 0) chapters[index - 1].id else null
    val nextId = if (index >= 0 && index < chapters.lastIndex) chapters[index + 1].id else null

    fun saveProgressFor(displayed: LoadedChapter, progress: Float) {
        val b = book ?: return
        val idx = chapters.indexOfFirst { it.id == displayed.id }.let { if (it >= 0) it else 0 }
        val chapterTitle = displayed.content.chapter?.title?.takeIf { it.isNotBlank() }
            ?: chapters.getOrNull(idx)?.title.orEmpty()
        repo.saveProgress(
            sourceId = sourceId,
            bookId = bookId,
            kind = b.kind,
            title = b.title,
            author = b.author,
            cover = b.coverUrl,
            chapterId = displayed.id,
            chapterIndex = idx + 1,
            chapterTitle = chapterTitle,
            chapterCount = b.chapters.size,
            progress = progress,
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        val b = book
        when {
            bookLoading && b == null -> {
                Column(Modifier.fillMaxSize()) {
                    McTopBar(title = "阅读", onBack = onBack)
                    McLoadingBox(height = 100.dp)
                }
            }
            bookError && b == null -> {
                Column(Modifier.fillMaxSize()) {
                    McTopBar(title = "阅读", onBack = onBack)
                    McMessage(
                        text = "加载失败，请稍后重试",
                        actionText = "重试",
                        onAction = { bookTick++ },
                    )
                }
            }
            b != null -> {
                val displayed = loadedChapter
                when {
                    chapterError -> {
                        Column(Modifier.fillMaxSize()) {
                            McTopBar(title = b.title.ifBlank { "阅读" }, onBack = onBack)
                            McMessage(
                                text = "章节加载失败，请稍后重试",
                                actionText = "重试",
                                onAction = { chapterTick++ },
                            )
                        }
                    }
                    chapterLoading && displayed == null -> {
                        Column(Modifier.fillMaxSize()) {
                            McTopBar(title = b.title.ifBlank { "阅读" }, onBack = onBack)
                            McLoadingBox(height = 100.dp)
                        }
                    }
                    displayed != null -> {
                        val chapterContent = displayed.content
                        val idx = chapters.indexOfFirst { it.id == displayed.id }
                            .let { if (it >= 0) it else 0 }
                        val onProgressForDisplayed: (Float) -> Unit = { p ->
                            saveProgressFor(displayed, p)
                        }
                        val isManga = b.kind == "manga" || chapterContent.pages.isNotEmpty()
                        if (isManga) {
                            key(displayed.id) {
                                Box(Modifier.fillMaxSize().background(Color.Black)) {
                                    McMangaReader(
                                        book = b,
                                        content = chapterContent,
                                        chapterIndex = idx,
                                        initialProgress = restoredProgress,
                                        imageLoader = container.mangaImageLoader,
                                        onBack = onBack,
                                        onPrev = if (prevId != null) ({ chapterId = prevId }) else null,
                                        onNext = if (nextId != null) ({ chapterId = nextId }) else null,
                                        onProgress = onProgressForDisplayed,
                                    )
                                }
                            }
                        } else {
                            McNovelReader(
                                book = b,
                                content = chapterContent,
                                chapterIndex = idx,
                                initialProgress = restoredProgress,
                                fontSize = novelFontSize,
                                onFontSizeChange = { container.settingsRepository.setNovelFontSize(it) },
                                onBack = onBack,
                                onPrev = if (prevId != null) ({ chapterId = prevId }) else null,
                                onNext = if (nextId != null) ({ chapterId = nextId }) else null,
                                onProgress = onProgressForDisplayed,
                            )
                        }
                    }
                }
            }
        }
    }
}
