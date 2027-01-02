package com.am.music.ui
import com.am.music.data.local.MediaRequests

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Leaderboard
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Radio
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.rounded.Leaderboard
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Whatshot
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.ui.listen.AddSongDialog
import kotlin.math.abs
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.compose.animation.core.spring
import com.am.music.AppContainer
import com.am.music.BuildConfig
import com.am.music.data.announce.AnnouncementFeed
import com.am.music.data.cache.BannerPosterCache
import com.am.music.data.model.Song
import com.am.music.data.update.UpdateInfo
import com.am.music.data.update.UpdateVerdict
import com.am.music.ui.theme.Motion
import com.am.music.ui.components.AlbumArt
import com.am.music.ui.components.AppDrawerContent
import com.am.music.ui.components.AppSection
import com.am.music.ui.components.LocalSectionSwitch
import com.am.music.ui.components.SectionSwitcherRow
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.components.isVideoBannerUrl
import com.am.music.ui.components.LocalDrawerClose
import com.am.music.ui.components.LocalDrawerOpen
import com.am.music.ui.components.NeriGlassTabBar
import com.am.music.ui.components.NeriMiniPlayerBar
import com.am.music.ui.video.VideoMiniPlayerBar
import com.am.music.ui.mc.McReadingMiniPlayerBar
import com.am.music.ui.components.NeriMiniPlayerDefaults
import com.am.music.ui.components.NeriTabItem
import com.am.music.ui.components.PlayerSlideTransition
import com.am.music.ui.components.rememberPlayerSlideTransitionState
import com.am.music.ui.glass.AdvancedBlurQuality
import com.am.music.ui.glass.AdvancedGlassController
import com.am.music.ui.glass.AdvancedGlassHost
import com.am.music.ui.glass.captureAdvancedGlassBackdrop
import com.am.music.ui.glass.isAdvancedGlassBackendSupported
import com.am.music.ui.glass.rememberAdvancedGlassBackdrop
import com.am.music.ui.player.PlayerScreen
import com.am.music.ui.components.UpdateDialog
import com.am.music.ui.components.AnnouncementDialog
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.LocalBottomBarInset
import com.am.music.ui.components.LocalSharedCoverFlight
import com.am.music.ui.components.SharedCoverFlightState
import com.am.music.ui.island.IslandNavigator
import com.am.music.ui.navigation.AppNavGraph
import com.am.music.ui.navigation.ExternalNavigation
import com.am.music.util.CrashLog
import com.am.music.playback.PlaybackNotice
import kotlinx.coroutines.launch
import com.am.music.ui.components.PlaybackPending
import com.am.music.ui.components.NoticeBar
import com.am.music.ui.components.PreparingBar
import com.am.music.ui.components.navigationBarBottomPadding
import com.am.music.ui.artist.ArtistNavigator
import com.am.music.ui.navigation.Screen
import com.am.music.ui.splash.NovaSplashGate
import com.am.music.ui.splash.NovaSplashOverlay

/**
 * 底部浮岛（小播放器 + 导航胶囊）整块让位的页面。
 *
 * 只有「内容列表」页才该挂着浮岛：在线 / 榜单 / 本地 / 歌单 / 设置，以及它们下面
 * 收藏、最近、歌单详情、歌单加歌这些从列表点进去的浏览页——这些页里随时切歌是刚需。
 *
 * 反过来，下面这些页面整屏都是自己的东西，浮岛一浮上来就会盖住它们自己的底栏、
 * 输入框或者主按钮：
 *  · 沉浸页：播放页 / 播放队列 / 听歌识曲；
 *  · 账户与社交：账户页 / 好友 / 一起听 / 消息中心 / 私聊 / 他人主页；
 *  · 工具页：歌词缓存。
 * 路由一律按 `Screen` 里的模板串比较，带参数的页（chat/{username}、profile/{username}）
 * 在返回栈里也是模板串，所以直接比对即可。
 */
/**
 * 底部浮岛（小播放器 + 导航栏）只在五个主 tab 的根页面出现；
 * 其他任何页面（二级页、沉浸页、账户/社交/设置子页等）一律不显示，
 * 避免浮岛遮挡页面自己的底栏、输入框或主按钮。
 * 路由一律按 `Screen` 里的模板串比较，带参数的页在返回栈里也是模板串。
 */
private val MAIN_TAB_ROUTES = setOf(
    Screen.Online.route,
    Screen.Ranking.route,
    Screen.Local.route,
    Screen.Playlists.route,
    Screen.Settings.route,
)

