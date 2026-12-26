package com.am.music.ui.player.lyriccard

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.am.music.data.model.LyricLine
import com.am.music.data.model.Song
import com.am.music.ui.player.lyricmv.findActivity
import com.am.music.ui.player.lyricmv.sniffImageMime
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.Locale

internal const val LYRIC_CARD_HOST = "appassets.androidplatform.net"
internal const val LYRIC_CARD_ASSET_PREFIX = "/lyric-card/"
internal const val LYRIC_CARD_URL = "https://$LYRIC_CARD_HOST${LYRIC_CARD_ASSET_PREFIX}index.html"
internal const val LYRIC_CARD_TAG = "NovaLyricCard"
internal const val LYRIC_CARD_BG = 0xFFF7F9FF
private const val LYRIC_CARD_COVER_PATH = "__nova__/cover"
private const val MAX_DATA_URL_CHARS = 48 * 1024 * 1024
private const val MAX_PNG_BYTES = 32 * 1024 * 1024
private const val SHARE_DIR = "lyric-card"

/** 传给歌词卡片页面的当前歌曲信息；歌词是去掉时间轴后的纯文本，nickname 用作角落署名。 */
internal data class LyricCardPayload(
    val title: String = "",
    val artist: String = "",
    val lyrics: String = "",
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val nickname: String = "",
) {
    fun toJson(coverAvailable: Boolean): String = JSONObject().apply {
        put("title", title)
        put("artist", artist)
        put("lyrics", lyrics)
        put("durationMs", durationMs)
        put("positionMs", positionMs)
        put("nickname", nickname)
        if (coverAvailable) {
            put("coverUrl", "https://$LYRIC_CARD_HOST${LYRIC_CARD_ASSET_PREFIX}$LYRIC_CARD_COVER_PATH")
        } else {
            put("coverUrl", JSONObject.NULL)
        }
    }.toString()
}

