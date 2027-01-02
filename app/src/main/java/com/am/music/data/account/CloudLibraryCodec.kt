package com.am.music.data.account

import org.json.JSONObject

/**
 * 本地库 ↔ 服务端云库的序列化。
 *
 * 服务端 songKey = `source:id`，与 App 的 `Song.key`（平台:id）天然同构：
 * - 在线曲 source 直接用 platform.key（qq / netease / qishui）；
 * - 本地曲统一用 `local` 前缀——服务端按字符串合并，不会和在线曲撞车，
 *   拉回来时 `local` 还原成本地曲（还原不出来就丢弃，不产生幽灵行）。
 * - 时长口径：服务端存秒，App 存毫秒，出入都换算。
 */
object CloudLibraryCodec {

    private const val LOCAL_SOURCE = "local"
    private const val AM_PREFIX = "am_"

    /** 本地歌单 → 云端 id 前缀，稳态映射：am_<roomId>，换设备也能对上同一份。 */
    fun playlistKey(localId: Long): String = "$AM_PREFIX$localId"

    fun isOwnedPlaylist(cloudId: String): Boolean = cloudId.startsWith(AM_PREFIX)

    /** songKey 反解：`source:id` → 平台 key / 本地标记。 */
    private fun sourceOf(song: JSONObject): String =
        song.optString("source").takeIf { it.isNotBlank() } ?: "qq"

    /** App 曲目 → 服务端 song JSON。 */
    fun songToJson(song: com.am.music.data.model.Song): JSONObject = JSONObject().apply {
        put("v", 1)
        put("id", song.id)
        put("name", song.title)
        put("artist", song.artist)
        put("album", song.album)
        put("duration", (song.durationMs / 1000L).toInt())
        put("size", 0)
        put("bitrate", 0)
        put(
            "cover",
            // 只上传 http(s) 封面：本地曲的 content:// 传到别的设备是打不开的
            song.coverUrl ?: song.albumArtUri?.toString()?.takeIf { it.startsWith("http") }.orEmpty(),
        )
        put("link", "")
        put("url", "")
        put("is_vip", false)
        put("is_invalid", false)
        put("source", song.platform?.key ?: LOCAL_SOURCE)
    }

    /** 收藏行（Room 实体）→ 服务端 song JSON；platform 为空的行按本地曲处理。 */
    fun favoriteToJson(entity: com.am.music.data.db.FavoriteEntity): JSONObject = JSONObject().apply {
        put("v", 1)
        put("id", entity.songId.substringAfter(':', missingDelimiterValue = entity.songId))
        put("name", entity.title ?: "未命名歌曲")
        put("artist", entity.artist ?: "未知艺术家")
        put("album", entity.album ?: "")
        put("duration", ((entity.durationMs) / 1000L).toInt())
        put("size", 0)
        put("bitrate", 0)
        put("cover", entity.coverUrl ?: "")
        put("link", "")
        put("url", "")
        put("is_vip", false)
        put("is_invalid", false)
        put("source", entity.platform ?: LOCAL_SOURCE)
        // 回忆坐标「红心时间」：跟着云库一起走，重装/换机后仍能还原最初收藏的时刻。
        if (entity.addedAt > 0L) put("addedAt", entity.addedAt)
    }

    /** 从云库收藏 JSON 还原最初收藏时间（老数据没有该字段返回 0）。 */
    fun favoriteAddedAt(song: JSONObject): Long = song.optLong("addedAt", 0L).coerceAtLeast(0L)

    /** 歌单里的曲目行 → 服务端 song JSON。 */
    fun playlistSongToJson(entity: com.am.music.data.db.PlaylistSongEntity): JSONObject = JSONObject().apply {
        put("v", 1)
        put("id", entity.songId.substringAfter(':', missingDelimiterValue = entity.songId))
        put("name", entity.title ?: "未命名歌曲")
        put("artist", entity.artist ?: "未知艺术家")
        put("album", entity.album ?: "")
        put("duration", ((entity.durationMs) / 1000L).toInt())
        put("size", 0)
        put("bitrate", 0)
        put("cover", entity.coverUrl ?: "")
        put("link", "")
        put("url", "")
        put("is_vip", false)
        put("is_invalid", false)
        put("source", entity.platform ?: LOCAL_SOURCE)
    }

    /** 服务端 song JSON → App 曲目；还原不了的（陌生 source、空 id）返回 null。 */
    fun songFromJson(song: JSONObject): com.am.music.data.model.Song? {
        val source = sourceOf(song)
        val id = song.optString("id")
        if (id.isBlank()) return null
        val platform = com.am.music.data.model.OnlinePlatform.fromKey(source)
        val title = song.optString("name").ifBlank { "未命名歌曲" }
        val artist = song.optString("artist").ifBlank { "未知艺术家" }
        val cover = song.optString("cover").takeIf { it.isNotBlank() }
        val durationSec = song.optLong("duration")
        return if (platform != null) {
            com.am.music.data.model.Song(
                id = id,
                title = title,
                artist = artist,
                album = song.optString("album"),
                durationMs = durationSec * 1000L,
                uri = android.net.Uri.EMPTY,
                albumArtUri = cover?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() },
                source = com.am.music.data.model.SongSource.ONLINE,
                platform = platform,
                coverUrl = cover,
            )
        } else if (source == LOCAL_SOURCE) {
            // 本地曲只能在本机还原：调用方有本地曲库时自行匹配，匹配不上就丢
            null
        } else {
            null
        }
    }
}
