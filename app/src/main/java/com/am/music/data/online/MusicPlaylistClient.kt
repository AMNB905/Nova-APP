package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 歌单端点：全量歌曲、快照、导入（名字 + 全部曲目）。
 *
 * 网易云必须走 `wy/api/playlist`：`sy/netease_playlist_detail.php` 的上游
 * weapi/v3/playlist/detail 匿名访问只给前 20 首（实测 481 首的歌单只回 20 条），
 * `wy/api/playlist` 会把 trackIds 里的歌全部取回来（实测 481/481）。
 */
internal class MusicPlaylistClient(
    private val http: MusicHttp,
    private val snapshots: MusicFeedSnapshots,
) {

    /**
     * 歌单全部歌曲。
     *
     * 结果落 [com.am.music.data.cache.FeedCache]：同一个歌单第二次打开直接读盘，不再等接口。
     */
    suspend fun playlistSongs(
        playlistId: String,
        platform: OnlinePlatform,
        forceRefresh: Boolean = false,
    ): List<Song> = withContext(Dispatchers.IO) {
        if (platform.isKugou) {
            val body = snapshots.cached(
                cacheKey = playlistKey(playlistId, platform),
                forceRefresh = forceRefresh,
                path = apiPath("p68"),
                params = mapOf("id" to playlistId),
            ) ?: return@withContext emptyList()
            return@withContext MusicParsing.kugouSongs(body, platform, "songs")
        }
        if (platform == OnlinePlatform.BODIAN) {
            val body = snapshots.cached(
                cacheKey = playlistKey(playlistId, platform),
                forceRefresh = forceRefresh,
                path = apiPath("p119"),
                params = mapOf("id" to playlistId),
            ) ?: return@withContext emptyList()
            return@withContext parsePlaylistSongs(body, platform)
        }
        val path = if (platform == OnlinePlatform.QQ) apiPath("p17") else apiPath("p16")
        val body = snapshots.cached(
            cacheKey = playlistKey(playlistId, platform),
            forceRefresh = forceRefresh,
            path = path,
            params = mapOf("id" to playlistId),
        ) ?: return@withContext emptyList()
        val songs = parsePlaylistSongs(body, platform)
        // 网易云的上游偶发只回 20 首，这时才走 sy 兜底（兜底结果也会落快照，下次不用重试）
        if (songs.isEmpty() && platform == OnlinePlatform.NETEASE) {
            songsFromSy(playlistId, platform)
        } else {
            songs
        }
    }

    /**
     * 歌单详情快照：再次打开同一个歌单不必等接口。
     *
     * 大歌单（实测 481 首）一次要几秒，用户「刚刚打开过」的期待是立刻能看见列表，
     * 这里读的是上一次落盘的那份，刷新留给用户点。
     */
    suspend fun playlistSongsSnapshot(playlistId: String, platform: OnlinePlatform): List<Song>? =
        withContext(Dispatchers.IO) {
            snapshots.snapshot(playlistKey(playlistId, platform))
                ?.let { parsePlaylistSongs(it, platform) }
                ?.takeIf { it.isNotEmpty() }
        }

    private fun playlistKey(playlistId: String, platform: OnlinePlatform): String =
        "playlist-${platform.key}-$playlistId"

    /**
     * 导入歌单：一次拿到「名字 + 全部曲目」。
     *
     * 与 [playlistSongs] 的区别是**必须发请求**：用户点「导入」的那一刻要的是这个歌单
     * 现在的样子，而不是上次打开时的快照。拿到之后顺手写回快照，
     * 这样导入完从曲库点进同一个歌单也能直接读盘。
     *
     * 返回 null = 连服务器都没成功；曲目为空 = 连上了但没内容（私密/全下架/限流）。
     */
    suspend fun playlistBundle(
        playlistId: String,
        platform: OnlinePlatform,
    ): PlaylistBundle? = withContext(Dispatchers.IO) {
        if (platform.isKugou) {
            // 酷狗导入接口：一次返回歌单信息 + 全部曲目（数字 specialid 或 gcid_ 链接都能认）
            val body = http.request(
                apiPath("p68"),
                mapOf("id" to playlistId),
                MusicHttp.PLAYLIST_TIMEOUT_MS,
            ) ?: return@withContext null
            val meta = MusicParsing.playlistMeta(body, platform)
            val songs = MusicParsing.kugouSongs(body, platform, "songs")
            if (songs.isNotEmpty() && snapshots.isHealthy(body)) {
                snapshots.write(playlistKey(playlistId, platform), body)
            }
            return@withContext PlaylistBundle(
                name = meta?.name,
                creator = meta?.creator,
                coverUrl = meta?.coverUrl,
                trackCount = meta?.trackCount?.takeIf { it > 0 } ?: songs.size,
                songs = songs,
            )
        }
        if (platform == OnlinePlatform.BODIAN) {
            val body = http.request(
                apiPath("p119"),
                mapOf("id" to playlistId),
                MusicHttp.PLAYLIST_TIMEOUT_MS,
            ) ?: return@withContext null
            val songs = parsePlaylistSongs(body, platform)
            val meta = runCatching { JSONObject(body).optJSONObject("data") }.getOrNull()
            if (songs.isNotEmpty() && snapshots.isHealthy(body)) {
                snapshots.write(playlistKey(playlistId, platform), body)
            }
            return@withContext PlaylistBundle(
                name = meta?.optString("name")?.takeIf { it.isNotBlank() },
                creator = meta?.optString("creatorName")?.takeIf { it.isNotBlank() },
                coverUrl = meta?.optString("artworkUrl")?.takeIf { it.isNotBlank() }
                    ?: songs.firstOrNull()?.coverUrl,
                trackCount = meta?.optInt("trackCount", 0)?.takeIf { it > 0 }
                    ?: meta?.optInt("total", 0)?.takeIf { it > 0 }
                    ?: songs.size,
                songs = songs,
            )
        }
        val path = if (platform == OnlinePlatform.QQ) apiPath("p17") else apiPath("p16")
        // 大歌单（实测 742 首）服务端要逐首取，20 秒不够；这一条单独放宽到 90 秒
        val body = http.request(path, mapOf("id" to playlistId), MusicHttp.PLAYLIST_TIMEOUT_MS)
            ?: return@withContext null

        val meta = MusicParsing.playlistMeta(body, platform)
        var songs = parsePlaylistSongs(body, platform)
        if (songs.isEmpty() && platform == OnlinePlatform.NETEASE) {
            songs = songsFromSy(playlistId, platform)
        }
        if (songs.isNotEmpty() && snapshots.isHealthy(body)) {
            snapshots.write(playlistKey(playlistId, platform), body)
        }
        PlaylistBundle(
            name = meta?.name,
            creator = meta?.creator,
            coverUrl = meta?.coverUrl,
            trackCount = meta?.trackCount?.takeIf { it > 0 } ?: songs.size,
            songs = songs,
        )
    }

    private fun parsePlaylistSongs(body: String, platform: OnlinePlatform): List<Song> {
        if (platform.isKugou) return MusicParsing.kugouSongs(body, platform, "songs")
        return runCatching {
            val data = JSONObject(body).optJSONObject("data")
            val array = data?.optJSONArray(
                when {
                    platform == OnlinePlatform.QQ -> "songs"
                    platform == OnlinePlatform.BODIAN -> "songs"
                    else -> "tracks"
                },
            ) ?: JSONArray()
            (0 until array.length()).mapNotNull { index ->
                parseSong(array.optJSONObject(index), platform)
            }
        }.getOrDefault(emptyList())
    }

    /** 网易云歌单的兜底通道（sy 体系，可能被上游截断到 20 首）。 */
    private suspend fun songsFromSy(playlistId: String, platform: OnlinePlatform): List<Song> {
        val body = http.request(apiPath("p18"), mapOf("id" to playlistId)) ?: return emptyList()
        return runCatching {
            val array = JSONObject(body).optJSONArray("items") ?: JSONArray()
            (0 until array.length()).mapNotNull { index ->
                parseSong(array.optJSONObject(index), platform)
            }
        }.getOrDefault(emptyList())
    }

    private fun parseSong(obj: JSONObject?, platform: OnlinePlatform): Song? = MusicParsing.song(obj, platform)
}
