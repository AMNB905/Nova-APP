package com.am.music.data.online

import com.am.music.data.cover.CoverUrls
import com.am.music.data.model.ClipParse
import com.am.music.data.model.OnlineLyrics
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.data.model.SongChorus
import com.am.music.data.model.SongEncyclopedia
import com.am.music.data.model.SongFacts
import com.am.music.data.model.SongSource
import com.am.music.data.model.VideoClip
import com.am.music.playback.QishuiStreams
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 围绕单首歌的端点：搜索、取流、歌词、音质探测、相似歌曲、百科、识曲、视频解析、健康检查。
 *
 * 只负责「要哪些参数、回来怎么解析」，请求发送与快照口径在 [MusicHttp] / [MusicFeedSnapshots]。
 */
internal class MusicCatalogClient(
    private val http: MusicHttp,
    private val snapshots: MusicFeedSnapshots,
    private val kugou: KugouRouter,
) {

    /** songmid → 数字 songid 的进程内缓存：一首歌查一次就够，切歌来回不该重复打接口。 */
    private val qqSongIds = ConcurrentHashMap<String, String>()

    suspend fun search(keyword: String, platform: OnlinePlatform): List<Song> =
        withContext(Dispatchers.IO) {
            val body = when (platform) {
                OnlinePlatform.QQ -> http.request(apiPath("p01"), mapOf("q" to keyword, "n" to "30"))
                OnlinePlatform.NETEASE -> http.request(apiPath("p02"), mapOf("q" to keyword))
                // 汽水后端返回的条目与 parseSong 的通用字段一一对应，直接复用解析
                OnlinePlatform.QISHUI -> http.request(apiPath("p26"), mapOf("q" to keyword, "n" to "30"))
                // 波点：新接口 /bd/api/search/songs 回 data.items；失败再退回旧 /bd/api/search 兜底
                OnlinePlatform.BODIAN -> {
                    val fresh = http.request(apiPath("p70"), mapOf("keyword" to keyword, "limit" to "30"))
                    if (bodianSearchEmpty(fresh)) {
                        http.request(apiPath("p32"), mapOf("keyword" to keyword, "size" to "30")) ?: fresh
                    } else {
                        fresh
                    }
                }
                // 酷狗统一入口：标准版/概念版自动选路，失败回退另一版
                OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> kugou.withFallback { edition ->
                    http.request(
                        kugouPath(edition, KugouEndpoint.SEARCH),
                        mapOf("keyword" to keyword, "size" to "30"),
                    )
                }
            } ?: return@withContext emptyList()
            if (platform == OnlinePlatform.BODIAN) {
                return@withContext MusicParsing.bodianSongs(body, "items")
            }
            if (platform.isKugou) {
                return@withContext MusicParsing.kugouSongs(body, platform, "items")
            }
            runCatching {
                val json = JSONObject(body)
                val array = json.optJSONArray("data") ?: JSONArray()
                (0 until array.length()).mapNotNull { index ->
                    parseSong(array.optJSONObject(index), platform)
                }
            }.getOrDefault(emptyList())
        }

    /**
     * 五源刷歌推荐流。`session` 是上一页返回的 next_session，`played` 是已经展示过的
     * 曲目 id（后端按各自的 id 格式跳过，酷狗会从合成 id 里取 hash）。
     * 不落 MusicFeedSnapshots：每次都要真正向后端要新一批。
     */
    suspend fun personalizedFeed(
        platform: OnlinePlatform,
        session: Int,
        played: List<String>,
        limit: Int,
    ): PersonalizedFeedPage? = withContext(Dispatchers.IO) {
        val params = buildMap {
            put("session", session.coerceAtLeast(1).toString())
            put("n", limit.coerceIn(1, 15).toString())
            if (played.isNotEmpty()) put("played", played.joinToString(","))
        }
        val body = when (platform.unified()) {
            OnlinePlatform.QQ -> http.request(apiPath("p102"), params)
            OnlinePlatform.NETEASE -> http.request(apiPath("p103"), params)
            OnlinePlatform.KUGOU -> kugou.withFallback { edition ->
                http.request(kugouFeedPath(edition), params)
            }
            OnlinePlatform.BODIAN -> http.request(apiPath("p106"), params)
            OnlinePlatform.QISHUI -> http.request(apiPath("p31"), params)
            OnlinePlatform.KUGOU_CONCEPT -> null
        } ?: return@withContext null
        MusicParsing.personalizedFeed(body, platform.unified())
    }

    /**
     * 酷狗主题电台：按风格/语种/心情/场景标签（如 S14 华语流行、M5 放松）取一批可播歌曲，
     * 返回结果与推荐流同结构，直接复用 [MusicParsing.personalizedFeed]。
     */
    suspend fun themeSongs(
        tag: String,
        session: Int,
        played: List<String>,
        limit: Int,
    ): PersonalizedFeedPage? = withContext(Dispatchers.IO) {
        val params = buildMap {
            put("tag", tag)
            put("session", session.coerceAtLeast(1).toString())
            put("n", limit.coerceIn(1, 12).toString())
            if (played.isNotEmpty()) put("played", played.joinToString(","))
        }
        val body = kugou.withFallback { edition ->
            http.request(kugouThemePath(edition), params)
        } ?: return@withContext null
        MusicParsing.personalizedFeed(body, OnlinePlatform.KUGOU)
    }

    suspend fun streamUrl(song: Song, quality: String = "auto"): String? =
        withContext(Dispatchers.IO) {
            val platform = song.platform ?: return@withContext null
            val body = when (platform) {
                OnlinePlatform.QQ -> http.request(
                    apiPath("p03"),
                    mapOf("mid" to song.id, "quality" to quality),
                )

                OnlinePlatform.NETEASE -> http.request(
                    apiPath("p04"),
                    mapOf("id" to song.id, "quality" to quality),
                )

                // 汽水取流地址由服务端生成并签名（时效 HMAC 拼在 URL 里），App 与 QQ/网易一样只拿 data.url
                OnlinePlatform.QISHUI ->
                    http.request(apiPath("p30"), mapOf("id" to song.id, "quality" to quality))
                        ?: http.request(apiPath("p27"), mapOf("id" to song.id, "quality" to quality))

                // 新波点：/bd/api/stream 支持按档位取完整曲目；ok=false 或 isTrial=true 都按无流处理
                OnlinePlatform.BODIAN -> {
                    http.request(
                        apiPath("p71"),
                        mapOf("musicId" to song.id, "quality" to bodianQualityParam(quality)),
                    ) ?: run {
                        val (format, br) = if (quality == "flac") "ff" to "2000kflac" else "mp3" to "320kmp3"
                        http.request(apiPath("p33"), mapOf("musicId" to song.id, "format" to format, "br" to br))
                    }
                }

                // 酷狗：只传 hash 只能拿 128k，必须带上 album_audio_id / album_id 才能取到高品与无损
                OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> {
                    val track = KugouTrackCodec.decode(song.id) ?: return@withContext null
                    val params = buildMap {
                        put("hash", track.hash)
                        put("quality", kugouQualityParam(quality))
                        if (track.albumAudioId.isNotBlank()) put("album_audio_id", track.albumAudioId)
                        if (track.albumId.isNotBlank()) put("album_id", track.albumId)
                    }
                    kugouLinkBody(params)
                }
            } ?: return@withContext null
            runCatching {
                val data = JSONObject(body).optJSONObject("data")
                // 波点取链失败（上游码 20018/20012 等）：ok=false，url 为空串，直接按无流处理
                if (platform == OnlinePlatform.BODIAN && data != null && !data.optBoolean("ok", true)) {
                    return@runCatching null
                }
                // 酷狗/波点会员失效或版权受限时上游可能只给试听片段；不把它当完整曲目播放，交给换源兜底
                if ((platform.isKugou || platform == OnlinePlatform.BODIAN) &&
                    data?.optBoolean("isTrial", false) == true
                ) {
                    return@runCatching null
                }
                val rawUrl = data?.optString("url").orEmpty()
                // 酷狗概念版 CDN 不支持 HTTPS，不能走通用 http→https 抬升，保留原始协议
                val url = (if (platform.isKugou) kugouStreamUrl(rawUrl) else httpUrl(rawUrl))
                    ?: return@runCatching null
                if (platform == OnlinePlatform.QISHUI && !url.contains("/qs/api/stream")) {
                    // streaminfo 返回的是加密 CDN 直链：登记密钥，播放/下载由 Qishui 解密链路处理
                    data?.optString("key")?.takeIf { it.length == 32 }?.let {
                        QishuiStreams.register(url, it)
                    }
                }
                url
            }.getOrNull()
        }

    /**
     * 跨音源真实音质探测：一次拿到这首歌每一档的实测码率 / 体积 / 是否只有试听。
     *
     * 路径没进加密路径表（那张表按 id 索引，加一条要重刷整块密文），
     * 这里直接用字面量——它本来也不是需要隐藏的敏感接口。
     */
    suspend fun probeQuality(song: Song): QualityReport? = withContext(Dispatchers.IO) {
        val source = when (song.platform) {
            OnlinePlatform.QQ -> "qq"
            OnlinePlatform.NETEASE -> "wy"
            OnlinePlatform.BODIAN -> "bd"
            OnlinePlatform.QISHUI -> "qs"
            else -> return@withContext null
        }
        val body = http.request("/api/quality/probe", mapOf("source" to source, "id" to song.id))
            ?: return@withContext null
        MusicParsing.qualityReport(body)
    }

    suspend fun lyrics(song: Song): String? = lyricsBundle(song)?.lrc

    /**
     * 结构化在线歌词：主歌词 + 翻译 + 罗马音。
     *
     * QQ 由后端把原词/翻译/罗马音拆成三个字段（data / translationLrc / romanLrc）；
     * 网易云 `/wy/api/lyric/full` 自带 lrc / tlyric / romalrc；酷狗带 originalLrc / translationLrc；
     * 旧后端只回 data 时翻译字段缺失，自动退化为只有主歌词。
     */
    suspend fun lyricsBundle(song: Song): OnlineLyrics? = withContext(Dispatchers.IO) {
        val platform = song.platform ?: return@withContext null
        val bundle: OnlineLyrics? = when (platform) {
            OnlinePlatform.QQ -> http.request(apiPath("p05"), mapOf("mid" to song.id))
                ?.let { body ->
                    runCatching {
                        val json = JSONObject(body)
                        val original = json.optString("data")
                        if (original.isBlank()) return@runCatching null
                        OnlineLyrics(
                            lrc = original,
                            translationLrc = json.optString("translationLrc").takeIf { it.isNotBlank() },
                            romanLrc = json.optString("romanLrc").takeIf { it.isNotBlank() },
                        )
                    }.getOrNull()
                }
            OnlinePlatform.NETEASE -> {
                // 逐字优先：/wy/api/lyric/full 带回 yrc / tlyric / romalrc；
                // 这条路径不存在（旧后端 404）或无原词时，退回 /wy/api/lyric 的整句歌词。
                val full = http.request(apiPath("p37"), mapOf("id" to song.id, "word" to "1"))
                    ?.let { MusicParsing.neteaseLyricBundle(it) }
                full ?: http.request(apiPath("p06"), mapOf("id" to song.id))
                    ?.let { body ->
                        runCatching { JSONObject(body).optString("data") }.getOrNull()
                            ?.takeIf { it.isNotBlank() }
                            ?.let { text -> OnlineLyrics(text) }
                    }
            }
            // 汽水：服务端把 track_v2 里的 KRC 逐字歌词转成了逐字 LRC，data 是对象取 content
            OnlinePlatform.QISHUI -> http.request(apiPath("p29"), mapOf("id" to song.id))
                ?.let { body ->
                    runCatching {
                        JSONObject(body).optJSONObject("data")?.optString("content").orEmpty()
                    }.getOrNull()?.takeIf { it.isNotBlank() }?.let { text -> OnlineLyrics(text) }
                }
            // 波点：优先用新接口的 wordTimedLyrics（KRC）转逐字 LRC，再退回 originalLrc / lrc
            OnlinePlatform.BODIAN -> {
                val body = http.request(
                    apiPath("p34"),
                    mapOf("musicId" to song.id, "name" to song.title, "artist" to song.artist),
                ) ?: return@withContext null
                MusicParsing.bodianLyricBundle(body)
            }
            // 酷狗：统一路由，优先把 wordTimedLyrics 转成逐字 LRC，没有逐字就退回 originalLrc
            OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> {
                val track = KugouTrackCodec.decode(song.id) ?: return@withContext null
                val body = kugou.withFallback { edition ->
                    http.request(
                        kugouPath(edition, KugouEndpoint.LYRICS),
                        mapOf("hash" to track.hash),
                    )?.takeIf { MusicParsing.kugouLyrics(it)?.isNotBlank() == true }
                } ?: return@withContext null
                MusicParsing.kugouLyricBundle(body)
            }
        } ?: return@withContext null
        val resolved = bundle ?: return@withContext null
        runCatching {
            val original = normalizeLrc(resolved.lrc)
            if (original.isBlank()) return@runCatching null
            OnlineLyrics(
                lrc = original,
                translationLrc = resolved.translationLrc
                    ?.let(::normalizeLrc)
                    ?.takeIf { it.isNotBlank() },
                romanLrc = resolved.romanLrc
                    ?.let(::normalizeLrc)
                    ?.takeIf { it.isNotBlank() },
            )
        }.getOrNull()
    }

    /**
     * 相似歌曲（新接口 `apps/netease` / `apps/qqmusic`，都是匿名可用）。
     *
     * 网易云直接按歌曲 id 查；QQ 那个要的是**数字 songid**（不是 songmid），
     * 只有从榜单 / 每日推荐 / 歌单里顺手带上了 [Song.sourceId] 的曲目才查得到，
     * 查不到返回空列表，界面据此不显示入口。
     */
    suspend fun similarSongs(song: Song, forceRefresh: Boolean = false): List<Song> =
        withContext(Dispatchers.IO) {
            val platform = song.platform ?: return@withContext emptyList()
            val body = when (platform) {
                OnlinePlatform.NETEASE -> {
                    // 首选自家后端的 /wy/api/similar（数据来自 netease-api：带封面、
                    // 时长与最高档音质）。后端没配或服务不可达时回 503，此时回落
                    // 旧的 apps/netease 接口，相似歌曲不会因为新链路没部署就消失。
                    val fresh = snapshots.cached(
                        cacheKey = "similar-wy2-${song.key}",
                        forceRefresh = forceRefresh,
                        path = apiPath("p36"),
                        params = mapOf("id" to song.id, "limit" to "20"),
                    )
                    if (similarBodyHasSongs(fresh)) {
                        fresh
                    } else {
                        snapshots.cached(
                            cacheKey = "similar-wy-${song.key}",
                            forceRefresh = forceRefresh,
                            path = apiPath("p14"),
                            params = mapOf("act" to "similarsong", "id" to song.id),
                        )
                    }
                }

                OnlinePlatform.QQ -> {
                    // 相似只认数字 songid：歌单/搜索里的曲目不一定带 sourceId，
                    // 缺的时候先用 /qq/api/song?mid= 补一次（结果缓存在内存里）。
                    val numeric = qqNumericId(song) ?: return@withContext emptyList()
                    // 新接口 /qq/api/similar 回的是搜索同款歌曲对象
                    // （songmid 当 id、封面 1500×1500）。拿不到再回旧 PHP 那条。
                    val fresh = snapshots.cached(
                        cacheKey = "similar-qq2-${song.key}",
                        forceRefresh = forceRefresh,
                        path = apiPath("p39"),
                        params = mapOf("songid" to numeric),
                    )
                    val parsed = fresh?.let { MusicParsing.qqSimilar(it) }.orEmpty()
                    if (parsed.isNotEmpty()) {
                        fresh
                    } else {
                        snapshots.cached(
                            cacheKey = "similar-qq-${song.key}",
                            forceRefresh = forceRefresh,
                            path = apiPath("p15"),
                            params = mapOf("act" to "similarsong", "id" to numeric, "num" to "20"),
                        )
                    }
                }

                OnlinePlatform.QISHUI, OnlinePlatform.BODIAN,
                OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> null
            } ?: return@withContext emptyList()

            runCatching {
                val json = JSONObject(body)
                // 新接口（/qq/api/similar）的 data 直接就是歌曲对象数组，
                // 旧接口和网易那条才是 {data:{songs:[...]}}，两种都认。
                val direct = json.optJSONArray("data")
                if (direct != null) {
                    (0 until direct.length()).mapNotNull { index ->
                        MusicParsing.song(direct.optJSONObject(index), platform)
                    }
                } else {
                    val array = json.optJSONObject("data")?.optJSONArray("songs") ?: JSONArray()
                    (0 until array.length()).mapNotNull { index ->
                        parseSimilarSong(array.optJSONObject(index), platform)
                    }
                }
            }.getOrDefault(emptyList())
        }

    /**
     * 歌曲百科（对齐 NeriPlayer 的歌曲信息设计）：
     * 网易云 / QQ 走后端聚合接口；其余音源没有百科接口，回退到基础信息，由界面照常展示。
     */
    suspend fun songEncyclopedia(song: Song, forceRefresh: Boolean = false): SongEncyclopedia? =
        withContext(Dispatchers.IO) {
            val platform = song.platform
            when (platform) {
                OnlinePlatform.NETEASE -> {
                    val body = snapshots.cached(
                        cacheKey = "encyclopedia-wy-${song.key}",
                        forceRefresh = forceRefresh,
                        path = apiPath("p110"),
                        params = mapOf("id" to song.id),
                    )
                    body?.let { MusicParsing.songEncyclopedia(it, song, OnlinePlatform.NETEASE) }
                        ?: fallbackEncyclopedia(
                            song,
                            similar = runCatching { similarSongs(song, forceRefresh) }.getOrDefault(emptyList()),
                        )
                }

                OnlinePlatform.QQ -> coroutineScope {
                    val similar = async {
                        runCatching { similarSongs(song, forceRefresh) }.getOrDefault(emptyList())
                    }
                    val body = snapshots.cached(
                        cacheKey = "encyclopedia-qq-${song.key}",
                        forceRefresh = forceRefresh,
                        path = apiPath("p111"),
                        params = mapOf("mid" to song.id),
                    )
                    val base = body?.let { MusicParsing.songEncyclopedia(it, song, OnlinePlatform.QQ) }
                    val sim = similar.await()
                    if (base == null) {
                        fallbackEncyclopedia(song, similar = sim)
                    } else if (base.similarSongs.isEmpty() && sim.isNotEmpty()) {
                        base.copy(similarSongs = sim)
                    } else {
                        base
                    }
                }

                OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> {
                    val concept = platform == OnlinePlatform.KUGOU_CONCEPT
                    val body = snapshots.cached(
                        cacheKey = "encyclopedia-kg-${platform.name}-${song.key}",
                        forceRefresh = forceRefresh,
                        path = apiPath(if (concept) "p120" else "p112"),
                        params = mapOf("id" to song.id),
                    )
                    body?.let { MusicParsing.songEncyclopedia(it, song, platform) }
                        ?: fallbackEncyclopedia(song)
                }

                OnlinePlatform.BODIAN -> {
                    val body = snapshots.cached(
                        cacheKey = "encyclopedia-bd-${song.key}",
                        forceRefresh = forceRefresh,
                        path = apiPath("p113"),
                        params = mapOf("musicId" to song.id),
                    )
                    body?.let { MusicParsing.songEncyclopedia(it, song, OnlinePlatform.BODIAN) }
                        ?: fallbackEncyclopedia(song)
                }

                OnlinePlatform.QISHUI -> {
                    val body = snapshots.cached(
                        cacheKey = "encyclopedia-qs-${song.key}",
                        forceRefresh = forceRefresh,
                        path = apiPath("p114"),
                        params = mapOf("id" to song.id),
                    )
                    body?.let { MusicParsing.songEncyclopedia(it, song, OnlinePlatform.QISHUI) }
                        ?: fallbackEncyclopedia(song)
                }

                else -> fallbackEncyclopedia(song)
            }
        }

    private fun fallbackEncyclopedia(song: Song, similar: List<Song> = emptyList()): SongEncyclopedia {
        val platform = song.platform
        val hasWiki = true
        return SongEncyclopedia(
            platform = platform,
            id = song.id,
            title = song.title,
            artists = song.artist.split('、', '/', '&').map(String::trim).filter(String::isNotBlank),
            album = song.album,
            albumCover = song.coverUrl,
            durationMs = song.durationMs,
            similarSongs = similar,
            sourceNote = if (hasWiki) {
                "这首歌暂时没有更多百科资料，先看看基础信息吧"
            } else {
                "当前音源暂未提供歌曲百科，以下为歌曲基本信息"
            },
        )
    }

    /**
     * 歌曲资料（百科）。QQ 用 songmid，网易用数字 id，两边都能匿名取到。
     *
     * 只抽取「一眼能读完」的字段：曲风 / 语种 / 发行时间 / 公司 / 主要制作，加一段简介。
     * 返回值可能为空（老歌、冷门曲目上游没有百科），界面按「暂无资料」处理。
     */
    suspend fun songFacts(song: Song, forceRefresh: Boolean = false): SongFacts? =
        withContext(Dispatchers.IO) {
            val platform = song.platform ?: return@withContext null
            val body = when (platform) {
                OnlinePlatform.NETEASE -> snapshots.cached(
                    cacheKey = "facts-wy-${song.key}",
                    forceRefresh = forceRefresh,
                    path = apiPath("p14"),
                    params = mapOf("act" to "wiki", "id" to song.id),
                )

                OnlinePlatform.QQ -> {
                    // 新接口 /qq/api/wiki 给简介、专辑和词/曲/制作；旧 PHP 那条给
                    // 发行时间、曲风、语种、公司。新接口没内容（冷门曲目）就回旧的。
                    val fresh = snapshots.cached(
                        cacheKey = "facts-qq2-${song.key}",
                        forceRefresh = forceRefresh,
                        path = apiPath("p40"),
                        params = mapOf("mid" to song.id),
                    )
                    if (fresh != null && MusicParsing.qqWikiHasContent(fresh)) {
                        fresh
                    } else {
                        snapshots.cached(
                            cacheKey = "facts-qq-${song.key}",
                            forceRefresh = forceRefresh,
                            path = apiPath("p15"),
                            params = mapOf("act" to "wiki", "songmid" to song.id),
                        )
                    }
                }

                OnlinePlatform.QISHUI, OnlinePlatform.BODIAN,
                OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> null
            } ?: return@withContext null

            runCatching {
                val data = JSONObject(body).optJSONObject("data") ?: return@withContext null
                when (platform) {
                    // 新百科带 page_url/album_mid，旧 PHP 那条没有；按这个区分口径。
                    OnlinePlatform.QQ -> if (data.has("page_url")) {
                        MusicParsing.qqWikiFacts(data, song)
                    } else {
                        qqFacts(data, song)
                    }
                    OnlinePlatform.NETEASE -> neteaseFacts(data, song)
                    OnlinePlatform.QISHUI, OnlinePlatform.BODIAN,
                    OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> null
                }
            }.getOrNull()
        }

    /**
     * 歌曲高潮段（副歌）。各音源都已在后端补齐 `/api/climax`，这里只负责按平台传参：
     * QQ 传 songmid、网易传数字 id、酷狗传 hash、波点传 musicId、汽水传 id；
     * 本地歌曲用「歌名 + 歌手 + 时长」走 QQ 接口里同一条酷狗严格匹配兜底。
     *
     * 返回 null 表示这首没有可用高潮信息（接口失败 / 上游没有），进度条按普通形态绘制。
     * 结果走 [MusicFeedSnapshots.persistent] 本地磁盘缓存：命中后跨重启也直接读盘，不再请求网络。
     */
    suspend fun climax(song: Song): SongChorus? =
        withContext(Dispatchers.IO) {
            val meta = buildMap {
                put("name", song.title)
                put("artist", song.artist)
                if (song.durationMs > 0L) put("durationMs", song.durationMs.toString())
            }
            val platform = song.platform
            val cacheKey = if (platform == null) "climax-local-${song.key}" else "climax-${song.key}"
            val body = when (platform) {
                OnlinePlatform.QQ -> snapshots.persistent(
                    cacheKey = cacheKey,
                    path = apiPath("p96"),
                    params = mapOf("mid" to song.id) + meta,
                )

                OnlinePlatform.NETEASE -> snapshots.persistent(
                    cacheKey = cacheKey,
                    path = apiPath("p97"),
                    params = mapOf("id" to song.id),
                )

                OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> {
                    val hash = KugouTrackCodec.decode(song.id)?.hash.orEmpty()
                    if (hash.isBlank()) return@withContext null
                    snapshots.persistent(cacheKey = cacheKey) {
                        val edition = kugou.pick()
                        http.request(
                            kugouClimaxPath(edition),
                            mapOf("hash" to hash) + meta,
                        )
                    }
                }

                OnlinePlatform.BODIAN -> snapshots.persistent(
                    cacheKey = cacheKey,
                    path = apiPath("p100"),
                    params = mapOf("musicId" to song.id) + meta,
                )

                OnlinePlatform.QISHUI -> snapshots.persistent(
                    cacheKey = cacheKey,
                    path = apiPath("p101"),
                    params = mapOf("id" to song.id) + meta,
                )

                // 本地歌曲没有在线音源 id：请求 QQ 接口的元数据匹配，后端会去酷狗做严格同名同歌手匹配
                null -> if (song.title.isBlank() || song.artist.isBlank()) {
                    null
                } else {
                    snapshots.persistent(
                        cacheKey = cacheKey,
                        path = apiPath("p96"),
                        params = meta,
                    )
                }
            } ?: return@withContext null
            MusicParsing.chorus(body)
        }

    /** 识曲并发用作用域：两路在飞互不拖累，页面取消也不会把已经发出的公共请求打断。 */
    private val recognizeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 听歌识曲：同一段 8kHz/16bit/单声道 PCM 同时打 QQ 与酷狗两路，谁先听出有效歌曲用谁。
     *
     * - QQ：`qq/api/recognize?pcm=1`，上游 3 秒起可识别，8~12 秒最稳；
     * - 酷狗：`kugou/api/recognize?sample_rate=8000`，服务端按 8k 重采样后送酷狗指纹。
     *
     * 两路并发比顺序请求更稳也更快：QQ 命中通常先回来，酷狗慢一点但曲库互补，
     * 一路没听出来（或失败）时另一路仍有机会；两路都没结果才返回 null。
     */
    suspend fun recognize(pcm: ByteArray): Song? = raceFirstNonNull(
        scope = recognizeScope,
        first = { recognizeQq(pcm) },
        second = { recognizeKugou(pcm) },
    )

    /** QQ 识曲：识别不到时后端返回 `hit=false` / `msg="not_match"`。 */
    private suspend fun recognizeQq(pcm: ByteArray): Song? {
        val body = http.post(apiPath("p19"), mapOf("pcm" to "1"), pcm) ?: return null
        return runCatching {
            val data = JSONObject(body).optJSONObject("data") ?: return@runCatching null
            if (!data.optBoolean("hit")) return@runCatching null
            val song = data.optJSONArray("songs")?.optJSONObject(0) ?: return@runCatching null
            val mid = song.optString("songmid")
            if (mid.isBlank()) return@runCatching null
            val albumMid = song.optString("albummid")
            val cover = if (albumMid.isBlank()) {
                ""
            } else {
                // 识曲页只显示这一张图，直接取平台最高档（QQ 1200x1200，见 CoverUrls 注释）
                CoverUrls.best("https://y.qq.com/music/photo_new/T002R300x300M000$albumMid.jpg").orEmpty()
            }
            Song(
                id = mid,
                title = song.optString("songname").ifBlank { "未命名歌曲" },
                artist = song.optString("singername").ifBlank { "未知艺术家" },
                album = song.optString("albumname"),
                durationMs = song.optLong("playtime", 0L) * 1000L,
                uri = android.net.Uri.EMPTY,
                albumArtUri = httpUrl(cover)?.let { android.net.Uri.parse(it) },
                source = SongSource.ONLINE,
                platform = OnlinePlatform.QQ,
                coverUrl = httpUrl(cover),
            )
        }.getOrNull()
    }

    /**
     * 酷狗识曲：同一段 8k PCM 带 `sample_rate=8000` 上传。
     * 解析出的曲目 id 带 hash / album_audio_id / album_id，后面的取链、歌词与搜进来的酷狗歌同一条链路。
     * 读超时单独放宽到 [KUGOU_RECOGNIZE_READ_TIMEOUT_MS]：后端最长等 30 秒，不能用默认 20 秒提前掐断。
     */
    private suspend fun recognizeKugou(pcm: ByteArray): Song? {
        val body = http.post(
            apiPath("p69"),
            mapOf("sample_rate" to "8000"),
            pcm,
            KUGOU_RECOGNIZE_READ_TIMEOUT_MS,
        ) ?: return null
        return MusicParsing.kugouRecognizeSong(body, OnlinePlatform.KUGOU)
    }

    /**
     * 解析视频分享链接（抖音/快手/B站）。
     *
     * 只拿「标题 + 音轨直链」这类信息，转码在端上做（服务端没有 ffmpeg）。
     * 失败时把服务端那句人话 message 带回来——"抖音风控重试失败"和"不支持这个平台"
     * 对用户是完全不同的事，不能都显示成"解析失败"。
     */
    suspend fun parseClip(link: String): ClipParse = withContext(Dispatchers.IO) {
        val body = http.request(apiPath("p25"), mapOf("action" to "parse", "url" to link))
            ?: return@withContext ClipParse(null, "连不上服务器，检查网络后再试")
        runCatching {
            val root = JSONObject(body)
            if (root.optInt("code", -1) != 0) {
                return@withContext ClipParse(null, root.optString("msg").ifBlank { "解析失败" })
            }
            val data = root.optJSONObject("data")
            val clip = data?.optJSONObject("clip")
            if (data == null || clip == null) {
                return@withContext ClipParse(null, "服务器没有返回解析结果")
            }
            ClipParse(
                VideoClip(
                    platform = clip.optString("platform"),
                    title = clip.optString("title"),
                    author = clip.optString("author"),
                    coverUrl = httpUrl(clip.optString("cover")),
                    durationSec = clip.optDouble("duration", 0.0),
                    musicTitle = clip.optString("musicTitle"),
                    musicAuthor = clip.optString("musicAuthor"),
                    audioUrl = data.optString("audioUrl"),
                    audioKind = data.optString("audioKind"),
                    referer = data.optString("referer"),
                    fallbackUrl = data.optString("fallbackUrl"),
                    fallbackKind = data.optString("fallbackKind"),
                    fallbackReferer = data.optString("fallbackReferer"),
                ),
                null,
            )
        }.getOrElse { ClipParse(null, "解析结果读不出来：" + (it.message ?: "格式异常")) }
    }

    suspend fun health(platform: OnlinePlatform): Boolean = withContext(Dispatchers.IO) {
        if (platform.isKugou) return@withContext kugou.isReachable()
        val body = when (platform) {
            OnlinePlatform.QQ -> http.request(apiPath("p20"), emptyMap())
            OnlinePlatform.NETEASE -> http.request(apiPath("p21"), emptyMap())
            OnlinePlatform.QISHUI -> http.request(apiPath("p28"), emptyMap())
            OnlinePlatform.BODIAN -> http.request(apiPath("p35"), emptyMap())
            OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> null
        } ?: return@withContext false
        runCatching {
            JSONObject(body).optJSONObject("data")?.optBoolean("ok") ?: false
        }.getOrDefault(false)
    }

    /** 取 QQ 曲目的数字 songid：先看 Song 自带，缺的用详情接口补。 */
    private suspend fun qqNumericId(song: Song): String? {
        song.sourceId?.takeIf { it.isNotBlank() }?.let { return it }
        qqSongIds[song.id]?.let { return it }
        val body = http.request(apiPath("p41"), mapOf("mid" to song.id)) ?: return null
        return MusicParsing.qqSongId(body)?.also { qqSongIds[song.id] = it }
    }

    /** 相似歌曲是否真的拿到条目：空列表/失败都算「没拿到」，交给旧接口兜底。 */
    private fun similarBodyHasSongs(body: String?): Boolean = runCatching {
        val array = JSONObject(body ?: return false)
            .optJSONObject("data")?.optJSONArray("songs") ?: return false
        array.length() > 0
    }.getOrDefault(false)

    /**
     * 酷狗取链带重试：[http] 单次失败（上游偶发超时/风控，后端按 424 返回，或链路抖动）
     * 就直接弹「连不上服务器，检查下网络」太脆。重试节奏与预算见 [fetchKugouLinkBody]。
     */
    private suspend fun kugouLinkBody(params: Map<String, String>): String? {
        val first = kugou.pick()
        val order = listOf(first, first.other())
        return fetchKugouLinkBody(
            request = {
                var lastBody: String? = null
                for (edition in order) {
                    val body = http.request(
                        kugouPath(edition, KugouEndpoint.LINK),
                        params,
                        KUGOU_LINK_READ_TIMEOUT_MS,
                    )
                    if (body != null) {
                        if (lastBody == null) lastBody = body
                        if (kugouLinkReady(body)) {
                            if (edition != first) kugou.markPreferred(edition)
                            return@fetchKugouLinkBody body
                        }
                    }
                }
                lastBody
            },
            isReady = ::kugouLinkReady,
        )
    }

    /** 波点新流媒体接口的档位参数。 */
    private fun bodianQualityParam(quality: String): String =
        when (quality.trim().lowercase()) {
            "flac", "lossless", "sq" -> "LOSSLESS"
            "320", "320k", "high", "hq" -> "HIGH"
            "128", "128k", "standard" -> "STANDARD"
            else -> "LOSSLESS"
        }

    /** 酷狗取链响应里真的带了完整可播地址：非试听片段，且是 http/https 直链。 */
    private fun kugouLinkReady(body: String): Boolean = runCatching {
        val data = JSONObject(body).optJSONObject("data") ?: return false
        if (data.optBoolean("isTrial", false)) return false
        kugouStreamUrl(data.optString("url").orEmpty()) != null
    }.getOrDefault(false)

    /** 波点搜索体算不算「没结果」：HTTP 200 但 code≠200、或者 data.items / data 为空。 */
    private fun bodianSearchEmpty(body: String?): Boolean {
        if (body.isNullOrBlank()) return true
        return runCatching {
            val json = JSONObject(body)
            val code = if (json.has("code")) json.optInt("code", -1) else 0
            val data = json.optJSONObject("data")
            val array = data?.optJSONArray("items") ?: json.optJSONArray("data")
            code != 0 && code != 200 || array == null || array.length() == 0
        }.getOrDefault(true)
    }

    private fun parseSong(obj: JSONObject?, platform: OnlinePlatform): Song? = MusicParsing.song(obj, platform)
    private fun parseSimilarSong(obj: JSONObject?, platform: OnlinePlatform): Song? = MusicParsing.similarSong(obj, platform)
    private fun qqFacts(data: JSONObject, song: Song): SongFacts = MusicParsing.qqFacts(data, song)
    private fun neteaseFacts(data: JSONObject, song: Song): SongFacts = MusicParsing.neteaseFacts(data, song)
    private fun httpUrl(value: String): String? = MusicParsing.url(value)
    private fun normalizeLrc(raw: String): String = MusicParsing.lrc(raw)
}
