package com.am.music.ui.player

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.am.music.data.cover.CoverCache
import com.am.music.data.cover.CustomCover
import com.am.music.data.model.LyricLine
import com.am.music.data.model.Song
import com.am.music.playback.AudioOutputMonitor
import com.am.music.ui.theme.Motion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max

/**
 * 歌词 MV · 影厅（0.7.85 起改成网页实现）。
 *
 * 影厅不是原生画的：folia-major 的 three.js 影厅场景编成一张网页，随音乐后端一起发在
 * `/mv/`，这里只用 WebView 打开它。这样做的好处很实际——
 *
 * 1. **不进安装包**：页面、脚本、着色器都在服务端，改一版只发后端，不用为了调一个灯带重发 APK；
 * 2. **原样用原项目**：构图、泛光、暗角、胶片颗粒、幕间休息都是 folia 自己的代码在算，
 *    不用在 Compose 里重写一遍再慢慢对齐；
 * 3. 歌词和播放进度由这边按帧推过去（[window.NovaMV]），银幕上的画面还是跟着真实播放走。
 *
 * 页面只负责"看起来像影厅"，谁在唱、唱到哪、有没有歌词都从这里下发；
 * 页面自己会按墙钟补间，所以进度两百毫秒推一次就够，扫光仍然是连续的。
 */
private const val LYRIC_MV_URL = "https://music.xiaorou.top/mv/"

/** 页面里 JS 的入口；推送都用它，改协议时只改这一处。 */
private const val JS_API = "window.NovaMV"

