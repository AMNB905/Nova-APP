package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import org.json.JSONArray
import org.json.JSONObject

/**
 * 歌手（音乐人）。
 *
 * 两个音源的字段名、标识类型都不一样（QQ 用 singer_mid 字符串，网易云用数字 id），
 * 这里统一成一套：id 一律当字符串，后续接口按 [platform] 决定参数名（mid / id）。
 */
data class Singer(
    val platform: OnlinePlatform,
    val id: String,
    val name: String,
    /** 英文名 / 别名，多个时已拼好。 */
    val alias: String = "",
    val avatar: String? = null,
    /** 歌手主页的大图（网易云 artist/head 的 cover）；没有时页面回退到 [avatar]。 */
    val cover: String? = null,
    val brief: String = "",
    val fansCount: Long? = null,
    val albumCount: Int? = null,
    val songCount: Int? = null,
) {
    val key: String get() = "${platform.key}:$id"

    companion object {
        /** QQ 搜索结果一项。 */
        fun fromQq(o: JSONObject): Singer? {
            val mid = o.optString("singer_mid").takeIf { it.isNotBlank() } ?: return null
            return Singer(
                platform = OnlinePlatform.QQ,
                id = mid,
                name = o.optString("name").ifBlank { "未知歌手" },
                alias = o.optString("other_name"),
                avatar = MusicParsing.url(o.optString("pic_url")),
                fansCount = o.optLong("concern_num", 0L).takeIf { it > 0L },
            )
        }

        /** 网易云搜索结果一项（也用于主页的 artist 对象，字段同形）。 */
        fun fromNetease(o: JSONObject): Singer? {
            val id = o.optString("id").ifBlank { o.optLong("id", 0L).toString() }
            if (id.isBlank() || id == "0") return null
            val avatar = o.optString("avatar").ifBlank { o.optString("cover") }
            return Singer(
                platform = OnlinePlatform.NETEASE,
                id = id,
                name = o.optString("name").ifBlank { "未知歌手" },
                alias = aliasText(o.optJSONArray("alias")),
                avatar = MusicParsing.url(avatar),
                cover = MusicParsing.url(o.optString("cover")).let { it ?: MusicParsing.url(avatar) },
                brief = o.optString("brief"),
                fansCount = o.optLong("fans_count", 0L).takeIf { it > 0L },
                albumCount = o.optInt("album_size", 0).takeIf { it > 0 },
                songCount = o.optInt("music_size", 0).takeIf { it > 0 },
            )
        }

        /** 酷狗 / 酷狗概念版搜索结果与主页 artist 对象（id 为酷狗歌手 ID）。 */
        fun fromKugou(o: JSONObject, platform: OnlinePlatform): Singer? {
            val id = o.optString("id").ifBlank { o.optLong("id", 0L).toString() }
            if (id.isBlank() || id == "0") return null
            val avatar = o.optString("artworkUrl")
                .ifBlank { o.optString("avatar") }
                .ifBlank { o.optString("cover") }
            return Singer(
                platform = platform,
                id = id,
                name = o.optString("name").ifBlank { "未知歌手" },
                alias = o.optString("alias"),
                avatar = MusicParsing.url(avatar),
                brief = o.optString("intro").ifBlank { o.optString("brief") },
                fansCount = o.optLong("fansCount", o.optLong("fans_count", 0L)).takeIf { it > 0L },
                albumCount = o.optInt("albumCount", o.optInt("album_count", 0)).takeIf { it > 0 },
                songCount = o.optInt("songCount", o.optInt("song_count", 0)).takeIf { it > 0 },
            )
        }

        /** 波点歌手：`id/name/artworkUrl/aliases/songCount/albumCount`。 */
        fun fromBodian(o: JSONObject): Singer? {
            val id = o.optString("id").ifBlank { o.optLong("id", 0L).toString() }
            if (id.isBlank() || id == "0") return null
            val avatar = o.optString("artworkUrl")
                .ifBlank { o.optString("avatar") }
                .ifBlank { o.optString("cover") }
            return Singer(
                platform = OnlinePlatform.BODIAN,
                id = id,
                name = o.optString("name").ifBlank { "未知歌手" },
                alias = o.optString("alias").ifBlank { aliasText(o.optJSONArray("aliases")) },
                avatar = MusicParsing.url(avatar),
                brief = o.optString("intro").ifBlank { o.optString("brief") },
                albumCount = o.optInt("albumCount", 0).takeIf { it > 0 },
                songCount = o.optInt("songCount", 0).takeIf { it > 0 },
            )
        }

        /** 汽水音乐歌手：曲目 artists[] / 聚合歌手接口字段。 */
        fun fromQishui(o: JSONObject): Singer? {
            val id = o.optString("id").ifBlank { o.optLong("id", 0L).toString() }
            if (id.isBlank() || id == "0") return null
            val avatar = o.optString("avatar").ifBlank { o.optString("cover") }
            return Singer(
                platform = OnlinePlatform.QISHUI,
                id = id,
                name = o.optString("name").ifBlank { "未知歌手" },
                alias = o.optString("alias"),
                avatar = MusicParsing.url(avatar),
                cover = MusicParsing.url(o.optString("cover")).let { it ?: MusicParsing.url(avatar) },
                brief = o.optString("brief"),
                fansCount = o.optLong("fans_count", 0L).takeIf { it > 0L },
                albumCount = o.optInt("album_count", 0).takeIf { it > 0 },
                songCount = o.optInt("song_count", 0).takeIf { it > 0 },
            )
        }

        private fun aliasText(arr: JSONArray?): String {
            if (arr == null || arr.length() == 0) return ""
            return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
                .joinToString(" / ")
        }
    }
}

