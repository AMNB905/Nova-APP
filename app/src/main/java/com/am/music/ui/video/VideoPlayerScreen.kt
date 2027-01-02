package com.am.music.ui.video

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.os.Build
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.am.music.AppContainer
import com.am.music.data.video.Danmaku
import com.am.music.data.video.Episode
import com.am.music.data.video.VodLine
import com.am.music.data.video.isMovieId
import com.am.music.ui.theme.pressScale
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private data class PlacedDanmaku(val d: Danmaku, val lane: Int, val durSec: Float)

private const val DANMAKU_LANES = 12

/** 按时间顺序给每条弹幕分配轨道：同一轨道前一条滑过约半屏后才允许下一条进入。 */
private fun layoutDanmaku(items: List<Danmaku>): List<PlacedDanmaku> {
    val sorted = items.filter { it.time >= 0.0 && it.text.isNotBlank() }.sortedBy { it.time }
    val laneFree = FloatArray(DANMAKU_LANES) { -1f }
    return sorted.map { d ->
        val dur = 7.5f + d.text.length.coerceAtMost(40) * 0.09f
        var lane = -1
        for (i in 0 until DANMAKU_LANES) {
            if (laneFree[i] <= d.time.toFloat()) {
                lane = i
                break
            }
        }
        if (lane < 0) {
            lane = 0
            var minFree = Float.MAX_VALUE
            for (i in 0 until DANMAKU_LANES) {
                if (laneFree[i] < minFree) {
                    minFree = laneFree[i]
                    lane = i
                }
            }
        }
        laneFree[lane] = d.time.toFloat() + dur * 0.55f
        PlacedDanmaku(d, lane, dur)
    }
}

private fun parseDanmakuColor(raw: String): Int {
    val s = raw.trim().trimStart('#')
    if (s.length == 6) {
        val rgb = s.toIntOrNull(16) ?: return AndroidColor.WHITE
        return 0xFF000000.toInt() or rgb
    }
    return AndroidColor.WHITE
}

/**
 * 影视播放页：ExoPlayer 播放 + 弹幕叠加 + 多线路自动切换 + 选集 / 自动下一集。
 *
 * 视频直链由后端 `/ac/api/bangumi/{id}/vod/{ep}` 解混淆后返回；
 * 弹幕来自 `/danmaku`（时间单位秒）。进入页面会先暂停音乐播放。
 */
