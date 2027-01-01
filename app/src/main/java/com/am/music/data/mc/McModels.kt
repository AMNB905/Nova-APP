package com.am.music.data.mc

import org.json.JSONArray
import org.json.JSONObject

/** 一个已注册的抓取源（小说 / 漫画）。 */
data class McSource(
    val id: String,
    val name: String,
    val kind: String,
)

/** 书籍摘要 / 详情通用模型；chapters 只在详情接口返回。 */
data class McBook(
    val sourceId: String,
    val id: String,
    val kind: String,
    val title: String,
    val author: String = "",
    val language: String = "",
    val description: String = "",
    val coverUrl: String = "",
    val url: String = "",
    val status: String = "",
    val tags: List<String> = emptyList(),
    val chapters: List<McChapter> = emptyList(),
) {
    val key: String get() = "$sourceId/$id"
    val isManga: Boolean get() = kind == "manga"
}

data class McChapter(
    val id: String,
    val title: String,
    val volume: String = "",
    val number: Double = 0.0,
    val locked: Boolean = false,
)

data class McPage(
    val index: Int,
    val url: String,
    val referer: String = "",
    val filename: String = "",
)

data class McChapterContent(
    val chapter: McChapter?,
    val text: String = "",
    val pages: List<McPage> = emptyList(),
)

data class McSearchResult(
    val items: List<McBook>,
    val errors: List<String> = emptyList(),
)

/** /mc/api/hot 返回的聚合热门：网络小说 + 漫画。 */
data class McHotResult(
    val novels: List<McBook>,
    val manga: List<McBook>,
)

internal fun parseSource(o: JSONObject): McSource = McSource(
    id = o.optString("id").trim(),
    name = o.optString("name").trim().ifBlank { o.optString("id") },
    kind = o.optString("kind").trim().lowercase(),
)

internal fun parseBook(o: JSONObject): McBook = McBook(
    sourceId = o.optString("source_id").trim(),
    id = o.optString("id").trim(),
    kind = o.optString("kind").trim().lowercase(),
    title = o.optString("title").trim(),
    author = o.optString("author").trim(),
    language = o.optString("language").trim(),
    description = o.optString("description").trim(),
    coverUrl = o.optString("cover_url").trim(),
    url = o.optString("url").trim(),
    status = o.optString("status").trim(),
    tags = o.optJSONArray("tags").stringList(),
    chapters = o.optJSONArray("chapters").objects()
        .map(::parseChapter)
        .filter { it.id.isNotEmpty() },
)

internal fun parseChapter(o: JSONObject): McChapter = McChapter(
    id = o.optString("id").trim(),
    title = o.optString("title").trim(),
    volume = o.optString("volume").trim(),
    number = o.optDouble("number", 0.0).takeIf { !it.isNaN() } ?: 0.0,
    locked = o.optBoolean("locked", false),
)

internal fun parseChapterContent(o: JSONObject): McChapterContent = McChapterContent(
    chapter = o.optJSONObject("chapter")?.let(::parseChapter),
    text = o.optString("text"),
    pages = o.optJSONArray("pages").objects().map { p ->
        McPage(
            index = p.optInt("index"),
            url = p.optString("url").trim(),
            referer = p.optString("referer").trim(),
            filename = p.optString("filename").trim(),
        )
    }.filter { it.url.isNotEmpty() },
)

internal fun parseSearchResult(o: JSONObject): McSearchResult = McSearchResult(
    items = o.optJSONArray("items").objects()
        .map(::parseBook)
        .filter { it.sourceId.isNotEmpty() && it.id.isNotEmpty() && it.title.isNotEmpty() },
    errors = o.optJSONArray("errors").stringList(),
)

internal fun parseHotResult(o: JSONObject): McHotResult = McHotResult(
    novels = o.optJSONArray("novels").objects()
        .map(::parseBook)
        .filter { it.sourceId.isNotEmpty() && it.id.isNotEmpty() && it.title.isNotEmpty() },
    manga = o.optJSONArray("manga").objects()
        .map(::parseBook)
        .filter { it.sourceId.isNotEmpty() && it.id.isNotEmpty() && it.title.isNotEmpty() },
)

internal fun McChapter.toJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("title", title)
    put("volume", volume)
    put("number", number)
    put("locked", locked)
}

internal fun McBook.toJson(): JSONObject = JSONObject().apply {
    put("source_id", sourceId)
    put("id", id)
    put("kind", kind)
    put("title", title)
    put("author", author)
    put("language", language)
    put("description", description)
    put("cover_url", coverUrl)
    put("url", url)
    put("status", status)
    put("tags", JSONArray().apply { tags.forEach { put(it) } })
    put("chapters", JSONArray().apply { chapters.forEach { put(it.toJson()) } })
}

internal fun McChapterContent.toJson(): JSONObject = JSONObject().apply {
    chapter?.let { put("chapter", it.toJson()) }
    put("text", text)
    put("pages", JSONArray().apply {
        pages.forEach { page ->
            put(JSONObject().apply {
                put("index", page.index)
                put("url", page.url)
                put("referer", page.referer)
                put("filename", page.filename)
            })
        }
    })
}

internal fun JSONArray?.objects(): List<JSONObject> {
    val arr = this ?: return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { add(it) }
        }
    }
}

internal fun JSONArray?.stringList(): List<String> {
    val arr = this ?: return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            val value = arr.optString(i).trim()
            if (value.isNotEmpty()) add(value)
        }
    }
}
