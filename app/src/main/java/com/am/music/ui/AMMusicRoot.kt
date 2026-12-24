package com.am.music.ui
import com.am.music.ui.theme.Radius
import com.am.music.data.local.MediaRequests

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Radio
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlin.math.abs
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.compose.animation.core.spring
import com.am.music.AppContainer
import com.am.music.BuildConfig
import com.am.music.data.announce.AnnouncementFeed
import com.am.music.data.model.Song
import com.am.music.data.update.UpdateInfo
import com.am.music.data.update.UpdateVerdict
import com.am.music.util.CrashBreadcrumb
import com.am.music.ui.theme.Motion
import com.am.music.ui.components.AlbumArt
import com.am.music.ui.components.AppDrawerContent
import com.am.music.ui.components.LocalDrawerClose
import com.am.music.ui.components.LocalDrawerOpen
import com.am.music.ui.components.FloatingIsland
import com.am.music.ui.components.FloatingDock
import com.am.music.ui.components.FloatingTabBar
import com.am.music.ui.components.FloatingTabSpec
import com.am.music.ui.components.UpdateDialog
import com.am.music.ui.components.AnnouncementDialog
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.LocalBottomBarInset
import com.am.music.ui.island.IslandNavigator
import com.am.music.ui.navigation.AppNavGraph
import com.am.music.ui.navigation.ExternalNavigation
import com.am.music.util.CrashLog
import com.am.music.playback.PlaybackNotice
import kotlinx.coroutines.launch
import com.am.music.ui.components.MiniPlayer
import com.am.music.ui.components.PlaybackPending
import com.am.music.ui.components.NoticeBar
import com.am.music.ui.components.PreparingBar
import com.am.music.ui.components.navigationBarBottomPadding
import com.am.music.ui.artist.ArtistNavigator
import com.am.music.ui.navigation.Screen
import com.am.music.ui.splash.NovaSplashGate
import com.am.music.ui.splash.NovaSplashOverlay

/** 浮岛导航栏的胶囊高度（不含离底留白与系统手势条）。 */
private val NAV_BAR_HEIGHT = 64.dp

/** 小播放器的高度，用来算滚动内容要让出多少。 */
private val MINI_PLAYER_HEIGHT = 62.dp

/** 浮岛离屏幕底边的留白，以及小播放器与浮岛之间的缝。 */
private val BOTTOM_GAP = 10.dp

/** 停止滚动多久后把收拢的导航放回来。 */
private const val DOCK_IDLE_RESTORE_MS = 1_500L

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
private val BOTTOM_BARS_HIDDEN_ROUTES = setOf(
    Screen.Player.route,
    Screen.LyricMv.route,
    Screen.Queue.route,
    Screen.Recognize.route,
    // 歌单详情也是一整页内容（拖动排序要靠满屏高度），底部浮岛会挡住最后几首
    Screen.PlaylistDetail.route,
    // 本地歌单（我喜欢的 / 最近听过）同样是整页列表，浮岛会挡住最后几首，拖动也容易误触
    Screen.Favorites.route,
    Screen.Recent.route,
    Screen.ListeningStats.route,
    Screen.Account.route,
    Screen.Friends.route,
    Screen.ListenTogether.route,
    Screen.Messages.route,
    Screen.Chat.route,
    Screen.UserProfile.route,
    Screen.LyricsCache.route,
    // 歌手主页 / 歌手搜索同样是整页内容，浮岛会压住列表尾部
    Screen.Artist.route,
    Screen.ArtistSearch.route,
)

