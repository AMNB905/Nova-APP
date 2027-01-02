package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.RankingBoard
import com.am.music.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 首页型数据：热词、推荐歌单、榜单、每日推荐。
 *
 * 这些接口都有「磁盘快照 + 每进程只拉一次」的口径，统一走 [MusicFeedSnapshots]。
 */
internal class MusicDiscoveryClient(
    private val http: MusicHttp,
    private val snapshots: MusicFeedSnapshots,
    private val kugou: KugouRouter,
) {

    suspend fun hotKeywords(platform: OnlinePlatform, forceRefresh: Boolean = false): List<String> =
        withContext(Dispatchers.IO) {
            when (platform) {
                OnlinePlatform.QQ -> {
                    val body = snapshots.cached(
                        cacheKey = hotKey(platform),
                        forceRefresh = forceRefresh,
                        path = apiPath("p07"),
                        params = mapOf("num" to "12"),
                    ) ?: return@withContext emptyList()
                    parseHotQq(body)
                }

                OnlinePlatform.NETEASE -> {
                    val body = snapshots.cached(
                        cacheKey = hotKey(platform),
                        forceRefresh = forceRefresh,
                        path = apiPath("p08"),
                        params = emptyMap(),
                    ) ?: return@withContext emptyList()
                    parseHotNetease(body)
                }

                OnlinePlatform.QISHUI, OnlinePlatform.BODIAN,
                OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> emptyList()
            }
        }

    /** 热词快照：冷启动那一排「热门搜索」不必再等一次接口。 */
    suspend fun hotKeywordsSnapshot(platform: OnlinePlatform): List<String>? =
        withContext(Dispatchers.IO) {
            val body = snapshots.snapshot(hotKey(platform)) ?: return@withContext null
            when (platform) {
                OnlinePlatform.QQ -> parseHotQq(body)
                OnlinePlatform.NETEASE -> parseHotNetease(body)
                OnlinePlatform.QISHUI, OnlinePlatform.BODIAN,
                OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> emptyList()
            }.takeIf { it.isNotEmpty() }
        }

    private fun hotKey(platform: OnlinePlatform): String = "hot-${platform.key}"

    private fun parseHotQq(body: String): List<String> = runCatching {
        val array = JSONObject(body).optJSONArray("data") ?: JSONArray()
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            item.optString("query").ifBlank { item.optString("title") }.takeIf { it.isNotBlank() }
        }
    }.getOrDefault(emptyList()).distinct()

    private fun parseHotNetease(body: String): List<String> = runCatching {
        val array = JSONObject(body).optJSONArray("hots") ?: JSONArray()
        (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.optString("word")?.takeIf { it.isNotBlank() }
        }
    }.getOrDefault(emptyList()).distinct()

    /**
     * 首页「推荐歌单」。
     *
     * - QQ / 网易云共用同一份网易云歌单：QQ 的 `qq/api/playlist/recommend` 给的是它自己的
     *   歌单，点开后要么歌名对不上、要么直链拿不到，实际可用度低；网易那份
     *   (`sy/netease_playlists.php`) 有封面、曲目数、可完整取歌，所以统一用它。
     * - 酷狗（标准版/概念版统一入口）走自家推荐歌单接口（p81/p82，自动选路与回退），
     *   返回的 specialid 可直接交给酷狗歌单导入接口打开。
     * - 波点页签只展示每日推荐，不借用别的音源推荐歌单。
     */
    suspend fun playlists(
        platform: OnlinePlatform,
        limit: Int = 12,
        forceRefresh: Boolean = false,
    ): List<OnlinePlaylist> =
        withContext(Dispatchers.IO) {
            if (platform == OnlinePlatform.BODIAN) return@withContext emptyList()
            if (platform.isKugou) {
                val body = snapshots.cached(
                    cacheKey = playlistsKey(platform, limit),
                    forceRefresh = forceRefresh,
                ) {
                    kugou.withFallback { edition ->
                        http.request(
                            kugouRecommendPath(edition),
                            mapOf("page" to "1", "pagesize" to limit.toString()),
                        )
                    }
                } ?: return@withContext emptyList()
                return@withContext KugouRecommendParsing.playlists(body, platform).take(limit)
            }
            // 网易云：常规推荐歌单 + 推荐流瀑布流歌单合并去重，扩充推荐歌单池
            val regularBody = snapshots.cached(
                cacheKey = playlistsKey(platform, limit),
                forceRefresh = forceRefresh,
                path = apiPath("p09"),
                params = mapOf("limit" to limit.toString()),
            )
            val feedBody = snapshots.cached(
                cacheKey = feedPlaylistsKey(limit),
                forceRefresh = forceRefresh,
                path = apiPath("p107"),
                params = mapOf("limit" to limit.coerceIn(1, 20).toString()),
            )
            val regular = regularBody?.let { parsePlaylists(it) }.orEmpty()
            val feed = feedBody?.let { parseFeedPlaylists(it) }.orEmpty()
            return@withContext (feed + regular).distinctBy { it.id }.take(limit)
        }

    /** 只读磁盘快照（不发网络）：冷启动先把它画出来，页面不必对着骨架等接口。 */
    suspend fun playlistsSnapshot(
        platform: OnlinePlatform = OnlinePlatform.NETEASE,
        limit: Int = 12,
    ): List<OnlinePlaylist>? =
        withContext(Dispatchers.IO) {
            if (platform == OnlinePlatform.NETEASE) {
                val feed = snapshots.snapshot(feedPlaylistsKey(limit))
                    ?.let { parseFeedPlaylists(it) }.orEmpty()
                val regular = snapshots.snapshot(playlistsKey(platform, limit))
                    ?.let { parsePlaylists(it) }.orEmpty()
                return@withContext (feed + regular).distinctBy { it.id }
                    .take(limit)
                    .takeIf { it.isNotEmpty() }
            }
            val body = snapshots.snapshot(playlistsKey(platform, limit)) ?: return@withContext null
            val list = if (platform.isKugou) {
                KugouRecommendParsing.playlists(body, platform)
            } else {
                parsePlaylists(body)
            }
            list.takeIf { it.isNotEmpty() }
        }

    private fun playlistsKey(platform: OnlinePlatform, limit: Int): String =
        if (platform.isKugou) "playlists-${platform.key}-$limit" else "playlists-netease-$limit"

    private fun feedPlaylistsKey(limit: Int): String = "playlists-netease-feed-$limit"

    /** 网易云推荐流（/wy/api/recommend/feed）的 blocks[].entries 转成推荐歌单。 */
    private fun parseFeedPlaylists(body: String): List<OnlinePlaylist> = runCatching {
        val blocks = JSONObject(body).optJSONObject("data")?.optJSONArray("blocks")
            ?: return@runCatching emptyList()
        val out = mutableListOf<OnlinePlaylist>()
        for (b in 0 until blocks.length()) {
            val entries = blocks.optJSONObject(b)?.optJSONArray("entries") ?: continue
            for (i in 0 until entries.length()) {
                val e = entries.optJSONObject(i) ?: continue
                val id = e.optString("id").trim()
                val name = e.optString("name").trim()
                if (id.isEmpty() || name.isEmpty()) continue
                out += OnlinePlaylist(
                    id = id,
                    name = name,
                    coverUrl = e.optString("cover").takeIf { it.isNotBlank() },
                    playCount = e.optLong("play_count", 0L),
                    trackCount = e.optInt("track_count", 0),
                    creator = e.optString("artist_name").ifBlank { e.optString("copywriter") },
                    platform = OnlinePlatform.NETEASE,
                )
            }
        }
        out
    }.getOrDefault(emptyList())

    private fun parsePlaylists(body: String): List<OnlinePlaylist> = runCatching {
        val json = JSONObject(body)
        val array = json.optJSONArray("data") ?: json.optJSONArray("items") ?: JSONArray()
        (0 until array.length()).mapNotNull { index ->
            parsePlaylist(array.optJSONObject(index), OnlinePlatform.NETEASE)
        }
    }.getOrDefault(emptyList())

    /**
     * 榜单歌曲：统一走各平台 `/api/rank/songs`（带榜单名次与涨跌），酷狗走
     * `/kugou/api/rank/song`（rankid）。结果按 `feedCache` 口径缓存：
     * 本次进程没拉过才发请求，[forceRefresh] 用于用户手动刷新。
     */
    suspend fun toplistSongs(
        boardId: String,
        limit: Int = 50,
        platform: OnlinePlatform = OnlinePlatform.NETEASE,
        forceRefresh: Boolean = false,
    ): List<Song> = withContext(Dispatchers.IO) {
        if (platform.isKugou) {
            val body = snapshots.cached(
                cacheKey = toplistKey(boardId, limit, platform),
                forceRefresh = forceRefresh,
            ) {
                kugou.withFallback { edition ->
                    http.request(
                        kugouRankPath(edition, KugouRankEndpoint.SONG),
                        mapOf(
                            "rankid" to boardId,
                            "page" to "1",
                            "pagesize" to limit.toString(),
                        ),
                    )
                }
            } ?: return@withContext emptyList()
            return@withContext rankText(KugouRankParsing.songs(body, platform))
        }
        val p = platform.unified()
        val pathKey = rankSongsPathKey(p) ?: return@withContext emptyList()
        val body = snapshots.cached(
            cacheKey = toplistKey(boardId, limit, p),
            forceRefresh = forceRefresh,
            path = apiPath(pathKey),
            params = mapOf("id" to boardId, "limit" to limit.toString()),
        )
        val songs = body?.let { RankingParsing.songs(it, p) }.orEmpty()
        if (songs.isNotEmpty()) return@withContext songs
        // 后端尚未升级时回退旧榜单接口（仅 QQ/网易云保留旧接口）
        val legacyKey = when (p) {
            OnlinePlatform.QQ -> "p10"
            OnlinePlatform.NETEASE -> "p11"
            else -> return@withContext emptyList()
        }
        val legacyBody = snapshots.cached(
            cacheKey = toplistLegacyKey(boardId, limit, p),
            forceRefresh = forceRefresh,
            path = apiPath(legacyKey),
            params = mapOf("id" to boardId, "limit" to limit.toString()),
        ) ?: return@withContext emptyList()
        RankingParsing.songs(legacyBody, p)
    }

    /** 榜单的磁盘快照（冷启动直接出内容，不等网络）。 */
    suspend fun toplistSongsSnapshot(
        boardId: String,
        limit: Int = 50,
        platform: OnlinePlatform = OnlinePlatform.NETEASE,
    ): List<Song>? = withContext(Dispatchers.IO) {
        if (platform.isKugou) {
            return@withContext snapshots.snapshot(toplistKey(boardId, limit, platform))
                ?.let { rankText(KugouRankParsing.songs(it, platform)) }
                ?.takeIf { it.isNotEmpty() }
        }
        val p = platform.unified()
        snapshots.snapshot(toplistKey(boardId, limit, p))
            ?.let { RankingParsing.songs(it, p) }
            ?.takeIf { it.isNotEmpty() }
    }

    /**
     * 榜单目录：QQ / 网易云 / 汽水 / 波点走统一目录接口，酷狗走 `/kugou/api/rank/list`。
     * 完整目录带分类、封面、描述、更新频率与播放量等元信息。
     */
    suspend fun rankingBoards(
        platform: OnlinePlatform,
        forceRefresh: Boolean = false,
    ): List<RankingBoard> = withContext(Dispatchers.IO) {
        val p = platform.unified()
        if (p.isKugou) return@withContext kugouRankBoards(forceRefresh)
        val pathKey = rankBoardsPathKey(p) ?: return@withContext emptyList()
        val body = snapshots.cached(
            cacheKey = rankBoardsKey(p),
            forceRefresh = forceRefresh,
            path = apiPath(pathKey),
            params = emptyMap(),
        ) ?: return@withContext emptyList()
        RankingParsing.boards(body, p)
    }

    /** 榜单目录的磁盘快照（冷启动先画出来，再后台刷新）。 */
    suspend fun rankingBoardsSnapshot(platform: OnlinePlatform): List<RankingBoard>? =
        withContext(Dispatchers.IO) {
            val p = platform.unified()
            if (p.isKugou) return@withContext kugouRankBoardsSnapshot()
            snapshots.snapshot(rankBoardsKey(p))
                ?.let { RankingParsing.boards(it, p) }
                ?.takeIf { it.isNotEmpty() }
        }

    /** 酷狗榜单目录（`/kugou/api/rank/list`）：58 个榜，带分类码与分类名。 */
    suspend fun kugouRankBoards(forceRefresh: Boolean = false): List<RankingBoard> =
        withContext(Dispatchers.IO) {
            val body = snapshots.cached(
                cacheKey = KUGOU_RANK_BOARDS_KEY,
                forceRefresh = forceRefresh,
            ) {
                kugou.withFallback { edition ->
                    http.request(
                        kugouRankPath(edition, KugouRankEndpoint.LIST),
                        mapOf("page" to "1", "pagesize" to "200"),
                    )
                }
            } ?: return@withContext emptyList()
            KugouRankParsing.boards(body)
        }

    /** 酷狗榜单目录的磁盘快照（冷启动先画出来，再后台刷新）。 */
    suspend fun kugouRankBoardsSnapshot(): List<RankingBoard>? = withContext(Dispatchers.IO) {
        snapshots.snapshot(KUGOU_RANK_BOARDS_KEY)
            ?.let { KugouRankParsing.boards(it) }
            ?.takeIf { it.isNotEmpty() }
    }

    private fun toplistKey(boardId: String, limit: Int, platform: OnlinePlatform): String =
        "toplist-${platform.unified().key}-$boardId-$limit"

    private fun toplistLegacyKey(boardId: String, limit: Int, platform: OnlinePlatform): String =
        "toplist-legacy-${platform.unified().key}-$boardId-$limit"

    private fun rankBoardsKey(platform: OnlinePlatform): String =
        "rank-boards-${platform.unified().key}"

    private fun rankBoardsPathKey(platform: OnlinePlatform): String? = when (platform.unified()) {
        OnlinePlatform.QQ -> "p121"
        OnlinePlatform.NETEASE -> "p123"
        OnlinePlatform.QISHUI -> "p125"
        OnlinePlatform.BODIAN -> "p127"
        else -> null
    }

    private fun rankSongsPathKey(platform: OnlinePlatform): String? = when (platform.unified()) {
        OnlinePlatform.QQ -> "p122"
        OnlinePlatform.NETEASE -> "p124"
        OnlinePlatform.QISHUI -> "p126"
        OnlinePlatform.BODIAN -> "p128"
        else -> null
    }

    /** 酷狗榜单按顺序补上名次（上游不提供涨跌数据）。 */
    private fun rankText(songs: List<Song>): List<Song> =
        songs.mapIndexed { index, song -> song.copy(rank = index + 1) }

    /**
     * 每日推荐：网易云 `sy/netease_daily_songs.php`，QQ `qq/api/daily`（每日30首官方歌单）。
     *
     * QQ 那份是 `{data:{songs:[{id,mid,name,singer,album,albummid,interval}]}}`，
     * 这里统一映射成 [Song]：**id 用 songmid**（直链接口按 mid 取），时长按秒换算。
     */
    suspend fun dailySongs(
        limit: Int = 30,
        platform: OnlinePlatform = OnlinePlatform.NETEASE,
        forceRefresh: Boolean = false,
    ): List<Song> = withContext(Dispatchers.IO) {
        when (platform) {
            OnlinePlatform.NETEASE -> {
                // 新后端 /wy/api/recommend/daily 直接回 trackOut 数组（带封面、体积、码率）；
                // 拿不到（旧后端）再走 sy/netease_daily_songs.php 的 items。
                val fresh = snapshots.cached(
                    cacheKey = dailyKey(limit, platform) + "-v2",
                    forceRefresh = forceRefresh,
                    path = apiPath("p38"),
                    params = emptyMap(),
                )?.let { MusicParsing.neteaseDaily(it) }.orEmpty()
                if (fresh.isNotEmpty()) {
                    fresh.take(limit)
                } else {
                    val legacy = snapshots.cached(
                        cacheKey = dailyKey(limit, platform),
                        forceRefresh = forceRefresh,
                        path = apiPath("p12"),
                        params = mapOf("limit" to limit.toString()),
                    ) ?: return@withContext emptyList()
                    parseNeteaseDaily(legacy)
                }
            }

            OnlinePlatform.QQ -> {
                val body = snapshots.cached(
                    cacheKey = dailyKey(limit, platform),
                    forceRefresh = forceRefresh,
                    path = apiPath("p13"),
                    params = emptyMap(),
                ) ?: return@withContext emptyList()
                parseQqDaily(body).take(limit)
            }

            // 波点：新接口 /bd/api/daily 回 {data:{songs:[Song]}}，字段与搜索同一口径
            OnlinePlatform.BODIAN -> {
                val body = snapshots.cached(
                    cacheKey = dailyKey(limit, platform),
                    forceRefresh = forceRefresh,
                ) { http.request(apiPath("p72"), emptyMap()) } ?: return@withContext emptyList()
                MusicParsing.bodianSongs(body, "songs").take(limit)
            }

            // 酷狗统一入口：每日推荐 `{data:{songs:[Song...]}}`，标准版/概念版自动选路与回退
            OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> {
                val body = snapshots.cached(
                    cacheKey = dailyKey(limit, platform),
                    forceRefresh = forceRefresh,
                ) {
                    kugou.withFallback { edition ->
                        http.request(kugouPath(edition, KugouEndpoint.DAILY), emptyMap())
                    }
                } ?: return@withContext emptyList()
                MusicParsing.kugouSongs(body, platform, "songs").take(limit)
            }

            // 汽水没有每日推荐体系，入口对页签隐藏
            OnlinePlatform.QISHUI -> emptyList()
        }
    }

    /** 每日推荐的磁盘快照：冷启动先出封面墙，再让后台刷新把新数据换上来。 */
    suspend fun dailySongsSnapshot(
        limit: Int = 30,
        platform: OnlinePlatform = OnlinePlatform.NETEASE,
    ): List<Song>? = withContext(Dispatchers.IO) {
        val body = snapshots.snapshot(dailyKey(limit, platform)) ?: return@withContext null
        val songs = when (platform) {
            OnlinePlatform.NETEASE -> parseNeteaseDaily(body)
            OnlinePlatform.QQ -> parseQqDaily(body).take(limit)
            OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT ->
                MusicParsing.kugouSongs(body, platform, "songs").take(limit)
            OnlinePlatform.BODIAN -> MusicParsing.bodianSongs(body, "songs").take(limit)
            OnlinePlatform.QISHUI -> emptyList()
        }
        songs.takeIf { it.isNotEmpty() }
    }

    private fun dailyKey(limit: Int, platform: OnlinePlatform): String =
        when (platform) {
            OnlinePlatform.QQ -> "daily-qq"
            OnlinePlatform.NETEASE -> "daily-netease-$limit"
            else -> "daily-${platform.key}-$limit"
        }

    private fun parseNeteaseDaily(body: String): List<Song> = runCatching {
        val array = JSONObject(body).optJSONArray("items") ?: JSONArray()
        (0 until array.length()).mapNotNull { index ->
            parseSong(array.optJSONObject(index), OnlinePlatform.NETEASE)
        }
    }.getOrDefault(emptyList())

    private fun parseSong(obj: JSONObject?, platform: OnlinePlatform): Song? = MusicParsing.song(obj, platform)
    private fun parsePlaylist(obj: JSONObject?, platform: OnlinePlatform): OnlinePlaylist? = MusicParsing.playlist(obj, platform)
    private fun parseQqDaily(body: String): List<Song> = MusicParsing.qqDaily(body)

    private companion object {
        /** 酷狗榜单目录快照键（/kugou/api/rank/list）。 */
        const val KUGOU_RANK_BOARDS_KEY = "kugou-rank-boards"
    }
}