internal fun lyricCardLyricsText(lines: List<LyricLine>): String {
    if (lines.isEmpty()) return ""
    return lines.asSequence()
        .map { it.text.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
        .take(40_000)
}

/**
 * 歌词卡片 WebView 控制器。
 *
 * 页面资源打包在 APK assets 里，由虚拟域同源加载；当前歌曲信息通过 JS bridge 的
 * [getPayload] 一次性取走，后续歌词晚到再通过 [pushLyrics] 增量补发。
 */
internal class LyricCardWebController(
    private val appContext: Context,
) {
    @Volatile private var payload = LyricCardPayload()
    @Volatile private var cover: ByteArray? = null
    private var webView: WebView? = null
    private val main = Handler(Looper.getMainLooper())

    var onClose: () -> Unit = {}
    var onPageError: (String) -> Unit = {}

    fun attach(view: WebView) {
        webView = view
    }

    fun load(url: String) {
        main.post { webView?.loadUrl(url) }
    }

    /** 页面销毁时彻底释放 WebView，避免残留渲染进程/绘制层。 */
    fun release(view: WebView) {
        if (webView === view) webView = null
        runCatching { (view.parent as? ViewGroup)?.removeView(view) }
        runCatching { view.stopLoading() }
        runCatching { view.loadUrl("about:blank") }
        runCatching { view.removeJavascriptInterface("NovaBridge") }
        runCatching { view.webViewClient = WebViewClient() }
        runCatching { view.destroy() }
    }

    fun update(
        song: Song,
        lyrics: String,
        coverBytes: ByteArray?,
        durationMs: Long,
        positionMs: Long,
        nickname: String = "",
    ) {
        val next = LyricCardPayload(
            title = song.title.trim(),
            artist = song.artist.trim(),
            lyrics = lyrics.take(40_000),
            durationMs = durationMs.coerceAtLeast(0L),
            positionMs = positionMs.coerceAtLeast(0L),
            nickname = nickname.trim().take(24),
        )
        val lyricsChanged = next.lyrics != payload.lyrics
        val nicknameChanged = next.nickname != payload.nickname
        val coverChanged = coverBytes != null && !coverBytes.contentEquals(cover)
        payload = next
        if (coverBytes != null) cover = coverBytes
        if (lyricsChanged && webView != null) pushLyrics(next.lyrics)
        if (nicknameChanged && webView != null) pushNickname(next.nickname)
        if (coverChanged && webView != null) {
            // 晚到的封面直接交给页面刷新配色，避免整页 reload 打断用户编辑。
            main.post {
                webView?.evaluateJavascript(
                    "(function(){if(window.NovaLyricCard&&window.NovaLyricCard.refreshNativeCover){" +
                        "window.NovaLyricCard.refreshNativeCover();}})();",
                    null,
                )
            }
        }
    }

    fun getPayloadJson(): String = payload.toJson(cover != null)

    fun coverBytes(): ByteArray? = cover

    fun requestClose() {
        main.post { onClose() }
    }

    fun dispatchPageError(message: String) {
        main.post { onPageError(message) }
    }

    private fun pushLyrics(lyrics: String) {
        val js = "(function(){var t=${JSONObject.quote(lyrics)};" +
            "if(window.NovaLyricCard&&window.NovaLyricCard.applyNativeLyrics){" +
            "window.NovaLyricCard.applyNativeLyrics(t);" +
            "}else{window.__novaPendingLyrics=t;}})();"
        main.post { webView?.evaluateJavascript(js, null) }
    }

    private fun pushNickname(nickname: String) {
        val js = "(function(){var n=${JSONObject.quote(nickname)};" +
            "if(window.NovaLyricCard&&window.NovaLyricCard.applyNativeSignature){" +
            "window.NovaLyricCard.applyNativeSignature(n);}})();"
        main.post { webView?.evaluateJavascript(js, null) }
    }

    fun saveImage(dataUrl: String?, rawName: String?): String {
        val bytes = decodePngDataUrl(dataUrl) ?: return "error"
        val name = lyricCardFileName(rawName)
        return try {
            savePngToGallery(bytes, name)
        } catch (e: Exception) {
            Log.w(LYRIC_CARD_TAG, "save image failed", e)
            "error"
        }
    }

    fun shareImage(dataUrl: String?, rawName: String?): String {
        val bytes = decodePngDataUrl(dataUrl) ?: return "error"
        val file = try {
            writeShareFile(bytes)
        } catch (e: Exception) {
            Log.w(LYRIC_CARD_TAG, "write share file failed", e)
            null
        } ?: return "error"
        val uri = try {
            FileProvider.getUriForFile(appContext, "${appContext.packageName}.files", file)
        } catch (e: Exception) {
            Log.w(LYRIC_CARD_TAG, "share uri failed", e)
            return "error"
        }
        main.post {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("lyric-card", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, "分享歌词卡片")
            try {
                val activity = appContext.findActivity()
                if (activity != null) {
                    activity.startActivity(chooser)
                } else {
                    chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    appContext.startActivity(chooser)
                }
            } catch (e: Exception) {
                Log.w(LYRIC_CARD_TAG, "share chooser failed", e)
            }
        }
        return "ok"
    }

    private fun savePngToGallery(bytes: ByteArray, fileName: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Nova")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = appContext.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return "error"
            return try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IOException("no output stream")
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                "ok"
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        }
        if (ContextCompat.checkSelfPermission(appContext, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return "permission"
        }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Nova")
        if (!dir.exists() && !dir.mkdirs()) return "error"
        val file = uniqueFile(dir, fileName)
        file.writeBytes(bytes)
        MediaScannerConnection.scanFile(appContext, arrayOf(file.absolutePath), arrayOf("image/png"), null)
        return "ok"
    }

    private fun writeShareFile(bytes: ByteArray): File {
        val dir = File(appContext.cacheDir, SHARE_DIR)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("cannot create share dir")
        val keep = dir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
        keep.drop(3).forEach { runCatching { it.delete() } }
        val file = File(dir, "share-${System.currentTimeMillis()}.png")
        file.writeBytes(bytes)
        return file
    }

    private fun uniqueFile(dir: File, fileName: String): File {
        val base = fileName.removeSuffix(".png")
        var candidate = File(dir, fileName)
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base-$index.png")
            index += 1
        }
        return candidate
    }

    private fun decodePngDataUrl(dataUrl: String?): ByteArray? {
        if (dataUrl.isNullOrBlank() || dataUrl.length > MAX_DATA_URL_CHARS) return null
        val comma = dataUrl.indexOf(',')
        if (comma <= 0 || !dataUrl.substring(0, comma).contains("base64", ignoreCase = true)) return null
        val bytes = try {
            Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
        } catch (e: IllegalArgumentException) {
            return null
        }
        if (bytes.isEmpty() || bytes.size > MAX_PNG_BYTES) return null
        return bytes
    }
}

