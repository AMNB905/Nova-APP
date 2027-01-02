package com.am.music.data.online

import com.am.music.data.cache.FeedCache
import com.am.music.data.model.ClipParse
import com.am.music.data.model.OnlineLyrics
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.RankingBoard
import com.am.music.data.model.Song
import com.am.music.data.model.SongChorus
import com.am.music.data.model.SongEncyclopedia
import com.am.music.data.model.SongFacts
import com.am.music.data.security.SecuritySession

/**
 * 音乐后端 HTTP 客户端（门面）。
 *
 * 根地址：https://xiaorou.top/Music/
 * 接口路径与后端压缩包内保持一致（逐条对照 server.php / index.php / PHP-API-INDEX.md）：
 *
 *  QQ 音源   qq/api/search          ?q=&n=
 *            qq/api/url             ?mid=&quality=
 *            qq/api/lyric           ?mid=
 *            qq/api/hotkey          ?num=
 *            qq/api/playlist/recommend
 *            qq/api/playlist/detail ?id=
 *            qq/api/health
 *
 *  网易音源  wy/api/search          ?q=
 *            wy/api/url             ?id=&quality=
 *            wy/api/lyric           ?id=
 *            wy/hot.php                         （code=200 体系）
 *            wy/api/health
 *            sy/netease_playlists.php?limit=    （code=200 体系，首页推荐歌单）
 *            sy/netease_playlist_detail.php?id=（code=200 体系，歌单全量歌曲）
 *
 * 拆分后的分工：
 * - [MusicHttp] — 签名头、401 重签、单飞、超时；
 * - [MusicFeedSnapshots] — 首页型数据的进程内 + 磁盘快照口径；
 * - [MusicCatalogClient] — 单曲相关的搜索 / 取流 / 歌词 / 百科 / 识曲 / 视频解析；
 * - [MusicDiscoveryClient] — 热词 / 推荐歌单 / 榜单 / 推荐流 / 每日推荐；
 * - [MusicPlaylistClient] — 歌单全量、快照与导入。
 *
 * 这个类只做转发，保持既有公开方法与默认参数不变。
 */
