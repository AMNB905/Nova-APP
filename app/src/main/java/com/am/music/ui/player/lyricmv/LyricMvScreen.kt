package com.am.music.ui.player.lyricmv

import android.content.Context
import android.content.pm.ActivityInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.model.Song
import com.am.music.ui.components.DialogImmersive
import com.am.music.ui.components.hideSystemBars
import com.am.music.ui.components.rememberCustomCover
import com.am.music.ui.player.LyricsUiState
import com.am.music.ui.player.PlayerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private data class MvClockAnchor(
    val positionMs: Long,
    val playing: Boolean,
    val speed: Float,
    val atMs: Long,
)

private fun friendlyMvError(error: Throwable): String =
    error.message?.trim()?.takeIf { it.isNotEmpty() } ?: "网络异常，请稍后重试"

/**
 * 歌词 MV：入口在播放页「更多」菜单。
 *
 * 渲染内核是原版 Folia visualizer-web 产物（React / PixiJS / three.js / WebGL），
 * 不是 Canvas 近似重写。原生只负责：
 * - 从云端读取模式清单，按需下载并校验「基础运行时 + 当前模式」分包到私有目录；
 * - 用虚拟域拦截把本地分包交给 WebView，APK 不内置任何页面/效果脚本/资源；
 * - 按参考项目协议推送 config / clock / audio，并保留 Nova 的横屏全屏和原生悬浮栏。
 */
