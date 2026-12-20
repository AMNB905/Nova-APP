package com.am.music.ui.player.lyricmv

import android.content.Context
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.am.music.AppContainer
import com.am.music.data.lyrics.LrcParser
import com.am.music.data.model.Song
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.DialogImmersive
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.rememberCustomCover
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.player.LyricsUiState
import com.am.music.ui.player.PlayerViewModel
import com.am.music.ui.theme.Radius
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.Locale
import kotlin.math.roundToInt


private data class MvClockAnchor(
    val positionMs: Long,
    val playing: Boolean,
    val speed: Float,
    val atMs: Long,
)

/**
 * 歌词 MV：入口在播放页「更多」菜单。
 *
 * 页面是 Nova 自己的全屏界面，视觉渲染在本地 WebView 壳里完成；歌词、当前歌曲和
 * 播放进度由原生注入，壳只负责 Canvas 渲染。效果清单、效果脚本与预览图全部来自
 * 云端，APK 只带一个约 180KB 的播放器壳（不含任何效果），用户按需下载、离线缓存。
 */
@Composable
internal fun LyricMvScreen(
    song: Song,
    container: AppContainer,
    lyricsState: LyricsUiState,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val playback by container.playbackManager.state.collectAsStateWithLifecycle()
    val currentSong = playback.currentSong ?: song

    // 与参考项目对齐：进入歌词 MV 锁传感器横屏，退出还原进入前的方向。
    // MainActivity 声明 orientation|screenSize 的 configChanges，旋转时不会重建页面；
    // 歌词 MV 是顶层独立路由，切入后播放页整页离开组合，只剩自己的全屏 WebView。
    val activity = remember(context) { context.findActivity() }
    DisposableEffect(activity) {
        val prev = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            activity?.requestedOrientation = prev ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // 隐藏系统栏（对齐参考项目由 AppRoot 顶层统一隐藏；这里再补一次幂等调用）。
    DialogImmersive()

    val prefs = remember(context) { context.getSharedPreferences(MV_PREFS, Context.MODE_PRIVATE) }
    val initialEffect = remember {
        canonicalEffectId(prefs.getString(MV_PREF_EFFECT, "classic")).ifBlank { "classic" }
    }
    // 初始壳尺寸按当前屏幕实际方向计算；进入后锁横屏并随 WebView 布局尺寸重建画布。
    val metrics = context.resources.displayMetrics
    val renderSize = remember(configuration.orientation, metrics.widthPixels, metrics.heightPixels) {
        fitLyricMvRenderSize(
            metrics.widthPixels.coerceAtLeast(320),
            metrics.heightPixels.coerceAtLeast(320),
        )
    }
    val startUrl = remember(initialEffect, renderSize) {
        buildLyricMvStartUrl(initialEffect, renderSize.first, renderSize.second)
    }

    var ui by remember { mutableStateOf(LyricMvUiState(activeId = initialEffect)) }
    var bootstrapError by remember { mutableStateOf<String?>(null) }
    var bootTimedOut by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeKey by remember { mutableIntStateOf(0) }
    var libraryOpen by remember { mutableStateOf(false) }
    var clearConfirm by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("all") }
    var lastErrorMsg by remember { mutableStateOf("") }
    var lastErrorAt by remember { mutableLongStateOf(0L) }

    val controller = remember { LyricMvWebController() }
    // 与参考项目 FoliaWebVisualizerView 一致：WebView 在组合期创建并 remember，
    // 由 AndroidView 直接复用，不在 factory 里临时 new 一个再立刻 loadUrl。
    val webView = remember {
        createLyricMvWebView(context, controller) { message -> bootstrapError = message }
    }
    // WebView 实际布局尺寸：横竖屏切换后跟着重排，用于驱动壳画布 resize 重绘。
    var viewportSize by remember { mutableStateOf(0 to 0) }
    val fittedViewport = remember(viewportSize) {
        val (w, h) = viewportSize
        if (w > 0 && h > 0) fitLyricMvRenderSize(w, h) else null
    }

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
    DisposableEffect(Unit) {
        onDispose { controller.release() }
    }

    fun pushNotice(message: String) {
        val now = SystemClock.uptimeMillis()
        if (message == lastErrorMsg && now - lastErrorAt < 1200L) return
        lastErrorMsg = message
        lastErrorAt = now
        notice = message
        noticeKey += 1
    }

    val onEvent: (JSONObject) -> Unit = { event ->
        when (val type = event.optString("type")) {
            "ready" -> {
                bootstrapError = null
                bootTimedOut = false
                ui = ui.applyEvent(event)
                val active = canonicalEffectId(ui.activeId).ifBlank { initialEffect }
                prefs.edit().putString(MV_PREF_EFFECT, active).apply()
                controller.requestSnapshot()
            }

            "state", "effect-status", "effect-loaded", "effect-downloaded",
            "effect-removed", "cache-cleared", "manifest-loaded", "nova-snapshot" -> {
                ui = ui.applyEvent(event)
                if (type == "effect-loaded") {
                    val id = canonicalEffectId(event.optString("effect"))
                    if (id.isNotBlank()) prefs.edit().putString(MV_PREF_EFFECT, id).apply()
                    controller.requestSnapshot()
                } else if (
                    type == "effect-downloaded" || type == "effect-removed" ||
                    type == "cache-cleared" || type == "manifest-loaded"
                ) {
                    controller.requestSnapshot()
                }
            }

            "error" -> {
                val msg = event.optString("message").ifBlank { "歌词 MV 加载失败" }
                if (!ui.ready || event.optString("stage") == "bootstrap") {
                    bootstrapError = msg
                } else {
                    pushNotice(msg)
                    controller.dismissShellOverlay()
                }
            }

            "nova-call-error" -> {
                val action = event.optString("action")
                val raw = event.optString("message").ifBlank { "操作失败" }
                val msg = when (action) {
                    "setEffect" -> "切换效果失败：$raw"
                    "downloadEffect" -> "下载效果失败：$raw"
                    "removeEffect" -> "删除效果失败：$raw"
                    "clearCache" -> "清空缓存失败：$raw"
                    "configure" -> "歌词渲染失败：$raw"
                    else -> raw
                }
                if (!ui.ready) {
                    bootstrapError = msg
                } else {
                    pushNotice(msg)
                    controller.dismissShellOverlay()
                }
            }
        }
    }
    SideEffect { controller.onEvent = onEvent }

    LaunchedEffect(noticeKey) {
        val mine = noticeKey
        if (notice != null) {
            delay(4200L)
            if (noticeKey == mine) notice = null
        }
    }

    // 兜底：页面/脚本若卡住一直没有 ready，15 秒后给出可见提示与重试，避免只剩黑屏。
    LaunchedEffect(ui.ready) {
        if (ui.ready) {
            bootTimedOut = false
        } else {
            delay(15_000L)
            if (!ui.ready) bootTimedOut = true
        }
    }

    // 当前歌曲封面 -> data URL。远程封面走 CoverCache（可离线命中），避免 WebView 画布跨域取图。
    val customCover = rememberCustomCover(currentSong.key)
    var coverDataUrl by remember(currentSong.key) { mutableStateOf<String?>(null) }
    LaunchedEffect(currentSong.key, currentSong.artworkUri?.toString(), customCover?.path) {
        coverDataUrl = null
        val data = withContext(Dispatchers.IO) {
            loadCoverDataUrl(context, container, currentSong.artworkUri, customCover?.path)
        }
        if (data != null) coverDataUrl = data
    }

    val lyricsText = remember(lyricsState) {
        (lyricsState as? LyricsUiState.Ready)?.let { LrcParser.serialize(it.lines) }.orEmpty()
    }
    val hasLyrics = lyricsState is LyricsUiState.Ready && lyricsText.isNotBlank()
    val configJson = remember(
        currentSong.key,
        currentSong.title,
        currentSong.artist,
        currentSong.album,
        playback.durationMs,
        lyricsText,
        coverDataUrl,
    ) {
        buildLyricMvConfigJson(
            title = currentSong.title,
            artist = currentSong.artist,
            album = currentSong.album,
            lyrics = lyricsText,
            durationMs = playback.durationMs,
            coverDataUrl = coverDataUrl,
        )
    }

    // 壳页加载放到组合落地后的 LaunchedEffect（对齐参考项目 DisposableEffect 内 host.load()）。
    LaunchedEffect(webView) {
        controller.onEvent = onEvent
        controller.load(startUrl)
    }

    // 就绪后按 WebView 实际尺寸重建画布并注入配置；
    // 旋转导致 viewportSize 改变时串行 resize -> configure，强制用新横屏尺寸重绘。
    LaunchedEffect(ui.ready, configJson, fittedViewport) {
        if (ui.ready) {
            val target = fittedViewport ?: renderSize
            controller.resizeAndConfigure(target.first, target.second, configJson)
        }
    }

    // 原生音频作为唯一时钟：PlaybackState 每 500ms 同步一次，这里在其间按倍速插值到 20Hz。
    val anchor = remember {
        mutableStateOf(
            MvClockAnchor(
                positionMs = playback.positionMs.coerceAtLeast(0L),
                playing = playback.isPlaying,
                speed = playback.speed.takeIf { it > 0f } ?: 1f,
                atMs = SystemClock.uptimeMillis(),
            ),
        )
    }
    LaunchedEffect(playback.positionMs, playback.isPlaying, playback.speed, currentSong.key) {
        anchor.value = MvClockAnchor(
            positionMs = playback.positionMs.coerceAtLeast(0L),
            playing = playback.isPlaying,
            speed = playback.speed.takeIf { it > 0f } ?: 1f,
            atMs = SystemClock.uptimeMillis(),
        )
    }
    LaunchedEffect(ui.ready, currentSong.key, playback.durationMs) {
        var lastSent = Long.MIN_VALUE
        while (true) {
            if (resumed && ui.ready) {
                val a = anchor.value
                val now = SystemClock.uptimeMillis()
                val raw = if (a.playing) {
                    a.positionMs + ((now - a.atMs).coerceAtLeast(0L) * a.speed).toLong()
                } else {
                    a.positionMs
                }
                val bounded = if (playback.durationMs > 0L) {
                    raw.coerceIn(0L, playback.durationMs)
                } else {
                    raw.coerceAtLeast(0L)
                }
                if (bounded != lastSent) {
                    controller.setTime(bounded / 1000.0)
                    lastSent = bounded
                }
            }
            delay(50L)
        }
    }

    val activeLabel = ui.activeEffect?.labelZh ?: effectLabelFallback(ui.activeId)
    val progress = if (playback.durationMs > 0L) {
        (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    BackHandler(enabled = true) {
        if (libraryOpen) libraryOpen = false else onDismiss()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MvCanvas),
    ) {
            AndroidView(
                factory = { webView },
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { size ->
                        if (size.width > 0 && size.height > 0 &&
                            (size.width != viewportSize.first || size.height != viewportSize.second)
                        ) {
                            viewportSize = size.width to size.height
                        }
                    },
            )

            // 上下压暗一点，保证悬浮控件在亮色效果上也能看清
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(132.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent),
                        ),
                    ),
            )
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(170.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.68f)),
                        ),
                    ),
            )

            LyricMvTopBar(
                modifier = Modifier.align(Alignment.TopCenter),
                activeLabel = activeLabel,
                title = currentSong.title,
                artist = currentSong.artist,
                onBack = onDismiss,
                onOpenLibrary = { libraryOpen = true },
            )

            if (!hasLyrics) {
                MvNoLyricsHint(
                    lyricsState = lyricsState,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            MvBottomBar(
                modifier = Modifier.align(Alignment.BottomCenter),
                activeLabel = activeLabel,
                progress = progress,
                onOpenLibrary = { libraryOpen = true },
            )

            notice?.let { MvNoticeBar(message = it, modifier = Modifier.align(Alignment.BottomCenter)) }

            val err = bootstrapError ?: if (bootTimedOut && !ui.ready) {
                "歌词 MV 加载超时，请检查网络后重试"
            } else {
                null
            }
            if (err != null && !ui.ready) {
                MvBootstrapErrorOverlay(
                    message = err,
                    onRetry = {
                        bootstrapError = null
                        bootTimedOut = false
                        ui = LyricMvUiState(activeId = initialEffect)
                        controller.load(startUrl)
                    },
                    onDismiss = onDismiss,
                )
            }

            if (libraryOpen) {
                MvLibrarySheet(
                    ui = ui,
                    filter = filter,
                    onFilterChange = { filter = it },
                    onSelect = { id ->
                        if (ui.ready) {
                            if (id == ui.activeId) {
                                libraryOpen = false
                            } else {
                                libraryOpen = false
                                controller.callHub(
                                    "window.LyricMVHub.setEffect(${JSONObject.quote(id)})",
                                    "setEffect",
                                    id,
                                )
                            }
                        }
                    },
                    onDownload = { id ->
                        controller.callHub(
                            "window.LyricMVHub.downloadEffect(${JSONObject.quote(id)})",
                            "downloadEffect",
                            id,
                        )
                    },
                    onRemove = { id ->
                        controller.callHub(
                            "window.LyricMVHub.removeEffect(${JSONObject.quote(id)})",
                            "removeEffect",
                            id,
                        )
                    },
                    onClearCache = { clearConfirm = true },
                    onClose = { libraryOpen = false },
                )
            }

            if (clearConfirm) {
                MvClearCacheDialog(
                    onConfirm = {
                        clearConfirm = false
                        controller.callHub("window.LyricMVHub.clearCache()", "clearCache")
                    },
                    onDismiss = { clearConfirm = false },
                )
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
