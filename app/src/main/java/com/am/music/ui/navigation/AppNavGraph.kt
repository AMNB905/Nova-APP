package com.am.music.ui.navigation

import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.am.music.AppContainer
import com.am.music.data.model.OnlinePlatform
import com.am.music.ui.components.LocalSharedCoverFlight
import com.am.music.ui.account.AccountScreen
import com.am.music.ui.account.ProfileSettingsScreen
import com.am.music.ui.artist.ArtistScreen
import com.am.music.ui.artist.ArtistSearchScreen
import com.am.music.ui.favorites.FavoritesScreen
import com.am.music.ui.friends.FriendsScreen
import com.am.music.ui.listen.ListenTogetherScreen
import com.am.music.ui.local.LocalMusicScreen
import com.am.music.ui.mc.McDetailScreen
import com.am.music.ui.mc.McHomeScreen
import com.am.music.ui.mc.McReaderScreen
import com.am.music.ui.mc.McSearchState
import com.am.music.ui.online.OnlineMusicScreen
import com.am.music.ui.playlists.AddSongsScreen
import com.am.music.ui.playlists.PlaylistDetailScreen
import com.am.music.ui.playlists.PlaylistsScreen
import com.am.music.ui.player.PlayerScreen
import com.am.music.ui.player.lyriccard.LyricCardRoute
import com.am.music.ui.player.lyricmv.LyricMvRoute
import com.am.music.ui.queue.QueueScreen
import com.am.music.ui.ranking.RankingScreen
import com.am.music.ui.recognize.RecognizeScreen
import com.am.music.ui.recent.RecentScreen
import com.am.music.ui.stats.ListeningStatsScreen
import com.am.music.ui.stats.SongMemoryScreen
import com.am.music.ui.social.ChatScreen
import com.am.music.ui.social.MessagesScreen
import com.am.music.ui.social.UserProfileScreen
import com.am.music.ui.settings.LyricsCacheScreen
import com.am.music.ui.settings.SettingsScreen
import com.am.music.ui.theme.Motion
import com.am.music.ui.video.VideoDetailScreen
import com.am.music.ui.video.VideoHomeScreen
import com.am.music.ui.video.VideoPlayerScreen
import com.am.music.ui.video.VideoSearchState
import com.am.music.util.CrashBreadcrumb

/**
 * 全部页面的路由表。
 *
 * 从根布局里拆出来单独成文件，是因为「有哪些页面、页面之间怎么转场」
 * 跟「壳层（浮岛、权限、系统栏、启动弹窗）」是两回事：
 * 前者只在加页面时改，后者经常跟着交互调整。放一起时两边都难读。
 */
