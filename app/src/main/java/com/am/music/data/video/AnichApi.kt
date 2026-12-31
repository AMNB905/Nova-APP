package com.am.music.data.video

import com.am.music.data.online.MusicHttp
import com.am.music.data.online.apiPath
import com.am.music.data.security.SecuritySession
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/**
 * 影视（AniCh 番剧）客户端。
 *
 * 复用 [MusicHttp]：设备签名、401 重签、单飞都与音乐接口同一套；
 * 路径照旧走 [apiPath] 的加密路径表（p83~p90），不在 dex 里暴露明文。
 * 结果按「路径 + 参数」做内存 + 落盘缓存，TTL 内再次打开直接读缓存，不再打上游；
 * 所有方法返回 null 表示网络/上游异常，调用方自行展示重试。
 */
class AnichApi(
    baseUrl: String,
    security: SecuritySession?,
    private val cacheDir: File? = null,
) {

    private val http = MusicHttp(baseUrl, security)
    private val memoryCache = ConcurrentHashMap<String, CacheEntry>()

    private data class CacheEntry(val expiresAt: Long, val text: String)

    private suspend fun payload(
        path: String,
        params: Map<String, String> = emptyMap(),
        ttlMs: Long = TTL_DEFAULT,
    ): Any? {
        val key = cacheKey(path, params)
        val now = System.currentTimeMillis()
        val cached = readCache(key, now)
        val text = if (cached != null) {
            cached
        } else {
            http.request(path, params) ?: return null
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
            append(path)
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
        // 控制内存缓存条目数量，避免长时间使用无限增长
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
            // 目录里文件太多时顺手清掉过期项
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

    /**
     * 列表类接口的 data 可能是裸数组（passthrough 的 tag），也可能是
     * `{"data":[...]}` 包装对象（latest/calendar/episodes/related/vod），这里统一取数组。
     */
    private fun Any?.asArray(): JSONArray? = when (this) {
        is JSONArray -> this
        is JSONObject -> optJSONArray("data")
        else -> null
    }

    suspend fun latest(): List<LatestItem>? {
        val arr = payload(apiPath("p83"), ttlMs = TTL_SHORT).asArray() ?: return null
        return arr.objects().map(::parseLatestItem)
    }

    suspend fun list(
        type: String = "",
        lang: String = "",
        year: String = "",
        genre: String = "",
        mark: String = "",
        skip: Int = 0,
    ): BangumiPage? {
        val params = buildMap {
            if (type.isNotEmpty()) put("type", type)
            if (lang.isNotEmpty()) put("lang", lang)
            if (year.isNotEmpty()) put("year", year)
            if (genre.isNotEmpty()) put("genre", genre)
            if (mark.isNotEmpty()) put("mark", mark)
            put("skip", skip.toString())
        }
        val obj = payload(apiPath("p84"), params, TTL_LIST) as? JSONObject ?: return null
        return BangumiPage(
            items = obj.optJSONArray("data").objects().map(::parseBangumiItem),
            prev = obj.optInt("prev"),
            next = obj.optInt("next"),
        )
    }

    suspend fun search(keyword: String, skip: Int = 0): BangumiPage? {
        val kw = keyword.trim()
        if (kw.isEmpty()) return BangumiPage(emptyList(), 0, 0)
        val obj = payload(
            apiPath("p85"),
            mapOf("keyword" to kw, "skip" to skip.toString()),
            TTL_LIST,
        ) as? JSONObject ?: return null
        return BangumiPage(
            items = obj.optJSONArray("data").objects().map(::parseBangumiItem),
            prev = obj.optInt("prev"),
            next = obj.optInt("next"),
        )
    }

    suspend fun calendar(): List<CalendarDay>? {
        val arr = payload(apiPath("p88"), ttlMs = TTL_CALENDAR).asArray() ?: return null
        return arr.objects().map(::parseCalendarDay).sortedBy { it.sort }
    }

    suspend fun tags(type: String = "genre", skip: Int = 0): List<TagItem>? {
        val arr = payload(
            apiPath("p87"),
            mapOf("type" to type, "skip" to skip.toString()),
            TTL_LONG,
        ).asArray() ?: return null
        return arr.objects().map {
            TagItem(name = it.optString("name"), count = it.optInt("count"))
        }.filter { it.name.isNotEmpty() }
    }

    suspend fun detail(id: Int): BangumiDetail? {
        val obj = payload("${apiPath("p89")}/$id", ttlMs = TTL_DETAIL) as? JSONObject ?: return null
        return runCatching { parseBangumiDetail(obj) }.getOrNull()
    }

    suspend fun episodes(id: Int): List<Episode>? {
        val arr = payload("${apiPath("p89")}/$id/episodes", ttlMs = TTL_DETAIL).asArray() ?: return null
        return arr.objects().map(::parseEpisode).sortedBy { it.sort }
    }

    suspend fun related(id: Int): List<RelatedItem>? {
        val arr = payload("${apiPath("p89")}/$id/related", ttlMs = TTL_DETAIL).asArray() ?: return null
        return arr.objects().map(::parseRelatedItem)
    }

    suspend fun vod(id: Int, ep: Int): List<VodLine>? {
        val arr = payload("${apiPath("p89")}/$id/vod/$ep", ttlMs = TTL_VOD).asArray() ?: return null
        return arr.objects().map(::parseVodLine).filter { it.url.isNotEmpty() }
    }

    suspend fun danmaku(id: Int, ep: Int): DanmakuPage? {
        val obj = payload(
            "${apiPath("p89")}/$id/danmaku",
            mapOf("episode" to ep.toString(), "skip" to "0"),
            TTL_LONG,
        ) as? JSONObject ?: return null
        val items = obj.optJSONArray("data").objects().map(::parseDanmaku)
            .filter { it.text.isNotBlank() }
        return DanmakuPage(items = items, skip = obj.optInt("skip"))
    }

    private companion object {
        const val TTL_DEFAULT = 10 * 60_000L
        const val TTL_SHORT = 5 * 60_000L
        const val TTL_LIST = 15 * 60_000L
        const val TTL_CALENDAR = 30 * 60_000L
        const val TTL_DETAIL = 6 * 60 * 60_000L
        const val TTL_LONG = 12 * 60 * 60_000L
        // 播放直链可能带时效，短缓存避免重复打开时立刻重拉
        const val TTL_VOD = 2 * 60_000L
    }
}