class MusicApi(
    baseUrl: String = BASE_URL,
    security: SecuritySession? = null,
    feedCache: FeedCache? = null,
) {

    private val http = MusicHttp(baseUrl, security)
    private val snapshots = MusicFeedSnapshots(http, feedCache)
    private val kugou = KugouRouter(http)
    private val catalog = MusicCatalogClient(http, snapshots, kugou)
    private val discovery = MusicDiscoveryClient(http, snapshots, kugou)
    private val playlists = MusicPlaylistClient(http, snapshots)

    // ---------------------------------------------------------------- 搜索 / 取流 / 歌词

    suspend fun search(keyword: String, platform: OnlinePlatform): List<Song> =
        catalog.search(keyword, platform)

    suspend fun streamUrl(song: Song, quality: String = "auto"): String? =
        catalog.streamUrl(song, quality)

    /**
     * 跨音源真实音质探测：一次拿到这首歌每一档的实测码率 / 体积 / 是否只有试听。
     */
    suspend fun probeQuality(song: Song): QualityReport? = catalog.probeQuality(song)

    suspend fun lyrics(song: Song): String? = catalog.lyrics(song)

    suspend fun lyricsBundle(song: Song): OnlineLyrics? = catalog.lyricsBundle(song)

    // ---------------------------------------------------------------- 首页型数据

    suspend fun hotKeywords(platform: OnlinePlatform, forceRefresh: Boolean = false): List<String> =
        discovery.hotKeywords(platform, forceRefresh)

    /** 热词快照：冷启动那一排「热门搜索」不必再等一次接口。 */
    suspend fun hotKeywordsSnapshot(platform: OnlinePlatform): List<String>? =
        discovery.hotKeywordsSnapshot(platform)

    /**
     * 首页「推荐歌单」。
     *
     * 两个平台共用同一份网易云歌单；参数 `platform` 只为签名兼容保留。
     */
    suspend fun playlists(
        platform: OnlinePlatform,
        limit: Int = 12,
        forceRefresh: Boolean = false,
    ): List<OnlinePlaylist> = discovery.playlists(platform, limit, forceRefresh)

    /** 只读磁盘快照（不发网络）：冷启动先把它画出来，页面不必对着骨架等接口。 */
    suspend fun playlistsSnapshot(
        platform: OnlinePlatform = OnlinePlatform.NETEASE,
        limit: Int = 12,
    ): List<OnlinePlaylist>? =
        discovery.playlistsSnapshot(platform, limit)

    /**
     * 榜单：网易云走 `sy/netease_toplist.php`，QQ 走 `sy/qq_toplist.php`（topid）。
     */
    suspend fun toplistSongs(
        boardId: String,
        limit: Int = 50,
        platform: OnlinePlatform = OnlinePlatform.NETEASE,
        forceRefresh: Boolean = false,
    ): List<Song> = discovery.toplistSongs(boardId, limit, platform, forceRefresh)

    /** 榜单的磁盘快照（冷启动直接出内容，不等网络）。 */
    suspend fun toplistSongsSnapshot(
        boardId: String,
        limit: Int = 50,
        platform: OnlinePlatform = OnlinePlatform.NETEASE,
    ): List<Song>? = discovery.toplistSongsSnapshot(boardId, limit, platform)

    /** 全平台榜单目录（QQ / 网易云 / 酷狗 / 汽水 / 波点）。 */
    suspend fun rankingBoards(
        platform: OnlinePlatform,
        forceRefresh: Boolean = false,
    ): List<RankingBoard> = discovery.rankingBoards(platform, forceRefresh)

    /** 全平台榜单目录的磁盘快照。 */
    suspend fun rankingBoardsSnapshot(platform: OnlinePlatform): List<RankingBoard>? =
        discovery.rankingBoardsSnapshot(platform)

    /** 酷狗榜单目录（`/kugou/api/rank/list`）：动态返回全部榜单及分类。 */
    suspend fun kugouRankBoards(forceRefresh: Boolean = false): List<RankingBoard> =
        discovery.kugouRankBoards(forceRefresh)

    /** 酷狗榜单目录的磁盘快照。 */
    suspend fun kugouRankBoardsSnapshot(): List<RankingBoard>? =
        discovery.kugouRankBoardsSnapshot()

    /**
     * 每日推荐：网易云 `sy/netease_daily_songs.php`，QQ `qq/api/daily`（每日30首官方歌单）。
     */
    suspend fun dailySongs(
        limit: Int = 30,
        platform: OnlinePlatform = OnlinePlatform.NETEASE,
        forceRefresh: Boolean = false,
    ): List<Song> = discovery.dailySongs(limit, platform, forceRefresh)

    /** 每日推荐的磁盘快照：冷启动先出封面墙，再让后台刷新把新数据换上来。 */
    suspend fun dailySongsSnapshot(
        limit: Int = 30,
        platform: OnlinePlatform = OnlinePlatform.NETEASE,
    ): List<Song>? = discovery.dailySongsSnapshot(limit, platform)

    // ---------------------------------------------------------------- 单曲详情

    /**
     * 相似歌曲。QQ 需要数字 songid，缺 [Song.sourceId] 时会先补一次。
     */
    suspend fun similarSongs(song: Song, forceRefresh: Boolean = false): List<Song> =
        catalog.similarSongs(song, forceRefresh)

    /**
     * 歌曲资料（百科）。返回值可能为空（老歌、冷门曲目上游没有百科）。
     */
    suspend fun songFacts(song: Song, forceRefresh: Boolean = false): SongFacts? =
        catalog.songFacts(song, forceRefresh)

    /** 歌曲百科：网易云 / QQ 聚合信息，其余音源回退基础信息（非空）。 */
    suspend fun songEncyclopedia(song: Song, forceRefresh: Boolean = false): SongEncyclopedia? =
        catalog.songEncyclopedia(song, forceRefresh)

    /** 歌曲高潮段（副歌）：后端各音源 `/api/climax` 已统一返回起点/终点，失败或没有则 null。 */
    suspend fun climax(song: Song): SongChorus? = catalog.climax(song)

    /** 五个音源的刷歌推荐流：一页曲目 + 下一次的 session 游标。 */
    suspend fun personalizedFeed(
        platform: OnlinePlatform,
        session: Int,
        played: List<String>,
        limit: Int,
    ): PersonalizedFeedPage? = catalog.personalizedFeed(platform, session, played, limit)

    /** 酷狗主题电台：按主题标签取一批可播歌曲。 */
    suspend fun themeSongs(
        tag: String,
        session: Int,
        played: List<String>,
        limit: Int,
    ): PersonalizedFeedPage? = catalog.themeSongs(tag, session, played, limit)

    // ---------------------------------------------------------------- 歌单

    /**
     * 歌单全部歌曲（结果落 FeedCache，再次打开直接读盘）。
     */
    suspend fun playlistSongs(
        playlistId: String,
        platform: OnlinePlatform,
        forceRefresh: Boolean = false,
    ): List<Song> = playlists.playlistSongs(playlistId, platform, forceRefresh)

    /** 歌单详情快照：再次打开同一个歌单不必等接口。 */
    suspend fun playlistSongsSnapshot(playlistId: String, platform: OnlinePlatform): List<Song>? =
        playlists.playlistSongsSnapshot(playlistId, platform)

    /**
     * 导入歌单：一次拿到「名字 + 全部曲目」，必须发请求，拿到后顺手写回快照。
     */
    suspend fun playlistBundle(
        playlistId: String,
        platform: OnlinePlatform,
    ): PlaylistBundle? = playlists.playlistBundle(playlistId, platform)

    // ---------------------------------------------------------------- 工具

    /**
     * 听歌识曲：把 8kHz/16bit/单声道 PCM 同时 POST 给 QQ 与酷狗两个识曲接口，先听出有效结果的用。
     */
    suspend fun recognize(pcm: ByteArray): Song? = catalog.recognize(pcm)

    /**
     * 解析视频分享链接（抖音/快手/B站），失败时带回服务端的人话 message。
     */
    suspend fun parseClip(link: String): ClipParse = catalog.parseClip(link)

    suspend fun health(platform: OnlinePlatform): Boolean = catalog.health(platform)

    // ---------------------------------------------------------------- 同包客户端共用

    /**
     * 给同包下的其它客户端（SingerApi 等）复用的取数入口。
     *
     * 传 Secrets 的短 ID（p42…），路径解析仍然留在这里，
     * 免得每个新客户端都各自去碰路径表。
     */
    internal suspend fun getBody(id: String, params: Map<String, String>): String? =
        http.request(apiPath(id), params)

    /** 酷狗歌手接口（offset 0..3：搜索/详情/作品/专辑）走统一标准版/概念版路由。 */
    internal suspend fun getKugouArtistBody(offset: Int, params: Map<String, String>): String? =
        kugou.withFallback { edition ->
            http.request(apiPath(kugouArtistPathId(edition, offset)), params)
        }

    companion object {
        /**
         * 部署根地址。不再是字面量：从这里出去的值由 [com.am.music.data.security.Secrets]
         * 在运行时解出来，dex 里搜不到域名。
         */
        val BASE_URL: String
            get() = com.am.music.data.security.Secrets.baseUrl
    }
}
