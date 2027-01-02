package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 歌手接口客户端（QQ 音乐 / 网易云 / 波点 / 酷狗统一入口）。
 *
 * 单独成文件而不是继续堆在 [MusicApi] 里：签名、单飞、重试这些「怎么发请求」
 * 归 MusicApi，这里只负责「歌手要哪些参数、回来怎么解析」。
 * 路径走 Secrets 的短 ID 表（p42–p49、p60–p67、p73–p76），dex 里不出现明文接口地址。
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

            // 波点歌手：新后端 /bd/api/artist/search，返回 data.items
            OnlinePlatform.BODIAN -> core.getBody(
                "p73",
                mapOf("keyword" to q, "offset" to (page * size).toString(), "limit" to size.toString()),
            ).array("items").items(Singer::fromBodian)

            // 酷狗统一入口：标准版/概念版自动选路与回退
            OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> core.getKugouArtistBody(
                0,
                mapOf("keyword" to q, "offset" to (page * size).toString(), "limit" to size.toString()),
            ).array("items").items { Singer.fromKugou(it, platform) }

            // 汽水歌手：聚合搜索曲目里的歌手信息
            OnlinePlatform.QISHUI -> core.getBody(
                "p115",
                mapOf("keyword" to q, "offset" to (page * size).toString(), "limit" to size.toString()),
            ).array("items").items(Singer::fromQishui)
        }
    }

    /** 歌手主页：头像、简介、统计、专辑和热门歌曲一次取齐。 */
    suspend fun page(
        platform: OnlinePlatform,
        id: String,
        name: String = "",
        albums: Int = 20,
        songs: Int = 30,
    ): SingerPage? = withContext(Dispatchers.IO) {
        if (id.isBlank()) return@withContext null
        // 酷狗/波点没有「主页聚合」接口：歌手详情 / 热门歌曲 / 专辑并行取齐再拼成一页
        if (platform.isKugou) return@withContext kugouPage(platform, id, albums, songs)
        if (platform == OnlinePlatform.BODIAN) return@withContext bodianPage(id, albums, songs)
        if (platform == OnlinePlatform.QISHUI) return@withContext qishuiPage(id, name, albums, songs)
        val data = when (platform) {
            OnlinePlatform.QQ -> core.getBody(
                "p43",
                mapOf("mid" to id, "albums" to albums.toString(), "songs" to songs.toString()),
            )
            OnlinePlatform.NETEASE -> core.getBody(
                "p47",
                mapOf("id" to id, "albums" to albums.toString(), "songs" to songs.toString()),
            )
            OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT,
            OnlinePlatform.BODIAN, OnlinePlatform.QISHUI -> null
        }?.data() ?: return@withContext null

        val singer = when (platform) {
            OnlinePlatform.QQ -> data.optJSONObject("singer")?.let(Singer::fromQq)
            OnlinePlatform.NETEASE -> data.optJSONObject("artist")?.let(Singer::fromNetease)
            OnlinePlatform.QISHUI, OnlinePlatform.BODIAN,
            OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> null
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
        name: String = "",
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
            OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> core.getKugouArtistBody(
                3,
                mapOf("id" to id, "offset" to (page * size).toString(), "limit" to size.toString()),
            )
            OnlinePlatform.BODIAN -> core.getBody(
                "p76",
                mapOf("id" to id, "offset" to (page * size).toString(), "limit" to size.toString()),
            )
            OnlinePlatform.QISHUI -> core.getBody(
                "p118",
                mapOf(
                    "id" to id,
                    "name" to name,
                    "offset" to (page * size).toString(),
                    "limit" to size.toString(),
                ),
            )
        }
        val data = body.data() ?: return@withContext SingerAlbumPage()
        val list = data.optJSONArray(
            if (platform.isKugou || platform == OnlinePlatform.BODIAN || platform == OnlinePlatform.QISHUI) {
                "items"
            } else {
                "albums"
            },
        ).items { albumOf(platform, it) }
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
            OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> core.getKugouArtistBody(
                2,
                mapOf("id" to id, "offset" to (page * size).toString(), "limit" to size.toString()),
            )
            OnlinePlatform.BODIAN -> core.getBody(
                "p75",
                mapOf("id" to id, "offset" to (page * size).toString(), "limit" to size.toString()),
            )
            OnlinePlatform.QISHUI -> core.getBody(
                "p117",
                mapOf(
                    "id" to id,
                    "name" to name,
                    "offset" to (page * size).toString(),
                    "limit" to size.toString(),
                ),
            )
        }
        val data = body.data() ?: return@withContext SingerSongPage()
        val songs = data.optJSONArray(
            if (platform.isKugou || platform == OnlinePlatform.BODIAN || platform == OnlinePlatform.QISHUI) {
                "items"
            } else {
                "songs"
            },
        ).items {
            when {
                platform.isKugou -> MusicParsing.kugouSong(it, platform)
                platform == OnlinePlatform.BODIAN -> MusicParsing.song(it, OnlinePlatform.BODIAN)
                else -> MusicParsing.song(it, platform)
            }
        }
        val total = data.optInt("total", 0).takeIf { it > 0 }
        SingerSongPage(
            songs = songs,
            total = total,
            hasMore = data.hasMore(sentinel = page + 1, page = size)
                ?: (total != null && (page + 1) * size < total),
        )
    }

    private fun albumOf(platform: OnlinePlatform, o: JSONObject): SingerAlbum? =
        when (platform) {
            OnlinePlatform.QQ -> SingerAlbum.fromQq(o)
            OnlinePlatform.NETEASE -> SingerAlbum.fromNetease(o)
            OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> SingerAlbum.fromKugou(o, platform)
            OnlinePlatform.BODIAN -> SingerAlbum.fromBodian(o)
            OnlinePlatform.QISHUI -> SingerAlbum.fromQishui(o)
        }

    /** 酷狗统一歌手页：四个端点走标准版/概念版自动路由与回退。 */
    private suspend fun kugouPage(
        platform: OnlinePlatform,
        id: String,
        albums: Int,
        songs: Int,
    ): SingerPage? = coroutineScope {
        val detail = async {
            core.getKugouArtistBody(1, mapOf("id" to id))
        }
        val albumBody = async {
            core.getKugouArtistBody(3, mapOf("id" to id, "offset" to "0", "limit" to albums.toString()))
        }
        val songBody = async {
            core.getKugouArtistBody(2, mapOf("id" to id, "offset" to "0", "limit" to songs.toString()))
        }
        val detailData = detail.await().data() ?: return@coroutineScope null
        val artistObj = detailData.optJSONObject("artist") ?: return@coroutineScope null
        val singer = Singer.fromKugou(artistObj, platform)?.copy(
            brief = artistObj.optString("intro").ifBlank { detailData.optString("intro") },
        ) ?: return@coroutineScope null
        val albumData = albumBody.await().data()
        val songData = songBody.await().data()
        SingerPage(
            singer = singer,
            albums = albumData?.optJSONArray("items").items { albumOf(platform, it) },
            songs = songData?.optJSONArray("items").items { MusicParsing.kugouSong(it, platform) },
            albumsTotal = albumData?.optInt("total", 0)?.takeIf { it > 0 } ?: singer.albumCount,
            songsTotal = songData?.optInt("total", 0)?.takeIf { it > 0 } ?: singer.songCount,
        )
    }

    /** 波点歌手页：详情 / 热门歌曲 / 专辑并行取齐再拼成一页。 */
    private suspend fun bodianPage(
        id: String,
        albums: Int,
        songs: Int,
    ): SingerPage? = coroutineScope {
        val detail = async { core.getBody("p74", mapOf("id" to id)) }
        val albumBody = async {
            core.getBody("p76", mapOf("id" to id, "offset" to "0", "limit" to albums.toString()))
        }
        val songBody = async {
            core.getBody("p75", mapOf("id" to id, "offset" to "0", "limit" to songs.toString()))
        }
        val detailData = detail.await().data() ?: return@coroutineScope null
        val artistObj = detailData.optJSONObject("artist") ?: return@coroutineScope null
        val singer = Singer.fromBodian(artistObj)?.copy(
            brief = artistObj.optString("intro").ifBlank { detailData.optString("intro") },
        ) ?: return@coroutineScope null
        val albumData = albumBody.await().data()
        val songData = songBody.await().data()
        SingerPage(
            singer = singer,
            albums = albumData?.optJSONArray("items").items(SingerAlbum::fromBodian),
            songs = songData?.optJSONArray("items").items { MusicParsing.song(it, OnlinePlatform.BODIAN) },
            albumsTotal = albumData?.optInt("total", 0)?.takeIf { it > 0 } ?: singer.albumCount,
            songsTotal = songData?.optInt("total", 0)?.takeIf { it > 0 } ?: singer.songCount,
        )
    }

    /** 汽水歌手页：曲目搜索聚合出歌手、歌曲和专辑，一次接口取齐。 */
    private suspend fun qishuiPage(
        id: String,
        name: String,
        albums: Int,
        songs: Int,
    ): SingerPage? {
        val data = core.getBody(
            "p116",
            mapOf(
                "id" to id,
                "name" to name,
                "songs" to songs.toString(),
                "albums" to albums.toString(),
            ),
        ).data() ?: return null
        val artistObj = data.optJSONObject("singer") ?: return null
        val singer = Singer.fromQishui(artistObj) ?: return null
        val albumList = data.optJSONArray("albums").items(SingerAlbum::fromQishui)
        val songList = data.optJSONArray("songs").items { MusicParsing.song(it, OnlinePlatform.QISHUI) }
        return SingerPage(
            singer = singer,
            albums = albumList,
            songs = songList,
            albumsTotal = data.optInt("albums_total", 0).takeIf { it > 0 } ?: singer.albumCount,
            songsTotal = data.optInt("songs_total", 0).takeIf { it > 0 } ?: singer.songCount,
        )
    }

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