@Composable
internal fun LyricMvScreen(
    song: Song,
    container: AppContainer,
    lyricsState: LyricsUiState,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val playback by container.playbackManager.state.collectAsStateWithLifecycle()
    val currentSong = playback.currentSong ?: song

    // 与参考项目对齐：进入歌词 MV 锁传感器横屏，退出还原进入前的方向。
    val activity = remember(context) { context.findActivity() }
    DisposableEffect(activity) {
        val prev = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            activity?.requestedOrientation = prev ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    DialogImmersive()
    val windowView = LocalView.current
    val configuration = LocalConfiguration.current
    // 进入歌词 MV 会切到横屏，系统导航栏（横屏时贴在屏幕侧边）会在旋转后重新出现；
    // 这里在方向/尺寸变化时重新隐藏系统栏，保证始终铺满全屏。
    LaunchedEffect(
        configuration.orientation,
        configuration.screenWidthDp,
        configuration.screenHeightDp,
    ) {
        hideSystemBars(windowView)
    }

    val prefs = remember(context) { context.getSharedPreferences(MV_PREFS, Context.MODE_PRIVATE) }
    val packManager = remember(appContext) { LyricMvPackManager(appContext) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val scope = rememberCoroutineScope()

    var activeMode by remember {
        mutableStateOf(
            canonicalEffectId(prefs.getString(MV_PREF_EFFECT, LYRIC_MV_DEFAULT_MODE))
                .ifBlank { LYRIC_MV_DEFAULT_MODE },
        )
    }
    var manifest by remember { mutableStateOf<MvManifest?>(null) }
    var manifestOffline by remember { mutableStateOf(false) }
    var previewPaths by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var installed by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var runtime by remember { mutableStateOf<Map<String, MvRuntimeState>>(emptyMap()) }
    var activePageReady by remember { mutableStateOf(false) }
    var bootstrapError by remember { mutableStateOf<String?>(null) }
    var bootstrapLabel by remember { mutableStateOf("正在读取云端效果清单…") }
    var bootstrapProgress by remember { mutableStateOf<Float?>(null) }
    var initToken by remember { mutableIntStateOf(0) }
    var webGeneration by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeKey by remember { mutableIntStateOf(0) }
    var libraryOpen by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(false) }
    var controlsArmedAfter by remember { mutableLongStateOf(0L) }
    var clearConfirm by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("all") }
    var lastErrorMsg by remember { mutableStateOf("") }
    var lastErrorAt by remember { mutableLongStateOf(0L) }
    var activeDownloadJob by remember { mutableStateOf<Job?>(null) }
    var downloadSeq by remember { mutableIntStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(activePageReady, resumed) {
        if (activePageReady && resumed) hideSystemBars(windowView)
    }

    fun pushNotice(message: String) {
        val now = SystemClock.uptimeMillis()
        if (message == lastErrorMsg && now - lastErrorAt < 1200L) return
        lastErrorMsg = message
        lastErrorAt = now
        notice = message
        noticeKey += 1
    }

    // 1) 读取云端清单（离线回退上次缓存），同步版本，再按需下载基础运行时 + 当前模式分包。
    LaunchedEffect(initToken) {
        bootstrapError = null
        activePageReady = false
        bootstrapProgress = null
        bootstrapLabel = "正在读取云端效果清单…"
        val loaded = withContext(Dispatchers.IO) {
            runCatching { packManager.loadManifest() }.getOrNull()
        }
        if (loaded == null) {
            bootstrapError = "无法连接歌词 MV 资源服务，请检查网络后重试"
            return@LaunchedEffect
        }
        val m = loaded.manifest
        manifestOffline = loaded.fromCache
        withContext(Dispatchers.IO) { packManager.syncRevision(m) }
        val existingPreviews = withContext(Dispatchers.IO) { packManager.existingPreviewPaths(m) }
        manifest = m
        previewPaths = existingPreviews
        installed = withContext(Dispatchers.IO) { packManager.installedState(m) }

        val targetMode = if (m.mode(activeMode) != null) {
            activeMode
        } else {
            val fallback = if (m.mode(LYRIC_MV_DEFAULT_MODE) != null) LYRIC_MV_DEFAULT_MODE else m.modes.first().id
            activeMode = fallback
            prefs.edit().putString(MV_PREF_EFFECT, fallback).apply()
            fallback
        }
        val spec = m.mode(targetMode) ?: run {
            bootstrapError = "效果清单缺少可用模式"
            return@LaunchedEffect
        }

        if (!m.isBaseInstalled(installed)) {
            bootstrapLabel = "正在下载歌词 MV 基础运行时…"
            bootstrapProgress = 0f
            runtime = runtime + ("base" to MvRuntimeState("downloading", 0f))
            try {
                withContext(Dispatchers.IO) {
                    packManager.ensureBase(m) { progress ->
                        mainHandler.post {
                            bootstrapProgress = progress
                            runtime = runtime + ("base" to MvRuntimeState("downloading", progress))
                        }
                    }
                }
            } catch (e: Exception) {
                runtime = runtime - "base"
                bootstrapProgress = null
                bootstrapError = "基础运行时下载失败：${friendlyMvError(e)}"
                return@LaunchedEffect
            }
            installed = withContext(Dispatchers.IO) { packManager.installedState(m) }
            runtime = runtime - "base"
        }

        if (!m.isModeInstalled(targetMode, installed)) {
            bootstrapLabel = "正在下载「${spec.labelZh}」效果…"
            bootstrapProgress = 0f
            runtime = runtime + (targetMode to MvRuntimeState("downloading", 0f))
            try {
                withContext(Dispatchers.IO) {
                    packManager.ensureMode(m, spec) { progress ->
                        mainHandler.post {
                            if (activeMode == targetMode) bootstrapProgress = progress
                            runtime = runtime + (targetMode to MvRuntimeState("downloading", progress))
                        }
                    }
                }
            } catch (e: Exception) {
                val message = friendlyMvError(e)
                runtime = runtime + (targetMode to MvRuntimeState("error", error = "下载失败：$message"))
                bootstrapProgress = null
                bootstrapError = "「${spec.labelZh}」下载失败：$message"
                return@LaunchedEffect
            }
            installed = withContext(Dispatchers.IO) { packManager.installedState(m) }
            runtime = runtime - targetMode
        } else {
            runtime = runtime - targetMode
        }
        bootstrapProgress = null
        bootstrapLabel = "正在挂载「${spec.labelZh}」视觉器…"
    }

    // 1.5) 效果库预览图：已有本地文件立即复用，缺失的在后台补齐并落盘；下次进入不再网络加载。
    LaunchedEffect(manifest) {
        val m = manifest ?: return@LaunchedEffect
        val missing = m.modes.filter { spec ->
            spec.previewUrl.isNotBlank() && previewPaths[spec.id].isNullOrBlank()
        }
        if (missing.isEmpty()) return@LaunchedEffect
        coroutineScope {
            val gate = Semaphore(4)
            missing.forEach { spec ->
                launch(Dispatchers.IO) {
                    gate.withPermit {
                        val file = runCatching { packManager.ensurePreview(spec) }.getOrNull()
                            ?: return@withPermit
                        withContext(Dispatchers.Main) {
                            if (manifest?.revision == m.revision) {
                                previewPaths = previewPaths + (spec.id to file.absolutePath)
                            }
                        }
                    }
                }
            }
        }
    }

    // 2) 页面加载超时兜底。
    val packsInstalled = manifest?.let { m ->
        m.isBaseInstalled(installed) && m.isModeInstalled(activeMode, installed)
    } == true
    LaunchedEffect(packsInstalled, activePageReady, activeMode, webGeneration, initToken) {
        if (packsInstalled && !activePageReady) {
            delay(20_000L)
            if (!activePageReady) {
                bootstrapError = "歌词 MV 加载超时，请检查网络后重试"
            }
        }
    }

    fun selectMode(id: String) {
        val m = manifest ?: return
        val spec = m.mode(id) ?: return
        if (id == activeMode) {
            libraryOpen = false
            controlsVisible = false
            return
        }
        activeDownloadJob?.cancel()
        downloadSeq += 1
        val seq = downloadSeq
        activeMode = id
        prefs.edit().putString(MV_PREF_EFFECT, id).apply()
        activePageReady = false
        controlsVisible = false
        bootstrapError = null
        libraryOpen = false
        runtime = runtime - id
        if (m.isModeInstalled(id, installed)) {
            bootstrapLabel = "正在挂载「${spec.labelZh}」视觉器…"
            bootstrapProgress = null
            webGeneration += 1
            return
        }
        bootstrapLabel = "正在下载「${spec.labelZh}」效果…"
        bootstrapProgress = 0f
        runtime = runtime + (id to MvRuntimeState("downloading", 0f))
        activeDownloadJob = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    packManager.ensureMode(m, spec) { progress ->
                        mainHandler.post {
                            if (seq == downloadSeq && activeMode == id) {
                                bootstrapProgress = progress
                                runtime = runtime + (id to MvRuntimeState("downloading", progress))
                            }
                        }
                    }
                }
                installed = withContext(Dispatchers.IO) { packManager.installedState(m) }
                if (seq == downloadSeq && activeMode == id) {
                    runtime = runtime - id
                    bootstrapProgress = null
                    bootstrapLabel = "正在挂载「${spec.labelZh}」视觉器…"
                    webGeneration += 1
                }
            } catch (e: Exception) {
                if (seq == downloadSeq && activeMode == id) {
                    val message = friendlyMvError(e)
                    runtime = runtime + (id to MvRuntimeState("error", error = "下载失败：$message"))
                    bootstrapProgress = null
                    bootstrapError = "「${spec.labelZh}」下载失败：$message"
                }
            }
        }
    }

    fun downloadModeInBackground(id: String) {
        val m = manifest ?: return
        val spec = m.mode(id) ?: return
        if (m.isModeInstalled(id, installed) || runtime[id]?.status == "downloading") return
        runtime = runtime + (id to MvRuntimeState("downloading", 0f))
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    packManager.ensureMode(m, spec) { progress ->
                        mainHandler.post {
                            runtime = runtime + (id to MvRuntimeState("downloading", progress))
                        }
                    }
                }
                installed = withContext(Dispatchers.IO) { packManager.installedState(m) }
                runtime = runtime - id
            } catch (e: Exception) {
                runtime = runtime + (id to MvRuntimeState("error", error = "下载失败：${friendlyMvError(e)}"))
            }
        }
    }

    fun removeMode(id: String) {
        val m = manifest ?: return
        if (id == activeMode) return
        scope.launch {
            withContext(Dispatchers.IO) { packManager.removeMode(m, id) }
            installed = withContext(Dispatchers.IO) { packManager.installedState(m) }
            runtime = runtime - id
        }
    }

    fun clearCache() {
        clearConfirm = false
        activeDownloadJob?.cancel()
        downloadSeq += 1
        scope.launch {
            withContext(Dispatchers.IO) { packManager.clearAll() }
            installed = emptyMap()
            runtime = emptyMap()
            activePageReady = false
            bootstrapError = null
            bootstrapProgress = null
            initToken += 1
        }
    }

    fun retryCurrent() {
        bootstrapError = null
        val m = manifest
        if (m != null && m.isModeInstalled(activeMode, installed)) {
            activePageReady = false
            bootstrapLabel = "正在重新加载「${m.mode(activeMode)?.labelZh ?: effectLabelFallback(activeMode)}」…"
            webGeneration += 1
        } else {
            initToken += 1
        }
    }

    LaunchedEffect(noticeKey) {
        val mine = noticeKey
        if (notice != null) {
            delay(4200L)
            if (noticeKey == mine) notice = null
        }
    }

    // 沉浸式控制：进入画面时完全隐藏；切走或重新挂载时复位；显示后数秒自动收起。
    // 画面 ready 后短暂屏蔽点击，避免进入页面/旋转时的残留触摸把控制层或效果库弹出来。
    LaunchedEffect(activePageReady, activeMode, webGeneration) {
        libraryOpen = false
        if (!activePageReady) {
            controlsVisible = false
            controlsArmedAfter = Long.MAX_VALUE
        } else {
            controlsArmedAfter = SystemClock.uptimeMillis() + 450L
        }
    }
    LaunchedEffect(controlsVisible, libraryOpen) {
        if (controlsVisible && !libraryOpen) {
            delay(3500L)
            if (!libraryOpen) controlsVisible = false
        }
    }

    // 3) 当前歌曲封面：写入本地虚拟域（不放 config 里的大 data URL），由 Web 端同源加载。
    val customCover = rememberCustomCover(currentSong.key)
    var coverUrl by remember(currentSong.key) { mutableStateOf<String?>(null) }
    LaunchedEffect(currentSong.key, currentSong.artworkUri?.toString(), customCover?.path) {
        coverUrl = null
        val bytes = withContext(Dispatchers.IO) {
            loadCoverBytes(context, container, currentSong.artworkUri, customCover?.path)
        }
        if (bytes != null) {
            coverUrl = withContext(Dispatchers.IO) { packManager.cacheCover(bytes) }
        }
    }

    val lyricLines = (lyricsState as? LyricsUiState.Ready)?.lines.orEmpty()
    val hasLyrics = lyricsState is LyricsUiState.Ready && lyricLines.isNotEmpty()
    val configJson = remember(
        currentSong.key,
        currentSong.title,
        currentSong.artist,
        currentSong.album,
        playback.durationMs,
        lyricLines,
        coverUrl,
        activeMode,
    ) {
        buildFoliaConfigJson(
            song = currentSong,
            lines = lyricLines,
            durationMs = playback.durationMs,
            coverDataUrl = coverUrl,
            modeId = activeMode,
        )
    }
    val resolvedDurationSec = remember(lyricLines, playback.durationMs) {
        if (playback.durationMs > 0L) {
            playback.durationMs / 1000.0
        } else {
            val last = lyricLines.lastOrNull()?.timeMs?.div(1000.0) ?: 0.0
            if (last > 0.0) last + 8.0 else 0.0
        }
    }

    val effectBuild = remember(manifest, installed, activeMode, activePageReady, runtime, previewPaths) {
        buildMvEffectBuild(
            manifest = manifest,
            installed = installed,
            activeId = activeMode,
            activePageReady = activePageReady,
            runtime = runtime,
            previewPaths = previewPaths,
        )
    }
    val ui = remember(effectBuild, manifest, manifestOffline, activeMode) {
        LyricMvUiState(
            ready = manifest != null,
            activeId = activeMode,
            manifestVersion = manifest?.version.orEmpty(),
            effects = effectBuild.effects,
            cachedCount = effectBuild.cachedCount,
            cachedBytes = effectBuild.cachedBytes,
            offlineMirror = manifestOffline,
            persistent = true,
        )
    }
    val canOpenLibrary = manifest != null && packsInstalled
    val tapInteraction = remember { MutableInteractionSource() }

    BackHandler(enabled = true) {
        when {
            libraryOpen -> libraryOpen = false
            controlsVisible -> controlsVisible = false
            else -> onDismiss()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MvCanvas),
    ) {
        if (packsInstalled && manifest != null) {
            key(activeMode, webGeneration) {
                FoliaVisualizerStage(
                    context = context,
                    packManager = packManager,
                    configJson = configJson,
                    songKey = currentSong.key,
                    positionMs = playback.positionMs.coerceAtLeast(0L),
                    isPlaying = playback.isPlaying,
                    playbackSpeed = playback.speed.takeIf { it > 0f } ?: 1f,
                    durationSec = resolvedDurationSec,
                    resumed = resumed,
                    onReady = {
                        activePageReady = true
                        bootstrapError = null
                    },
                    onPageError = { message ->
                        activePageReady = false
                        bootstrapError = message
                    },
                    onBridgeError = { message -> pushNotice(message) },
                )
            }
        }

        // 沉浸式：默认只有画面，不画顶栏/底栏/进度条/当前效果。
        // 透明点击层覆盖全屏，单击画面才显示退出与切换效果按钮；再点空白处收起。
        if (activePageReady) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(interactionSource = tapInteraction, indication = null) {
                        if (!libraryOpen && SystemClock.uptimeMillis() >= controlsArmedAfter) {
                            controlsVisible = !controlsVisible
                        }
                    },
            )
        }

        if (!activePageReady && bootstrapError == null) {
            MvLoadingOverlay(
                label = bootstrapLabel,
                progress = bootstrapProgress,
            )
        }

        if (activePageReady && !hasLyrics) {
            MvNoLyricsHint(
                lyricsState = lyricsState,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        if (activePageReady && controlsVisible && !libraryOpen) {
            MvImmersiveControls(
                modifier = Modifier.fillMaxSize(),
                canOpenLibrary = canOpenLibrary,
                onBack = onDismiss,
                onOpenLibrary = {
                    if (canOpenLibrary) {
                        controlsVisible = true
                        libraryOpen = true
                    }
                },
            )
        }

        notice?.let { MvNoticeBar(message = it, modifier = Modifier.align(Alignment.BottomCenter)) }

        if (bootstrapError != null && !activePageReady) {
            MvBootstrapErrorOverlay(
                message = bootstrapError.orEmpty(),
                onRetry = { retryCurrent() },
                onDismiss = onDismiss,
            )
        }

        if (libraryOpen) {
            MvLibrarySheet(
                ui = ui,
                filter = filter,
                onFilterChange = { filter = it },
                onSelect = { id -> selectMode(id) },
                onDownload = { id -> downloadModeInBackground(id) },
                onRemove = { id -> removeMode(id) },
                onClearCache = { clearConfirm = true },
                onClose = { libraryOpen = false },
            )
        }

        if (clearConfirm) {
            MvClearCacheDialog(
                onConfirm = { clearCache() },
                onDismiss = { clearConfirm = false },
            )
        }
    }
}