@Composable
internal fun LyricMvWeb(
    song: Song,
    customCover: CustomCover?,
    lyricsState: LyricsUiState,
    positionMs: Long,
    isPlaying: Boolean,
    accent: Color,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var pageKey by remember { mutableStateOf(0) }
    // 控制层：进影厅先给几秒，之后轻点屏幕再叫出来（页面把点击透过来）
    var chromeVisible by remember { mutableStateOf(true) }

    LaunchedEffect(chromeVisible, ready) {
        if (chromeVisible && ready) {
            delay(4000)
            chromeVisible = false
        }
    }

    // 影厅是横的：进来就转横屏，退出还原（用户本来就横着用的话，还回去也是横的）
    DisposableEffect(Unit) {
        val activity = context.findActivity()
        val previous = activity?.requestedOrientation
        runCatching { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
        onDispose {
            runCatching {
                activity?.requestedOrientation = previous ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    // 封面尽量走本地文件转 data URL：远端封面不一定带 CORS 头，页面读不到像素就没法给厅里打光
    var coverDataUrl by remember(song.key, customCover?.path) { mutableStateOf<String?>(null) }
    LaunchedEffect(song.key, customCover?.path) {
        coverDataUrl = withContext(Dispatchers.IO) { resolveCover(context, song, customCover) }
    }

    val lyricsJson = remember(lyricsState) { lyricsPayload(lyricsState) }
    // 进度是每帧变的，循环里必须读最新值，不能在启动时把它固定住
    val currentPosition by rememberUpdatedState(positionMs)
    val accentHex = remember(accent) { accent.toHex() }

    Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
        // 页面崩掉/重建时换 key，整块 WebView 重新建，不复用坏掉的那份
        key(pageKey) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { host ->
                WebView(host).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    setBackgroundColor(AndroidColor.BLACK)
                    configure()
                    addJavascriptInterface(
                        MvBridge(
                            ready = { ready = true; failure = null },
                            tap = { chromeVisible = !chromeVisible },
                            failed = { failure = it },
                        ),
                        "NovaHost",
                    )
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) {
                            ready = true
                        }

                        override fun onReceivedError(
                            view: WebView,
                            request: WebResourceRequest,
                            error: WebResourceError,
                        ) {
                            if (request.isForMainFrame) failure = error.description?.toString()
                        }

                        override fun onRenderProcessGone(
                            view: WebView,
                            detail: RenderProcessGoneDetail,
                        ): Boolean {
                            // 渲染进程被系统杀掉（WebView 在后台常被回收）：重建一份，别留一块黑屏
                            webView = null
                            pageKey += 1
                            return true
                        }
                    }
                    webChromeClient = WebChromeClient()
                    loadUrl(LYRIC_MV_URL)
                    webView = this
                }
            },
            update = { view -> webView = view },
            onRelease = { view ->
                runCatching {
                    view.removeJavascriptInterface("NovaHost")
                    view.stopLoading()
                    view.destroy()
                }
                if (webView === view) webView = null
            },
        )
        }

        AnimatedVisibility(
            visible = chromeVisible || failure != null,
            enter = fadeIn(tween(Motion.FAST)),
            exit = fadeOut(tween(Motion.FAST)),
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
        ) {
            MvChip(onClick = onExit) {
                Icon(Icons.Default.Close, contentDescription = "退出歌词 MV", tint = Color.White)
            }
        }

        AnimatedVisibility(
            visible = chromeVisible && failure == null,
            enter = fadeIn(tween(Motion.FAST)),
            exit = fadeOut(tween(Motion.FAST)),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MvChip(onClick = onPrevious) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "上一首", tint = Color.White)
                }
                MvChip(onClick = onTogglePlayPause, size = 56.dp) {
                    Icon(
                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "暂停" else "继续播放",
                        tint = Color.White,
                    )
                }
                MvChip(onClick = onNext) {
                    Icon(Icons.Default.SkipNext, contentDescription = "下一首", tint = Color.White)
                }
            }
        }

        val problem = failure
        if (problem != null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "影厅没打开",
                    color = Color.White.copy(alpha = 0.92f),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "检查一下网络，再试一次",
                    color = Color.White.copy(alpha = 0.55f),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
                MvChip(
                    onClick = {
                        failure = null
                        ready = false
                        pageKey += 1
                    },
                    modifier = Modifier.padding(top = 14.dp),
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "重试", tint = Color.White)
                }
            }
        }
    }

    // 页面就绪后把当前状态整体推一遍：歌、封面、歌词、进度、主题色
    LaunchedEffect(ready, song.key, lyricsJson, coverDataUrl, accentHex) {
        val view = webView ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        view.eval("setSong", JSONObject().apply {
            put("title", song.title)
            put("artist", song.artist)
            put("cover", coverDataUrl ?: song.coverUrl ?: JSONObject.NULL)
        }.toString())
        view.eval("setLyrics", """{"lines":$lyricsJson}""")
        view.eval("setAccent", JSONObject.quote(accentHex))
        view.eval("setPosition", "$positionMs, $isPlaying")
    }

    // 进度：两百毫秒一次，页面内按墙钟补间；暂停时也要推，拖动进度条才跟手
    LaunchedEffect(ready, isPlaying) {
        while (ready) {
            webView?.eval("setPosition", "$currentPosition, $isPlaying")
            delay(200)
        }
    }

    // 律动：让光束和银幕跟着音乐呼吸（读的是播放输出的峰值，不是随机数）
    LaunchedEffect(ready) {
        while (ready) {
            webView?.eval("setLevel", String.format("%.3f", AudioOutputMonitor.level()))
            delay(120)
        }
    }

    DisposableEffect(Unit) {
        onDispose { webView = null }
    }
}

@Composable
private fun MvChip(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 44.dp,
    content: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.42f)),
    ) { content() }
}

private fun WebView.eval(function: String, argument: String) {
    val script = "$JS_API.$function($argument)"
    runCatching { evaluateJavascript(script, null) }
}

@SuppressLint("SetJavaScriptEnabled")
private fun WebView.configure() {
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        mediaPlaybackRequiresUserGesture = false
        allowFileAccess = false
        allowContentAccess = false
        cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
        mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        userAgentString = "$userAgentString NovaMV/1.0"
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
        WebView.setWebContentsDebuggingEnabled(false)
    }
}

