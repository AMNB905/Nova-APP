package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.RankingBoard
import com.am.music.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 首页型数据：热词、推荐歌单、榜单、刷歌推荐流（全音源）、每日推荐。
 *
 * 这些接口都有「磁盘快照 + 每进程只拉一次」的口径，统一走 [MusicFeedSnapshots]；
 * 推荐流是连续换新的数据，不走快照。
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
            val body = snapshots.cached(
                cacheKey = playlistsKey(platform, limit),
                forceRefresh = forceRefresh,
                path = apiPath("p09"),
                params = mapOf("limit" to limit.toString()),
            ) ?: return@withContext emptyList()
            parsePlaylists(body)
        }

    /** 只读磁盘快照（不发网络）：冷启动先把它画出来，页面不必对着骨架等接口。 */
    suspend fun playlistsSnapshot(
        platform: OnlinePlatform = OnlinePlatform.NETEASE,
        limit: Int = 12,
    ): List<OnlinePlaylist>? =
        withContext(Dispatchers.IO) {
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

    private fun parsePlaylists(body: String): List<OnlinePlaylist> = runCatching {
        val json = JSONObject(body)
        val array = json.optJSONArray("data") ?: json.optJSONArray("items") ?: JSONArray()
        (0 until array.length()).mapNotNull { index ->
            parsePlaylist(array.optJSONObject(index), OnlinePlatform.NETEASE)
        }
    }.getOrDefault(emptyList())

    /**
     * 榜单：网易云走 `sy/netease_toplist.php`，QQ 走 `sy/qq_toplist.php`（topid），
     * 酷狗走 `/kugou/api/rank/song`（rankid，返回上游榜内曲目原始字段）。
     *
     * 结果按 `feedCache` 口径缓存：本次进程没拉过才发请求，[forceRefresh] 用于用户手动刷新。
     */
    suspend fun toplistSongs(
        boardId: String,
        limit: Int = 50,
        platform: OnlinePlatform = OnlinePlatform.NETEASE,
        forceRefresh: Boolean = false,
    ): List<Song> = withContext(Dispatchers.IO) {
        // 汽水/波点没有榜单体系，不该走到这里；兜底返回空，别错拿网易的路径
        if (platform == OnlinePlatform.QISHUI || platform == OnlinePlatform.BODIAN) {
            return@withContext emptyList()
        }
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
            return@withContext KugouRankParsing.songs(body, platform)
        }
        val path = if (platform == OnlinePlatform.QQ) apiPath("p10") else apiPath("p11")
        val body = snapshots.cached(
            cacheKey = toplistKey(boardId, limit, platform),
            forceRefresh = forceRefresh,
            path = path,
            params = mapOf("id" to boardId, "limit" to limit.toString()),
        ) ?: return@withContext emptyList()
        parseToplist(body, platform)
    }

    /** 榜单的磁盘快照（冷启动直接出内容，不等网络）。 */
    suspend fun toplistSongsSnapshot(
        boardId: String,
        limit: Int = 50,
        platform: OnlinePlatform = OnlinePlatform.NETEASE,
    ): List<Song>? = withContext(Dispatchers.IO) {
        if (platform.isKugou) {
            return@withContext snapshots.snapshot(toplistKey(boardId, limit, platform))
                ?.let { KugouRankParsing.songs(it, platform) }
                ?.takeIf { it.isNotEmpty() }
        }
        snapshots.snapshot(toplistKey(boardId, limit, platform))
            ?.let { parseToplist(it, platform) }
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
        "toplist-${platform.key}-$boardId-$limit"

    private fun parseToplist(body: String, platform: OnlinePlatform): List<Song> = runCatching {
        val array = JSONObject(body).optJSONArray("items") ?: JSONArray()
        (0 until array.length()).mapNotNull { index ->
            parseSong(array.optJSONObject(index), platform)
        }
        // 榜单行用 song.key 当 LazyColumn 的行 key，上游若返回同一首两次会直接崩
    }.getOrDefault(emptyList()).distinctBy { it.key }

    /**
     * 刷歌推荐流：`<source>/api/feed?played=id1,id2&session=N&n=6`，服务端按音源分别对接
     * 各家的无限推荐流（网易云私人FM / QQ 无限推荐流 / 酷狗发现+风格推荐 / 波点 recommendList），
     * 汽水沿用原来的 `qs/api/feed`。
     *
     * 统一返回 `{data:{tracks:[...], next_session:N}}`，所以五个音源共用这一段解析；
     * 酷狗曲目是后端 Song 结构（title/remoteId/platformData），走 [MusicParsing.kugouSong]
     * 还原成统一的 [Song]（含编码后的酷狗曲目 id）。服务端已经在可播性上做了过滤
     * （QQ 只留 legacy vkey 拿得到地址的免费曲、酷狗只留 trackercdn 通过的、网易云/波点过滤失效曲）。
     *
     * 必须用服务端返回的 `next_session`，不能自己 +1（QQ/汽水按页推进，自己 +1 会漏页或重叠）；
     * 去重靠 `played` 参数，所以播放过的 id 要带回去。
     *
     * 推荐流是**连续换新**的数据（每次都不一样），不能走 feedCache 快照口径。
     *
     * 返回 null = 请求失败（断网/接口异常），调用方据此自动重试；
     * 返回空 songs = 请求成功但服务端确认这轮没有可播的新歌，调用方据此换下一轮。
     */
    suspend fun feedSongs(
        platform: OnlinePlatform,
        playedIds: List<String>,
        session: Int,
    ): FeedPage? = withContext(Dispatchers.IO) {
        val params = buildMap {
            if (playedIds.isNotEmpty()) put("played", playedIds.joinToString(","))
            put("session", session.toString())
            put("n", FEED_PAGE_SIZE.toString())
        }
        val body = if (platform.isKugou) {
            kugou.withFallback { edition ->
                http.request(kugouFeedPath(edition), params)
            }
        } else {
            http.request(feedPath(platform), params)
        } ?: return@withContext null
        runCatching {
            val root = JSONObject(body)
            val data = root.optJSONObject("data")
                // 服务端明确说「没有更多」时 data 可能是空的，这时算成功但空页
                ?: return@runCatching FeedPage(emptyList(), session + 1)
            val array = data.optJSONArray("tracks") ?: JSONArray()
            val songs = (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                if (platform.isKugou) {
                    MusicParsing.kugouSong(obj, platform)
                } else {
                    parseSong(obj, platform)
                }
            }.distinctBy { it.key }
            val next = data.optInt("next_session", session + 1)
            FeedPage(songs, if (next > session) next else session + 1)
        }.getOrNull()
    }

    /** 刷歌推荐流路径：网易云/QQ/波点走各自的 /api/feed（路径表 p83/p84/p87），汽水沿用 p31。 */
    private fun feedPath(platform: OnlinePlatform): String = when (platform) {
        OnlinePlatform.NETEASE -> apiPath("p83")
        OnlinePlatform.QQ -> apiPath("p84")
        OnlinePlatform.BODIAN -> apiPath("p87")
        OnlinePlatform.QISHUI -> apiPath("p31")
        // 酷狗在上层按版本选路（kugouFeedPath），这里只会拿到非酷狗音源
        OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> apiPath("p85")
    }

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
        /** 刷歌推荐流一页要多少首：每轮只取一小批，靠 RecommendFeedController 预加载接力续上。 */
        const val FEED_PAGE_SIZE = 6

        /** 酷狗榜单目录快照键（/kugou/api/rank/list）。 */
        const val KUGOU_RANK_BOARDS_KEY = "kugou-rank-boards"
    }
}
