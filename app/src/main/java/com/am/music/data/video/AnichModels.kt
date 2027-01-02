package com.am.music.data.video

import org.json.JSONArray
import org.json.JSONObject

/**
 * 电影聚合使用独立的合成 ID 空间（>= [MOVIE_ID_BASE]），与 AniCh 番剧 ID 隔离。
 * 取值与后端 internal/source/ac/movies.go 的 movieIDBase 保持一致。
 */
const val MOVIE_ID_BASE = 1_000_000_000

fun isMovieId(id: Int): Boolean = id >= MOVIE_ID_BASE

/**
 * 影视（AniCh 番剧）接口的模型层。
 *
 * 字段名与后端 `internal/source/ac` 的输出保持一致（proto 的 snake_case 字段名），
 * 后端已经把 protobuf 和线路解混淆都处理完了，这里只做 JSON → 数据类。
 */

data class BangumiItem(
    val id: Int,
    val title: String,
    val image: String,
    val tagline: String,
    val episode: Int,
    val episodesTotal: Int,
    val status: String,
    val date: Long,
)

data class BangumiPage(
    val items: List<BangumiItem>,
    val prev: Int,
    val next: Int,
)

data class LatestItem(
    val id: Int,
    val ep: Int,
    val title: String,
    val name: String,
    val image: String,
    val airdate: Long,
    val duration: Int,
    /** 上游 latest 的 status 字段：true 表示刚更新（新集），false 为普通。 */
    val isNew: Boolean,
)

data class BangumiRating(val site: String, val score: Double, val count: Int)
data class BangumiMark(val name: String, val count: Int)
data class BangumiSite(val site: String, val id: String)

data class BangumiDetail(
    val id: Int,
    val title: String,
    val titles: List<String>,
    val image: String,
    val airdate: Long,
    val lang: String,
    val region: List<String>,
    val genres: List<String>,
    val marks: List<BangumiMark>,
    val rating: List<BangumiRating>,
    val sites: List<BangumiSite>,
    val overview: String,
    val taglines: String,
    val episode: Int,
    val episodesTotal: Int,
    val status: String,
)

data class Episode(
    val sort: Int,
    val title: String,
    val overview: String,
    val airdate: Long,
    val duration: Int,
    val image: String,
    val status: Boolean,
)

data class VodLine(
    val url: String,
    val rawUrl: String,
    val sort: Int,
    val type: String,
    val caption: String,
)

data class Danmaku(
    val id: String,
    val text: String,
    /** 出现时间，单位秒（与视频 currentTime 同口径）。 */
    val time: Double,
    val type: Int,
    val color: String,
    val from: String,
)

data class DanmakuPage(val items: List<Danmaku>, val skip: Int)

data class RelatedItem(
    val id: Int,
    val title: String,
    val name: String,
    val image: String,
    val tagline: String,
    val type: String,
)

data class CalendarEpisode(
    val sort: Int,
    val date: Long,
    val name: String,
    val future: Boolean,
)

data class CalendarItem(
    val id: Int,
    val title: String,
    val image: String,
    val lang: String,
    val region: List<String>,
    val genres: List<String>,
    val episodes: List<CalendarEpisode>,
)

data class CalendarDay(val sort: Int, val list: List<CalendarItem>)

data class TagItem(val name: String, val count: Int)

internal fun JSONArray?.objects(): List<JSONObject> {
    if (this == null) return emptyList()
    return buildList {
        for (i in 0 until length()) {
            optJSONObject(i)?.let { add(it) }
        }
    }
}

internal fun JSONArray?.strings(): List<String> {
    if (this == null) return emptyList()
    return buildList {
        for (i in 0 until length()) {
            val s = optString(i, "")
            if (s.isNotEmpty()) add(s)
        }
    }
}

internal fun JSONObject.optLongLenient(key: String): Long {
    if (isNull(key)) return 0L
    val v = opt(key) ?: return 0L
    return when (v) {
        is Number -> v.toLong()
        is String -> v.toDoubleOrNull()?.toLong() ?: 0L
        else -> 0L
    }
}