@Composable
fun AMMusicRoot(container: AppContainer) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val currentSongKey by container.playbackManager.currentSongKey.collectAsStateWithLifecycle()

    // 冷启动动画：只在进程首次启动播一次；播放期间页面已经在底下加载好
    var showSplash by remember { mutableStateOf(NovaSplashGate.consume()) }

    // 全局侧边栏：只留头部按钮唤起（手势关闭），避免和页面内横向滑动手势抢触控。
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()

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
        IslandNavigator.inAppOpenPlayer = { navController.navigate(Screen.Player.route) { launchSingleTop = true } }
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
            navController.navigate(Screen.Player.route) { launchSingleTop = true }
        }
    }

    // 系统媒体通知 / 灵动岛点击（0.7.46）：带 OPEN_PLAYER 标记拉起 Activity 后，
    // 直接落到播放页，而不是停在首页再让用户自己点小播放条。
    val openPlayerRequest by ExternalNavigation.openPlayer.collectAsStateWithLifecycle()
    LaunchedEffect(openPlayerRequest) {
        if (openPlayerRequest > 0) {
            navController.navigate(Screen.Player.route) { launchSingleTop = true }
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
    LaunchedEffect(currentRoute) {
        val window = view.context.findActivity()?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, view) ?: return@LaunchedEffect
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        // 切页时系统有时会把栏重新叫回来（尤其是从弹窗/输入法回来），这里每次都重新藏一次
        controller.hide(WindowInsetsCompat.Type.systemBars())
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
    val showBottomBars = currentRoute != null && currentRoute !in BOTTOM_BARS_HIDDEN_ROUTES
    val hasMiniPlayer = currentSongKey != null
    val bottomInset = NAV_BAR_HEIGHT + BOTTOM_GAP + navigationBarBottomPadding() +
        if (hasMiniPlayer) MINI_PLAYER_HEIGHT + BOTTOM_GAP else 0.dp
    // 浮岛收起后，页面内容要一直画到屏幕底边，但最后一行/最后一个按钮不能压在手势条上，
    // 留一条「系统手势条 + 一点点缝」的兜底，比直接归零安全。
    val collapsedBottomInset = navigationBarBottomPadding() + BOTTOM_GAP

    // ------------------------------------------------------- 底部浮岛随滚动收拢
    // 滚一下：五格栏缩成左端一颗圆钮，小播放器顺势落进它原来那一行；
    // 停止滚动 1.5 秒：自己还原（collectLatest 每次滚动都打断上一次的倒计时）。
    // 只在这一层接线：五个 tab 页各自的 LazyColumn / LazyGrid 会通过 nestedScroll 把滚动量递上来，
    // 页面一行都不用改，也顺带覆盖了它们下面那些共用同一套浮岛的浏览页。
    var dockCollapsed by remember { mutableStateOf(false) }
    val dockScroll = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 32) }
    LaunchedEffect(Unit) {
        dockScroll.collectLatest {
            dockCollapsed = true
            delay(DOCK_IDLE_RESTORE_MS)
            dockCollapsed = false
        }
    }
    val dockDensity = LocalDensity.current
    val dockScrollConnection = remember(dockDensity) {
        object : NestedScrollConnection {
            // 一丁点抖动不算滚动：累计到 6dp 才认，免得手指按住不动也把栏收起来
            private var travelled = 0f
            private val threshold = with(dockDensity) { 6.dp.toPx() }
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                val dy = consumed.y
                if (dy != 0f) {
                    travelled += abs(dy)
                    if (travelled >= threshold) {
                        travelled = 0f
                        dockScroll.tryEmit(Unit)
                    }
                }
                return Offset.Zero
            }
        }
    }
    // 换页就先把导航放回来：从二级页回来时不该还挂着上一次的收拢态
    LaunchedEffect(currentRoute) { dockCollapsed = false }

    val selectedTabIndex = when (currentRoute) {
        Screen.Ranking.route -> 1
        Screen.Local.route -> 2
        Screen.Playlists.route -> 3
        Screen.Settings.route -> 4
        else -> 0
    }
    val tabItems = remember {
        listOf(
            FloatingTabSpec(Icons.Default.Radio, "在线"),
            FloatingTabSpec(Icons.Default.Leaderboard, "榜单"),
            FloatingTabSpec(Icons.Default.LibraryMusic, "本地"),
            FloatingTabSpec(Icons.AutoMirrored.Filled.QueueMusic, "歌单"),
            FloatingTabSpec(Icons.Default.Tune, "设置"),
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

    // 系统返回键：tab 页统一回到「在线」；已经在首页时再按一次才退出（防误触）。
    var lastBackAt by remember { mutableStateOf(0L) }
    val tabRoots = remember {
        setOf(
            Screen.Online.route,
            Screen.Ranking.route,
            Screen.Local.route,
            Screen.Playlists.route,
            Screen.Settings.route,
        )
    }
    BackHandler(enabled = currentRoute in tabRoots) {
        if (currentRoute != Screen.Online.route) {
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        // CompositionLocal 必须罩住 ModalNavigationDrawer 本身：drawerContent 是在外层
        // 组合的，罩在内部的话抽屉里读不到 LocalDrawerClose（关闭按钮点了没反应）
        CompositionLocalProvider(
            LocalBottomBarInset provides if (showBottomBars) bottomInset else collapsedBottomInset,
            LocalDrawerOpen provides {
                if (currentRoute != Screen.LyricMv.route) {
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
                // 导航页与底部浮岛同处抽屉内容层：抽屉展开时，遮罩和面板画在
                // tab 栏与悬浮播放器之上，不会被浮岛压住。
                Box(modifier = Modifier.fillMaxSize()) {
                    // 这里挂一层嵌套滚动：页面自己的 LazyColumn / LazyGrid 滚了多少会递上来，
                    // 底部浮岛据此决定要不要收拢。只旁观、不消费，滚动照旧归列表自己。
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .nestedScroll(dockScrollConnection),
                    ) {
                        AppNavGraph(
                            navController = navController,
                            container = container,
                            hasAudioPermission = hasAudioPermission,
                            onRequestAudioPermission = { permissionLauncher.launch(arrayOf(audioPermission)) },
                        )
                    }

                    AnimatedVisibility(
            visible = showBottomBars,
            // 底部浮岛跟随页面进出：滑上来/滑下去，而不是突然出现
            enter = slideInVertically(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
            ) { it } + fadeIn(tween(Motion.SWAP)),
            // 从上滑手势进播放页时，浮岛不能慢慢淡出去——它会飘在已经出现的播放页上面，
            // 一眼就看出「两页在打架」。这一种情况让它直接消失（封面飞行层已经盖在上面了）。
            exit = slideOutVertically(
                animationSpec = tween(Motion.SWAP, easing = Motion.EmphasizedAccel),
            ) { it } + fadeOut(tween(Motion.LIST_EXIT)),
        ) {
            // 浮岛：不再是贴屏宽的栏，而是离底边、左右留白的两颗胶囊（小播放器一颗、导航一颗）。
            // 内容一直画到屏幕底边，从浮岛下面滚过去；底部该让多少由页面按 LocalBottomBarInset 自己留。
            // 页面一滚，整块会收拢：五格栏缩成左端一颗圆钮、小播放器顺势落进它原来那一行（见 FloatingDock）。
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = navigationBarBottomPadding() + BOTTOM_GAP),
                ) {
                    // 播放出了状况：一句话说清楚，别让进度条停在那里没人解释。
                    // 进出都给一段收缩动画——它是临时状态，不该在浮岛上硬生生顶出一块空隙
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
                        NoticeBar(text = lastNotice)
                    }
                    // 点歌到出声之间的空档：显式告诉用户在准备哪首，别让人以为点了没反应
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
                        PreparingBar(title = lastPreparing)
                    }
                    FloatingDock(
                        collapsed = dockCollapsed,
                        selectedIndex = selectedTabIndex,
                        items = tabItems,
                        onTabSelected = { index ->
                            // 换 tab 一定是「要用导航」：先把它放回来，再切页
                            dockCollapsed = false
                            val target = when (index) {
                                1 -> Screen.Ranking
                                2 -> Screen.Local
                                3 -> Screen.Playlists
                                4 -> Screen.Settings
                                else -> Screen.Online
                            }
                            navController.navigate(target.route) {
                                launchSingleTop = true
                                // save/restore：切走的 tab 连同滚动位置、已加载数据一起存着，
                                // 切回来原地恢复，而不是每次都回顶 + 重新请求
                                popUpTo(Screen.Online.route) { saveState = true }
                                restoreState = true
                            }
                        },
                        onExpand = { dockCollapsed = false },
                        // 没歌时这一格整体淡走，浮岛高度自己收回一条导航，不会留空槽
                        miniVisible = hasMiniPlayer,
                        miniPlayer = { inner ->
                            FloatingIsland(
                                shape = RoundedCornerShape(Radius.Sheet),
                                modifier = inner.fillMaxWidth(),
                            ) {
                                MiniPlayer(
                                    stateFlow = container.playbackManager.state,
                                    onTogglePlayPause = container.playbackManager::togglePlayPause,
                                    onNext = container.playbackManager::next,
                                    // 迷你条上右滑回上一首（左滑下一首由组件自己处理）
                                    onPrevious = container.playbackManager::previous,
                                    onClick = { navController.navigate(Screen.Player.route) },
                                    // 队列进度胶囊：直接进队列页，不用先翻播放页再找队列
                                    onOpenQueue = {
                                        CrashBreadcrumb.action("点播放条队列胶囊")
                                        navController.navigate(Screen.Queue.route)
                                    },
                                    // 一起听中：小播放器上直接给房间加歌
                                    onAddToRoom = if (listenRoom != null) {
                                        { showRoomQuickAdd = true }
                                    } else {
                                        null
                                    },
                                    // 浮块里不要那条通栏分隔线，进度轨道也透明，胶囊里才是一整块
                                    showDivider = false,
                                    progressTrackColor = Color.Transparent,
                                    // 收拢成一行后宽度少一截：换成紧凑排版（收起队列序号）
                                    compact = dockCollapsed,
                                )
                            }
                        },
                    )
                }
            }
                }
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
