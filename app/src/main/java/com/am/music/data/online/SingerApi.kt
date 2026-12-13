package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 歌手接口客户端（QQ 音乐 / 网易云）。
 *
 * 单独成文件而不是继续堆在 [MusicApi] 里：签名、单飞、重试这些「怎么发请求」
 * 归 MusicApi，这里只负责「歌手要哪些参数、回来怎么解析」。
 * 路径走 Secrets 的短 ID 表（p42–p49），dex 里不出现明文接口地址。
 */
class SingerApi(private val core: MusicApi) {

    /** 搜索歌手。QQ 会忽略上游分页，服务端已做真实切片，page/n 照常传。 */
    suspend fun search(
        keyword: String,
        platform: OnlinePlatform,
        page: Int = 0,
        size: Int = 20,
    ): List<Singer> = withContext(Dispatchers.IO) {
        val q = keyword.trim()
        if (q.isEmpty()) return@withContext emptyList()
        when (platform) {
            OnlinePlatform.QQ -> core.getBody(
                "p42",
                mapOf("q" to q, "page" to page.toString(), "n" to size.toString()),
            ).array("singers").items(Singer::fromQq)

            OnlinePlatform.NETEASE -> core.getBody(
                "p46",
                mapOf("q" to q, "limit" to size.toString(), "offset" to (page * size).toString()),
            ).array("artists").items(Singer::fromNetease)

            // 汽水 / 波点后端没有歌手聚合接口
            OnlinePlatform.QISHUI, OnlinePlatform.BODIAN -> emptyList()
        }
    }

    /** 歌手主页：头像、简介、统计、专辑和热门歌曲一次取齐。 */
    suspend fun page(
        platform: OnlinePlatform,
        id: String,
        albums: Int = 20,
        songs: Int = 30,
    ): SingerPage? = withContext(Dispatchers.IO) {
        if (id.isBlank()) return@withContext null
        val data = when (platform) {
            OnlinePlatform.QQ -> core.getBody(
                "p43",
                mapOf("mid" to id, "albums" to albums.toString(), "songs" to songs.toString()),
            )
            OnlinePlatform.NETEASE -> core.getBody(
                "p47",
                mapOf("id" to id, "albums" to albums.toString(), "songs" to songs.toString()),
            )
            OnlinePlatform.QISHUI, OnlinePlatform.BODIAN -> null
        }?.data() ?: return@withContext null

        val singer = when (platform) {
            OnlinePlatform.QQ -> data.optJSONObject("singer")?.let(Singer::fromQq)
            else -> data.optJSONObject("artist")?.let(Singer::fromNetease)
        } ?: return@withContext null

        val albumList = data.optJSONArray("albums").items { albumOf(platform, it) }
        val songList = data.optJSONArray("songs").items { MusicParsing.song(it, platform) }

        // 头部信息补全：主页聚合的 QQ 头像常在 avatar 字段，名字里可能缺英文名
        val avatar = data.optString("avatar_big").ifBlank { data.optString("avatar") }
        val totalAlbums = data.optInt("album_total", 0).takeIf { it > 0 }
            ?: data.optInt("album_size", 0).takeIf { it > 0 }
        val totalSongs = data.optInt("song_total", 0).takeIf { it > 0 }
            ?: data.optInt("music_size", 0).takeIf { it > 0 }

        SingerPage(
            singer = singer.copy(
                avatar = MusicParsing.url(avatar) ?: singer.avatar,
                brief = singer.brief.ifBlank { data.optString("brief") },
                albumCount = singer.albumCount ?: totalAlbums,
                songCount = singer.songCount ?: totalSongs,
            ),
            albums = albumList,
            songs = songList,
            albumsTotal = totalAlbums,
            songsTotal = totalSongs,
        )
    }

    /** 歌手专辑（分页，按发行时间倒序）。 */
    suspend fun albums(
        platform: OnlinePlatform,
        id: String,
        page: Int = 0,
        size: Int = 20,
    ): SingerAlbumPage = withContext(Dispatchers.IO) {
        if (id.isBlank()) return@withContext SingerAlbumPage()
        val body = when (platform) {
            OnlinePlatform.QQ -> core.getBody(
                "p44",
                mapOf("mid" to id, "page" to page.toString(), "n" to size.toString()),
            )
            OnlinePlatform.NETEASE -> core.getBody(
                "p48",
                mapOf("id" to id, "limit" to size.toString(), "offset" to (page * size).toString()),
            )
            OnlinePlatform.QISHUI, OnlinePlatform.BODIAN -> null
        }
        val data = body.data() ?: return@withContext SingerAlbumPage()
        val list = data.optJSONArray("albums").items { albumOf(platform, it) }
        SingerAlbumPage(
            albums = list,
            total = data.optInt("total", 0).takeIf { it > 0 },
            hasMore = data.hasMore(sentinel = page + 1, page = size) ?: (list.size >= size),
        )
    }

    /** 歌手歌曲（分页，按热度排序）。[name] 只在 QQ 上游漏 artist 时用来补齐。 */
    suspend fun songs(
        platform: OnlinePlatform,
        id: String,
        name: String = "",
        page: Int = 0,
        size: Int = 30,
    ): SingerSongPage = withContext(Dispatchers.IO) {
        if (id.isBlank()) return@withContext SingerSongPage()
        val body = when (platform) {
            OnlinePlatform.QQ -> core.getBody(
                "p45",
                mapOf(
                    "mid" to id,
                    "page" to page.toString(),
                    "n" to size.toString(),
                    "name" to name,
                ),
            )
            OnlinePlatform.NETEASE -> core.getBody(
                "p49",
                mapOf("id" to id, "limit" to size.toString(), "offset" to (page * size).toString()),
            )
            OnlinePlatform.QISHUI, OnlinePlatform.BODIAN -> null
        }
        val data = body.data() ?: return@withContext SingerSongPage()
        val songs = data.optJSONArray("songs").items { MusicParsing.song(it, platform) }
        val total = data.optInt("total", 0).takeIf { it > 0 }
        SingerSongPage(
            songs = songs,
            total = total,
            hasMore = data.hasMore(sentinel = page + 1, page = size)
                ?: (total != null && (page + 1) * size < total),
        )
    }

    private fun albumOf(platform: OnlinePlatform, o: JSONObject): SingerAlbum? =
        if (platform == OnlinePlatform.QQ) SingerAlbum.fromQq(o) else SingerAlbum.fromNetease(o)

    // ---------------------------------------------------------------- JSON 小工具

    private fun String?.data(): JSONObject? {
        val text = this ?: return null
        return runCatching { JSONObject(text).optJSONObject("data") }.getOrNull()
    }

    private fun String?.array(field: String): JSONArray? = data()?.optJSONArray(field)

    /** JSONArray → 模型列表，单条解析失败只丢这条。 */
    private fun <T> JSONArray?.items(map: (JSONObject) -> T?): List<T> {
        if (this == null || length() == 0) return emptyList()
        return (0 until length()).mapNotNull { index -> optJSONObject(index)?.let(map) }
    }

    /**
     * 是否还有下一页。
     *
     * 两个音源的口径不同：网易云给 `has_more`；QQ 只给 `total`（总条数）。
     * 优先用 has_more，没有就按 total 和当前页推算；两者都没有时返回 null，
     * 交给调用方（通常是「这一页返回满一页就当还有」）判断。
     */
    private fun JSONObject.hasMore(sentinel: Int, page: Int): Boolean? {
        if (has("has_more")) return optBoolean("has_more")
        val total = optInt("total", -1)
        if (total >= 0 && page > 0) return sentinel * page < total
        return null
    }
}