@Composable
fun VideoPlayerScreen(
    container: AppContainer,
    bangumiId: Int,
    initialEpisode: Int,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val api = container.anichApi
    val context = LocalContext.current
    val exo = remember {
        ExoPlayer.Builder(context.applicationContext).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }
    val keepView = LocalView.current
    var episode by remember(bangumiId, initialEpisode) {
        mutableIntStateOf(initialEpisode.coerceAtLeast(1))
    }
    var reloadTick by remember { mutableIntStateOf(0) }
    var sources by remember { mutableStateOf<List<VodLine>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf(false) }
    var lineIndex by remember { mutableIntStateOf(0) }
    var deadLines by remember { mutableStateOf(setOf<Int>()) }
    var autoTries by remember { mutableIntStateOf(0) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var danmakuItems by remember { mutableStateOf<List<Danmaku>>(emptyList()) }
    var danmakuEnabled by remember { mutableStateOf(true) }
    var episodes by remember { mutableStateOf<List<Episode>>(emptyList()) }
    val placedDanmaku = remember(danmakuItems) { layoutDanmaku(danmakuItems) }

    var isPlaying by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var uiPosMs by remember { mutableLongStateOf(0L) }
    val framePos = remember { mutableLongStateOf(0L) }
    var videoRatio by remember { mutableFloatStateOf(16f / 9f) }
    var controlsVisible by remember { mutableStateOf(true) }
    var fullscreen by remember { mutableStateOf(false) }
    var bufferedMs by remember { mutableLongStateOf(0L) }

    // 观看历史 / 断点续播
    val historyRepo = container.videoHistoryRepository
    var metaTitle by remember { mutableStateOf("") }
    var metaCover by remember { mutableStateOf("") }
    var pendingResumeMs by remember { mutableLongStateOf(0L) }
    var currentResumeKey by remember { mutableIntStateOf(0) }
    var resumeKey by remember { mutableIntStateOf(-1) }
    var preparedKey by remember { mutableIntStateOf(-1) }

    // 进页暂停音乐、亮屏
    LaunchedEffect(Unit) {
        runCatching { container.playbackManager.pauseNow() }
    }
    DisposableEffect(Unit) {
        keepView.keepScreenOn = true
        onDispose {
            keepView.keepScreenOn = false
        }
    }

    // 拉片源 / 弹幕 / 剧集列表 / 详情（标题封面用于观看历史）
    LaunchedEffect(bangumiId, episode, reloadTick) {
        loading = true
        loadError = false
        playbackError = null
        ended = false
        sources = emptyList()
        deadLines = emptySet()
        autoTries = 0
        lineIndex = 0
        durationMs = 0L
        bufferedMs = 0L
        uiPosMs = 0L
        framePos.longValue = 0L
        // 续播点：只读取同一部番同一集的记录；点击悬浮播放器回到上次那集时自动定位
        val resumeRec = historyRepo.records.value.firstOrNull {
            it.bangumiId == bangumiId && it.episode == episode
        }
        pendingResumeMs = resumeRec?.positionMs ?: 0L
        val key = episode * 10000 + (reloadTick % 10000)
        currentResumeKey = key
        resumeKey = -1
        preparedKey = -1
        exo.stop()
        exo.clearMediaItems()
        coroutineScope {
            val v = async { api.vod(bangumiId, episode) }
            val dm = async { api.danmaku(bangumiId, episode) }
            val ep = async { api.episodes(bangumiId) }
            val dt = async { api.detail(bangumiId) }
            val vv = v.await()
            danmakuItems = dm.await()?.items.orEmpty()
            episodes = ep.await().orEmpty()
            dt.await()?.let {
                metaTitle = it.title
                metaCover = it.image
            }
            if (vv.isNullOrEmpty()) {
                loadError = true
            } else {
                sources = vv
            }
        }
        loading = false
    }

    // 片源或线路变化时重新 prepare
    LaunchedEffect(sources, lineIndex, episode, reloadTick) {
        val line = sources.getOrNull(lineIndex) ?: return@LaunchedEffect
        if (line.url.isBlank()) return@LaunchedEffect
        ended = false
        playbackError = null
        exo.setMediaItem(MediaItem.fromUri(line.url))
        exo.prepare()
        exo.playWhenReady = true
        controlsVisible = true
        preparedKey = episode * 10000 + (reloadTick % 10000)
    }

    val onLineError by rememberUpdatedState(newValue = {
        if (sources.isNotEmpty() && lineIndex in sources.indices) {
            val dead = deadLines + lineIndex
            deadLines = dead
            val next = sources.indices.firstOrNull { it > lineIndex && it !in dead }
                ?: sources.indices.firstOrNull { it !in dead }
            if (next != null && autoTries < 4) {
                autoTries += 1
                lineIndex = next
            } else {
                playbackError = "所有线路均无法播放，请稍后重试"
            }
        }
    })

    val onEnded by rememberUpdatedState(newValue = {
        val nextEp = episodes.filter { it.sort > episode }.minByOrNull { it.sort }
        if (nextEp != null) {
            episode = nextEp.sort
        } else {
            ended = true
            controlsVisible = true
        }
    })

    // 把当前进度写入观看历史：片尾 2.5 秒内视为看完，记满进度（下次重看从 0 开始）
    val saveProgressNow: () -> Unit = {
        val dur = if (durationMs > 0L) {
            durationMs
        } else {
            val d = runCatching { exo.duration }.getOrDefault(C.TIME_UNSET)
            if (d == C.TIME_UNSET || d < 0) 0L else d
        }
        val pos = runCatching { exo.currentPosition }.getOrDefault(0L).coerceAtLeast(0L)
        if (dur > 0L && bangumiId > 0 && episode > 0) {
            val epTitle = episodes.firstOrNull { it.sort == episode }?.title?.trim().orEmpty()
                .ifBlank { if (isMovieId(bangumiId)) "正片" else "" }
            historyRepo.saveProgress(
                bangumiId = bangumiId,
                title = metaTitle.ifBlank { if (isMovieId(bangumiId)) "影片 $bangumiId" else "番剧 $bangumiId" },
                cover = metaCover,
                episode = episode,
                episodeTitle = epTitle,
                positionMs = if (pos >= dur - 2500L) dur else pos,
                durationMs = dur,
            )
        }
    }
    val saveLatest by rememberUpdatedState(saveProgressNow)

    DisposableEffect(exo) {
        onDispose {
            runCatching { saveLatest() }
            exo.release()
        }
    }

    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) ended = false
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_ENDED) onEnded()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoRatio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                onLineError()
            }
        }
        exo.addListener(listener)
        onDispose { exo.removeListener(listener) }
    }

    // 帧循环：弹幕位置跟着播放器走（只读状态的 draw 阶段，不触发整页重组）
    LaunchedEffect(exo) {
        while (isActive) {
            withFrameNanos { }
            framePos.longValue = runCatching { exo.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
        }
    }
    // 低频刷新进度条与时间文字 + 应用续播点
    LaunchedEffect(exo) {
        while (isActive) {
            runCatching {
                uiPosMs = exo.currentPosition.coerceAtLeast(0L)
                val d = exo.duration
                durationMs = if (d == C.TIME_UNSET || d < 0) 0L else d
                val b = exo.bufferedPosition
                bufferedMs = if (d == C.TIME_UNSET || d < 0) 0L else b.coerceIn(0L, d)
            }
            if (preparedKey == currentResumeKey && resumeKey != currentResumeKey && durationMs > 0L) {
                val target = pendingResumeMs
                resumeKey = currentResumeKey
                pendingResumeMs = 0L
                // 离结尾不足 3 秒或已超过 97% 视为看完，从头播放
                if (target > 0L && target < durationMs * 0.97 && durationMs - target > 3000L) {
                    val safe = target.coerceIn(0L, durationMs)
                    runCatching { exo.seekTo(safe) }
                    uiPosMs = safe
                    framePos.longValue = safe
                }
            }
            delay(250)
        }
    }
    // 播放期间每 1.5 秒记录一次观看进度（暂停/缓冲时也记，确保退出前不丢）
    LaunchedEffect(bangumiId, episode) {
        while (isActive) {
            delay(1500)
            if (!loading && !loadError && durationMs > 0L && metaTitle.isNotBlank()) {
                runCatching { saveLatest() }
            }
        }
    }
    // 播放中 3.5 秒自动收起控件
    LaunchedEffect(controlsVisible, isPlaying) {
        if (controlsVisible && isPlaying) {
            delay(3500)
            controlsVisible = false
        }
    }

    // 全屏：直接在当前 Activity 窗口内横屏 + 真沉浸（不另开 Dialog 窗口，否则系统栏会留在独立窗口上）
    val activity = remember(context) { context.findActivity() }
    val configuration = LocalConfiguration.current
    DisposableEffect(fullscreen) {
        val act = activity
        val window = act?.window
        val supportsCutout = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        val oldCutout = if (supportsCutout && window != null) {
            window.attributes.layoutInDisplayCutoutMode
        } else {
            -1
        }
        val applyCutout: (Int) -> Unit = { mode ->
            if (supportsCutout && window != null && mode >= 0) {
                val attrs = window.attributes
                attrs.layoutInDisplayCutoutMode = mode
                window.attributes = attrs
            }
        }
        if (fullscreen) {
            act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            applyCutout(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES)
        } else {
            act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            applyCutout(oldCutout)
        }
        onDispose {
            if (fullscreen) {
                act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                applyCutout(oldCutout)
            }
        }
    }
    // 旋转/切换全屏时都重新藏一次系统栏（含横屏时两侧的导航栏），保持全屏沉浸
    LaunchedEffect(fullscreen, configuration.orientation, configuration.screenWidthDp) {
        val win = activity?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(win, win.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (fullscreen) {
            controller.hide(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    BackHandler(enabled = fullscreen) { fullscreen = false }

    val currentEpisode = episodes.firstOrNull { it.sort == episode }
    val movie = isMovieId(bangumiId)
    val episodeTitle = if (movie) {
        currentEpisode?.title?.trim().orEmpty().ifEmpty { "正片" }
    } else {
        buildString {
            append("第 $episode 集")
            val t = currentEpisode?.title?.trim().orEmpty()
            if (t.isNotEmpty() && t != "第${episode}集" && t != "第 $episode 集") {
                append(" · ")
                append(t)
            }
        }
    }

    val togglePlay: () -> Unit = {
        when {
            ended -> {
                ended = false
                exo.seekTo(0L)
                exo.play()
            }
            isPlaying -> exo.pause()
            else -> exo.play()
        }
        controlsVisible = true
    }

    val retryPlayback: () -> Unit = { reloadTick++ }

    @Composable
    fun Stage(modifier: Modifier, fullscreenStage: Boolean) {
        val showControls = controlsVisible || !isPlaying || buffering || ended ||
            playbackError != null || loading || loadError
        Box(
            modifier = modifier
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTapGestures { controlsVisible = !controlsVisible }
                },
        ) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                val screenRatio = if (maxHeight.value > 0f) maxWidth / maxHeight else 16f / 9f
                val childModifier = if (videoRatio >= screenRatio) {
                    Modifier.fillMaxWidth().aspectRatio(videoRatio)
                } else {
                    Modifier.fillMaxHeight().aspectRatio(videoRatio)
                }
                if (!loadError) {
                    AndroidView(
                        factory = { SurfaceView(it) },
                        update = { view -> exo.setVideoSurfaceView(view) },
                        modifier = childModifier,
                    )
                }
            }

            DanmakuOverlay(
                placed = placedDanmaku,
                positionMs = framePos,
                enabled = danmakuEnabled && !loading && !loadError && playbackError == null,
                modifier = Modifier.fillMaxSize(),
            )

            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center).size(28.dp),
                    strokeWidth = 2.dp,
                    color = Color.White,
                )
            } else if (loadError) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "暂无可用片源，请稍后重试",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                    )
                    VideoChip(text = "重试", onClick = retryPlayback)
                }
            }

            AnimatedVisibility(
                visible = showControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.46f),
                                0.28f to Color.Transparent,
                                0.68f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.68f),
                            ),
                        )
                        .windowInsetsPadding(WindowInsets.displayCutout),
                ) {
                    // 顶部：返回（全屏时为退出全屏）+ 标题
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .padding(start = 6.dp, end = 12.dp, top = if (fullscreenStage) 8.dp else 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.IconButton(
                            onClick = { if (fullscreenStage) fullscreen = false else onBack() },
                        ) {
                            Icon(
                                imageVector = if (fullscreenStage) {
                                    Icons.Default.FullscreenExit
                                } else {
                                    Icons.AutoMirrored.Filled.ArrowBack
                                },
                                contentDescription = if (fullscreenStage) "退出全屏" else "返回",
                                tint = Color.White,
                            )
                        }
                        Text(
                            text = episodeTitle,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    // 中间：播放 / 暂停 / 重播 / 缓冲
                    if (!loading && !loadError) {
                        if (buffering && playbackError == null) {
                            CircularProgressIndicator(
                                modifier = Modifier.align(Alignment.Center).size(30.dp),
                                strokeWidth = 2.dp,
                                color = Color.White,
                            )
                        } else if (playbackError == null) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(60.dp)
                                    .pressScale(0.92f)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.36f))
                                    .border(0.6.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                                    .clickable(onClick = togglePlay),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = when {
                                        ended -> Icons.Default.Replay
                                        isPlaying -> Icons.Default.Pause
                                        else -> Icons.Default.PlayArrow
                                    },
                                    contentDescription = if (isPlaying) "暂停" else "播放",
                                    tint = Color.White,
                                    modifier = Modifier.size(34.dp),
                                )
                            }
                        }
                    }

                    if (playbackError != null) {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = playbackError.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White,
                            )
                            VideoChip(text = "重试", onClick = retryPlayback)
                        }
                    }

                    // 底部：进度条 + 时间 + 全屏
                    if (!loading && !loadError) {
                        PlayerProgressBar(
                            positionMs = uiPosMs,
                            bufferedMs = bufferedMs,
                            durationMs = durationMs,
                            fullscreen = fullscreenStage,
                            onSeek = { ms ->
                                exo.seekTo(ms.coerceAtLeast(0L))
                                uiPosMs = ms.coerceAtLeast(0L)
                                framePos.longValue = ms.coerceAtLeast(0L)
                                controlsVisible = true
                                runCatching { saveLatest() }
                            },
                            onToggleFullscreen = { fullscreen = !fullscreenStage },
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (fullscreen) Color.Black else MaterialTheme.colorScheme.background),
    ) {
        if (fullscreen) {
            Stage(modifier = Modifier.fillMaxSize(), fullscreenStage = true)
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                Stage(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = com.am.music.ui.components.statusBarTopPadding())
                        .aspectRatio(16f / 9f),
                    fullscreenStage = false,
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(top = 16.dp),
                ) {
                Text(
                    text = episodeTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )

                // 线路
                if (sources.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "线路",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        sources.forEachIndexed { i, line ->
                            val dead = i in deadLines
                            VideoChip(
                                text = line.caption.ifBlank { "线路 ${i + 1}" },
                                selected = i == lineIndex && !dead,
                                enabled = !dead,
                                onClick = if (dead) null else {
                                    { lineIndex = i; autoTries = 0; controlsVisible = true }
                                },
                            )
                        }
                    }
                }

                // 弹幕开关 + 重新加载（电影没有弹幕，只保留重载）
                Row(
                    modifier = Modifier.padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!movie) {
                        VideoChip(
                            text = if (danmakuEnabled) {
                                "弹幕 开（${danmakuItems.size}）"
                            } else {
                                "弹幕 关（${danmakuItems.size}）"
                            },
                            selected = danmakuEnabled,
                            onClick = { danmakuEnabled = !danmakuEnabled },
                        )
                    }
                    VideoChip(text = "重新加载", onClick = retryPlayback)
                }

                // 选集
                if (episodes.isNotEmpty()) {
                    Text(
                        text = "选集",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 6.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        episodes.forEach { ep ->
                            val label = if (movie) {
                                ep.title.trim().ifEmpty { "正片" }
                            } else {
                                buildString {
                                    append("第 ${ep.sort} 集")
                                    val t = ep.title.trim()
                                    if (t.isNotEmpty() && t != "第${ep.sort}集" && t != "第 ${ep.sort} 集") {
                                        append(" ")
                                        append(if (t.length > 8) t.take(8) + "…" else t)
                                    }
                                }
                            }
                            VideoChip(
                                text = label,
                                selected = ep.sort == episode,
                                onClick = {
                                    if (ep.sort != episode) episode = ep.sort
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

@Composable
private fun PlayerProgressBar(
    positionMs: Long,
    bufferedMs: Long,
    durationMs: Long,
    fullscreen: Boolean,
    onSeek: (Long) -> Unit,
    onToggleFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val safeDuration = durationMs.coerceAtLeast(1L).toFloat()
    val shownFraction = if (dragging) {
        dragFraction
    } else {
        (positionMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    }
    val shownPosition = (shownFraction * safeDuration).toLong()
    val bufferedFraction = (bufferedMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    Column(modifier = modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, bottom = 4.dp)) {
        IosSeekBar(
            fraction = shownFraction,
            bufferedFraction = bufferedFraction,
            dragging = dragging,
            onDragStart = { f ->
                dragFraction = f
                dragging = true
            },
            onDrag = { f -> dragFraction = f },
            onDragEnd = { f ->
                dragFraction = f
                dragging = false
                onSeek((f * safeDuration).toLong())
            },
            onDragCancel = { dragging = false },
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${formatClock(shownPosition)} / ${formatClock(durationMs)}",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = "tnum",
                ),
                color = Color.White,
                modifier = Modifier.weight(1f),
            )
            androidx.compose.material3.IconButton(onClick = onToggleFullscreen) {
                Icon(
                    imageVector = if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                    contentDescription = if (fullscreen) "退出全屏" else "全屏",
                    tint = Color.White,
                )
            }
        }
    }
}

/**
 * iOS 原生风格进度条：
 * 4dp 圆角细轨（按下时涨到 6dp）、已播纯白 / 缓冲半透明 / 未播更淡，
 * 白色圆形滑块按下放大并带轻微投影；按下即 1:1 跟手，松手才 seek。
 */
@Composable
private fun IosSeekBar(
    fraction: Float,
    bufferedFraction: Float,
    dragging: Boolean,
    onDragStart: (Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    onDragCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val press by animateFloatAsState(
        targetValue = if (dragging) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.82f,
            stiffness = 600f,
            visibilityThreshold = 0.001f,
        ),
        label = "iosSeekPress",
    )
    val startLatest by rememberUpdatedState(onDragStart)
    val moveLatest by rememberUpdatedState(onDrag)
    val endLatest by rememberUpdatedState(onDragEnd)
    val cancelLatest by rememberUpdatedState(onDragCancel)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(30.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val inset = 7.dp.toPx()
                    val usable = (size.width.toFloat() - inset * 2f).coerceAtLeast(1f)
                    fun fractionAt(x: Float): Float = ((x - inset) / usable).coerceIn(0f, 1f)
                    down.consume()
                    var f = fractionAt(down.position.x)
                    startLatest(f)
                    var completed = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                f = fractionAt(change.position.x)
                                change.consume()
                                completed = true
                                break
                            }
                            change.consume()
                            f = fractionAt(change.position.x)
                            moveLatest(f)
                        }
                    } finally {
                        if (completed) endLatest(f) else cancelLatest()
                    }
                }
            },
    ) {
        val inset = 7.dp.toPx()
        val usable = (size.width - inset * 2f).coerceAtLeast(0f)
        val cy = size.height / 2f
        val trackH = 4.dp.toPx() + 2.dp.toPx() * press
        val corner = CornerRadius(trackH / 2f, trackH / 2f)
        val frac = fraction.coerceIn(0f, 1f)
        val buffered = bufferedFraction.coerceIn(0f, 1f)

        drawRoundRect(
            color = Color.White.copy(alpha = 0.24f),
            topLeft = Offset(inset, cy - trackH / 2f),
            size = Size(usable, trackH),
            cornerRadius = corner,
        )
        if (buffered > 0f) {
            drawRoundRect(
                color = Color.White.copy(alpha = 0.42f),
                topLeft = Offset(inset, cy - trackH / 2f),
                size = Size(usable * buffered, trackH),
                cornerRadius = corner,
            )
        }
        if (frac > 0f) {
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(inset, cy - trackH / 2f),
                size = Size(usable * frac, trackH),
                cornerRadius = corner,
            )
        }
        val cx = inset + usable * frac
        val thumbR = 6.dp.toPx() + 2.dp.toPx() * press
        drawCircle(
            color = Color.Black.copy(alpha = 0.22f),
            radius = thumbR * 1.35f,
            center = Offset(cx, cy + 0.5.dp.toPx()),
        )
        drawCircle(
            color = Color.White,
            radius = thumbR,
            center = Offset(cx, cy),
        )
    }
}

