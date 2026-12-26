package com.am.music.ui.player
import com.am.music.ui.theme.Radius

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.cover.CoverOverrideStore
import com.am.music.data.cover.CoverTransform
import com.am.music.data.cover.CustomCover
import com.am.music.playback.PlaybackNotice
import com.am.music.playback.SoundEffects
import com.am.music.ui.components.SleepTimerDialog
import com.am.music.ui.components.DownloadDialog
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.social.ShareSongSheet
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressFeedback
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 播放页：只做编排。
 *
 * - 未打开歌词时是大封面页 [PlayerCoverStage]（封面 / 手势 / 顶栏 / 进度条），保持原样；
 * - 点封面进入歌词后，整页换成 [AmPlayerLyricsPage]（AM++ 播放页布局：小封面头部 +
 *   整屏歌词 + 进度 / 播放控制 / 队列；背景是封面取色的 NeriPlayer 风格流光）；
 * - 两页切换时同一颗封面从大封面原位连续缩进 / 长回歌词页头部（一镜到底）；
 * - 系统返回键：歌词页 → 大封面页 → 退出播放页。
 */
@Composable
fun PlayerScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenLyricMv: () -> Unit = {},
    onOpenLyricCard: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: PlayerViewModel = viewModel { PlayerViewModel(container) },
) {
    val cover3D by container.settingsRepository.cover3D.collectAsStateWithLifecycle()
    val state by viewModel.playbackState.collectAsStateWithLifecycle()
    val lyricsState by viewModel.lyricsState.collectAsStateWithLifecycle()
    val lyricAlign by viewModel.lyricAlign.collectAsStateWithLifecycle()
    val isFavorite by viewModel.isFavorite.collectAsStateWithLifecycle()
    // 定时剩余显示在 ⋯ 菜单里：设完不用再退回设置页确认它还在跑
    val sleepRemaining by container.sleepTimer.remainingSeconds.collectAsStateWithLifecycle()
    // 音效配置：菜单里要显示「音效 已开/关」，所以提到页面级收一次，弹窗和菜单共用
    val soundProfile by container.settingsRepository.soundEffect.collectAsStateWithLifecycle()
    // 汽水「整首解密再播」的进度：当前歌正在解密时播放页给出等待卡
    val prepareStates by container.qishuiPrepare.states.collectAsStateWithLifecycle()
    val song = state.currentSong
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    // 大封面页 ↔ 歌词页的统一过渡进度：0 = 大封面页，1 = 歌词页完全就位。
    // 两页在过渡期间同时保留，封面本体由 FlyingCoverOverlay 连续搬运，其余界面各自淡入淡出。
    val lyricsMode = showLyrics && song != null
    // 大封面页 ↔ 歌词页的两条进度：
    // - pageProgress 只管背景与内容的淡入淡出（缓动曲线）；
    // - coverProgress 只管飞行封面的位置/大小/圆角，用弹簧曲线落位并轻微回弹。
    val pageProgress = remember { Animatable(0f) }
    val coverProgress = remember { Animatable(0f) }
    // 这三个只在阶段切换时变化，不随动画逐帧重组整页
    var coverFlightActive by remember { mutableStateOf(false) }
    var lyricsLayerMounted by remember { mutableStateOf(false) }
    var lyricsReady by remember { mutableStateOf(false) }
    LaunchedEffect(lyricsMode) {
        if (lyricsMode) {
            // 先让歌词页完成首帧组合与布局（着色器、歌词列表等），再开始动画，避免第一帧卡顿
            if (!coverFlightActive) withFrameNanos { }
            lyricsLayerMounted = true
            coverFlightActive = true
            val pageJob = launch {
                pageProgress.animateTo(1f, tween(440, easing = Motion.EmphasizedDecel))
            }
            coverProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = 300f,
                    visibilityThreshold = 0.001f,
                ),
            )
            pageJob.join()
            pageProgress.snapTo(1f)
            coverProgress.snapTo(1f)
            lyricsReady = true
            coverFlightActive = false
        } else if (coverProgress.value > 0.001f || pageProgress.value > 0.001f) {
            coverFlightActive = true
            val pageJob = launch {
                pageProgress.animateTo(0f, tween(340, easing = Motion.EmphasizedAccel))
            }
            coverProgress.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = 0.86f,
                    stiffness = 320f,
                    visibilityThreshold = 0.001f,
                ),
            )
            pageJob.join()
            pageProgress.snapTo(0f)
            coverProgress.snapTo(0f)
            lyricsLayerMounted = false
            lyricsReady = false
            coverFlightActive = false
        }
    }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    // 大封面中心点（回到大封面页时会重新测量）与歌词页头部小封面的全局位置
    var coverCenter by remember { mutableStateOf<Offset?>(null) }
    var headerCoverRect by remember { mutableStateOf<Rect?>(null) }

    var clearScreen by rememberSaveable { mutableStateOf(false) }
    // 大封面页顶栏「更多」：收藏 / 清屏 / 倍速 / 定时关闭都从这里进
    var showMenu by remember { mutableStateOf(false) }
    // 分享给好友：菜单里点开后弹出好友列表（选人即发歌卡）
    var showShare by remember { mutableStateOf(false) }
    // 定时关闭：睡前在播放页就能设，不用退出去翻设置
    var showSleepDialog by remember { mutableStateOf(false) }
    // 倍速改成「选一档」：只循环点的话，想要 0.75 得转一圈，还不知道下一档是什么
    var showSpeedDialog by remember { mutableStateOf(false) }
    // 音效（均衡器 / 低音增强）：话筒之外唯一需要随时摸的调音入口，所以也放播放页
    var showSoundDialog by remember { mutableStateOf(false) }
    // 下载 / 保存到手机：正在听的这首就地处理，不用退回列表再进「更多」
    var showDownloadDialog by remember { mutableStateOf(false) }
    // 清屏模式下系统返回键先退出清屏，不要直接把人踢出播放页

    // 对齐面板只在歌词页上：切回封面 / 退出播放页都等于放弃这次调整，
    // 让偏移退回去，别留一个「看起来已经改过、其实没存」的时间轴在后台。
    LaunchedEffect(showLyrics) {
        if (!showLyrics) viewModel.cancelLyricAlign()
    }

    DisposableEffect(Unit) {
        onDispose { viewModel.cancelLyricAlign() }
    }

    // ---- 封面入场：和小播放器那颗小封面接上 ----
    // 面板从底部升起，封面再额外长一层：从 44% 大小、偏左下、半透明长到原位——
    // 两段叠在一起就是「小封面被拎到画面中央」。
    val coverEntry = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        coverEntry.snapTo(0f)
        // 稍微等面板先抬起来一点，封面再跟着长，先后有层次但整体仍是一段动作
        coverEntry.animateTo(1f, tween(Motion.SLOW, delayMillis = 50, easing = Motion.EmphasizedDecel))
    }
    // 退出时反过来缩回去，同时让路由把页面落下去：两段一起走，
    // 观感是封面缩回底部那颗小播放器、面板同时往下沉，而不是先停一下再翻页
    val exitScope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    val leave: () -> Unit = {
        if (!leaving) {
            leaving = true
            exitScope.launch {
                coverEntry.animateTo(0f, tween(Motion.LIST_ENTER, easing = Motion.EmphasizedAccel))
            }
            onBack()
            Unit
        }
    }
    // 系统返回键：清屏 → 退出清屏；歌词页 → 回大封面页；大封面页 → 退出播放页
    BackHandler(enabled = clearScreen) { clearScreen = false }
    BackHandler(enabled = !clearScreen && lyricsMode) { showLyrics = false }
    BackHandler(enabled = !clearScreen && !lyricsMode) { leave() }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importLyrics(uri)
    }

    // ---- 歌曲封面修改（0.7.44）----
    // 长按封面 → 选图片 → 固定 1:1 裁剪 → 存进应用私有目录，只覆盖这一首歌。
    // 0.7.45 起不再支持视频封面：TextureView 在不同机型上取景错位，图片走最稳。
    val context = LocalContext.current
    // 0.7.46：进程内单例，保存后通过 StateFlow 广播，迷你条/队列/列表/通知一起换图
    val coverStore = remember(context) { CoverOverrideStore.of(context) }
    var customCover by remember(song?.key) {
        mutableStateOf(song?.let { coverStore.get(it.key) })
    }
    var showCoverMenu by remember { mutableStateOf(false) }
    var pendingCover by remember { mutableStateOf<PendingCover?>(null) }
    val coverScope = rememberCoroutineScope()

    val imageCoverPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        val s = song
        if (uri != null && s != null) {
            coverScope.launch {
                val file = withContext(Dispatchers.IO) { coverStore.importFile(uri, s.key) }
                if (file != null) pendingCover = PendingCover(s.key, file.absolutePath)
            }
        }
    }

    val pending = pendingCover
    if (pending != null) {
        CoverCropDialog(
            filePath = pending.path,
            initial = if (customCover?.songKey == pending.songKey) {
                customCover?.transform ?: CoverTransform()
            } else {
                CoverTransform()
            },
            onDismiss = { pendingCover = null },
            onConfirm = { transform ->
                coverStore.save(pending.songKey, pending.path, transform)
                customCover = coverStore.get(pending.songKey)
                pendingCover = null
                // 正在播的就是这首：让通知栏、锁屏的封面也换成新图
                container.playbackManager.refreshArtwork(pending.songKey)
            },
        )
    }

    if (showCoverMenu && song != null) {
        AmAlertDialog(
            onDismissRequest = { showCoverMenu = false },
            title = { Text("歌曲封面", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column {
                    CoverMenuRow("选择图片") {
                        showCoverMenu = false
                        imageCoverPicker.launch("image/*")
                    }
                    if (customCover != null) {
                        CoverMenuRow("恢复默认封面") {
                            coverStore.clear(song.key)
                            customCover = null
                            showCoverMenu = false
                            container.playbackManager.refreshArtwork(song.key)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCoverMenu = false }) { Text("关闭") }
            },
        )
    }

    if (showShare && song != null) {
        ShareSongSheet(
            container = container,
            song = song,
            onDismiss = { showShare = false },
        )
    }

    if (showSpeedDialog) {
        AmAlertDialog(
            onDismissRequest = { showSpeedDialog = false },
            title = { Text("播放速度", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column {
                    listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { value ->
                        val selected = kotlin.math.abs(state.speed - value) < 0.01f
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(Radius.Control))
                                .pressFeedback(scale = 0.98f, haptic = true)
                                .clickable {
                                    container.playbackManager.setSpeed(value)
                                    showSpeedDialog = false
                                }
                                .padding(horizontal = 4.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = formatSpeed(value),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.weight(1f))
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSpeedDialog = false }) { Text("关闭") }
            },
        )
    }

    if (showSleepDialog) {
        SleepTimerDialog(
            onPick = { minutes ->
                showSleepDialog = false
                container.sleepTimer.start(minutes)
                PlaybackNotice.brief("$minutes 分钟后渐隐暂停")
            },
            onDismiss = { showSleepDialog = false },
        )
    }

    if (showSoundDialog) {
        val soundSupport by SoundEffects.support.collectAsStateWithLifecycle()
        SoundEffectDialog(
            profile = soundProfile,
            support = soundSupport,
            onPreview = container.settingsRepository::previewSoundEffect,
            onCommit = container.settingsRepository::setSoundEffect,
            onDismiss = { showSoundDialog = false },
        )
    }

    val currentSong = song
    if (showDownloadDialog && currentSong != null) {
        DownloadDialog(
            song = currentSong,
            container = container,
            onDismiss = { showDownloadDialog = false },
        )
    }
Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { rootSize = it },
    ) {
        // 环境底：当前封面放大虚化铺满，换歌时整屏颜色跟着交叉淡入
        if (song != null) {
            PlayerAmbientBackground(artUri = song.artworkUri)
        }

        val activeSong = song
        val coverLayerVisible = !lyricsMode || !lyricsReady
        val lyricsLayerVisible = lyricsMode || lyricsLayerMounted
        val flyingVisible = coverFlightActive
        val coverArtVisible = !coverFlightActive
        val headerCoverVisible = !coverFlightActive
        val blockCoverGestures = coverLayerVisible && (lyricsMode || coverFlightActive)
        val coverSidePx = with(density) { 260.dp.toPx() }
        val sourceRect = coverCenter?.let { center ->
            Rect(
                center.x - coverSidePx / 2f,
                center.y - coverSidePx / 2f,
                center.x + coverSidePx / 2f,
                center.y + coverSidePx / 2f,
            )
        }
        val fallbackHeaderRect = if (rootSize.width > 0 && rootSize.height > 0) {
            val cutout = WindowInsets.displayCutout
            val cutoutLeft = cutout.getLeft(density, layoutDirection).toFloat()
            val cutoutRight = cutout.getRight(density, layoutDirection).toFloat()
            val cutoutTop = cutout.getTop(density).toFloat()
            val cutoutBottom = cutout.getBottom(density).toFloat()
            val availableWidth = (rootSize.width - cutoutLeft - cutoutRight).coerceAtLeast(0f)
            val frameWidth = minOf(availableWidth, with(density) { 540.dp.toPx() })
            val headerLeft = cutoutLeft + (availableWidth - frameWidth) / 2f + with(density) { 28.5.dp.toPx() }
            val headerTop = cutoutTop + with(density) { 8.dp.toPx() }
            val headerSide = with(density) { AmHeaderHeight.toPx() }
            Rect(headerLeft, headerTop, headerLeft + headerSide, headerTop + headerSide)
        } else {
            null
        }
        val targetRect = headerCoverRect ?: fallbackHeaderRect

        // ---- 大封面页图层：版式与交互保持原样 ----
        if (coverLayerVisible) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val alpha = (1f - pageProgress.value * 1.85f).coerceIn(0f, 1f)
                        this.alpha = alpha
                        translationY = -(1f - alpha) * 10.dp.toPx()
                    }
                    // 播放页隐藏了系统栏，状态栏 inset 会变 0；挖孔屏的 cutout 仍然存在，单独让位
                    .windowInsetsPadding(WindowInsets.displayCutout)
                    .padding(horizontal = 24.dp),
            ) {
                PlayerTopBar(
                    visible = activeSong != null,
                    isFavorite = isFavorite,
                    onBack = leave,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onEnterClearScreen = { clearScreen = true },
                    onOpenLyricMv = onOpenLyricMv,
                    onOpenLyricCard = onOpenLyricCard,
                    speed = state.speed,
                    sleepRemainingSeconds = sleepRemaining,
                    onOpenSpeedPicker = { showSpeedDialog = true },
                    onOpenSleepTimer = { showSleepDialog = true },
                    onOpenSoundEffect = { showSoundDialog = true },
                    onOpenDownload = { showDownloadDialog = true },
                    soundEffectOn = soundProfile.enabled,
                    onShareToFriend = { showShare = true },
                    menuExpanded = showMenu,
                    onMenuExpandedChange = { showMenu = it },
                )

                if (activeSong == null) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "暂无播放中的歌曲",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(vertical = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val queue = state.queue
                        val songIndex = state.currentIndex
                        PlayerCoverStage(
                            song = activeSong,
                            prevSong = if (songIndex >= 1) queue.getOrNull(songIndex - 1) else null,
                            nextSong = if (songIndex >= 0) queue.getOrNull(songIndex + 1) else null,
                            isPlaying = state.isPlaying,
                            entryProgress = coverEntry.value,
                            customCover = customCover,
                            onOpenLyrics = {
                                showLyrics = true
                            },
                            onToggleFavorite = viewModel::toggleFavorite,
                            onLongPressCover = { showCoverMenu = true },
                            onPrevious = viewModel::previous,
                            onNext = viewModel::next,
                            onDismiss = leave,
                            threeD = cover3D,
                            artVisible = coverArtVisible,
                            onCoverBounds = { rect -> coverCenter = rect.center },
                        )
                    }

                    PlayerSongMeta(song = activeSong)

                    // 汽水音源完整解密的等待卡：进度环 + 一句话进度，解完自动淡出
                    val prepareState = prepareStates[activeSong.key]
                    AnimatedVisibility(
                        visible = prepareState != null,
                        enter = fadeIn(tween(Motion.ENTER, easing = Motion.EmphasizedDecel)) +
                            expandVertically(tween(Motion.ENTER, easing = Motion.EmphasizedDecel)),
                        exit = fadeOut(tween(Motion.EXIT, easing = Motion.EmphasizedAccel)) +
                            shrinkVertically(tween(Motion.EXIT, easing = Motion.EmphasizedAccel)),
                    ) {
                        prepareState?.let { p ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp)
                                    .clip(RoundedCornerShape(Radius.Panel))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(
                                    progress = p.progress,
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "汽水音源完整解密中",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "${(p.progress * 100).toInt()}% · ${p.stage}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(20.dp))

                    PlayerTransportBar(
                        positionMs = state.positionMs,
                        durationMs = state.durationMs,
                        isPlaying = state.isPlaying,
                        playMode = state.playMode,
                        onSeek = viewModel::seekTo,
                        onTogglePlayPause = viewModel::togglePlayPause,
                        onPrevious = viewModel::previous,
                        onNext = viewModel::next,
                        onCyclePlayMode = viewModel::cyclePlayMode,
                        onOpenQueue = onOpenQueue,
                    )

                    Spacer(Modifier.height(28.dp))
                }
            }
        }

        // 过渡期间盖住大封面页的手势层，避免正在淡出的封面顺手接管触摸
        if (blockCoverGestures) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(Unit) { detectTapGestures { } },
            )
        }

        // ---- 歌词页图层：打开时为 AM++ 布局，背景是 NeriPlayer 风格流光 ----
        if (lyricsLayerVisible && activeSong != null) {
            AmPlayerLyricsPage(
                song = activeSong,
                customCover = customCover,
                lyricsState = lyricsState,
                songKey = activeSong.key,
                lyricsSnapshot = viewModel::lyricsSnapshotOf,
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                isPlaying = state.isPlaying,
                isFavorite = isFavorite,
                speed = state.speed,
                sleepRemainingSeconds = sleepRemaining,
                soundEffectOn = soundProfile.enabled,
                align = lyricAlign,
                onSeek = viewModel::seekTo,
                onAlignLine = viewModel::startLyricAlign,
                onAlignTap = viewModel::tapLyricAlign,
                onAlignUndo = viewModel::undoLyricAlign,
                onAlignNudge = viewModel::nudgeLyricAlign,
                onAlignDone = viewModel::finishLyricAlign,
                onAlignCancel = viewModel::cancelLyricAlign,
                onImportLyrics = { importLauncher.launch(arrayOf("*/*")) },
                onBackToCover = { showLyrics = false },
                onToggleFavorite = viewModel::toggleFavorite,
                onTogglePlayPause = viewModel::togglePlayPause,
                onPrevious = viewModel::previous,
                onNext = viewModel::next,
                onOpenQueue = onOpenQueue,
                onOpenLyricMv = onOpenLyricMv,
                onOpenLyricCard = onOpenLyricCard,
                onShareToFriend = { showShare = true },
                onOpenSoundEffect = { showSoundDialog = true },
                onOpenDownload = { showDownloadDialog = true },
                onOpenSpeedPicker = { showSpeedDialog = true },
                onOpenSleepTimer = { showSleepDialog = true },
                livePosition = viewModel::livePositionMs,
                revealProgress = { pageProgress.value },
                showHeaderCover = headerCoverVisible,
                onHeaderCoverBounds = { rect -> headerCoverRect = rect },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // ---- 一镜到底的封面：同一颗图从大封面原位连续缩进 / 长回歌词页头部 ----
        if (flyingVisible && activeSong != null && sourceRect != null && targetRect != null) {
            FlyingCoverOverlay(
                song = activeSong,
                customCover = customCover,
                source = sourceRect,
                target = targetRect,
                progress = { coverProgress.value },
            )
        }

        // 清屏不再整页硬切：盖一层淡入的「只剩封面/歌词」，
        // 退出时再淡出去，和播放页其他进出是同一套手感
        AnimatedVisibility(
            visible = clearScreen && song != null,
            enter = fadeIn(tween(Motion.SWAP)) + scaleIn(tween(Motion.SWAP), initialScale = 0.985f),
            exit = fadeOut(tween(Motion.SWAP)) + scaleOut(tween(Motion.SWAP), targetScale = 0.985f),
        ) {
            val clearSong = song
            if (clearSong != null) {
                ClearScreenPlayer(
                    song = clearSong,
                    showLyrics = showLyrics,
                    lyricsState = lyricsState,
                    positionMs = state.positionMs,
                    isPlaying = state.isPlaying,
                    onSeek = viewModel::seekTo,
                    // 清屏里长按一句：先退出清屏，再进逐句对齐——对齐面板在常规播放页底部
                    onAlignLine = { index ->
                        clearScreen = false
                        showLyrics = true
                        viewModel.startLyricAlign(index)
                    },
                    onExit = { clearScreen = false },
                )
            }
        }
    }
}
