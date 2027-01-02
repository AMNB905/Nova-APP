package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.RankingBoard
import com.am.music.data.model.Song
import org.json.JSONObject

/**
 * 统一排行榜解析：
 * - 目录接口 `{code:200,data:{items:[{id,name,group,groupName,note,description,cover,
 *   updateFrequency,trackCount,playCount,updatedAt}]}}`
 * - 榜单歌曲 `{code:200,data:{items:[{...song..., rank, rankDelta, rankNew}]}}`
 *
 * 同时兼容旧版顶层 `items` 结构（QQ/网易云旧榜单接口）。
 */
internal object RankingParsing {

    /** 榜单名次元数据（纯字段，JVM 单测可直接验证）。 */
    data class RankMeta(
        val rank: Int,
        val delta: Int?,
        val isNew: Boolean,
    )

    fun boards(body: String, platform: OnlinePlatform): List<RankingBoard> = runCatching {
        val root = JSONObject(body)
        val data = root.optJSONObject("data")
        val array = data?.optJSONArray("items") ?: root.optJSONArray("items")
            ?: return@runCatching emptyList()
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = text(obj, "id")
                val name = text(obj, "name").ifBlank { text(obj, "title") }
                if (id.isBlank() || name.isBlank()) continue
                val group = obj.optInt("group", 0)
                val groupName = text(obj, "groupName").ifBlank { text(obj, "group_name") }.ifBlank { "榜单" }
                val update = text(obj, "updateFrequency").ifBlank { text(obj, "update_frequency") }
                val trackCount = obj.optInt("trackCount", 0).takeIf { it > 0 }
                    ?: obj.optInt("track_count", 0).takeIf { it > 0 }
                    ?: obj.optInt("total", 0).coerceAtLeast(0)
                val playCount = obj.optLong("playCount", 0L).takeIf { it > 0 }
                    ?: obj.optLong("play_count", 0L).coerceAtLeast(0L)
                val note = text(obj, "note").ifBlank {
                    listOfNotNull(
                        update.takeIf { it.isNotBlank() },
                        trackCount.takeIf { it > 0 }?.let { "$it 首" },
                    ).joinToString(" · ")
                }.ifBlank { "官方榜单" }
                val rawCover = text(obj, "cover").ifBlank { text(obj, "coverUrl") }
                    .ifBlank { text(obj, "pic") }
                add(
                    RankingBoard(
                        id = id,
                        name = name,
                        note = note,
                        platform = platform.unified(),
                        group = group,
                        groupName = groupName,
                        description = text(obj, "description").ifBlank { text(obj, "desc") },
                        coverUrl = coverUrl(rawCover),
                        updateFrequency = update,
                        trackCount = trackCount,
                        playCount = playCount,
                        updatedAt = text(obj, "updatedAt").ifBlank { text(obj, "updated_at") },
                    ),
                )
            }
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    /** 单测可直接断言的纯字段结果（不含依赖 Android Uri 的 Song）。 */
    data class RankedFields(
        val fields: MusicParsing.SongFields,
        val meta: RankMeta,
    )

    fun songs(body: String, platform: OnlinePlatform): List<Song> = runCatching {
        rankedItems(body, platform).mapNotNull { (obj, meta) ->
            val song = MusicParsing.song(obj, platform) ?: return@mapNotNull null
            song.copy(rank = meta.rank, rankDelta = meta.delta, rankNew = meta.isNew)
        }
    }.getOrDefault(emptyList())

    internal fun rankedFields(body: String, platform: OnlinePlatform): List<RankedFields> = runCatching {
        rankedItems(body, platform).mapNotNull { (obj, meta) ->
            val fields = MusicParsing.songFields(obj, platform) ?: return@mapNotNull null
            RankedFields(fields, meta)
        }
    }.getOrDefault(emptyList())

    private fun rankedItems(body: String, platform: OnlinePlatform): List<Pair<JSONObject, RankMeta>> {
        val root = JSONObject(body)
        val data = root.optJSONObject("data")
        val array = data?.optJSONArray("items") ?: root.optJSONArray("items")
            ?: return emptyList()
        val out = ArrayList<Pair<JSONObject, RankMeta>>(array.length())
        val seen = HashSet<String>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val fields = MusicParsing.songFields(obj, platform) ?: continue
            if (!seen.add(fields.id)) continue
            out += obj to rankMeta(obj, fallbackRank = out.size + 1)
        }
        return out
    }

    fun rankMeta(obj: JSONObject, fallbackRank: Int): RankMeta {
        val rank = obj.optInt("rank", 0).takeIf { it > 0 } ?: fallbackRank
        val delta = if (obj.has("rankDelta") && !obj.isNull("rankDelta")) {
            obj.optInt("rankDelta", 0)
        } else {
            null
        }
        return RankMeta(
            rank = rank,
            delta = delta,
            isNew = obj.optBoolean("rankNew", false),
        )
    }

    private fun coverUrl(raw: String): String? {
        val value = raw.trim()
        if (value.isBlank()) return null
        if (value.startsWith("//")) return MusicParsing.url("https:$value")
        return MusicParsing.url(value)
    }

    private fun text(obj: JSONObject, key: String): String {
        if (!obj.has(key) || obj.isNull(key)) return ""
        return obj.optString(key).trim().takeUnless { it == "null" }.orEmpty()
    }
}