@Composable
fun AMMusicRoot(container: AppContainer) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    // 冷启动动画：只在进程首次启动播一次；播放期间页面已经在底下加载好
    var showSplash by remember { mutableStateOf(NovaSplashGate.consume()) }

    // 全局侧边栏：只留头部按钮唤起（手势关闭），避免和页面内横向滑动手势抢触控。
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    // 封面是否带倒影（3D 封面开关）：跨页面共享封面和页内一镜到底都跟随它决定倒影层。
    val cover3D by container.settingsRepository.cover3D.collectAsStateWithLifecycle()
    // 提前把当前主页视频封面的首帧取好：打开侧边栏/主页时直接有正确的首帧铺底，不闪白。
    val accountUser by container.accountManager.session.collectAsStateWithLifecycle()
    val bannerUrl = accountUser?.banner.orEmpty()
    LaunchedEffect(bannerUrl) {
        if (isVideoBannerUrl(bannerUrl)) {
            BannerPosterCache.load(context, bannerUrl)
        }
    }
    // 悬浮播放器 ↔ 播放页的一镜到底转场状态，由根布局持有，跨路由存活。
    val sharedCoverFlight = remember { SharedCoverFlightState() }

    // NeriPlayer 液态玻璃管线：页面内容作为采样源，悬浮播放器与 Tab 栏直接复用原版玻璃表面。
    val glassBackgroundBackdrop = rememberAdvancedGlassBackdrop()
    val glassContentBackdrop = rememberAdvancedGlassBackdrop()
    val glassController = remember(Build.VERSION.SDK_INT) {
        AdvancedGlassController(
            sdkInt = Build.VERSION.SDK_INT,
            advancedBlurEnabled = true,
            enhancedAdvancedBlurEnabled = true,
            backendReady = isAdvancedGlassBackendSupported(Build.VERSION.SDK_INT),
            advancedBlurQuality = AdvancedBlurQuality.Default,
            liquidGlassRequested = true,
        )
    }

    // 播放页与 NeriPlayer 一样由根层承载：点击或上滑悬浮播放器时，
    // 悬浮播放器胶囊直接形变成封面页，返回时再缩回胶囊。
    var playerMounted by remember { mutableStateOf(false) }
    var playerVisible by remember { mutableStateOf(false) }
    var playerDragSession by remember { mutableStateOf(false) }
    var playerFromMini by remember { mutableStateOf(false) }
    var playerMorphSession by remember { mutableStateOf(false) }
    var playerShowLyrics by rememberSaveable { mutableStateOf(false) }
    val nestedPlayerRoutes = remember {
        setOf(Screen.Queue.route, Screen.LyricMv.route, Screen.LyricCard.route)
    }
    val playerShowing = playerMounted && currentRoute !in nestedPlayerRoutes
    // 恢复 0.8.93 之前的过渡：页面从下方展开、共享封面独立飞行；上滑时二者跟随手指
    val morphState = rememberPlayerSlideTransitionState(
        visible = playerVisible && playerMorphSession,
        flight = sharedCoverFlight,
        artwork = { sharedCoverFlight.miniCoverBitmap },
    )

    val resetPlayer: () -> Unit = {
        playerMounted = false
        playerVisible = false
        playerFromMini = false
        playerDragSession = false
        playerMorphSession = false
        playerShowLyrics = false
        sharedCoverFlight.dragOpenProgress = null
        sharedCoverFlight.endLinked()
    }

    val openPlayerFromOther: () -> Unit = {
        if (!playerShowing) {
            if (navController.currentDestination?.route in nestedPlayerRoutes) {
                navController.popBackStack()
            }
            val keepMorph = playerMorphSession && morphState.mounted
            if (keepMorph) {
                playerDragSession = false
                sharedCoverFlight.dragOpenProgress = null
            } else {
                sharedCoverFlight.endLinked()
                sharedCoverFlight.dragOpenProgress = null
                playerFromMini = false
                playerDragSession = false
                playerMorphSession = false
            }
            playerShowLyrics = false
            playerMounted = true
            playerVisible = true
        }
    }

    val closePlayer: () -> Unit = {
        if (playerVisible) playerVisible = false
        // 从悬浮播放器形变进入的播放页由 Neri 容器形变负责收回到胶囊；
        // 其他入口直接关闭。
        if (playerMounted && !playerMorphSession) {
            resetPlayer()
        }
    }

    // 进入队列、歌词 MV、歌词卡片等嵌套页时清理拖动状态；morphState 本身保留，
    // 返回时直接显示完整播放页，不重播开合形变。
    LaunchedEffect(playerShowing) {
        if (!playerShowing && playerDragSession) {
            playerDragSession = false
            sharedCoverFlight.dragOpenProgress = null
        }
    }

    // 形变关闭动画结束后卸载播放页（对应 NeriPlayer 由 morphState.mounted 决定内容是否保留）。
    LaunchedEffect(
        playerMounted,
        playerVisible,
        playerMorphSession,
        morphState.mounted,
        sharedCoverFlight.dragOpenProgress,
    ) {
        if (playerMounted && playerMorphSession && !playerVisible &&
            !morphState.mounted && sharedCoverFlight.dragOpenProgress == null
        ) {
            resetPlayer()
        }
    }
    // 歌词 MV 是全屏横屏页面，不属于主界面层级：进入后强制把全局侧边栏收回去，
    // 且切走时不允许任何残留点击/状态恢复把它重新展开。
    val inLyricMv = currentRoute == Screen.LyricMv.route
    LaunchedEffect(inLyricMv, drawerState.currentValue, drawerState.targetValue) {
        if (inLyricMv &&
            (drawerState.currentValue != DrawerValue.Closed || drawerState.targetValue != DrawerValue.Closed)
        ) {
            runCatching { drawerState.snapTo(DrawerValue.Closed) }
        }
    }

    // 灵动岛点「封面/歌名」时把用户送回播放页：App 在前台走这里，不闪 Activity
    DisposableEffect(navController) {
        IslandNavigator.inAppOpenPlayer = { openPlayerFromOther() }
        // 「看歌手」：任何列表行 / 播放页 / ⋮ 菜单点歌手名都走这里。
        // 只拿得到名字时先去搜索页定位（能唯一定位就自动跳主页），拿到 mid / id 时直接进主页。
        ArtistNavigator.bind { platform, name ->
            navController.navigate(Screen.ArtistSearch.routeFor(name, platform.key)) {
                launchSingleTop = true
            }
        }
        onDispose {
            IslandNavigator.inAppOpenPlayer = null
            ArtistNavigator.bind(null)
        }
    }
    // 岛先拉起 Activity、再要求跳播放页的情况：这里一次性消费
    LaunchedEffect(navController) {
        if (IslandNavigator.consumePendingOpenPlayer()) {
            openPlayerFromOther()
        }
    }

    // 系统媒体通知 / 灵动岛点击（0.7.46）：带 OPEN_PLAYER 标记拉起 Activity 后，
    // 直接落到播放页，而不是停在首页再让用户自己点小播放条。
    val openPlayerRequest by ExternalNavigation.openPlayer.collectAsStateWithLifecycle()
    LaunchedEffect(openPlayerRequest) {
        if (openPlayerRequest > 0) {
            openPlayerFromOther()
        }
    }

    // 私信 / 好友申请通知点击（0.7.67）：落到对应页面，而不是停在首页。
    val openChatRequest by ExternalNavigation.openChat.collectAsStateWithLifecycle()
    LaunchedEffect(openChatRequest) {
        openChatRequest?.let { request ->
            navController.navigate(Screen.Chat.routeFor(request.username)) { launchSingleTop = true }
        }
    }
    val openFriendsRequest by ExternalNavigation.openFriends.collectAsStateWithLifecycle()
    LaunchedEffect(openFriendsRequest) {
        if (openFriendsRequest > 0) {
            navController.navigate(Screen.Friends.route) { launchSingleTop = true }
        }
    }

    // ---------------------------------------------------------------- 沉浸式
    // 全局 edge-to-edge（MainActivity 已 enableEdgeToEdge）：状态栏/导航栏透明，
    // 图标明暗跟随当前主题，否则深色主题下会出现「黑字黑底」看不见。
    val view = LocalView.current
    val darkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    LaunchedEffect(darkSurface) {
        val window = view.context.findActivity()?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, view) ?: return@LaunchedEffect
        controller.isAppearanceLightStatusBars = !darkSurface
        controller.isAppearanceLightNavigationBars = !darkSurface
    }

    // 沉浸式：**状态栏和导航栏（系统那条小白条）全 App 都藏起来**，从边缘上滑可临时唤出，
    // 内容一路铺到屏幕四边——只有真全屏，滚动时列表才会从时间和电量那一行下面穿过去。
    //
    // 状态栏也藏的理由：
    //  ① 全局一致，别出现「列表页有状态栏、播放页没有」的半吊子观感；
    //  ② 灵动岛开着时，状态栏窗口的 Z 序盖在 TYPE_APPLICATION_OVERLAY 之上，
    //     它在，「摄像头那条带」的触摸就全归 SystemUI，岛点不动。
    // 页面用 statusBarTopPadding() 让位（隐藏后它会给一条最小呼吸位），不会贴边。
    val configuration = LocalConfiguration.current
    LaunchedEffect(currentRoute, configuration.orientation, configuration.screenWidthDp) {
        val window = view.context.findActivity()?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, view) ?: return@LaunchedEffect
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        // 切页 / 横竖屏切换时系统有时会把栏重新叫回来（尤其是从弹窗/输入法回来），这里每次都重新藏一次
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
    // 进入影视 / 漫画小说相关页面时强制收起侧边栏，避免抽屉盖住播放或阅读画面
    val videoRoutes = remember {
        setOf(Screen.Video.route, Screen.VideoDetail.route, Screen.VideoPlayer.route)
    }
    val readingRoutes = remember {
        setOf(Screen.Reading.route, Screen.BookDetail.route, Screen.BookReader.route)
    }
    LaunchedEffect(currentRoute) {
        if (currentRoute != null && (currentRoute in videoRoutes || currentRoute in readingRoutes)) {
            drawerScope.launch { drawerState.close() }
        }
    }
    // 横竖屏切换（尤其竖屏点全屏转横屏）时抽屉状态可能因重组/窗口尺寸变化被重新展开：
    // 只要人在影视 / 漫画小说相关页面或横屏，立即 snap 回关闭，不等动画。
    LaunchedEffect(currentRoute, configuration.orientation, configuration.screenWidthDp) {
        val inContentSection = currentRoute != null &&
            (currentRoute in videoRoutes || currentRoute in readingRoutes)
        if (inContentSection) {
            runCatching { drawerState.snapTo(DrawerValue.Closed) }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            val window = view.context.findActivity()?.window ?: return@onDispose
            WindowCompat.getInsetsController(window, view)
                ?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // 启动公告：每次启动拉一次，内容指纹没被「不再显示」过就弹。
    var announcementFeed by remember { mutableStateOf<AnnouncementFeed?>(null) }
    var announcementSignature by remember { mutableStateOf("") }
    var showAnnouncement by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val feed = container.announcementRepository.load() ?: return@LaunchedEffect
        if (feed.items.isEmpty()) return@LaunchedEffect
        val signature = container.announcementRepository.signatureOf(feed)
        if (container.announcementRepository.isDismissed(signature)) return@LaunchedEffect
        announcementFeed = feed
        announcementSignature = signature
        showAnnouncement = true
    }

    // 云更新：低于 force.belowCode 一律强制，其余给「稍后」。检查失败就当没有，不影响启动。
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var updateForced by remember { mutableStateOf(false) }
    var showUpdate by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val info = container.updateChecker.load() ?: return@LaunchedEffect
        when (container.updateChecker.verdict(info, BuildConfig.VERSION_CODE)) {
            UpdateVerdict.FORCE -> {
                updateInfo = info
                updateForced = true
                showUpdate = true
            }

            UpdateVerdict.SOFT -> {
                updateInfo = info
                updateForced = false
                showUpdate = true
            }

            UpdateVerdict.NONE -> Unit
        }
    }

    val audioPermission = if (Build.VERSION.SDK_INT >= 33) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED
        )
    }
    // 系统已「永久拒绝」时再点授予，授权弹窗不会再出现。这里补一句说明 + 一键跳设置，
    // 否则用户只会觉得那个按钮坏了。
    var showPermissionSettings by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasAudioPermission = results[audioPermission] == true
        val activity = context.findActivity()
        if (!hasAudioPermission && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, audioPermission)
        ) {
            showPermissionSettings = true
        }
    }
    LaunchedEffect(showSplash, hasAudioPermission) {
        if (!showSplash && !hasAudioPermission) {
            val permissions = buildList {
                add(audioPermission)
                // Android 9 及以下写公共 Music 目录还要这条老权限（10 起用 MediaStore 就不用了）
                if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            permissionLauncher.launch(permissions.toTypedArray())
        }
    }

    // ------------------------------------------------------- 媒体库改动的系统确认窗
    // 改名 / 删除本机音乐时，系统要用户点一次「允许」；这扇窗只能由 Activity 拉起，
    // 这里挂一个统一的 launcher，业务侧只负责把 IntentSender 投进 MediaRequests。
    val mediaConsentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        // 结果交回挂起中的业务协程：它自己决定重试一次还是就此收手
        MediaRequests.answer(result.resultCode == android.app.Activity.RESULT_OK)
    }
    val mediaRequest by MediaRequests.pending.collectAsStateWithLifecycle()
    LaunchedEffect(mediaRequest) {
        val sender = mediaRequest ?: return@LaunchedEffect
        runCatching {
            mediaConsentLauncher.launch(
                androidx.activity.result.IntentSenderRequest.Builder(sender).build()
            )
        }.onFailure {
            MediaRequests.answer(false)
        }
    }

    // ---------------------------------------------------------------- 全局沉浸
    // 底部这一层（小播放器 + 导航栏）不再是「占位」，而是**浮在内容之上**的浮岛：
    // 页面内容一直画到屏幕底边，滚动时从浮岛下面穿过去。页面自己按
    // LocalBottomBarInset 留出底部内边距，保证最后几行还能滑出来。
    // 浮岛只在内容列表页挂出来；二级页/沉浸页（账户、好友、一起听、消息、私聊、
    // 他人主页、歌词缓存、播放页/队列/识曲）它们自己画满整屏，浮岛一出现就是遮挡。
    // 音乐五个主 tab 根页面 + 影视根页面 + 漫画小说根页面都挂底部浮层（悬浮条 + 液态玻璃 tab 栏）
    val showBottomBars = currentRoute != null &&
        (currentRoute in MAIN_TAB_ROUTES ||
            currentRoute == Screen.Video.route ||
            currentRoute == Screen.Reading.route)
    val inVideoRootNow = currentRoute == Screen.Video.route || currentRoute == Screen.Reading.route
    var selectedVideoTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedReadingTab by rememberSaveable { mutableIntStateOf(0) }
    val videoTabItems = remember {
        listOf(
            NeriTabItem("latest", "更新", Icons.Outlined.Movie, Icons.Rounded.Movie),
            NeriTabItem("movie", "电影", Icons.Outlined.Whatshot, Icons.Rounded.Whatshot),
            NeriTabItem("index", "索引", Icons.Outlined.GridView, Icons.Rounded.GridView),
            NeriTabItem("calendar", "日历", Icons.Outlined.CalendarMonth, Icons.Rounded.CalendarMonth),
            NeriTabItem("history", "历史", Icons.Outlined.History, Icons.Rounded.History),
        )
    }
    val readingTabItems = remember {
        listOf(
            NeriTabItem("hot", "热门", Icons.Outlined.Whatshot, Icons.Rounded.Whatshot),
            NeriTabItem("novel", "小说", Icons.Outlined.Book, Icons.Rounded.Book),
            NeriTabItem("manga", "漫画", Icons.Outlined.AutoStories, Icons.Rounded.AutoStories),
            NeriTabItem("shelf", "书架", Icons.Outlined.Bookmarks, Icons.Rounded.Bookmarks),
        )
    }
    val videoHistory by container.videoHistoryRepository.records.collectAsStateWithLifecycle()
    val readingHistory by container.readingHistoryRepository.records.collectAsStateWithLifecycle()
    // NeriPlayer：悬浮播放器 + 悬浮液态玻璃 Tab 栏，底部安全边由 Tab 栏自己处理。
    val bottomInset = NeriMiniPlayerDefaults.Height + 64.dp + 16.dp +
        navigationBarBottomPadding() + 4.dp
    // 不挂浮层的页面也要给手势条留一条安全边，避免内容压到系统边缘。
    val collapsedBottomInset = navigationBarBottomPadding() + 12.dp

    val selectedTabKey = when (currentRoute) {
        Screen.Ranking.route -> "ranking"
        Screen.Local.route -> "local"
        Screen.Playlists.route -> "playlists"
        Screen.Settings.route -> "settings"
        else -> "online"
    }
    val tabItems = remember {
        listOf(
            NeriTabItem("online", "推荐", Icons.Outlined.Radio, Icons.Rounded.Radio),
            NeriTabItem("ranking", "榜单", Icons.Outlined.Leaderboard, Icons.Rounded.Leaderboard),
            NeriTabItem("local", "本地", Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic),
            NeriTabItem(
                "playlists", "歌单",
                Icons.AutoMirrored.Outlined.QueueMusic,
                Icons.AutoMirrored.Rounded.QueueMusic,
            ),
            NeriTabItem("settings", "设置", Icons.Outlined.Tune, Icons.Rounded.Tune),
        )
    }
    // 一起听：房间在的时候，小播放器上会多一颗「加歌」，任何页面都能给房间挑歌
    val listenRoom by container.accountManager.listenRoom.collectAsStateWithLifecycle()
    var showRoomQuickAdd by remember { mutableStateOf(false) }
    val preparing by PlaybackPending.song.collectAsStateWithLifecycle()
    // 播放链路的回执（缓存不完整 / 直链失效 / 正在重连），过几秒自己消失
    val notice by PlaybackNotice.message.collectAsStateWithLifecycle()

    // 这两条细条消失时文本会变 null，退出动画期间要留住最后一句，否则会先空一行再收起
    var lastNotice by remember { mutableStateOf("") }
    LaunchedEffect(notice) { notice?.let { lastNotice = it } }
    var lastPreparing by remember { mutableStateOf("") }
    LaunchedEffect(preparing) { preparing?.let { lastPreparing = it.title } }

    // 记住音乐分区最后一次停留的主 tab，从影视切回来时回到原处。
    var lastMusicRoute by rememberSaveable { mutableStateOf(Screen.Online.route) }
    LaunchedEffect(currentRoute) {
        if (currentRoute != null && currentRoute in MAIN_TAB_ROUTES) {
            lastMusicRoute = currentRoute
        }
    }
    // 系统返回键：影视根页返回切回音乐分区；音乐 tab 页统一回到「在线」；已经在推荐页时再按一次才退出（防误触）。
    var lastBackAt by remember { mutableStateOf(0L) }
    val tabRoots = remember { MAIN_TAB_ROUTES }
    val switchSection: (AppSection) -> Unit = { target ->
        val route = when (target) {
            AppSection.Music -> lastMusicRoute
            AppSection.Video -> Screen.Video.route
            AppSection.Reading -> Screen.Reading.route
        }
        if (currentRoute != route) {
            navController.navigate(route) {
                launchSingleTop = true
                popUpTo(Screen.Online.route) { saveState = true }
                restoreState = true
            }
        }
    }
    val inVideoRoot = currentRoute == Screen.Video.route
    val inReadingRoot = currentRoute == Screen.Reading.route
    BackHandler(enabled = currentRoute in tabRoots || inVideoRoot || inReadingRoot) {
        if (inReadingRoot) {
            if (selectedReadingTab != 0) selectedReadingTab = 0 else switchSection(AppSection.Music)
        } else if (inVideoRoot) {
            if (selectedVideoTab != 0) selectedVideoTab = 0 else switchSection(AppSection.Music)
        } else if (currentRoute != Screen.Online.route) {
            navController.navigate(Screen.Online.route) {
                launchSingleTop = true
                popUpTo(Screen.Online.route) { inclusive = false }
            }
        } else {
            val now = SystemClock.elapsedRealtime()
            if (now - lastBackAt < 2_000L) {
                context.findActivity()?.finish()
            } else {
                lastBackAt = now
                Toast.makeText(context, "再按一次退出", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 侧边抽屉开着时，返回键先关抽屉（注册在 tab 返回处理器之后，优先级更高），
    // 不要直接走到「回在线 / 二次退出」。
    BackHandler(enabled = drawerState.isOpen) {
        drawerScope.launch { drawerState.close() }
    }

    AdvancedGlassHost(
        controller = glassController,
        backgroundBackdrop = glassBackgroundBackdrop,
        contentBackdrop = glassContentBackdrop,
    ) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        // 背景采样层，保证 Neri 玻璃渲染区域的两路 backdrop 都有合法坐标。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .captureAdvancedGlassBackdrop(glassBackgroundBackdrop)
        )
        // CompositionLocal 必须罩住 ModalNavigationDrawer 本身：drawerContent 是在外层
        // 组合的，罩在内部的话抽屉里读不到 LocalDrawerClose（关闭按钮点了没反应）
        CompositionLocalProvider(
            LocalSharedCoverFlight provides sharedCoverFlight,
            LocalBottomBarInset provides if (showBottomBars) bottomInset else collapsedBottomInset,
            LocalSectionSwitch provides switchSection,
            LocalDrawerOpen provides {
                val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                if (currentRoute != Screen.LyricMv.route &&
                    currentRoute != Screen.VideoPlayer.route &&
                    currentRoute != Screen.VideoDetail.route &&
                    currentRoute != Screen.BookDetail.route &&
                    currentRoute != Screen.BookReader.route &&
                    !(currentRoute == Screen.Video.route && landscape) &&
                    !(currentRoute == Screen.Reading.route && landscape)
                ) {
                    drawerScope.launch { drawerState.open() }
                }
            },
            LocalDrawerClose provides { drawerScope.launch { drawerState.close() } },
        ) {
            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = false,
                drawerContent = {
                    AppDrawerContent(
                        container = container,
                        videoActive = drawerState.currentValue == DrawerValue.Open ||
                            drawerState.targetValue == DrawerValue.Open,
                        onNavigate = { screen ->
                            drawerScope.launch { drawerState.close() }
                            navController.navigate(screen.navRoute) { launchSingleTop = true }
                        },
                        onOpenProfile = { username ->
                            drawerScope.launch { drawerState.close() }
                            navController.navigate(Screen.UserProfile.routeFor(username)) { launchSingleTop = true }
                        },
                    )
                },
            ) {
                // 导航页与底部浮层同处抽屉内容层：抽屉展开时，遮罩和面板画在
                // tab 栏与悬浮播放器之上，不会被浮层压住。
                Box(modifier = Modifier.fillMaxSize()) {
                    // 页面内容作为 Neri 液态玻璃采样源；底部浮层在采样层之外绘制，避免自己模糊自己。
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .captureAdvancedGlassBackdrop(glassContentBackdrop)
                    ) {
                        AppNavGraph(
                            navController = navController,
                            container = container,
                            hasAudioPermission = hasAudioPermission,
                            onRequestAudioPermission = { permissionLauncher.launch(arrayOf(audioPermission)) },
                            onOpenPlayer = { openPlayerFromOther() },
                            videoTab = selectedVideoTab,
                            onVideoTabSelected = { selectedVideoTab = it },
                            readingTab = selectedReadingTab,
                            onReadingTabSelected = { selectedReadingTab = it },
                        )
                    }

                    // 顶部分区切换固定在壳层：切音乐/影视时胶囊原地不动，页面内容在下方转场。
                    // 背后用同色渐变兜底，列表滚到顶部时从切换条下面柔和淡出（Apple scroll edge 效果）。
                    val showSectionSwitch = currentRoute != null &&
                        (currentRoute in MAIN_TAB_ROUTES ||
                            currentRoute == Screen.Video.route ||
                            currentRoute == Screen.Reading.route)
                    AnimatedVisibility(
                        visible = showSectionSwitch && !playerShowing,
                        enter = fadeIn(tween(Motion.EXIT)) +
                            slideInVertically(
                                animationSpec = spring(dampingRatio = 1f, stiffness = 500f),
                            ) { -it / 4 },
                        exit = fadeOut(tween(Motion.FAST)),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth(),
                    ) {
                        val section = when (currentRoute) {
                            Screen.Video.route -> AppSection.Video
                            Screen.Reading.route -> AppSection.Reading
                            else -> AppSection.Music
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.surface,
                                            MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                                            MaterialTheme.colorScheme.surface.copy(alpha = 0f),
                                        ),
                                    ),
                                )
                                .padding(top = statusBarTopPadding(), bottom = 6.dp),
                        ) {
                            SectionSwitcherRow(selected = section)
                        }
                    }

                    AnimatedVisibility(
                        visible = showBottomBars,
                        enter = slideInVertically(
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                        ) { it } + fadeIn(tween(Motion.SWAP)),
                        exit = slideOutVertically(
                            animationSpec = tween(Motion.SWAP, easing = Motion.EmphasizedAccel),
                        ) { it } + fadeOut(tween(Motion.LIST_EXIT)),
                    ) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (!inVideoRootNow) {
                                    AnimatedVisibility(
                                        visible = notice != null,
                                        enter = expandVertically(
                                            animationSpec = spring(dampingRatio = 0.9f, stiffness = 380f),
                                            expandFrom = Alignment.Bottom,
                                        ) + fadeIn(tween(Motion.EXIT)),
                                        exit = shrinkVertically(
                                            animationSpec = tween(Motion.EXIT),
                                            shrinkTowards = Alignment.Bottom,
                                        ) + fadeOut(tween(Motion.FAST)),
                                    ) {
                                        Box(Modifier.padding(horizontal = 16.dp, vertical = 3.dp)) {
                                            NoticeBar(text = lastNotice)
                                        }
                                    }
                                    AnimatedVisibility(
                                        visible = preparing != null,
                                        enter = expandVertically(
                                            animationSpec = spring(dampingRatio = 0.9f, stiffness = 380f),
                                            expandFrom = Alignment.Bottom,
                                        ) + fadeIn(tween(Motion.EXIT)),
                                        exit = shrinkVertically(
                                            animationSpec = tween(Motion.EXIT),
                                            shrinkTowards = Alignment.Bottom,
                                        ) + fadeOut(tween(Motion.FAST)),
                                    ) {
                                        Box(Modifier.padding(horizontal = 16.dp, vertical = 3.dp)) {
                                            PreparingBar(title = lastPreparing)
                                        }
                                    }
                                }
                                val dockSection = when {
                                    currentRoute != null && currentRoute in videoRoutes -> 1
                                    currentRoute != null && currentRoute in readingRoutes -> 2
                                    else -> 0
                                }
                                // 底部浮层（悬浮条 + Tab 栏）作为一整块「dock」跟页面分区同向联动：
                                // 按 音乐 0 / 影视 1 / 漫画小说 2 的顺序，新 dock 从对应方向滑入、旧 dock 反向退出。
                                // 水平弹簧与页面转场同节奏，淡入淡出和轻微缩放只作辅助，且随时可被再次点按打断。
                                AnimatedContent(
                                    targetState = dockSection,
                                    transitionSpec = {
                                        val forward = targetState > initialState
                                        val travel = spring<IntOffset>(dampingRatio = 0.94f, stiffness = 420f)
                                        val enter = slideInHorizontally(travel) {
                                            if (forward) it / 9 else -it / 9
                                        } + fadeIn(tween(Motion.SWAP)) +
                                            scaleIn(
                                                tween(Motion.ENTER, easing = Motion.EmphasizedDecel),
                                                initialScale = 0.96f,
                                            )
                                        val exit = slideOutHorizontally(travel) {
                                            if (forward) -it / 11 else it / 11
                                        } + fadeOut(tween(Motion.LIST_EXIT)) +
                                            scaleOut(
                                                tween(Motion.SWAP, easing = Motion.EmphasizedAccel),
                                                targetScale = 0.98f,
                                            )
                                        (enter togetherWith exit) using SizeTransform(clip = false) { _, _ ->
                                            spring(dampingRatio = 0.9f, stiffness = 380f)
                                        }
                                    },
                                    contentAlignment = Alignment.BottomCenter,
                                    modifier = Modifier.fillMaxWidth(),
                                    label = "bottomDockSection",
                                ) { sectionDock ->
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        when (sectionDock) {
                                            1 -> {
                                                // 影视分区：悬浮播放条（最近观看）+ 液态玻璃底部 Tab 栏
                                                val latestRecord = videoHistory.firstOrNull()
                                                if (latestRecord != null) {
                                                    VideoMiniPlayerBar(
                                                        record = latestRecord,
                                                        onClick = {
                                                            navController.navigate(
                                                                Screen.VideoPlayer.routeFor(
                                                                    latestRecord.bangumiId,
                                                                    latestRecord.episode,
                                                                ),
                                                            ) { launchSingleTop = true }
                                                        },
                                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp),
                                                    )
                                                }
                                                val selectedKey = videoTabItems.getOrNull(selectedVideoTab)?.key ?: "latest"
                                                NeriGlassTabBar(
                                                    items = videoTabItems,
                                                    selectedKey = selectedKey,
                                                    onItemSelected = { key ->
                                                        val index = videoTabItems.indexOfFirst { it.key == key }
                                                        if (index >= 0) selectedVideoTab = index
                                                    },
                                                )
                                            }
                                            2 -> {
                                                // 漫画小说分区：悬浮续读条（最近阅读）+ 液态玻璃底部 Tab 栏
                                                val latestRecord = readingHistory.firstOrNull()
                                                if (latestRecord != null) {
                                                    McReadingMiniPlayerBar(
                                                        record = latestRecord,
                                                        onClick = {
                                                            navController.navigate(
                                                                Screen.BookReader.routeFor(
                                                                    latestRecord.sourceId,
                                                                    latestRecord.bookId,
                                                                    latestRecord.chapterId,
                                                                ),
                                                            ) { launchSingleTop = true }
                                                        },
                                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp),
                                                    )
                                                }
                                                val selectedKey = readingTabItems.getOrNull(selectedReadingTab)?.key ?: "hot"
                                                NeriGlassTabBar(
                                                    items = readingTabItems,
                                                    selectedKey = selectedKey,
                                                    onItemSelected = { key ->
                                                        val index = readingTabItems.indexOfFirst { it.key == key }
                                                        if (index >= 0) selectedReadingTab = index
                                                    },
                                                )
                                            }
                                            else -> {
                                            NeriMiniPlayerBar(
                                                stateFlow = container.playbackManager.state,
                                                onTogglePlayPause = container.playbackManager::togglePlayPause,
                                                onNext = container.playbackManager::next,
                                                onPrevious = container.playbackManager::previous,
                                                onOpenPlayer = {
                                                    if (!playerShowing) {
                                                        playerFromMini = true
                                                        playerDragSession = false
                                                        playerMorphSession = true
                                                        playerShowLyrics = false
                                                        playerMounted = true
                                                        playerVisible = true
                                                    }
                                                },
                                                onDragOpen = { progress ->
                                                    if (!playerShowing && !playerDragSession) {
                                                        playerDragSession = true
                                                        playerMorphSession = true
                                                        playerFromMini = true
                                                        playerShowLyrics = false
                                                        playerMounted = true
                                                    }
                                                    if (playerDragSession) {
                                                        sharedCoverFlight.dragOpenProgress = progress
                                                    }
                                                },
                                                onDragRelease = { open ->
                                                    if (playerDragSession) {
                                                        playerDragSession = false
                                                        if (open) playerVisible = true
                                                    }
                                                    sharedCoverFlight.dragOpenProgress = null
                                                },
                                                onAddToRoom = if (listenRoom != null) {
                                                    { showRoomQuickAdd = true }
                                                } else {
                                                    null
                                                },
                                            )
                                            // 完整移植 NeriPlayer 的 CleanFloatingTabBar（含液态玻璃透镜）
                                            NeriGlassTabBar(
                                                items = tabItems,
                                                selectedKey = selectedTabKey,
                                                onItemSelected = { key ->
                                                    val target = when (key) {
                                                        "ranking" -> Screen.Ranking
                                                        "local" -> Screen.Local
                                                        "playlists" -> Screen.Playlists
                                                        "settings" -> Screen.Settings
                                                        else -> Screen.Online
                                                    }
                                                    navController.navigate(target.route) {
                                                        launchSingleTop = true
                                                        popUpTo(Screen.Online.route) { saveState = true }
                                                        restoreState = true
                                                    }
                                                },
                                            )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 播放页覆盖层：悬浮播放器进入时页面从下方展开，共享封面与倒影独立飞向播放页大封面。
        // CompositionLocalProvider 必须罩住播放页覆盖层，否则 PlayerScreen / PlayerCoverStage
        // 读不到共享飞行状态，目标坐标不上报，飞行封面不会出现。
        if (playerShowing) {
            CompositionLocalProvider(LocalSharedCoverFlight provides sharedCoverFlight) {
                val playerContent: @Composable () -> Unit = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            // 挂一个不消费任何事件的全屏指针节点：命中测试会停在播放页这一层，
                            // 空白区域不会透到底下的悬浮播放器 / Tab 栏；同时所有事件原样放行给
                            // 子控件（原生歌词 RecyclerView 依赖 Final pass 收到 MOVE，之前放在
                            // 前面单独 Box 里消费 MOVE 会让 AndroidView 收到 ACTION_CANCEL）。
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent()
                                    }
                                }
                            },
                    ) {
                        PlayerScreen(
                            container = container,
                            onBack = closePlayer,
                            onOpenQueue = { navController.navigate(Screen.Queue.route) },
                            onOpenLyricMv = {
                                navController.navigate(Screen.LyricMv.route) { launchSingleTop = true }
                            },
                            onOpenLyricCard = {
                                navController.navigate(Screen.LyricCard.route) { launchSingleTop = true }
                            },
                            showLyrics = playerShowLyrics,
                            onShowLyricsChange = { playerShowLyrics = it },
                            skipCoverEntry = playerFromMini || playerMorphSession,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                if (playerMorphSession) {
                    if (morphState.mounted) {
                        PlayerSlideTransition(
                            transition = morphState,
                            flight = sharedCoverFlight,
                            showReflection = cover3D,
                        ) {
                            playerContent()
                        }
                    }
                } else {
                    playerContent()
                }
            }
        }

        if (showSplash) {
            NovaSplashOverlay(
                modifier = Modifier.fillMaxSize(),
                onFinished = { showSplash = false },
            )
        }
    }
    }
    // 一起听「加歌」弹窗：从小播放器那颗按钮打开，房间没了就自动收起
    val quickAddRoom = listenRoom
    // 房间没了（解散/退出）就别让弹窗挂在那里：状态重置放到副作用里，别在组合期写状态
    if (quickAddRoom == null) {
        LaunchedEffect(Unit) { showRoomQuickAdd = false }
    }
    if (showRoomQuickAdd && quickAddRoom != null && !showSplash) {
        AddSongDialog(
            container = container,
            code = quickAddRoom.code,
            onDismiss = { showRoomQuickAdd = false },
            onMessage = { msg -> if (!msg.isNullOrBlank()) PlaybackNotice.brief(msg) },
        )
    }

    val feed = announcementFeed
    if (showAnnouncement && feed != null && !showUpdate && !showSplash) {
        AnnouncementDialog(
            feed = feed,
            onDismiss = { showAnnouncement = false },
            onDismissForever = {
                container.announcementRepository.dismiss(announcementSignature)
                showAnnouncement = false
            },
        )
    }

    val pendingUpdate = updateInfo
    if (showUpdate && pendingUpdate != null && !showSplash) {
        UpdateDialog(
            info = pendingUpdate,
            forced = updateForced,
            currentName = BuildConfig.VERSION_NAME,
            onFinish = { showUpdate = false },
            onLater = if (updateForced) {
                null
            } else {
                {
                    container.updateChecker.snooze(pendingUpdate)
                    showUpdate = false
                }
            },
        )
    }

    if (showPermissionSettings && !showSplash) {
        AmAlertDialog(
            onDismissRequest = { showPermissionSettings = false },
            title = { Text("需要音频权限", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    "去应用设置允许「音乐和音频」权限，才能扫描本机歌曲。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showPermissionSettings = false
                    val intent = Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${context.packageName}"),
                    )
                    runCatching { context.startActivity(intent) }
                }) { Text("去设置") }
            },
            dismissButton = {
                TextButton(onClick = { showPermissionSettings = false }) { Text("以后再说") }
            },
        )
    }

    // 上一次崩溃的栈：真有崩溃就原样弹出来（可长按复制），看完即删。
    // 远端没有 logcat 的时候，这一块就是唯一的现场；宁可在启动时多一个不常出现的弹窗。
    var crashText by remember { mutableStateOf(CrashLog.read(context)) }
    val crash = crashText
    if (crash != null && !showSplash) {
        AmAlertDialog(
            onDismissRequest = {
                CrashLog.clear(context)
                crashText = null
            },
            title = { Text("上次崩溃了") },
            // 一页一页截图太费劲：整段栈一键复制，直接粘给我
            dismissButton = {
                TextButton(
                    onClick = {
                        ClipboardManager::class.java
                            .let { context.getSystemService(it) }
                            ?.setPrimaryClip(ClipData.newPlainText("AMMusic 崩溃日志", crash))
                        Toast.makeText(context, "已复制崩溃日志", Toast.LENGTH_SHORT).show()
                    },
                ) {
                    Text("复制")
                }
            },
            text = {
                SelectionContainer {
                    Column(
                        Modifier
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(text = crash, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        CrashLog.clear(context)
                        crashText = null
                    },
                ) {
                    Text("知道了")
                }
            },
        )
    }
}

/** 从任意 Context 往上找到宿主 Activity（沉浸式要拿它的 window）。 */
private fun Context.findActivity(): Activity? {
    var context: Context? = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return context as? Activity
}
