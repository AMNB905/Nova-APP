package com.am.music.data.online

import com.am.music.data.cache.FeedCache
import org.json.JSONObject

/**
 * 首页型数据的统一取数口径：**每个进程启动只真正拉一次**。
 *
 * - 本次进程已成功拉过同一 key → 直接读盘，不发请求（切榜、来回进出都不再打接口）；
 * - 首次访问（含冷启动）→ 发请求，成功后落盘；失败就退回旧快照，至少有内容可看；
 * - [cached] 的 `forceRefresh` 只在用户点「刷新」时置 true。
 */
internal class MusicFeedSnapshots(
    private val http: MusicHttp,
    private val feedCache: FeedCache?,
) {

    suspend fun cached(
        cacheKey: String,
        forceRefresh: Boolean,
        path: String,
        params: Map<String, String>,
    ): String? = cached(cacheKey, forceRefresh) { http.request(path, params) }

    /** 动态选路（酷狗标准版/概念版自动回退）等不能预先固定 path 的取数走这个重载。 */
    suspend fun cached(
        cacheKey: String,
        forceRefresh: Boolean,
        fetcher: suspend () -> String?,
    ): String? {
        val cache = feedCache ?: return fetcher()
        if (!forceRefresh && cache.isFresh(cacheKey)) {
            cache.read(cacheKey)?.let { return it }
        }
        val body = fetcher()
        if (body != null && body.isNotBlank() && isHealthy(body)) {
            cache.write(cacheKey, body)
            cache.markFresh(cacheKey)
            return body
        }
        return cache.read(cacheKey) ?: body
    }

    /**
     * 跨重启持久缓存：先读盘，命中健康快照就直接返回，不再发网络请求。
     *
     * 用于歌曲高潮点这类基本不变的数据：本地已有结果时秒出且离线可用，
     * 只有盘上没有（或旧快照是坏壳）才真正请求并写回。
     */
    suspend fun persistent(
        cacheKey: String,
        path: String,
        params: Map<String, String>,
    ): String? = persistent(cacheKey) { http.request(path, params) }

    suspend fun persistent(
        cacheKey: String,
        fetcher: suspend () -> String?,
    ): String? {
        val cache = feedCache
        cache?.read(cacheKey)?.takeIf { isHealthy(it) }?.let { return it }
        val body = fetcher()
        if (body != null && body.isNotBlank() && isHealthy(body)) {
            if (cache != null) {
                cache.write(cacheKey, body)
                cache.markFresh(cacheKey)
            }
            return body
        }
        return cache?.read(cacheKey) ?: body
    }

    /**
     * 只缓存「真拿到数据」的响应。
     *
     * 上游失败也可能以 HTTP 200 + `{"code":502,...}` 的形式回来（`sy/qq_toplist.php` 就是这样兜底的），
     * 这种空壳不能写进快照、更不能打 fresh 标记，否则整次启动都要对着一个空榜单。
     */
    fun isHealthy(body: String): Boolean = runCatching {
        val json = JSONObject(body)
        val code = if (json.has("code")) json.optInt("code", -1) else 0
        code == 0 || code == 200
    }.getOrDefault(false)

    /** 快照一律先过一遍「是不是空壳 JSON」，坏快照不参与渲染。 */
    fun snapshot(cacheKey: String): String? =
        feedCache?.read(cacheKey)?.takeIf { isHealthy(it) }

    /** 主动落盘（导入歌单这类「必须发请求」的路径在拿到数据后写回）。 */
    fun write(cacheKey: String, body: String) {
        val cache = feedCache ?: return
        cache.write(cacheKey, body)
        cache.markFresh(cacheKey)
    }
}