/** 页面回调都从 WebView 的 JS 线程进来，一律转主线程。 */
private class MvBridge(
    private val ready: () -> Unit,
    private val tap: () -> Unit,
    private val failed: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onReady(): Unit {
        main.post(ready)
    }

    @JavascriptInterface
    fun onTap(): Unit {
        main.post(tap)
    }

    @JavascriptInterface
    fun onError(message: String): Unit {
        main.post { failed(message) }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** 歌词打成一串数组：`[{t, text, words:[{t,text}], parts:[...]}]`，单位毫秒。 */
private fun lyricsPayload(state: LyricsUiState): String {
    val lines = (state as? LyricsUiState.Ready)?.lines ?: return "[]"
    val array = JSONArray()
    lines.forEach { line ->
        array.put(line.toJson())
    }
    return array.toString()
}

private fun LyricLine.toJson(): JSONObject = JSONObject().apply {
    put("t", timeMs)
    put("text", text)
    if (words.size >= 2) put("words", words.toJson())
    if (parts.size >= 2) put("parts", parts.toJson())
}

private fun List<com.am.music.data.model.LyricWord>.toJson(): JSONArray {
    val array = JSONArray()
    forEach { word ->
        array.put(JSONObject().put("t", word.timeMs).put("text", word.text))
    }
    return array
}

private fun Color.toHex(): String = String.format(
    "#%02X%02X%02X",
    (red * 255f).toInt().coerceIn(0, 255),
    (green * 255f).toInt().coerceIn(0, 255),
    (blue * 255f).toInt().coerceIn(0, 255),
)

/**
 * 银幕底图：优先用自定义封面（按裁剪参数画成正方形），其次用落盘缓存的原封面，
 * 两者都没有就直接把远端地址交给页面。返回 data URL 或 https 地址。
 */
private fun resolveCover(context: Context, song: Song, custom: CustomCover?): String? {
    if (custom != null && custom.fileExists()) {
        runCatching {
            val bitmap = squareCover(File(custom.path), custom)
            return bitmap.toDataUrl()
        }
    }
    val cached = runCatching {
        kotlinx.coroutines.runBlocking { CoverCache(context).ensure(song.coverUrl) }
    }.getOrNull()
    if (cached != null && cached.length() > 0) {
        runCatching { return cached.toDataUrl() }
    }
    return song.coverUrl
}

/** 按「正方形视窗 + scale/offset」还原用户在裁剪面板里看到的那张图。 */
private fun squareCover(file: File, cover: CustomCover): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val side = 1024
    val longest = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
    val options = BitmapFactory.Options().apply {
        inSampleSize = Integer.highestOneBit((longest / side).coerceAtLeast(1))
    }
    val source = BitmapFactory.decodeFile(file.absolutePath, options)
        ?: return Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(AndroidColor.BLACK)
    val t = cover.transform
    val scale = max(side.toFloat() / source.width, side.toFloat() / source.height) * t.scale
    val width = source.width * scale
    val height = source.height * scale
    val dx = (side - width) / 2f + t.offsetX * side
    val dy = (side - height) / 2f + t.offsetY * side
    canvas.drawBitmap(source, null, RectF(dx, dy, dx + width, dy + height), Paint(Paint.FILTER_BITMAP_FLAG))
    if (source !== out) source.recycle()
    return out
}

private fun File.toDataUrl(): String {
    val bytes = readBytes()
    val mime = when {
        bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "image/jpeg"
        bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() -> "image/png"
        bytes.size > 12 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() -> "image/webp"
        else -> "image/jpeg"
    }
    return "data:$mime;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
}

private fun Bitmap.toDataUrl(): String {
    val stream = ByteArrayOutputStream()
    compress(Bitmap.CompressFormat.JPEG, 88, stream)
    recycle()
    return "data:image/jpeg;base64," + Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
}
