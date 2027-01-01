package com.am.music.data.cache

import com.am.music.data.online.MusicHttp
import com.am.music.data.security.SecuritySession
import java.io.File
import org.json.JSONObject

/** 影视 / 小说漫画客户端共用的缓存 JSON 请求底座（签名、单飞、二级缓存、信封解析）。 */
internal class CachedJsonClient(
    baseUrl: String,
    security: SecuritySession?,
    cacheDir: File?,
    version: String = "",
) {
    private val http = MusicHttp(baseUrl, security)
    private val cache = ResponseTtlCache(cacheDir, version)

    suspend fun data(
        path: String,
        params: Map<String, String> = emptyMap(),
        ttlMs: Long = TTL_DEFAULT,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): Any? {
        val key = cache.key(path, params)
        val now = System.currentTimeMillis()
        val cached = cache.read(key, now)
        val text = cached ?: http.request(path, params, readTimeoutMs = readTimeoutMs) ?: return null
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (obj.optInt("code", -1) != 0) return null
        val data = obj.opt("data")
        if (data == null || data == JSONObject.NULL) return null
        if (cached == null && ttlMs > 0L) cache.write(key, text, now + ttlMs)
        return data
    }

    fun bytes(): Long = cache.bytes()

    fun clear() = cache.clear()

    private companion object {
        const val TTL_DEFAULT = 10 * 60_000L
        const val READ_TIMEOUT_MS = 20_000
    }
}
