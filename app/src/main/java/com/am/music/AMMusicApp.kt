package com.am.music

import android.app.Application
import android.content.Context
import android.net.Uri
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import com.am.music.data.announce.AnnouncementRepository
import com.am.music.data.cache.AppCacheRepository
import com.am.music.data.cache.BannerMediaCache
import com.am.music.data.cache.FeedCache
import com.am.music.data.cover.CoverCache
import com.am.music.data.db.AppDatabase
import com.am.music.data.favorites.FavoritesRepository
import com.am.music.data.local.LocalMusicRepository
import com.am.music.data.lyrics.LrcParser
import com.am.music.data.lyrics.LyricAligner
import com.am.music.data.lyrics.LyricsRepository
import com.am.music.data.model.Song
import com.am.music.data.download.DownloadsRepository
import com.am.music.data.online.MusicApi
import com.am.music.data.online.OnlineMusicRepository
import com.am.music.data.online.RemoteOnlineMusicRepository
import com.am.music.data.playlist.PlaylistRepository
import com.am.music.data.recent.RecentlyPlayedRepository
import com.am.music.data.search.SearchHistoryRepository
import com.am.music.data.security.SecuritySession
import com.am.music.data.settings.SettingsRepository
import com.am.music.data.update.UpdateChecker
import com.am.music.playback.PlaybackManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppContainer(context: Context, imageLoader: ImageLoader) {

    /** 给需要落盘的界面逻辑用（歌单封面拷进私有目录），别让各 ViewModel 各自去拿 context。 */
    val appContext: Context = context.applicationContext

    init {
        // 运行环境体检要读自己的包签名，先把 context 交出去
        com.am.music.data.security.Integrity.appContext = context.applicationContext
    }
    private val database = AppDatabase.create(context)
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 「点一下就关面板」的点播用这个 scope。
     *
     * 面板里的 `rememberCoroutineScope()` 会随面板一起被取消：点歌 → 立刻关掉相似歌曲页，
     * 协程还没等到直链就死了，表现就是「点了没反应」。播放这类动作必须挂在进程级 scope 上。
     */
    val playScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** 弹层（歌曲百科等）发起的导航请求，根布局收集后交给 NavController。 */
    val navRequests = MutableSharedFlow<com.am.music.ui.navigation.NavRequest>(extraBufferCapacity = 8)

    fun openArtist(platform: com.am.music.data.model.OnlinePlatform, artistId: String, name: String) {
        if (artistId.isBlank()) return
        navRequests.tryEmit(com.am.music.ui.navigation.NavRequest.Artist(platform, artistId, name))
    }

    fun openMemoryCoordinates(songKey: String) {
        navRequests.tryEmit(com.am.music.ui.navigation.NavRequest.Memory(songKey))
    }

    val localMusicRepository = LocalMusicRepository(context)
    val settingsRepository = SettingsRepository(context)
    val securitySession = SecuritySession(context, MusicApi.BASE_URL)

    /** 影视（AniCh 番剧）客户端：与音乐接口共用设备签名与路径表，结果落盘缓存。 */
    val anichApi by lazy { com.am.music.data.video.AnichApi(MusicApi.BASE_URL, securitySession, java.io.File(appContext.filesDir, "video_cache")) }
    /** 影视观看历史与断点续播记录。 */
    val videoHistoryRepository by lazy { com.am.music.data.video.VideoHistoryRepository(appContext) }
    /** 漫画小说客户端：对接后端 /mc/api，和影视客户端同一套签名、单飞与落盘缓存。 */
    private val mcCacheDir by lazy { java.io.File(appContext.filesDir, "mc_cache") }
    /** 小说预下载仓库：独立目录、不随缓存 TTL 过期，设置页可单独清理。 */
    val mcPredownloadStore by lazy { com.am.music.data.mc.McPredownloadStore(java.io.File(appContext.filesDir, "mc_predownload")) }
    val mcApi by lazy { com.am.music.data.mc.McApi(MusicApi.BASE_URL, securitySession, mcCacheDir, mcPredownloadStore) }
    /** 小说预下载任务：进程级运行，离开详情页也继续下。 */
    val mcPredownloadManager by lazy { com.am.music.data.mc.McPredownloadManager(mcApi, mcPredownloadStore, appScope) }
    /** 漫画专用图片加载器：独立磁盘缓存（filesDir/manga_cache），不与音乐封面混在一起。 */
    val mangaImageLoader: ImageLoader by lazy {
        ImageLoader.Builder(appContext)
            .diskCache {
                coil.disk.DiskCache.Builder()
                    .directory(java.io.File(appContext.filesDir, "manga_cache"))
                    .maxSizeBytes(160L * 1024 * 1024)
                    .build()
            }
            .build()
    }
    /** 小说 / 漫画阅读历史与断点续读记录。 */
    val readingHistoryRepository by lazy { com.am.music.data.mc.ReadingHistoryRepository(appContext) }
    val announcementRepository by lazy { AnnouncementRepository(appContext) }

    /** 云更新：启动拉一次 version.json，决定要不要弹、能不能跳过。 */
    val updateChecker by lazy { UpdateChecker(appContext) }

    /** 榜单 / 每日推荐 / 推荐歌单的磁盘快照，口径是「每个进程启动只真正拉一次」。 */
    val feedCache = FeedCache(context)

    /** 下载：文件落 filesDir，和播放缓存互不影响。 */
    val downloadsRepository = DownloadsRepository(context, database.downloadsDao())

    /** 「保存到手机」：把歌写进公共 Music 目录并写标签（MP3/FLAC 内嵌，其余靠媒体库字段）。 */
    val mediaExporter by lazy { com.am.music.data.download.MediaExporter(appContext, downloadsRepository) }

    /** 本机音乐的改名 / 删除（必要时拉起系统确认窗）。 */
    val localAudioEditor by lazy { com.am.music.data.local.LocalAudioEditor(appContext) }

    /** 好友本地元数据：备注 / 置顶（好友页用）。 */
    val friendMetaStore by lazy { com.am.music.data.account.FriendMetaStore(appContext) }

    /** 好友列表秒开快照：上次拉到的列表落盘，进页先铺快照。 */
    val friendsCache by lazy { com.am.music.data.account.FriendsCache(appContext) }

    /** 好友头像本地缓存：列表只认本地文件，启动后后台批量补齐。 */
    val avatarCache by lazy { com.am.music.data.account.AvatarCache(appContext) }

    /** 主页本地快照：自己的 / 上次看过的，进页先用它铺首帧，网络回来再覆盖。 */
    val profileSnapshot by lazy { com.am.music.data.account.ProfileSnapshotCache(appContext) }

    /** 「最近在听」列表快照：封面墙进页先摆上次那 40 张，网络回来再换新。 */
    val historySnapshot by lazy { com.am.music.data.account.HistorySnapshotCache(appContext) }

    val onlineMusicRepository: OnlineMusicRepository =
        RemoteOnlineMusicRepository(
            settings = settingsRepository,
            api = MusicApi(security = securitySession, feedCache = feedCache),
            context = context.applicationContext,
            downloads = downloadsRepository,
        )
    val lyricsRepository = LyricsRepository(context)

    /** 封面落盘（filesDir，不随系统清缓存消失）：在线看一次，离线照样有图。 */
    val coverCache: CoverCache by lazy {
        CoverCache(appContext).also { cache ->
            // 省流模式：CoverCache 的联网下载由设置项统一闸住（Coil 侧另有全局拦截器）
            cache.dataSaverEnabled = { settingsRepository.dataSaver.value }
        }
    }

    /** 主页封面视频缓存：第一次打开边下边存，之后直接读本地，避免每次进入主页都重下。 */
    val bannerMediaCache: BannerMediaCache by lazy { BannerMediaCache(appContext) }
    val lyricAligner = LyricAligner(onlineMusicRepository)
    val favoritesRepository = FavoritesRepository(database.favoritesDao(), context) {
        settingsRepository.favoritesNewestFirst.value
    }
    val playlistRepository = PlaylistRepository(database.playlistDao(), newestFirstProvider = {
        settingsRepository.playlistNewestFirst.value
    })
    val recentlyPlayedRepository = RecentlyPlayedRepository(database.recentSongsDao())
    val searchHistoryRepository by lazy { SearchHistoryRepository(appContext) }
    val playbackManager = PlaybackManager(context, settingsRepository)

    /** 汽水整首解密管理器：起播前拉完密文解成明文 M4A，进度给播放页画等待动画。 */
    val qishuiPrepare by lazy { com.am.music.playback.QishuiPrepareManager(appContext) }

    init {
        onlineMusicRepository.qishuiFullDecrypt = { song, url, key ->
            qishuiPrepare.resolveFull(song, url, key)
        }
        // 离线首选：解密好的本地文件直接给播放器，断网也能听汽水
        onlineMusicRepository.qishuiCached = { song ->
            qishuiPrepare.cachedSong(song)
        }
    }

    /** 账户会话 + 云歌单同步中枢（accounts.xiaorou.top，登录/资料/同步）。 */
    val accountManager = com.am.music.data.account.AccountManager(
        context = context.applicationContext,
        appScope = appScope,
        playlistRepository = playlistRepository,
        favoritesRepository = favoritesRepository,
    )

    /**
     * 播放侧上报（0.7.37）：当前在听 / 在线心跳 / 听歌时长。
     * 只读播放状态 + 调账户接口，播放内核和账户层都不用为它改。
     */
    val listeningReporter = com.am.music.data.account.ListeningReporter(
        playbackManager = playbackManager,
        accounts = accountManager,
        lyricsRepository = lyricsRepository,
        scope = appScope,
    )

    /** 听歌统计本地采集：按真实播放时长、小时、歌曲落库，不依赖登录上报。 */
    val listeningStatsRepository = com.am.music.data.stats.ListeningStatsRepository(
        dao = database.listeningStatsDao(),
    )
    val listeningStatsTracker = com.am.music.data.stats.ListeningStatsTracker(
        playbackManager = playbackManager,
        repository = listeningStatsRepository,
        scope = appScope,
    )
    /** 听歌统计云端备份：登录恢复 + 播放增量上传，重装/换机后数据不丢。 */
    val listeningStatsSync = com.am.music.data.stats.ListeningStatsSync(
        context = context.applicationContext,
        accounts = accountManager,
        repository = listeningStatsRepository,
        scope = appScope,
    )

    /**
     * 一起听同步内核（0.7.72）：进程级，只要在房间里就一直跟，
     * 不依赖「一起听页面是否在屏幕上」——进页不再闪、房主是唯一曲目来源。
     */
    val listenSync = com.am.music.data.listen.ListenSyncEngine(
        context = context.applicationContext,
        playback = playbackManager,
        accounts = accountManager,
        scope = appScope,
    )

    /** 私信未读 / 好友申请通知：进程级轮询 + 系统通知 + 震动。 */
    val socialWatcher = com.am.music.data.social.SocialWatcher(
        context = context.applicationContext,
        accounts = accountManager,
        scope = appScope,
    )

    /** 定时关闭：到点让播放器走同一条 240ms 渐隐暂停曲线；另有系统闹钟兜底（见 SleepTimerReceiver）。 */
    val sleepTimer by lazy { com.am.music.playback.SleepTimer(context = appContext, onExpire = { playbackManager.pauseForSleepTimer() }) }
    val cacheRepository by lazy {
        AppCacheRepository(appContext, lyricsRepository, imageLoader, feedCache, coverCache, bannerMediaCache, mcApi, mcPredownloadStore, mcPredownloadManager, mangaImageLoader)
    }

    init {
        // 播放中断时的自救通道：缓存残片 / 直链过期 / 断网，统一重新签一条直链续播
        playbackManager.networkResolver = { song ->
            onlineMusicRepository.freshStreamUrl(song)
        }
        // 0.7.51 保底一档：FLAC 直链放不出来时，同源换 320K mp3（只降码率，不换音源）
        playbackManager.fallbackResolver = { song ->
            onlineMusicRepository.freshStreamUrl(song, "320")
        }
        // 0.8.32 自动换源：只在原音源确实播不出来时，去其他音源找歌名+作者完全一致的同款
        val fallbackFinder = com.am.music.data.online.SongFallbackFinder(onlineMusicRepository)
        playbackManager.sourceFinder = { song, excluded ->
            fallbackFinder.find(song, excluded)
        }
        // 一起听房间里普通成员不自行换源（房间队列按原曲目 key 同步，成员单方面换源会被拉回原歌造成抖动）；
        // 房主可以换源，播完这一段后把队列重新同步出去。
        playbackManager.allowSourceSwitch = {
            val room = accountManager.listenRoom.value
            if (room == null) {
                true
            } else {
                val controller = room.controllerUid.ifBlank { room.hostUid }
                    .ifBlank { room.members.firstOrNull()?.id.orEmpty() }
                val me = accountManager.session.value?.id.orEmpty()
                controller.isNotBlank() && me == controller
            }
        }

        // 0.7.34 未登录禁止播放：所有起播/切歌/继续播都要过这道闸；
        // 登出时立刻暂停，不让声音在登出后继续。
        playbackManager.playGate = {
            if (accountManager.session.value == null) "登录后才能播放歌曲" else null
        }
        // 登出即暂停，且把好友快照/主页快照一并清掉——换账号登录不能看到上一个号的东西
        accountManager.onLogout = {
            playbackManager.pauseNow()
            friendsCache.clear()
            profileSnapshot.clear()
            historySnapshot.clear()
            bannerMediaCache.clear()
        }

        // 秒开预热：好友快照读到内存（不占首帧），缺的头像在后台补进 filesDir，
        // 等用户点开好友页时列表和头像都已经是本地现成的。
        appScope.launch {
            runCatching {
                friendsCache.warmUp()
                avatarCache.prefetchAll(friendsCache.cached())
            }
        }

        // 本地曲库也在启动时扫一次进内存：「最近听过 / 我喜欢 / 歌单详情」的首帧
        // 直接拿这份快照解析，不用每个页面各自等一次 MediaStore 全量扫描。
        appScope.launch {
            runCatching { localMusicRepository.loadSongs() }
        }

        // 自己的头像也提前落一份：账户页 / 我的主页首帧就有图，不用等下载。
        appScope.launch {
            accountManager.session.collect { user ->
                if (user != null && user.avatar.isNotBlank()) {
                    runCatching { avatarCache.refresh(user.id, user.avatar) }
                }
            }
        }

        // 队列补料：离队尾只剩几首时，从「当前播放上下文」里按序签下几首追加进队列。
        // 700 首的歌单不会一次性解析，也不会因为用户切歌就断掉补给。
        playbackManager.queueResolver = { song ->
            when {
                song.uri != Uri.EMPTY -> song
                song.isOnline -> onlineMusicRepository.resolve(song)
                else -> null
            }
        }

        // 0.7.50：自动换源已移除。放不出来的歌只做一次同源重取，之后就此停下并提示，
        // 不再去别的音源找同款、也不再弹「要不要切」的问。

        // 下载也要一条「当下有效」的直链：下载可能几分钟后才开始下一档，
        // 复用播放直链缓存容易撞上过期地址。下档位不同，键也不同。
        downloadsRepository.urlProvider = { song, quality ->
            onlineMusicRepository.freshStreamUrl(song, quality)
        }
        // 兜底：这一档拿不到地址时，退回播放链路那条（带重签与降档）的解析
        downloadsRepository.resolver = { song ->
            onlineMusicRepository.resolve(song)
        }
        // 真实音质探测：服务端逐档量体积算码率，客户端只负责展示
        downloadsRepository.qualityProbe = { song ->
            onlineMusicRepository.qualityReport(song)
        }

        // 下载完成顺手把封面落本地（离线打开本地页也有图）
        downloadsRepository.coverPrefetch = { url -> coverCache.ensure(url) }

        // 下载文件被删（单档/全清）→ 正在播的那首当场降级联网，而不是等报错
        downloadsRepository.onStoredFilesChanged = { key ->
            // 这个回调来自下载仓库的 IO 线程；MediaController 的方法有线程断言，
            // 直接在这调 getCurrentPosition / play 会抛「called from a wrong thread」。
            withContext(Dispatchers.Main.immediate) {
                runCatching { playbackManager.onDownloadFileRemoved(key) }
            }
        }

        // 上次运行留下的失效记录先清掉，本地页不该出现点了没反应的幽灵行
        appScope.launch { runCatching { downloadsRepository.prune() } }

        // 账户启动校验：token 有效就心跳续期并后台同步一次；过期静默退回未登录
        accountManager.validateAndSyncOnStart()

        // 在听状态 / 在线心跳 / 听歌时长三条上报：进程级常驻，播放状态一变就自己记账
        listeningReporter.start()
        listeningStatsTracker.start()
        listeningStatsSync.start()

        // 私信 / 好友申请：本地轮询发现新消息就发系统通知 + 震动
        socialWatcher.start()

        // 0.7.71 后台收不到消息：Android 12 起后台进程会被冻结，轮询跟着停。
        // 不再用前台服务（它必然在通知栏留一条），改成系统闹钟定时叫醒进程，醒来就补一次轮询。
        // 登录期间排闹钟，登出即取消。
        appScope.launch {
            accountManager.session.collect { user ->
                if (user != null) {
                    com.am.music.data.social.SocialPollAlarm.schedule(appContext)
                } else {
                    com.am.music.data.social.SocialPollAlarm.cancel(appContext)
                }
            }
        }

        // 音频缓存从 cacheDir 搬到 filesDir 之后，旧目录里那份既读不到也占着空间，一次性收掉。
        // 只在启动时做一次：SimpleCache 还没碰过旧目录，删它是安全的。
        appScope.launch {
            runCatching {
                val legacy = java.io.File(context.applicationContext.cacheDir, "audio_cache")
                if (legacy.exists()) legacy.deleteRecursively()
            }
        }

        // 启动预热：榜单 / 每日推荐在后台各拉一次并落盘，之后各页直接读缓存。
        appScope.launch { runCatching { onlineMusicRepository.prewarm() } }

        // 播放链路不关心「是谁点的歌」，这里统一记账：当前曲目一变就写进最近播放
        // （本地/在线、来自搜索/歌单/收藏/识曲都覆盖），同时**预热封面与歌词**：
        // 在线听一次就把图和词落到本地，之后断网重开也照样有封面、有歌词。
        appScope.launch {
            playbackManager.state
                .map { it.currentSong?.key }
                .distinctUntilChanged()
                .collect { key ->
                    val song = playbackManager.state.value.currentSong ?: return@collect
                    if (song.key != key) return@collect
                    runCatching { recentlyPlayedRepository.record(song) }
                    runCatching { coverCache.ensure(song.artworkUri?.toString()) }
                    runCatching { prewarmLyrics(song) }
                }
        }
    }

    /**
     * 歌词预热：磁盘里没有就先拉一份写进去（对齐交给播放页，第一次进歌词页会顺手做）。
     *
     * 为什么放在「切歌」这个时机：用户点开歌词页才落盘太晚——很多人是先听、断网之后
     * 才想翻歌词，那时已经没有网络可拉了。这里只要播过一次就有词。
     */
    private suspend fun prewarmLyrics(song: Song) {
        if (!song.isOnline) return
        if (lyricsRepository.readCache(song.key) != null) return
        val online = runCatching { onlineMusicRepository.lyricsBundle(song) }.getOrNull() ?: return
        if (online.lrc.isBlank()) return
        val lines = runCatching { LrcParser.parseOnline(online) }.getOrNull() ?: return
        if (lines.isEmpty()) return
        lyricsRepository.writeCache(song.key, lines, song.title, song.artist)
    }
}