private fun lyricCardFileName(rawName: String?): String {
    val base = rawName.orEmpty()
        .removeSuffix(".png")
        .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f\\u007f]"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
        .trimEnd('.', ' ')
        .take(80)
        .ifBlank { "Nova 歌词卡片" }
    return "$base.png"
}

internal class LyricCardJsBridge(private val controller: LyricCardWebController) {
    @JavascriptInterface
    fun getPayload(): String = controller.getPayloadJson()

    @JavascriptInterface
    fun close() = controller.requestClose()

    @JavascriptInterface
    fun saveImage(dataUrl: String?, name: String?): String = controller.saveImage(dataUrl, name)

    @JavascriptInterface
    fun shareImage(dataUrl: String?, name: String?): String = controller.shareImage(dataUrl, name)
}

/** 虚拟域资源拦截：歌词卡片目录从 APK assets 读取，封面从内存字节返回。 */
internal class LyricCardAssetClient(
    private val appContext: Context,
    private val controller: LyricCardWebController,
) : WebViewClient() {
    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
        val uri = request?.url ?: return null
        if (uri.host != LYRIC_CARD_HOST) return null
        val path = uri.path.orEmpty()
        if (!path.startsWith(LYRIC_CARD_ASSET_PREFIX)) return null
        var rel = path.removePrefix(LYRIC_CARD_ASSET_PREFIX)
        if (rel.isEmpty() || rel.endsWith("/")) rel += "index.html"
        if (rel == LYRIC_CARD_COVER_PATH) return coverResponse()
        if (!isSafeCardPath(rel)) return notFound()
        return try {
            val stream = appContext.assets.open("lyric-card/$rel")
            WebResourceResponse(
                mimeOf(rel),
                if (isTextMime(rel)) "utf-8" else null,
                200,
                "OK",
                mapOf(
                    "Cache-Control" to "no-cache",
                    "Access-Control-Allow-Origin" to "*",
                    "Cross-Origin-Resource-Policy" to "cross-origin",
                ),
                stream,
            )
        } catch (e: Exception) {
            Log.w(LYRIC_CARD_TAG, "asset missing: $rel (${e.message})")
            notFound()
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        return request?.url?.host != LYRIC_CARD_HOST
    }

    override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: android.webkit.WebResourceError?,
    ) {
        if (request?.isForMainFrame != true) return
        val message = "页面加载失败：${error?.errorCode} ${error?.description?.toString().orEmpty()}".trim()
        Log.e(LYRIC_CARD_TAG, "$message url=${request.url}")
        controller.dispatchPageError(message)
    }

    override fun onReceivedHttpError(
        view: WebView?,
        request: WebResourceRequest?,
        errorResponse: WebResourceResponse?,
    ) {
        val status = errorResponse?.statusCode ?: 0
        if (request?.isForMainFrame == true && status >= 400) {
            Log.e(LYRIC_CARD_TAG, "HTTP $status url=${request.url}")
            controller.dispatchPageError("页面加载失败：HTTP $status")
        } else {
            Log.w(LYRIC_CARD_TAG, "HTTP $status url=${request?.url}")
        }
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        Log.d(LYRIC_CARD_TAG, "onPageFinished url=$url")
    }

    private fun coverResponse(): WebResourceResponse? {
        val bytes = controller.coverBytes() ?: return notFound()
        return WebResourceResponse(
            sniffImageMime(bytes),
            null,
            200,
            "OK",
            mapOf(
                "Cache-Control" to "no-store",
                "Access-Control-Allow-Origin" to "*",
                "Cross-Origin-Resource-Policy" to "cross-origin",
            ),
            ByteArrayInputStream(bytes),
        )
    }

    private fun notFound(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        404,
        "Not Found",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0)),
    )
}

