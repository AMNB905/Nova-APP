package com.am.music.data.mc

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** 一条小说 / 漫画阅读记录：每本书只保留最近阅读的章节与进度。 */
data class ReadingRecord(
    val sourceId: String,
    val bookId: String,
    val kind: String,
    val title: String,
    val author: String,
    val cover: String,
    val chapterId: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val chapterCount: Int,
    /** 当前章节内的阅读进度 0..1。 */
    val progress: Float,
    val updatedAt: Long,
) {
    val key: String get() = "$sourceId/$bookId"
    val isManga: Boolean get() = kind == "manga"
}

/**
 * 小说 / 漫画阅读历史与断点续读的本地持久化。
 * 存 SharedPreferences（JSON 数组），按最近阅读倒序，最多 100 本。
 */
class ReadingHistoryRepository(context: Context) {

    private val prefs = context.getSharedPreferences("nova_reading_history", Context.MODE_PRIVATE)
    private val _records = MutableStateFlow(load())
    val records: StateFlow<List<ReadingRecord>> = _records.asStateFlow()

    @Synchronized
    fun saveProgress(
        sourceId: String,
        bookId: String,
        kind: String,
        title: String,
        author: String,
        cover: String,
        chapterId: String,
        chapterIndex: Int,
        chapterTitle: String,
        chapterCount: Int,
        progress: Float,
    ) {
        if (sourceId.isBlank() || bookId.isBlank() || chapterId.isBlank()) return
        val old = _records.value.firstOrNull { it.sourceId == sourceId && it.bookId == bookId }
        val record = ReadingRecord(
            sourceId = sourceId,
            bookId = bookId,
            kind = kind.ifBlank { old?.kind.orEmpty() },
            title = title.ifBlank { old?.title.orEmpty().ifBlank { "未命名" } },
            author = author.ifBlank { old?.author.orEmpty() },
            cover = cover.ifBlank { old?.cover.orEmpty() },
            chapterId = chapterId,
            chapterIndex = chapterIndex.coerceAtLeast(1),
            chapterTitle = chapterTitle.ifBlank {
                if (old?.chapterId == chapterId) old.chapterTitle else ""
            },
            chapterCount = chapterCount.coerceAtLeast(old?.chapterCount ?: 0),
            progress = progress.coerceIn(0f, 1f),
            updatedAt = System.currentTimeMillis(),
        )
        val next = buildList {
            add(record)
            _records.value.forEach {
                if (!(it.sourceId == sourceId && it.bookId == bookId)) add(it)
            }
        }.sortedByDescending { it.updatedAt }.take(100)
        _records.value = next
        persist(next)
    }

    fun recordFor(sourceId: String, bookId: String): ReadingRecord? =
        _records.value.firstOrNull { it.sourceId == sourceId && it.bookId == bookId }

    fun latest(): ReadingRecord? = _records.value.firstOrNull()

    @Synchronized
    fun remove(sourceId: String, bookId: String) {
        val next = _records.value.filterNot { it.sourceId == sourceId && it.bookId == bookId }
        _records.value = next
        persist(next)
    }

    @Synchronized
    fun clear() {
        _records.value = emptyList()
        prefs.edit().remove(KEY_RECORDS).apply()
    }

    private fun persist(records: List<ReadingRecord>) {
        val arr = JSONArray()
        records.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("source", r.sourceId)
                    put("book", r.bookId)
                    put("kind", r.kind)
                    put("title", r.title)
                    put("author", r.author)
                    put("cover", r.cover)
                    put("chapter", r.chapterId)
                    put("chapterIndex", r.chapterIndex)
                    put("chapterTitle", r.chapterTitle)
                    put("chapterCount", r.chapterCount)
                    put("progress", r.progress.toDouble())
                    put("at", r.updatedAt)
                },
            )
        }
        prefs.edit().putString(KEY_RECORDS, arr.toString()).apply()
    }

    private fun load(): List<ReadingRecord> {
        val raw = prefs.getString(KEY_RECORDS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val source = o.optString("source")
                    val book = o.optString("book")
                    val chapter = o.optString("chapter")
                    if (source.isBlank() || book.isBlank() || chapter.isBlank()) continue
                    add(
                        ReadingRecord(
                            sourceId = source,
                            bookId = book,
                            kind = o.optString("kind"),
                            title = o.optString("title").ifBlank { "未命名" },
                            author = o.optString("author"),
                            cover = o.optString("cover"),
                            chapterId = chapter,
                            chapterIndex = o.optInt("chapterIndex", 1).coerceAtLeast(1),
                            chapterTitle = o.optString("chapterTitle"),
                            chapterCount = o.optInt("chapterCount", 0).coerceAtLeast(0),
                            progress = o.optDouble("progress", 0.0).toFloat().coerceIn(0f, 1f),
                            updatedAt = o.optLong("at"),
                        ),
                    )
                }
            }.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val KEY_RECORDS = "records"
    }
}