internal fun JSONObject.optDoubleLenient(key: String): Double {
    if (isNull(key)) return 0.0
    val v = opt(key) ?: return 0.0
    return when (v) {
        is Number -> v.toDouble()
        is String -> v.toDoubleOrNull() ?: 0.0
        else -> 0.0
    }
}

internal fun parseBangumiItem(o: JSONObject) = BangumiItem(
    id = o.optInt("id"),
    title = o.optString("title"),
    image = o.optString("image"),
    tagline = o.optString("tagline"),
    episode = o.optInt("episode"),
    episodesTotal = o.optInt("episodes_total"),
    status = o.optString("status"),
    date = o.optLongLenient("date"),
)

internal fun parseLatestItem(o: JSONObject) = LatestItem(
    id = o.optInt("id"),
    ep = o.optInt("ep"),
    title = o.optString("title"),
    name = o.optString("name"),
    image = o.optString("image"),
    airdate = o.optLongLenient("airdate"),
    duration = o.optInt("duration"),
    isNew = o.optBoolean("status"),
)

internal fun parseBangumiDetail(o: JSONObject): BangumiDetail = BangumiDetail(
    id = o.optInt("id"),
    title = o.optString("title"),
    titles = o.optJSONArray("titles").strings(),
    image = o.optString("image"),
    airdate = o.optLongLenient("airdate"),
    lang = o.optString("lang"),
    region = o.optJSONArray("region").strings(),
    genres = o.optJSONArray("genres").strings(),
    marks = o.optJSONArray("marks").objects().map {
        BangumiMark(name = it.optString("name"), count = it.optInt("count"))
    },
    rating = o.optJSONArray("rating").objects().map {
        BangumiRating(
            site = it.optString("site"),
            score = it.optDoubleLenient("score"),
            count = it.optInt("count"),
        )
    },
    sites = o.optJSONArray("sites").objects().map {
        BangumiSite(site = it.optString("site"), id = it.optString("id"))
    },
    overview = o.optString("overview"),
    taglines = o.optString("taglines"),
    episode = o.optInt("episode"),
    episodesTotal = o.optInt("episodes_total"),
    status = o.optString("status"),
)

internal fun parseEpisode(o: JSONObject) = Episode(
    sort = o.optInt("sort"),
    title = o.optString("title"),
    overview = o.optString("overview"),
    airdate = o.optLongLenient("airdate"),
    duration = o.optInt("duration"),
    image = o.optString("image"),
    status = o.optBoolean("status"),
)

internal fun parseVodLine(o: JSONObject) = VodLine(
    url = o.optString("url"),
    rawUrl = o.optString("rawUrl"),
    sort = o.optInt("sort"),
    type = o.optString("type"),
    caption = o.optString("caption"),
)

internal fun parseDanmaku(o: JSONObject) = Danmaku(
    id = o.optString("id"),
    text = o.optString("text"),
    time = o.optDoubleLenient("time"),
    type = o.optInt("type"),
    color = o.optString("color"),
    from = o.optString("from"),
)

internal fun parseRelatedItem(o: JSONObject) = RelatedItem(
    id = o.optInt("id"),
    title = o.optString("title"),
    name = o.optString("name"),
    image = o.optString("image"),
    tagline = o.optString("tagline"),
    type = o.optString("type"),
)

internal fun parseCalendarDay(o: JSONObject): CalendarDay = CalendarDay(
    sort = o.optInt("sort"),
    list = o.optJSONArray("list").objects().map { it ->
        CalendarItem(
            id = it.optInt("id"),
            title = it.optString("title"),
            image = it.optString("image"),
            lang = it.optString("lang"),
            region = it.optJSONArray("region").strings(),
            genres = it.optJSONArray("genres").strings(),
            episodes = it.optJSONArray("episodes").objects().map { ep ->
                CalendarEpisode(
                    sort = ep.optInt("sort"),
                    date = ep.optLongLenient("date"),
                    name = ep.optString("name"),
                    future = ep.optBoolean("future"),
                )
            },
        )
    },
)
