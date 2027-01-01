package com.am.music.data.mc

import com.am.music.data.cache.CachedJsonClient
import com.am.music.data.online.apiPath
import com.am.music.data.security.SecuritySession
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 网络小说 / 漫画客户端，对接 Nova 后端 /mc/api。
 *
 * 复用 [MusicHttp] 的设备签名、401 重签与单飞；路径走加密路径表 p91~p94。
 * 结果按「路径 + 参数」做内存 + 落盘缓存，TTL 内重复打开直接读缓存；
 * 所有方法返回 null 表示网络 / 上游异常，由调用方展示重试。
 */
class McApi(
    baseUrl: String,
    security: SecuritySession?,
    private val cacheDir: File? = null,
    private val predownloadStore: McPredownloadStore? = null,
) {

    private val client = CachedJsonClient(baseUrl, security, cacheDir, CACHE_VERSION)

    private suspend fun payload(
        path: String,
        params: Map<String, String> = emptyMap(),
        ttlMs: Long = TTL_DEFAULT,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): Any? = client.data(path, params, ttlMs, readTimeoutMs)

    suspend fun sources(): List<McSource>? {
        val obj = payload(apiPath("p91"), ttlMs = TTL_LONG) as? JSONObject ?: return null
        val arr = obj.optJSONArray("sources") ?: return null
        return arr.objects().map(::parseSource).filter { it.id.isNotEmpty() }
    }

    suspend fun hot(): McHotResult? {
        val obj = payload(apiPath("p95"), ttlMs = TTL_LONG) as? JSONObject ?: return null
        return parseHotResult(obj).takeIf { it.novels.isNotEmpty() || it.manga.isNotEmpty() }
    }

    suspend fun search(
        keyword: String,
        sources: List<String> = emptyList(),
        limit: Int = 20,
        totalLimit: Int = 60,
        ttlMs: Long = TTL_LIST,
    ): McSearchResult? {
        val kw = keyword.trim()
        if (kw.isEmpty()) return McSearchResult(emptyList())
        val params = buildMap {
            put("keyword", kw)
            if (sources.isNotEmpty()) put("sources", sources.joinToString(","))
            put("limit", limit.coerceIn(1, 50).toString())
            put("total_limit", totalLimit.coerceIn(1, 200).toString())
        }
        val obj = payload(apiPath("p92"), params, ttlMs) as? JSONObject ?: return null
        return parseSearchResult(obj)
    }

    suspend fun book(sourceId: String, bookId: String): McBook? {
        if (sourceId.isBlank() || bookId.isBlank()) return null
        val downloaded = withContext(Dispatchers.IO) {
            predownloadStore?.readBook(sourceId, bookId)
        }
        downloaded?.let { return it }
        val params = mapOf("source" to sourceId, "book_id" to bookId)
        val obj = payload(apiPath("p93"), params, TTL_BOOK) as? JSONObject ?: return null
        return parseBook(obj).takeIf { it.id.isNotEmpty() }
    }

    suspend fun chapter(
        sourceId: String,
        bookId: String,
        chapterId: String,
        ttlMs: Long = TTL_DETAIL,
    ): McChapterContent? {
        if (sourceId.isBlank() || bookId.isBlank() || chapterId.isBlank()) return null
        val downloaded = withContext(Dispatchers.IO) {
            predownloadStore?.readChapter(sourceId, bookId, chapterId)
        }
        downloaded?.let { return it }
        val params = mapOf(
            "source" to sourceId,
            "book_id" to bookId,
            "chapter_id" to chapterId,
        )
        val obj = payload(
            apiPath("p94"),
            params,
            ttlMs,
            readTimeoutMs = CHAPTER_TIMEOUT_MS,
        ) as? JSONObject ?: return null
        return parseChapterContent(obj)
    }

    /** 阅读缓存（目录 / 章节 / 搜索）当前占用。 */
    fun cacheBytes(): Long = client.bytes()

    /** 清空阅读缓存：内存与磁盘一起清，避免清完又命中旧数据。 */
    fun clearCache() = client.clear()

    private companion object {
        // Bump when the backend search/source set changes so stale empty results
        // cached on disk are ignored.
        const val CACHE_VERSION = "v4"
        const val READ_TIMEOUT_MS = 20_000
        const val CHAPTER_TIMEOUT_MS = 75_000
        const val TTL_DEFAULT = 10 * 60_000L
        const val TTL_LIST = 15 * 60_000L
        const val TTL_BOOK = 6 * 60 * 60_000L
        const val TTL_DETAIL = 6 * 60 * 60_000L
        const val TTL_LONG = 12 * 60 * 60_000L
    }
}