class AMMusicApp : Application(), ImageLoaderFactory {

    lateinit var container: AppContainer
        private set

    /**
     * 封面统一 220ms 淡入，避免图片「啪」一下出现，列表滚动时观感也更稳。
     *
     * 磁盘缓存 512 MB：歌单网格和播放页封面第二次打开直接读本地。
     * **不要再开 `respectCacheHeaders(false)`**——0.6.18 之前就是它让封面一张都不出来
     * （详见 `AMMusic-回滚恢复说明.md` 第二十二节）。
     *
     * 实例在这里一次性建好并交给 [AppCacheRepository]：设置页清理封面缓存时要同时清
     * 内存与磁盘，拿不到同一个实例就清不掉。`filesDir/covers` 那层另算，由 [CoverCache] 管。
     */
    override fun newImageLoader(): ImageLoader = imageLoader

    private val imageDiskCache: DiskCache by lazy {
        DiskCache.Builder()
            .directory(cacheDir.resolve("image_cache"))
            .maxSizeBytes(IMAGE_CACHE_BYTES)
            .build()
    }

    private val imageLoader: ImageLoader by lazy {
        ImageLoader.Builder(this)
            .crossfade(220)
            // 以前这里开过 respectCacheHeaders(false)：图床爱回 no-store，尊重它就等于每次重下。
            // 但那会把请求退化成「只读缓存」，封面反而经常一张都不出来。
            // 现在封面自己落盘（CoverCache）兜住了这个问题，这里回到默认行为。
            .diskCache(imageDiskCache)
            .components {
                // 0.7.33 省流模式：拦截所有 http(s) 图片请求直接判失败（界面上表现为占位空白），
                // 本地 file/content 图不受影响；已进缓存的图 Coil 仍会命中，不产生流量。
                add(object : coil.intercept.Interceptor {
                    override suspend fun intercept(chain: coil.intercept.Interceptor.Chain): coil.request.ImageResult {
                        val request = chain.request
                        val uri = when (val data = request.data) {
                            is String -> android.net.Uri.parse(data)
                            is android.net.Uri -> data
                            else -> null
                        }
                        val online = uri?.scheme == "http" || uri?.scheme == "https"
                        return if (online && container.settingsRepository.dataSaver.value) {
                            coil.request.ErrorResult(
                                drawable = null,
                                request = request,
                                throwable = java.io.IOException("省流模式：不加载在线图片"),
                            )
                        } else {
                            chain.proceed(request)
                        }
                    }
                })
            }
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        // 崩溃落盘：装得越早越好，AppContainer 构造里出的问题也要能记下来
        com.am.music.util.CrashLog.install(this)
        // 提前触发一次，保证 container 建好时封面缓存已经就位
        imageLoader
        container = AppContainer(this, imageLoader)
    }

    private companion object {
        /** 封面磁盘缓存上限：512 MB，按 LRU 淘汰。 */
        const val IMAGE_CACHE_BYTES = 512L * 1024 * 1024
    }
}