/** 歌手名下的一张专辑。 */
data class SingerAlbum(
    val platform: OnlinePlatform,
    val id: String,
    val name: String,
    val cover: String? = null,
    val publishDate: String = "",
    val company: String = "",
    val size: Int = 0,
    val type: String = "",
) {
    companion object {
        fun fromQq(o: JSONObject): SingerAlbum? {
            val id = o.optString("album_mid").takeIf { it.isNotBlank() } ?: return null
            return SingerAlbum(
                platform = OnlinePlatform.QQ,
                id = id,
                name = o.optString("album_name").ifBlank { "未命名专辑" },
                cover = MusicParsing.url(o.optString("pic_url")),
                publishDate = o.optString("publish_date"),
                type = o.optString("album_type"),
            )
        }

        fun fromNetease(o: JSONObject): SingerAlbum? {
            val id = o.optString("id").ifBlank { o.optLong("id", 0L).toString() }
            if (id.isBlank() || id == "0") return null
            return SingerAlbum(
                platform = OnlinePlatform.NETEASE,
                id = id,
                name = o.optString("name").ifBlank { "未命名专辑" },
                cover = MusicParsing.url(o.optString("cover")),
                publishDate = o.optString("publish_date"),
                company = o.optString("company"),
                size = o.optInt("size", 0),
                type = o.optString("sub_type").ifBlank { o.optString("type") },
            )
        }

        /** 酷狗专辑条目：`id/name/artworkUrl/releaseDate/songCount`。 */
        fun fromKugou(o: JSONObject, platform: OnlinePlatform): SingerAlbum? {
            val id = o.optString("id").ifBlank { o.optLong("id", 0L).toString() }
            if (id.isBlank() || id == "0") return null
            return SingerAlbum(
                platform = platform,
                id = id,
                name = o.optString("name").ifBlank { "未命名专辑" },
                cover = MusicParsing.url(o.optString("artworkUrl").ifBlank { o.optString("cover") }),
                publishDate = o.optString("releaseDate").ifBlank { o.optString("publish_date") },
                company = o.optString("company"),
                size = o.optInt("songCount", o.optInt("song_count", 0)),
                type = o.optString("type").ifBlank { o.optString("albumType") },
            )
        }

        /** 汽水专辑条目：`id/name/cover/publish_date`。 */
        fun fromQishui(o: JSONObject): SingerAlbum? {
            val id = o.optString("id").ifBlank { o.optLong("id", 0L).toString() }
            if (id.isBlank() || id == "0") return null
            return SingerAlbum(
                platform = OnlinePlatform.QISHUI,
                id = id,
                name = o.optString("name").ifBlank { "未命名专辑" },
                cover = MusicParsing.url(o.optString("cover").ifBlank { o.optString("artworkUrl") }),
                publishDate = o.optString("publish_date").ifBlank { o.optString("releaseDate") },
                company = o.optString("company"),
                size = o.optInt("size", o.optInt("song_count", 0)),
                type = o.optString("type"),
            )
        }

        /** 波点专辑条目：`id/name/artworkUrl/releaseDate/songCount`。 */
        fun fromBodian(o: JSONObject): SingerAlbum? {
            val id = o.optString("id").ifBlank { o.optLong("id", 0L).toString() }
            if (id.isBlank() || id == "0") return null
            return SingerAlbum(
                platform = OnlinePlatform.BODIAN,
                id = id,
                name = o.optString("name").ifBlank { "未命名专辑" },
                cover = MusicParsing.url(o.optString("artworkUrl").ifBlank { o.optString("cover") }),
                publishDate = o.optString("releaseDate").ifBlank { o.optString("publish_date") },
                company = o.optString("company"),
                size = o.optInt("songCount", o.optInt("song_count", 0)),
                type = o.optString("type").ifBlank { o.optString("albumType") },
            )
        }
    }
}

/** 歌手主页聚合结果。 */
data class SingerPage(
    val singer: Singer,
    val albums: List<SingerAlbum> = emptyList(),
    val songs: List<Song> = emptyList(),
    val albumsTotal: Int? = null,
    val songsTotal: Int? = null,
)

/** 歌手歌曲 / 专辑的一页（分页用）。 */
data class SingerSongPage(
    val songs: List<Song> = emptyList(),
    val total: Int? = null,
    val hasMore: Boolean = false,
)

data class SingerAlbumPage(
    val albums: List<SingerAlbum> = emptyList(),
    val total: Int? = null,
    val hasMore: Boolean = false,
)