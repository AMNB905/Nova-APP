package com.am.music.data.mc

import com.am.music.data.online.MusicHttp
import com.am.music.data.online.apiPath
import com.am.music.data.security.SecuritySession
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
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

    private val http = MusicHttp(baseUrl, security)
    private val memoryCache = ConcurrentHashMap<String, CacheEntry>()

    private data class CacheEntry(val expiresAt: Long, val text: String)

    private suspend fun payload(
        path: String,
        params: Map<String, String> = emptyMap(),
        ttlMs: Long = TTL_DEFAULT,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): Any? {
        val key = cacheKey(path, params)
        val now = System.currentTimeMillis()
        val cached = readCache(key, now)
        val text = if (cached != null) {
            cached
        } else {
            http.request(path, params, readTimeoutMs = readTimeoutMs) ?: return null
        }
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (obj.optInt("code", -1) != 0) return null
        val data = obj.opt("data")
        if (data == null || data == JSONObject.NULL) return null
        if (cached == null && ttlMs > 0L) {
            writeCache(key, text, now + ttlMs)
        }
        return data
    }

    private fun cacheKey(path: String, params: Map<String, String>): String {
        val raw = buildString {
            append("v=").append(CACHE_VERSION)
            append('|').append(path)
            params.toSortedMap().forEach { (k, v) ->
                append('|').append(k).append('=').append(v)
            }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun readCache(key: String, now: Long): String? {
        memoryCache[key]?.let { entry ->
            if (entry.expiresAt > now) return entry.text
            memoryCache.remove(key)
        }
        val dir = cacheDir ?: return null
        val file = File(dir, key)
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        val split = text.indexOf('\n')
        if (split <= 0) return null
        val expiresAt = text.substring(0, split).toLongOrNull() ?: return null
        val body = text.substring(split + 1)
        if (expiresAt <= now) {
            runCatching { file.delete() }
            return null
        }
        memoryCache[key] = CacheEntry(expiresAt, body)
        return body
    }

    private fun writeCache(key: String, text: String, expiresAt: Long) {
        memoryCache[key] = CacheEntry(expiresAt, text)
        if (memoryCache.size > 128) {
            val now = System.currentTimeMillis()
            val it = memoryCache.entries.iterator()
            while (it.hasNext()) {
                if (it.next().value.expiresAt <= now) it.remove()
            }
            var overflow = memoryCache.size - 128
            val keys = memoryCache.keys.iterator()
            while (overflow > 0 && keys.hasNext()) {
                keys.next()
                keys.remove()
                overflow--
            }
        }
        val dir = cacheDir ?: return
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, key)
            val tmp = File(dir, "$key.tmp")
            tmp.writeText("$expiresAt\n$text")
            if (!tmp.renameTo(file)) {
                file.writeText("$expiresAt\n$text")
                tmp.delete()
            }
            val all = dir.listFiles()
            if (all != null && all.size > 200) {
                val now = System.currentTimeMillis()
                all.forEach { f ->
                    if (f.name.endsWith(".tmp")) {
                        f.delete()
                    } else {
                        val head = runCatching { f.readText().substringBefore('\n').toLongOrNull() }.getOrNull()
                        if (head != null && head <= now) f.delete()
                    }
                }
            }
        }
    }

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
    fun cacheBytes(): Long {
        val dir = cacheDir ?: return 0L
        if (!dir.isDirectory) return 0L
        return runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    /** 清空阅读缓存：内存与磁盘一起清，避免清完又命中旧数据。 */
    fun clearCache() {
        memoryCache.clear()
        val dir = cacheDir ?: return
        runCatching { dir.listFiles()?.forEach { it.deleteRecursively() } }
    }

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