/**
 * 原版 Folia Web 视觉器宿主：创建 WebView、加载本地虚拟域、通过 coomi-bridge 推送三条通道。
 * 生命周期与参考项目 FoliaWebVisualizerHost 对齐：组合后 load，退出时 release。
 */
@Composable
private fun FoliaVisualizerStage(
    context: Context,
    packManager: LyricMvPackManager,
    configJson: String,
    songKey: String,
    positionMs: Long,
    isPlaying: Boolean,
    playbackSpeed: Float,
    durationSec: Double,
    resumed: Boolean,
    onReady: () -> Unit,
    onPageError: (String) -> Unit,
    onBridgeError: (String) -> Unit,
) {
    val controller = remember { LyricMvWebController() }
    val webView = remember {
        createLyricMvWebView(context, controller, packManager) { message -> onPageError(message) }
    }
    var pageReady by remember { mutableStateOf(false) }
    val latestConfig = rememberUpdatedState(configJson)
    val latestOnReady = rememberUpdatedState(onReady)
    val latestOnBridgeError = rememberUpdatedState(onBridgeError)

    SideEffect {
        controller.onReady = {
            if (!pageReady) pageReady = true
            latestOnReady.value()
        }
        controller.onError = { message -> latestOnBridgeError.value(message) }
        controller.onResyncRequest = {
            controller.pushConfig(latestConfig.value, force = true)
            controller.pushClock(
                currentTime = positionMs / 1000.0,
                duration = durationSec,
                playerState = if (isPlaying) "PLAYING" else "PAUSED",
                sentAtMs = System.currentTimeMillis(),
                playbackRate = playbackSpeed,
            )
        }
    }
    DisposableEffect(Unit) {
        onDispose { controller.release() }
    }
    LaunchedEffect(webView) {
        pageReady = false
        controller.load(LYRIC_MV_LOCAL_URL)
    }
    LaunchedEffect(pageReady, configJson) {
        if (pageReady) controller.pushConfig(configJson)
    }

    // 时钟：PlaybackState 变化时立即对齐锚点；播放中按 4Hz 外推，Web 端按 OBS 同款算法自行插值。
    var anchor by remember {
        mutableStateOf(MvClockAnchor(positionMs, isPlaying, playbackSpeed, SystemClock.uptimeMillis()))
    }
    LaunchedEffect(positionMs, isPlaying, playbackSpeed) {
        anchor = MvClockAnchor(positionMs, isPlaying, playbackSpeed, SystemClock.uptimeMillis())
        if (pageReady && resumed) {
            val state = when {
                isPlaying -> "PLAYING"
                positionMs > 0L -> "PAUSED"
                else -> "IDLE"
            }
            controller.pushClock(
                currentTime = positionMs / 1000.0,
                duration = durationSec,
                playerState = state,
                sentAtMs = System.currentTimeMillis(),
                playbackRate = playbackSpeed,
            )
        }
    }
    LaunchedEffect(pageReady, resumed, songKey, durationSec) {
        if (!pageReady) return@LaunchedEffect
        while (true) {
            if (resumed) {
                val a = anchor
                val now = SystemClock.uptimeMillis()
                val raw = if (a.playing) {
                    a.positionMs + ((now - a.atMs).coerceAtLeast(0L) * a.speed).toLong()
                } else {
                    a.positionMs
                }
                val bounded = if (durationSec > 0.0) {
                    raw.coerceIn(0L, (durationSec * 1000.0).toLong())
                } else {
                    raw.coerceAtLeast(0L)
                }
                val state = when {
                    a.playing -> "PLAYING"
                    bounded > 0L -> "PAUSED"
                    else -> "IDLE"
                }
                controller.pushClock(
                    currentTime = bounded / 1000.0,
                    duration = durationSec,
                    playerState = state,
                    sentAtMs = System.currentTimeMillis(),
                    playbackRate = a.speed,
                )
            }
            delay(250L)
        }
    }

    // 音频响应：Nova 未暴露系统 Visualizer 会话，使用平滑合成频谱驱动 Folia 的音频通道；
    // 暂停/后台时停发，Web 端自然衰减静止。
    LaunchedEffect(pageReady, resumed, isPlaying, songKey) {
        if (!pageReady || !resumed || !isPlaying) return@LaunchedEffect
        while (true) {
            val frame = buildSyntheticAudio(SystemClock.uptimeMillis() / 1000.0)
            controller.pushAudio(
                audioPower = frame.power,
                bass = frame.bass,
                lowMid = frame.lowMid,
                mid = frame.mid,
                vocal = frame.vocal,
                treble = frame.treble,
                spectrum = frame.spectrum,
            )
            delay(50L)
        }
    }

    AndroidView(
        factory = { webView },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun MvLoadingOverlay(
    label: String,
    progress: Float?,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MvCanvas),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (progress != null) {
                CircularProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.size(30.dp),
                    strokeWidth = 2.4.dp,
                    color = MvInk,
                    trackColor = MvInk.copy(alpha = 0.16f),
                )
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.2.dp,
                    color = MvInk,
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MvInk.copy(alpha = 0.9f),
                textAlign = TextAlign.Center,
            )
            if (progress != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "${(progress * 100f).roundToInt().coerceIn(0, 100)}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MvMuted,
                )
            }
        }
    }
}

/**
 * 歌词 MV 的独立路由入口（对齐参考项目 AppPage.LYRIC_MV）。
 * 自带一个临时 PlayerViewModel 收当前歌曲与歌词；真正的播放由全局 PlaybackManager 继续。
 */
@Composable
internal fun LyricMvRoute(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val viewModel: PlayerViewModel = viewModel { PlayerViewModel(container) }
    val playback by viewModel.playbackState.collectAsStateWithLifecycle()
    val lyricsState by viewModel.lyricsState.collectAsStateWithLifecycle()
    val song = playback.currentSong
    if (song != null) {
        LyricMvScreen(
            song = song,
            container = container,
            lyricsState = lyricsState,
            onDismiss = onBack,
        )
    } else {
        LaunchedEffect(Unit) { onBack() }
    }
}