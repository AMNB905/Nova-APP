package com.am.music.ui.player
import com.am.music.ui.theme.Radius

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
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
import com.am.music.ui.components.LocalSharedCoverFlight
import com.am.music.ui.components.rememberUriModel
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
 * - 未打开歌词时是 AM++ 竖屏封面页 [AmPlayerCoverPage]（大封面 / 倒影 / 歌名行 /
 *   进度 / 播放控制 / 音量 / 底部工具栏）；
 * - 点封面进入歌词后，整页换成 [AmPlayerLyricsPage]（AM++ 播放页布局：小封面头部 +
 *   整屏歌词 + 进度 / 播放控制 / 队列）；
 * - 两页共用一层封面取色流光背景，同一颗封面从大封面原位连续缩进 / 长回歌词页头部（一镜到底）；
 * - 系统返回键：歌词页 → 大封面页 → 退出播放页。
 */
@Composable
fun PlayerScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenLyricMv: () -> Unit = {},
    onOpenLyricCard: () -> Unit = {},
    showLyrics: Boolean,
    onShowLyricsChange: (Boolean) -> Unit,
    /** 从悬浮播放器形变进入时跳过页面内的旧封面入场，由根层共享封面接管。 */
    skipCoverEntry: Boolean = false,
    modifier: Modifier = Modifier,
    viewModel: PlayerViewModel = viewModel { PlayerViewModel(container) },
) {
    val cover3D by container.settingsRepository.cover3D.collectAsStateWithLifecycle()
    val showLyricTranslation by container.settingsRepository.showLyricTranslation.collectAsStateWithLifecycle()
    val state by viewModel.playbackState.collectAsStateWithLifecycle()
    val sharedCoverFlight = LocalSharedCoverFlight.current
    val lyricsState by viewModel.lyricsState.collectAsStateWithLifecycle()
    val chorusUiState by viewModel.chorusState.collectAsStateWithLifecycle()
    val isFavorite by viewModel.isFavorite.collectAsStateWithLifecycle()
    // 定时剩余显示在 ⋯ 菜单里：设完不用再退回设置页确认它还在跑
    val sleepRemaining by container.sleepTimer.remainingSeconds.collectAsStateWithLifecycle()
    // 音效配置：菜单里要显示「音效 已开/关」，所以提到页面级收一次，弹窗和菜单共用
    val soundProfile by container.settingsRepository.soundEffect.collectAsStateWithLifecycle()
    // 汽水「整首解密再播」的进度：当前歌正在解密时播放页给出等待卡
    val prepareStates by container.qishuiPrepare.states.collectAsStateWithLifecycle()
    val song = state.currentSong
    val lyricsMode = showLyrics && song != null
    // 大封面页 ↔ 歌词页由同一个 Transition 驱动：
    // - 页面内容线性淡入淡出（300ms，与 NeriPlayer 歌词页切换一致）；
    // - 飞行封面走 NeriPlayer 同款矩形 spring + 独立圆角 spring，中途反向也能连续减速。
    val lyricsTransition = updateTransition(targetState = lyricsMode, label = "playerLyricsTransition")
    val pageProgress = lyricsTransition.animateFloat(
        transitionSpec = { tween(300, easing = LinearEasing) },
        label = "playerLyricsPageFade",
    ) { lyrics -> if (lyrics) 1f else 0f }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    // 大封面与歌词页头部小封面的根布局位置，用于取「一镜到底」的两端
    var coverBounds by remember { mutableStateOf<Rect?>(null) }
    var headerCoverRect by remember { mutableStateOf<Rect?>(null) }
    // 共享控件（歌名、收藏/更多/队列、进度条、传输键）两端的布局位置
    var coverChrome by remember { mutableStateOf(PlayerChromeBounds()) }
    var headerChrome by remember { mutableStateOf(PlayerChromeBounds()) }

    // 大封面页顶栏「更多」：收藏 / 倍速 / 定时关闭都从这里进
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

    // ---- 封面入场：从悬浮播放器进入时交给根层共享封面，其余入口保留原来的面板内入场 ----
    // 面板从底部升起，封面再额外长一层：从 44% 大小、偏左下、半透明长到原位——
    // 两段叠在一起就是「小封面被拎到画面中央」。
    val coverEntrySkipped = remember { skipCoverEntry }
    val coverEntry = remember { Animatable(if (coverEntrySkipped) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (coverEntrySkipped) return@LaunchedEffect
        coverEntry.snapTo(0f)
        // 稍微等面板先抬起来一点，封面再跟着长，先后有层次但整体仍是一段动作
        coverEntry.animateTo(1f, tween(Motion.SLOW, delayMillis = 50, easing = Motion.EmphasizedDecel))
    }
    var leaving by remember { mutableStateOf(false) }
    val leave: () -> Unit = {
        if (!leaving) {
            leaving = true
            // 从悬浮播放器打开的由根层容器形变把整页缩回胶囊；
            // 其他入口直接收起播放页。
            onBack()
        }
    }
    // 系统返回键：歌词页 → 回大封面页；大封面页 → 退出播放页
    BackHandler(enabled = lyricsMode) { onShowLyricsChange(false) }
    BackHandler(enabled = !lyricsMode) { leave() }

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
        // 环境底：封面页与歌词页共享同一层取色流光（旧系统退回虚化封面）
        if (song != null) {
            AmPlayerBackdropForSong(
                song = song,
                customCover = customCover,
                isPlaying = state.isPlaying,
                modifier = Modifier.fillMaxSize(),
            )
        }

        val activeSong = song
        val activeChorus = chorusUiState?.takeIf { it.songKey == activeSong?.key }?.chorus
        // 封面情绪色：和背景取色同源，进度条高潮段按「入口 / 顶点 / 出口」三个角色渐变
        val activeArtUri = remember(activeSong?.key, activeSong?.artworkUri, customCover?.path) {
            activeSong?.let { resolveAmArtworkUri(it, customCover) }
        }
        val activeCoverModel = rememberUriModel(activeArtUri)
        val activeCoverPalette = rememberCoverFlowPalette(activeCoverModel)
        val activeChorusColors = remember(activeCoverPalette) {
            activeCoverPalette?.colors?.takeIf { it.size >= 5 }?.let { c ->
                listOf(Color(c[4]), Color(c[1]), Color(c[2]))
            }.orEmpty()
        }
        val transitioning = lyricsTransition.currentState != lyricsTransition.targetState
        val coverLayerVisible = !lyricsMode || !lyricsTransition.currentState
        val lyricsLayerVisible = (lyricsMode || lyricsTransition.currentState) && activeSong != null
        val blockCoverGestures = coverLayerVisible && (lyricsMode || transitioning)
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
        val coverFlight = rememberPlayerCoverFlight(
            transition = lyricsTransition,
            coverBounds = coverBounds,
            headerBounds = targetRect,
            coverCornerPx = with(density) { 10.dp.toPx() },
            lyricsCornerPx = with(density) { 10.dp.toPx() },
        )
        val hideEndpoints = { coverFlight.hidesEndpoints }
        val hideCoverArtwork = {
            hideEndpoints() || sharedCoverFlight?.hidesCovers == true
        }

        val chromeFlight = rememberPlayerChromeFlight(
            transition = lyricsTransition,
            coverBounds = coverChrome,
            headerBounds = headerChrome,
        )
        val hideChrome = { element: PlayerChromeElement ->
            chromeFlight.hidesElement(element)
        }
        val onCoverChromeBounds = { element: PlayerChromeElement, rect: Rect ->
            coverChrome = coverChrome.updated(element, rect)
        }
        val onHeaderChromeBounds = { element: PlayerChromeElement, rect: Rect ->
            headerChrome = headerChrome.updated(element, rect)
        }

        // ---- 大封面页图层：AM++ 竖屏封面版式，保留倒影与一镜到底 ----
        if (coverLayerVisible) {
            val layerModifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = (1f - pageProgress.value).coerceIn(0f, 1f)
                }
            if (activeSong == null) {
                Box(modifier = layerModifier.background(Color(0xFF242529))) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.displayCutout)
                            .padding(horizontal = 24.dp),
                    ) {
                        AmCoverTopBar(
                            onBack = leave,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .fillMaxWidth()
                                .height(AmHeaderHeight),
                        )
                        Text(
                            text = "暂无播放中的歌曲",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.60f),
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                }
            } else {
                val queue = state.queue
                val songIndex = state.currentIndex
                AmPlayerCoverPage(
                    song = activeSong,
                    prevSong = if (songIndex >= 1) queue.getOrNull(songIndex - 1) else null,
                    nextSong = if (songIndex >= 0) queue.getOrNull(songIndex + 1) else null,
                    isPlaying = state.isPlaying,
                    entryProgress = coverEntry.value,
                    customCover = customCover,
                    isFavorite = isFavorite,
                    playMode = state.playMode,
                    speed = state.speed,
                    sleepRemainingSeconds = sleepRemaining,
                    soundEffectOn = soundProfile.enabled,
                    showLyricTranslation = showLyricTranslation,
                    onToggleLyricTranslation = {
                        container.settingsRepository.setShowLyricTranslation(!showLyricTranslation)
                    },
                    positionMs = state.positionMs,
                    durationMs = state.durationMs,
                    chorus = activeChorus,
                    chorusColors = activeChorusColors,
                    threeD = cover3D,
                    coverHidden = hideCoverArtwork,
                    prepareState = prepareStates[activeSong.key],
                    menuExpanded = showMenu,
                    onMenuExpandedChange = { showMenu = it },
                    onBack = leave,
                    onOpenLyrics = { onShowLyricsChange(true) },
                    onToggleFavorite = viewModel::toggleFavorite,
                    onLongPressCover = { showCoverMenu = true },
                    onPrevious = viewModel::previous,
                    onNext = viewModel::next,
                    onDismiss = leave,
                    onSeek = viewModel::seekTo,
                    onTogglePlayPause = viewModel::togglePlayPause,
                    onCyclePlayMode = viewModel::cyclePlayMode,
                    onOpenQueue = onOpenQueue,
                    onShareToFriend = { showShare = true },
                    onOpenLyricMv = onOpenLyricMv,
                    onOpenLyricCard = onOpenLyricCard,
                    onOpenSoundEffect = { showSoundDialog = true },
                    onDownload = { showDownloadDialog = true },
                    onOpenSpeedPicker = { showSpeedDialog = true },
                    onOpenSleepTimer = { showSleepDialog = true },
                    onCoverBounds = { rect -> coverBounds = rect },
                    hideChrome = hideChrome,
                    onChromeBounds = onCoverChromeBounds,
                    modifier = layerModifier,
                )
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
        if (lyricsLayerVisible) {
            AmPlayerLyricsPage(
                song = activeSong,
                customCover = customCover,
                lyricsState = lyricsState,
                songKey = activeSong.key,
                lyricsSnapshot = viewModel::lyricsSnapshotOf,
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                chorus = activeChorus,
                chorusColors = activeChorusColors,
                isPlaying = state.isPlaying,
                isFavorite = isFavorite,
                speed = state.speed,
                sleepRemainingSeconds = sleepRemaining,
                soundEffectOn = soundProfile.enabled,
                showTranslation = showLyricTranslation,
                onToggleTranslation = {
                    container.settingsRepository.setShowLyricTranslation(!showLyricTranslation)
                },
                onSeek = viewModel::seekTo,
                onImportLyrics = { importLauncher.launch(arrayOf("*/*")) },
                onBackToCover = { onShowLyricsChange(false) },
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
                hideHeaderCover = hideEndpoints,
                onHeaderCoverBounds = { rect -> headerCoverRect = rect },
                hideChrome = hideChrome,
                onChromeBounds = onHeaderChromeBounds,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // ---- 一镜到底的封面 + 倒影：始终挂在最上层，转场期间由同一套飞行几何接管 ----
        if (activeSong != null) {
            if (cover3D) {
                PlayerCoverReflectionLayer(
                    flight = coverFlight,
                    song = activeSong,
                    customCover = customCover,
                    gapPx = with(density) { 4.dp.toPx() },
                )
            }
            PlayerCoverFlightLayer(flight = coverFlight) { contentModifier ->
                PlayerCoverFlightArt(
                    song = activeSong,
                    customCover = customCover,
                    flight = coverFlight,
                    modifier = contentModifier,
                )
            }
        }

        // ---- 页面组件与控件的一镜到底：歌名、收藏/更多/队列、进度条、传输键独立飞行 ----
        if (transitioning && activeSong != null) {
            PlayerChromeFlightLayer(
                flight = chromeFlight,
                title = activeSong.title,
                artist = activeSong.artist,
                isPlaying = state.isPlaying,
                isFavorite = isFavorite,
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                chorus = activeChorus,
                songKey = activeSong.key,
                chorusColors = activeChorusColors,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