@Composable
private fun DanmakuOverlay(
    placed: List<PlacedDanmaku>,
    positionMs: State<Long>,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    if (placed.isEmpty() || !enabled) return
    val density = LocalDensity.current
    val textSizePx = with(density) { 13.sp.toPx() }
    val rowHeightPx = with(density) { 26.dp.toPx() }
    val topInsetPx = with(density) { 6.dp.toPx() }
    val paint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            setShadowLayer(3f, 0f, 1f, AndroidColor.BLACK)
        }
    }
    Canvas(modifier = modifier) {
        val posSec = positionMs.value / 1000f
        if (posSec <= 0f) return@Canvas
        val width = size.width
        if (width <= 0f || size.height <= 0f) return@Canvas
        val rows = (size.height / rowHeightPx).toInt().coerceAtLeast(1)
        paint.textSize = textSizePx
        for (p in placed) {
            val start = p.d.time.toFloat()
            val elapsed = posSec - start
            if (elapsed < 0f || elapsed > p.durSec) continue
            val progress = elapsed / p.durSec
            val textWidth = paint.measureText(p.d.text)
            val x = width - progress * (width + textWidth)
            val y = topInsetPx + (p.lane % rows) * rowHeightPx + textSizePx
            paint.color = parseDanmakuColor(p.d.color)
            drawContext.canvas.nativeCanvas.drawText(p.d.text, x, y, paint)
        }
    }
}

private fun Context.findActivity(): Activity? {
    var ctx: Context = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
