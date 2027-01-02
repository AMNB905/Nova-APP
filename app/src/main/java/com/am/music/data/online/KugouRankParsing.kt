package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.RankingBoard
import com.am.music.data.model.Song
import com.am.music.data.model.SongSource
import org.json.JSONArray
import org.json.JSONObject

/**
 * 酷狗排行榜（`/kugou/api/rank/...`）解析：
 * - `/api/rank/list` → 榜单目录（含分类码与分类名）；
 * - `/api/rank/song` → 榜内曲目（上游 rank song 原始字段，转成 [Song]）。
 */
internal object KugouRankParsing {

    private val defaultGroupNames = mapOf(
        1 to "综合热门",
        2 to "地区",
        3 to "人群特色",
        4 to "海外语种",
        5 to "曲风流派",
    )

    /** 榜内曲目的纯字段模型（不碰 android.net.Uri，JVM 单测可直接验证）。 */
    data class KugouRankTrack(
        val id: String,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val coverUrl: String?,
        val sourceId: String,
    )

    fun boards(body: String): List<RankingBoard> = runCatching {
        val data = JSONObject(body).optJSONObject("data") ?: return@runCatching emptyList()
        val names = data.optJSONObject("classifyNames")
        val array = data.optJSONArray("items") ?: return@runCatching emptyList()
        (0 until array.length()).mapNotNull { index ->
            val obj = array.optJSONObject(index) ?: return@mapNotNull null
            val id = text(obj, "rankid")
            val name = text(obj, "rankname")
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            val group = obj.optInt("classify", 0)
            val groupName = names?.optString(group.toString())?.trim()
                ?.takeIf { it.isNotBlank() && it != "null" }
                ?: defaultGroupNames[group]
                ?: "其他"
            val frequency = text(obj, "update_frequency")
            val total = obj.optJSONObject("extra")?.optJSONObject("resp")?.optInt("all_total", 0) ?: 0
            val note = listOfNotNull(
                frequency.takeIf { it.isNotBlank() },
                total.takeIf { it > 0 }?.let { "$it 首" },
            ).joinToString(" · ")
            RankingBoard(
                id = id,
                name = name,
                note = note.ifBlank { "酷狗官方榜单" },
                platform = OnlinePlatform.KUGOU,
                group = group,
                groupName = groupName,
                updateFrequency = frequency,
                trackCount = total,
            )
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    fun tracks(body: String): List<KugouRankTrack> = runCatching {
        val array = JSONObject(body).optJSONObject("data")?.optJSONArray("items")
            ?: return@runCatching emptyList()
        (0 until array.length()).mapNotNull { index ->
            parseTrack(array.optJSONObject(index))
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    fun songs(body: String, platform: OnlinePlatform): List<Song> =
        tracks(body).map { track ->
            val cover = track.coverUrl
            Song(
                id = track.id,
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs,
                uri = android.net.Uri.EMPTY,
                albumArtUri = cover?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() },
                source = SongSource.ONLINE,
                platform = platform,
                coverUrl = cover,
                sourceId = track.sourceId,
            )
        }

    fun parseTrack(obj: JSONObject?): KugouRankTrack? {
        obj ?: return null
        val hash = listOf("hash", "320hash", "hash_high", "sqhash", "hash_super")
            .map { text(obj, it) }
            .firstOrNull { it.isNotBlank() }
            ?: return null
        val albumAudioId = text(obj, "album_audio_id").ifBlank { text(obj, "audio_id") }
        val albumId = text(obj, "album_id")
        val filename = text(obj, "filename")
        val split = filename.split(" - ", limit = 2)
        val title = text(obj, "songname")
            .ifBlank { split.getOrNull(1)?.trim().orEmpty() }
            .ifBlank { "未命名歌曲" }
        val artist = authorNames(obj).joinToString("、")
            .ifBlank { text(obj, "singername") }
            .ifBlank { split.getOrNull(0)?.trim().orEmpty() }
            .ifBlank { "未知艺术家" }
        val rawDuration = obj.optLong("duration", 0L)
        val durationMs = when {
            rawDuration <= 0L -> 0L
            rawDuration >= 10_000L -> rawDuration
            else -> rawDuration * 1000L
        }
        val rawCover = text(obj, "album_sizable_cover").ifBlank {
            obj.optJSONObject("trans_param")?.let { text(it, "union_cover") }.orEmpty()
        }.ifBlank { text(obj, "cover") }
        val coverUrl = rawCover.replace("{size}", "500")
            .takeIf { it.startsWith("http://") || it.startsWith("https://") }
        return KugouRankTrack(
            id = KugouTrackCodec.encode(hash, albumAudioId, albumId),
            title = title,
            artist = artist,
            album = text(obj, "album_name").ifBlank { text(obj, "albumname") },
            durationMs = durationMs,
            coverUrl = coverUrl,
            sourceId = hash,
        )
    }

    private fun authorNames(obj: JSONObject): List<String> {
        val array: JSONArray = obj.optJSONArray("authors") ?: run {
            val single = obj.optJSONObject("authors") ?: return emptyList()
            val name = text(single, "author_name")
            return if (name.isBlank()) emptyList() else listOf(name)
        }
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val name = text(item, "author_name")
                if (name.isNotBlank()) add(name)
            }
        }
    }

    private fun text(obj: JSONObject, key: String): String =
        obj.optString(key).trim().takeUnless { it == "null" }.orEmpty()
}