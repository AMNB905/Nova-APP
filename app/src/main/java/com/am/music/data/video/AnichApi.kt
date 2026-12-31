package com.am.music.data.video

import com.am.music.data.online.MusicHttp
import com.am.music.data.online.apiPath
import com.am.music.data.security.SecuritySession
import org.json.JSONArray
import org.json.JSONObject

/**
 * 影视（AniCh 番剧）客户端。
 *
 * 复用 [MusicHttp]：设备签名、401 重签、单飞都与音乐接口同一套；
 * 路径照旧走 [apiPath] 的加密路径表（p83~p90），不在 dex 里暴露明文。
 * 所有方法返回 null 表示网络/上游异常，调用方自行展示重试。
 */
class AnichApi(baseUrl: String, security: SecuritySession?) {

    private val http = MusicHttp(baseUrl, security)

    private suspend fun payload(path: String, params: Map<String, String> = emptyMap()): Any? {
        val text = http.request(path, params) ?: return null
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (obj.optInt("code", -1) != 0) return null
        val data = obj.opt("data")
        if (data == null || data == JSONObject.NULL) return null
        return data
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
        val arr = payload(apiPath("p83")).asArray() ?: return null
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
        val obj = payload(apiPath("p84"), params) as? JSONObject ?: return null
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
        ) as? JSONObject ?: return null
        return BangumiPage(
            items = obj.optJSONArray("data").objects().map(::parseBangumiItem),
            prev = obj.optInt("prev"),
            next = obj.optInt("next"),
        )
    }

    suspend fun calendar(): List<CalendarDay>? {
        val arr = payload(apiPath("p88")).asArray() ?: return null
        return arr.objects().map(::parseCalendarDay).sortedBy { it.sort }
    }

    suspend fun tags(type: String = "genre", skip: Int = 0): List<TagItem>? {
        val arr = payload(
            apiPath("p87"),
            mapOf("type" to type, "skip" to skip.toString()),
        ).asArray() ?: return null
        return arr.objects().map {
            TagItem(name = it.optString("name"), count = it.optInt("count"))
        }.filter { it.name.isNotEmpty() }
    }

    suspend fun detail(id: Int): BangumiDetail? {
        val obj = payload("${apiPath("p89")}/$id") as? JSONObject ?: return null
        return runCatching { parseBangumiDetail(obj) }.getOrNull()
    }

    suspend fun episodes(id: Int): List<Episode>? {
        val arr = payload("${apiPath("p89")}/$id/episodes").asArray() ?: return null
        return arr.objects().map(::parseEpisode).sortedBy { it.sort }
    }

    suspend fun related(id: Int): List<RelatedItem>? {
        val arr = payload("${apiPath("p89")}/$id/related").asArray() ?: return null
        return arr.objects().map(::parseRelatedItem)
    }

    suspend fun vod(id: Int, ep: Int): List<VodLine>? {
        val arr = payload("${apiPath("p89")}/$id/vod/$ep").asArray() ?: return null
        return arr.objects().map(::parseVodLine).filter { it.url.isNotEmpty() }
    }

    suspend fun danmaku(id: Int, ep: Int): DanmakuPage? {
        val obj = payload(
            "${apiPath("p89")}/$id/danmaku",
            mapOf("episode" to ep.toString(), "skip" to "0"),
        ) as? JSONObject ?: return null
        val items = obj.optJSONArray("data").objects().map(::parseDanmaku)
            .filter { it.text.isNotBlank() }
        return DanmakuPage(items = items, skip = obj.optInt("skip"))
    }
}