private fun isSafeCardPath(rel: String): Boolean {
    if (rel.isEmpty() || rel.startsWith("/") || rel.contains('\\')) return false
    if (rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return false
    return rel.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' || it == '/' }
}

private fun mimeOf(path: String): String = when {
    path.endsWith(".html", ignoreCase = true) || path.endsWith(".htm", ignoreCase = true) -> "text/html"
    path.endsWith(".js", ignoreCase = true) || path.endsWith(".mjs", ignoreCase = true) -> "application/javascript"
    path.endsWith(".css", ignoreCase = true) -> "text/css"
    path.endsWith(".json", ignoreCase = true) -> "application/json"
    path.endsWith(".jpg", ignoreCase = true) || path.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
    path.endsWith(".png", ignoreCase = true) -> "image/png"
    path.endsWith(".webp", ignoreCase = true) -> "image/webp"
    path.endsWith(".gif", ignoreCase = true) -> "image/gif"
    path.endsWith(".svg", ignoreCase = true) -> "image/svg+xml"
    path.endsWith(".woff2", ignoreCase = true) -> "font/woff2"
    path.endsWith(".woff", ignoreCase = true) -> "font/woff"
    path.endsWith(".ttf", ignoreCase = true) -> "font/ttf"
    path.endsWith(".otf", ignoreCase = true) -> "font/otf"
    path.endsWith(".txt", ignoreCase = true) || path.endsWith(".md", ignoreCase = true) -> "text/plain"
    else -> "application/octet-stream"
}

private fun isTextMime(path: String): Boolean = when {
    path.endsWith(".html", ignoreCase = true) || path.endsWith(".htm", ignoreCase = true) -> true
    path.endsWith(".js", ignoreCase = true) || path.endsWith(".mjs", ignoreCase = true) -> true
    path.endsWith(".css", ignoreCase = true) -> true
    path.endsWith(".json", ignoreCase = true) -> true
    path.endsWith(".svg", ignoreCase = true) -> true
    path.endsWith(".txt", ignoreCase = true) || path.endsWith(".md", ignoreCase = true) -> true
    else -> false
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun LyricCardWebSurface(
    controller: LyricCardWebController,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val callback = pendingFileCallback
        pendingFileCallback = null
        callback?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
    }
    DisposableEffect(Unit) {
        onDispose {
            pendingFileCallback?.onReceiveValue(null)
            pendingFileCallback = null
        }
    }
    val webView = remember(controller) {
        createLyricCardWebView(
            context = context,
            controller = controller,
            onShowFileChooser = { fileChooserParams, filePathCallback ->
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = filePathCallback
                val accept = fileChooserParams?.acceptTypes?.joinToString(" ").orEmpty().lowercase(Locale.US)
                val mime = when {
                    accept.contains("image") && !accept.contains("audio") -> arrayOf("image/*")
                    accept.contains("audio") && !accept.contains("image") -> arrayOf("audio/*")
                    else -> arrayOf("*/*")
                }
                try {
                    filePicker.launch(mime)
                    true
                } catch (e: Exception) {
                    pendingFileCallback = null
                    filePathCallback?.onReceiveValue(null)
                    Log.w(LYRIC_CARD_TAG, "file picker failed", e)
                    false
                }
            },
        )
    }
    DisposableEffect(webView) {
        onDispose { controller.release(webView) }
    }
    LaunchedEffect(webView) {
        controller.load(LYRIC_CARD_URL)
    }
    AndroidView(
        factory = { webView },
        modifier = modifier,
    )
}

@SuppressLint("SetJavaScriptEnabled")
private fun createLyricCardWebView(
    context: Context,
    controller: LyricCardWebController,
    onShowFileChooser: (WebChromeClient.FileChooserParams?, ValueCallback<Array<Uri>>?) -> Boolean,
): WebView {
    return WebView(context).apply {
        // 与歌词 MV 页保持一致：硬件加速层 + MATCH_PARENT，避免 WebView 在 Compose 全屏页里不绘制。
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        setBackgroundColor(LYRIC_CARD_BG.toInt())
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
            textZoom = 100
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportMultipleWindows(false)
        }
        addJavascriptInterface(LyricCardJsBridge(controller), "NovaBridge")
        webViewClient = LyricCardAssetClient(context.applicationContext, controller)
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                val line = "${consoleMessage.message()} (${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})"
                when (consoleMessage.messageLevel()) {
                    ConsoleMessage.MessageLevel.ERROR -> Log.e(LYRIC_CARD_TAG, line)
                    ConsoleMessage.MessageLevel.WARNING -> Log.w(LYRIC_CARD_TAG, line)
                    else -> Log.d(LYRIC_CARD_TAG, line)
                }
                return true
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean = onShowFileChooser(fileChooserParams, filePathCallback)
        }
        controller.attach(this)
    }
}