@Composable
fun AppNavGraph(
    navController: NavHostController,
    container: AppContainer,
    hasAudioPermission: Boolean,
    onRequestAudioPermission: () -> Unit,
    onOpenPlayer: () -> Unit,
    videoTab: Int = 0,
    onVideoTabSelected: (Int) -> Unit = {},
    readingTab: Int = 0,
    onReadingTabSelected: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // 崩溃面包屑：记下当前路由，崩溃文件头部就能看到「在哪个页面崩的」
    LaunchedEffect(navController) {
        navController.currentBackStackEntryFlow.collect { entry ->
            CrashBreadcrumb.visit(entry.destination.route.orEmpty())
        }
    }
    LaunchedEffect(container) {
        container.navRequests.collect { request ->
            when (request) {
                is NavRequest.Artist -> navController.navigate(
                    Screen.Artist.routeFor(request.platform.key, request.artistId, request.name),
                )
                is NavRequest.Memory -> navController.navigate(Screen.MemoryCoordinates.routeFor(request.songKey))
            }
        }
    }
    val sharedCoverFlight = LocalSharedCoverFlight.current
    // 搜索会话提到 NavHost 之上持有：进详情/阅读器/播放器再返回时，首页仍停在原搜索结果页
    val mcSearchState = remember { McSearchState() }
    val videoSearchState = remember { VideoSearchState() }
    val searchScope = rememberCoroutineScope()
    val musicRootRoutes = listOf(
        Screen.Online.route,
        Screen.Ranking.route,
        Screen.Local.route,
        Screen.Playlists.route,
        Screen.Settings.route,
    )

    NavHost(
        navController = navController,
        startDestination = Screen.Online.route,
        modifier = modifier.fillMaxSize(),
        // 页面切换：横向位移给足（1/12 屏）+ 淡入，退场反向且走得更急。
        // 再叠一层极轻的缩放：新页从 97% 长到原位，旧页缩到 99% 退场，
        // 位移解决「从哪里来」，缩放解决「深度」——两页不再像并排贴着的两张纸。
        // 顶层「音乐 / 影视」分区切换单独处理：页面按分段控件方向横向推拉，
        // 位移用无回弹弹簧，和胶囊指示器的方向与节奏保持一致。
        enterTransition = {
            val initialRoute = initialState.destination.route
            val targetRoute = targetState.destination.route
            val fromSection = sectionIndex(initialRoute, musicRootRoutes)
            val toSection = sectionIndex(targetRoute, musicRootRoutes)
            when {
                fromSection >= 0 && toSection >= 0 && fromSection != toSection -> {
                    val forward = toSection > fromSection
                    fadeIn(tween(Motion.SWAP)) +
                        slideInHorizontally(spring(dampingRatio = 1f, stiffness = 420f)) {
                            if (forward) it / 6 else -it / 6
                        }
                }
                else -> fadeIn(tween(Motion.SWAP)) +
                    slideInHorizontally(tween(Motion.ENTER, easing = Motion.EmphasizedDecel)) { it / 12 } +
                    scaleIn(tween(Motion.ENTER, easing = Motion.EmphasizedDecel), initialScale = 0.97f)
            }
        },
        exitTransition = {
            val initialRoute = initialState.destination.route
            val targetRoute = targetState.destination.route
            val fromSection = sectionIndex(initialRoute, musicRootRoutes)
            val toSection = sectionIndex(targetRoute, musicRootRoutes)
            when {
                fromSection >= 0 && toSection >= 0 && fromSection != toSection -> {
                    val forward = toSection > fromSection
                    fadeOut(tween(Motion.LIST_EXIT)) +
                        slideOutHorizontally(spring(dampingRatio = 1f, stiffness = 420f)) {
                            if (forward) -it / 8 else it / 8
                        }
                }
                else -> fadeOut(tween(Motion.LIST_EXIT)) +
                    slideOutHorizontally(tween(Motion.SWAP, easing = Motion.EmphasizedAccel)) { -it / 16 } +
                    scaleOut(tween(Motion.EXIT, easing = Motion.EmphasizedAccel), targetScale = 0.99f)
            }
        },
        popEnterTransition = {
            fadeIn(tween(Motion.SWAP)) +
                slideInHorizontally(tween(Motion.ENTER, easing = Motion.EmphasizedDecel)) { -it / 12 } +
                scaleIn(tween(Motion.ENTER, easing = Motion.EmphasizedDecel), initialScale = 0.97f)
        },
        popExitTransition = {
            fadeOut(tween(Motion.LIST_EXIT)) +
                slideOutHorizontally(tween(Motion.SWAP, easing = Motion.EmphasizedAccel)) { it / 16 } +
                scaleOut(tween(Motion.EXIT, easing = Motion.EmphasizedAccel), targetScale = 0.99f)
        },
    ) {
        composable(Screen.Local.route) {
            LocalMusicScreen(
                hasPermission = hasAudioPermission,
                onRequestPermission = onRequestAudioPermission,
                container = container,
            )
        }
        composable(Screen.Playlists.route) {
            PlaylistsScreen(
                container = container,
                onFavoritesClick = { navController.navigate(Screen.Favorites.route) },
                onRecentClick = { navController.navigate(Screen.Recent.route) },
                onPlaylistClick = { id -> navController.navigate(Screen.PlaylistDetail.routeFor(id)) },
            )
        }
        composable(Screen.Online.route) {
            OnlineMusicScreen(
                container = container,
                onRecognize = { navController.navigate(Screen.Recognize.route) },
                onOpenPlayer = onOpenPlayer,
            )
        }
        composable(Screen.Ranking.route) {
            RankingScreen(container = container)
        }
        composable(Screen.Recognize.route) {
            RecognizeScreen(
                container = container,
                onBack = { navController.popBackStack() },
            )
        }
        composable(Screen.Settings.route) {
            SettingsScreen(
                container = container,
                onOpenLyricsCache = { navController.navigate(Screen.LyricsCache.route) },
            )
        }
        // 账户入口＝对外展示的那个主页：已登录直接进自己的主页，
        // 未登录才落在这层登录/注册表单，登录成功后原地换成主页（不再有第二套「账户页」）。
        composable(Screen.Account.route) {
            val self by container.accountManager.session.collectAsStateWithLifecycle()
            val me = self
            if (me != null) {
                UserProfileScreen(
                    container = container,
                    username = me.username,
                    onBack = { navController.popBackStack() },
                    onOpenChat = { navController.navigate(Screen.Chat.routeFor(it)) },
                    onOpenSettings = { navController.navigate(Screen.ProfileSettings.route) },
                )
            } else {
                AccountScreen(
                    container = container,
                    onBack = { navController.popBackStack() },
                    onLoggedIn = { username ->
                        navController.navigate(Screen.UserProfile.routeFor(username)) {
                            popUpTo(Screen.Account.route) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                )
            }
        }
        composable(Screen.ProfileSettings.route) {
            ProfileSettingsScreen(
                container = container,
                onBack = { navController.popBackStack() },
            )
        }
        composable(Screen.Friends.route) {
            FriendsScreen(
                container = container,
                onBack = { navController.popBackStack() },
                onOpenProfile = { username -> navController.navigate(Screen.UserProfile.routeFor(username)) },
                onOpenChat = { username -> navController.navigate(Screen.Chat.routeFor(username)) },
            )
        }
        composable(Screen.ListenTogether.route) {
            ListenTogetherScreen(
                container = container,
                onBack = { navController.popBackStack() },
                onOpenProfile = { username -> navController.navigate(Screen.UserProfile.routeFor(username)) },
            )
        }
        composable(Screen.LyricsCache.route) {
            LyricsCacheScreen(
                container = container,
                onBack = { navController.popBackStack() },
            )
        }
        composable(Screen.Favorites.route) {
            FavoritesScreen(
                container = container,
                onBack = { navController.popBackStack() },
            )
        }
        composable(Screen.Recent.route) {
            RecentScreen(
                container = container,
                onBack = { navController.popBackStack() },
            )
        }
        composable(Screen.ListeningStats.route) {
            ListeningStatsScreen(
                container = container,
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = Screen.MemoryCoordinates.route,
            arguments = listOf(navArgument("key") { type = NavType.StringType; defaultValue = "" }),
        ) { entry ->
            SongMemoryScreen(
                container = container,
                songKey = entry.arguments?.getString("key").orEmpty(),
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = Screen.PlaylistDetail.route,
            arguments = listOf(navArgument("playlistId") { type = NavType.LongType }),
        ) { entry ->
            val playlistId = entry.arguments?.getLong("playlistId") ?: 0L
            PlaylistDetailScreen(
                container = container,
                playlistId = playlistId,
                onBack = { navController.popBackStack() },
                onAddSongs = { navController.navigate(Screen.AddSongs.routeFor(playlistId)) },
            )
        }
        composable(
            route = Screen.AddSongs.route,
            arguments = listOf(navArgument("playlistId") { type = NavType.LongType }),
        ) { entry ->
            val playlistId = entry.arguments?.getLong("playlistId") ?: 0L
            AddSongsScreen(
                container = container,
                playlistId = playlistId,
                onBack = { navController.popBackStack() },
            )
        }
        // 歌手搜索：侧边栏进来是空白搜索，点歌里的歌手名进来带着名字自动定位
        composable(
            route = Screen.ArtistSearch.route,
            arguments = listOf(
                navArgument("q") { type = NavType.StringType; defaultValue = "" },
                navArgument("platform") { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            ArtistSearchScreen(
                container = container,
                onBack = { navController.popBackStack() },
                onOpenArtist = { platform, id, name ->
                    navController.navigate(Screen.Artist.routeFor(platform.key, id, name)) {
                        launchSingleTop = true
                    }
                },
                // 名字自动命中：把搜索页从返回栈里摘掉，退回一步就该回到「点歌手名之前」那一页，
                // 而不是回到一个已经自动跳走的搜索页
                onAutoOpenArtist = { platform, id, name ->
                    navController.navigate(Screen.Artist.routeFor(platform.key, id, name)) {
                        popUpTo(Screen.ArtistSearch.route) { inclusive = true }
                        launchSingleTop = true
                    }
                },
                initialQuery = entry.arguments?.getString("q").orEmpty(),
                initialPlatform = OnlinePlatform.fromKey(entry.arguments?.getString("platform")),
            )
        }
        composable(
            route = Screen.Artist.route,
            arguments = listOf(
                navArgument("platform") { type = NavType.StringType },
                navArgument("artistId") { type = NavType.StringType },
                navArgument("name") { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val platform = OnlinePlatform.fromKey(entry.arguments?.getString("platform"))
            val artistId = entry.arguments?.getString("artistId").orEmpty()
            if (platform != null && artistId.isNotBlank()) {
                ArtistScreen(
                    container = container,
                    platform = platform,
                    singerId = artistId,
                    singerName = entry.arguments?.getString("name").orEmpty(),
                    onBack = { navController.popBackStack() },
                )
            }
        }
        composable(Screen.Messages.route) {
            MessagesScreen(
                container = container,
                onBack = { navController.popBackStack() },
                onOpenChat = { username -> navController.navigate(Screen.Chat.routeFor(username)) },
                onOpenProfile = { username -> navController.navigate(Screen.UserProfile.routeFor(username)) },
                onJoinRoom = {
                    // 接受邀请后直接进一起听页，房间缓存已由 handleRoomInvite 侧写入
                    navController.navigate(Screen.ListenTogether.route) { launchSingleTop = true }
                },
            )
        }
        composable(
            route = Screen.UserProfile.route,
            arguments = listOf(navArgument("username") { type = NavType.StringType }),
        ) { entry ->
            val username = entry.arguments?.getString("username").orEmpty()
            UserProfileScreen(
                container = container,
                username = username,
                onBack = { navController.popBackStack() },
                onOpenChat = { navController.navigate(Screen.Chat.routeFor(it)) },
                onOpenSettings = { navController.navigate(Screen.ProfileSettings.route) },
            )
        }
        composable(
            route = Screen.Chat.route,
            arguments = listOf(navArgument("username") { type = NavType.StringType }),
        ) { entry ->
            val username = entry.arguments?.getString("username").orEmpty()
            ChatScreen(
                container = container,
                username = username,
                onBack = { navController.popBackStack() },
                onOpenProfile = {
                    navController.navigate(Screen.UserProfile.routeFor(it)) { launchSingleTop = true }
                },
            )
        }

        // 歌词 MV 是顶层独立页面（对齐参考项目 AppPage.LYRIC_MV 的切换方式）：
        // 切入后播放页整页离开组合，只剩自己的全屏 WebView，横屏重排不再叠着旧硬件层。
        composable(
            route = Screen.LyricMv.route,
            enterTransition = { fadeIn(tween(Motion.SWAP)) },
            exitTransition = { fadeOut(tween(Motion.SWAP)) },
            popEnterTransition = { fadeIn(tween(Motion.SWAP)) },
            popExitTransition = { fadeOut(tween(Motion.SWAP)) },
        ) {
            LyricMvRoute(
                container = container,
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = Screen.LyricCard.route,
            enterTransition = { fadeIn(tween(Motion.SWAP)) },
            exitTransition = { fadeOut(tween(Motion.SWAP)) },
            popEnterTransition = { fadeIn(tween(Motion.SWAP)) },
            popExitTransition = { fadeOut(tween(Motion.SWAP)) },
        ) {
            LyricCardRoute(
                container = container,
                onBack = { navController.popBackStack() },
            )
        }
        composable(Screen.Video.route) {
            VideoHomeScreen(
                container = container,
                searchState = videoSearchState,
                searchScope = searchScope,
                selectedTab = videoTab,
                onTabSelected = onVideoTabSelected,
                onOpenBangumi = { id ->
                    navController.navigate(Screen.VideoDetail.routeFor(id)) { launchSingleTop = true }
                },
                onPlay = { id, ep ->
                    navController.navigate(Screen.VideoPlayer.routeFor(id, ep)) { launchSingleTop = true }
                },
            )
        }
        composable(
            route = Screen.VideoDetail.route,
            arguments = listOf(navArgument("bangumiId") { type = NavType.IntType }),
        ) { entry ->
            val bangumiId = entry.arguments?.getInt("bangumiId") ?: 0
            VideoDetailScreen(
                container = container,
                bangumiId = bangumiId,
                onBack = { navController.popBackStack() },
                onOpenBangumi = { id ->
                    navController.navigate(Screen.VideoDetail.routeFor(id)) { launchSingleTop = true }
                },
                onPlay = { id, ep ->
                    navController.navigate(Screen.VideoPlayer.routeFor(id, ep)) { launchSingleTop = true }
                },
            )
        }
        composable(
            route = Screen.VideoPlayer.route,
            arguments = listOf(
                navArgument("bangumiId") { type = NavType.IntType },
                navArgument("episode") { type = NavType.IntType },
            ),
        ) { entry ->
            val bangumiId = entry.arguments?.getInt("bangumiId") ?: 0
            val episode = entry.arguments?.getInt("episode") ?: 1
            VideoPlayerScreen(
                container = container,
                bangumiId = bangumiId,
                initialEpisode = episode,
                onBack = { navController.popBackStack() },
            )
        }
        composable(Screen.Reading.route) {
            McHomeScreen(
                container = container,
                searchState = mcSearchState,
                searchScope = searchScope,
                selectedTab = readingTab,
                onTabSelected = onReadingTabSelected,
                onOpenBook = { book ->
                    navController.navigate(Screen.BookDetail.routeFor(book.sourceId, book.id)) {
                        launchSingleTop = true
                    }
                },
                onContinueReading = { record ->
                    navController.navigate(
                        Screen.BookReader.routeFor(record.sourceId, record.bookId, record.chapterId),
                    ) { launchSingleTop = true }
                },
            )
        }
        composable(
            route = Screen.BookDetail.route,
            arguments = listOf(
                navArgument("source") { type = NavType.StringType },
                navArgument("bookId") { type = NavType.StringType },
            ),
        ) { entry ->
            val sourceId = entry.arguments?.getString("source").orEmpty()
            val bookId = entry.arguments?.getString("bookId").orEmpty()
            McDetailScreen(
                container = container,
                sourceId = sourceId,
                bookId = bookId,
                onBack = { navController.popBackStack() },
                onOpenChapter = { chapterId ->
                    navController.navigate(Screen.BookReader.routeFor(sourceId, bookId, chapterId)) {
                        launchSingleTop = true
                    }
                },
            )
        }
        composable(
            route = Screen.BookReader.route,
            arguments = listOf(
                navArgument("source") { type = NavType.StringType },
                navArgument("bookId") { type = NavType.StringType },
                navArgument("chapterId") { type = NavType.StringType },
            ),
        ) { entry ->
            val sourceId = entry.arguments?.getString("source").orEmpty()
            val bookId = entry.arguments?.getString("bookId").orEmpty()
            val chapterId = entry.arguments?.getString("chapterId").orEmpty()
            McReaderScreen(
                container = container,
                sourceId = sourceId,
                bookId = bookId,
                initialChapterId = chapterId,
                onBack = { navController.popBackStack() },
            )
        }
        composable(Screen.Queue.route) {
            QueueScreen(
                container = container,
                onBack = { navController.popBackStack() },
                onOpenPlayer = onOpenPlayer,
            )
        }
    }
}

/** 顶层分区在横向转场里的顺序：音乐 0 / 影视 1 / 漫画小说 2；非根页面返回 -1。 */
private fun sectionIndex(route: String?, musicRootRoutes: List<String>): Int = when {
    route == Screen.Video.route -> 1
    route == Screen.Reading.route -> 2
    route in musicRootRoutes -> 0
    else -> -1
}


