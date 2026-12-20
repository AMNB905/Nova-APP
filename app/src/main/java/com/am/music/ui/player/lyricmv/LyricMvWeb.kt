package com.am.music.ui.player.lyricmv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.FileInputStream
import kotlin.math.roundToInt

/**
 * 虚拟域 `https://appassets.androidplatform.net/visualizer-web/{path}` 的资源拦截：
 * 完全不读取 APK assets，而是从 [LyricMvPackManager] 的本地分包缓存读取（按模式下载）。
 * 页面运行时若请求未列入分包的懒加载资源，兜底从云端同路径拉取并缓存。
 */
internal class LyricMvAssetClient(
    private val packManager: LyricMvPackManager,
    private val onPageError: ((String) -> Unit)? = null,
) : WebViewClient() {
    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
        val uri: Uri = request?.url ?: return null
        if (uri.host != LYRIC_MV_HOST) return null
        val path = uri.path ?: return notFound()
        if (!path.startsWith(LYRIC_MV_ASSET_PREFIX)) return notFound()
        var rel = path.removePrefix(LYRIC_MV_ASSET_PREFIX)
        if (rel.isEmpty() || rel.endsWith("/")) rel += "index.html"
        if (!isSafeMvRelPath(rel)) return notFound()
        val file = packManager.resolveCover(rel)
            ?: packManager.resolveFile(rel)
            ?: packManager.fetchMissing(rel)
            ?: run {
                Log.w(MV_WEB_TAG, "local asset missing: $rel")
                return notFound()
            }
        return try {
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
                FileInputStream(file),
            )
        } catch (e: Exception) {
            Log.w(MV_WEB_TAG, "failed to open $rel: ${e.message}")
            notFound()
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        return request?.url?.host != LYRIC_MV_HOST
    }

    override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: android.webkit.WebResourceError?,
    ) {
        val url = request?.url?.toString().orEmpty()
        val detail = "页面加载失败：${error?.errorCode} ${error?.description?.toString().orEmpty()}".trim()
        Log.e(MV_WEB_TAG, "$detail url=$url")
        if (request?.isForMainFrame == true) onPageError?.invoke(detail)
    }

    override fun onReceivedHttpError(
        view: WebView?,
        request: WebResourceRequest?,
        errorResponse: WebResourceResponse?,
    ) {
        val url = request?.url?.toString().orEmpty()
        val status = errorResponse?.statusCode ?: 0
        if (request?.isForMainFrame == true && status >= 400) {
            Log.e(MV_WEB_TAG, "HTTP $status url=$url")
            onPageError?.invoke("页面加载失败：HTTP $status")
        } else {
            Log.w(MV_WEB_TAG, "HTTP $status url=$url")
        }
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        Log.d(MV_WEB_TAG, "onPageFinished url=$url")
    }

    private fun notFound(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        404,
        "Not Found",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0)),
    )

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
        path.endsWith(".mp3", ignoreCase = true) -> "audio/mpeg"
        path.endsWith(".wav", ignoreCase = true) -> "audio/wav"
        path.endsWith(".ogg", ignoreCase = true) -> "audio/ogg"
        else -> "application/octet-stream"
    }

    private fun isTextMime(path: String): Boolean = when {
        path.endsWith(".html", ignoreCase = true) || path.endsWith(".htm", ignoreCase = true) -> true
        path.endsWith(".js", ignoreCase = true) || path.endsWith(".mjs", ignoreCase = true) -> true
        path.endsWith(".css", ignoreCase = true) -> true
        path.endsWith(".json", ignoreCase = true) -> true
        path.endsWith(".svg", ignoreCase = true) -> true
        else -> false
    }
}

/** 暴露给 coomi-bridge.js 的原生桥，方法名与参考项目 CoomiVisualizerBridge 完全一致。 */
internal class CoomiVisualizerJsBridge(private val controller: LyricMvWebController) {
    @JavascriptInterface
    fun onReady() = controller.dispatchReady()

    @JavascriptInterface
    fun onError(message: String?) = controller.dispatchError(message.orEmpty())

    @JavascriptInterface
    fun onResyncRequest() = controller.dispatchResync()
}

/**
 * 原版 Folia Web 视觉器控制器：通过 `window.__coomiBridge` 推送 config / clock / audio 三条通道，
 * 与参考项目 FoliaWebVisualizerView 的协议保持一致。
 */
internal class LyricMvWebController {
    private var webView: WebView? = null
    private val main = Handler(Looper.getMainLooper())
    private var pageReady = false
    private var lastConfigJson: String? = null
    private var lastPushedConfigJson: String? = null
    private var lastClockUptime = 0L
    private val clockInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    private val audioInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    var onReady: () -> Unit = {}
    var onError: (String) -> Unit = {}
    var onResyncRequest: () -> Unit = {}

    fun attach(view: WebView) {
        webView = view
    }

    fun load(url: String) {
        pageReady = false
        lastConfigJson = null
        lastPushedConfigJson = null
        lastClockUptime = 0L
        clockInFlight.set(false)
        audioInFlight.set(false)
        webView?.loadUrl(url)
    }

    fun dispatchReady() {
        main.post {
            pageReady = true
            // 就绪后立刻重放最近一次 config（与参考项目 BridgeCallbacks.onReady 一致）
            lastConfigJson?.let { json ->
                if (lastPushedConfigJson != json) {
                    lastPushedConfigJson = json
                    evaluate(configScript(json), null)
                }
            }
            onReady()
        }
    }

    fun dispatchError(message: String) {
        main.post { onError(message.ifBlank { "Web 视觉器报错" }) }
    }

    fun dispatchResync() {
        main.post { onResyncRequest() }
    }

    private fun configScript(configJson: String): String =
        "(function(){try{var b=window.__coomiBridge;" +
            "if(b&&typeof b.applyConfig==='function'){b.applyConfig($configJson);}}catch(e){}})();"

    fun pushConfig(configJson: String, force: Boolean = false) {
        lastConfigJson = configJson
        if (!pageReady) return
        if (!force && configJson == lastPushedConfigJson) return
        lastPushedConfigJson = configJson
        evaluate(configScript(configJson), null)
    }

    fun pushClock(
        currentTime: Double,
        duration: Double,
        playerState: String,
        sentAtMs: Long,
        playbackRate: Float,
        lyricOffsetMs: Int = 0,
    ) {
        if (!pageReady) return
        if (!currentTime.isFinite() || !duration.isFinite() || !playbackRate.isFinite()) return
        val now = SystemClock.uptimeMillis()
        if (now - lastClockUptime < 80L && playerState == "PLAYING") return
        if (!clockInFlight.compareAndSet(false, true)) return
        lastClockUptime = now
        val payload = JSONObject().apply {
            put("currentTime", currentTime)
            put("duration", duration)
            put("playerState", playerState)
            put("sentAtMs", sentAtMs)
            put("playbackRate", playbackRate.toDouble())
            put("lyricOffsetMs", lyricOffsetMs)
        }.toString()
        evaluate(
            "(function(){try{var b=window.__coomiBridge;" +
                "if(b&&typeof b.applyClock==='function'){b.applyClock($payload);}}catch(e){}})();",
        ) { clockInFlight.set(false) }
    }

    fun pushAudio(
        audioPower: Float,
        bass: Int,
        lowMid: Int,
        mid: Int,
        vocal: Int,
        treble: Int,
        spectrum: IntArray,
    ) {
        if (!pageReady) return
        if (!audioInFlight.compareAndSet(false, true)) return
        val bands = JSONObject().apply {
            put("bass", bass.coerceIn(0, 255))
            put("lowMid", lowMid.coerceIn(0, 255))
            put("mid", mid.coerceIn(0, 255))
            put("vocal", vocal.coerceIn(0, 255))
            put("treble", treble.coerceIn(0, 255))
        }
        val spectrumJson = JSONArray()
        for (v in spectrum) spectrumJson.put(v.coerceIn(0, 255))
        val payload = JSONObject().apply {
            put("audioPower", audioPower.coerceIn(0f, 1f).toDouble())
            put("bands", bands)
            put("spectrum", spectrumJson)
        }.toString()
        evaluate(
            "(function(){try{var b=window.__coomiBridge;" +
                "if(b&&typeof b.applyAudio==='function'){b.applyAudio($payload);}}catch(e){}})();",
        ) { audioInFlight.set(false) }
    }

    fun eval(script: String) = evaluate(script, null)

    private fun evaluate(script: String, onDone: (() -> Unit)?) {
        val view = webView ?: run {
            onDone?.invoke()
            return
        }
        fun runOnView() {
            try {
                view.evaluateJavascript(script) { onDone?.invoke() }
            } catch (_: Throwable) {
                onDone?.invoke()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runOnView()
        } else {
            val posted = main.post { runOnView() }
            if (!posted) onDone?.invoke()
        }
    }

    fun release() {
        val view = webView ?: return
        webView = null
        pageReady = false
        onReady = {}
        onError = {}
        onResyncRequest = {}
        lastConfigJson = null
        lastPushedConfigJson = null
        clockInFlight.set(false)
        audioInFlight.set(false)
        runCatching { (view.parent as? ViewGroup)?.removeView(view) }
        runCatching { view.stopLoading() }
        runCatching { view.loadUrl("about:blank") }
        runCatching { view.removeJavascriptInterface("CoomiVisualizerBridge") }
        runCatching { view.webViewClient = WebViewClient() }
        runCatching { view.destroy() }
    }
}

@SuppressLint("SetJavaScriptEnabled")
internal fun createLyricMvWebView(
    context: Context,
    controller: LyricMvWebController,
    packManager: LyricMvPackManager,
    onPageError: ((String) -> Unit)? = null,
): WebView {
    // 与参考项目 FoliaWebVisualizerView / FoliaWebVisualizerHost 对齐：
    // 硬件加速层 + 透明底 + MATCH_PARENT，避免 WebView 在 Compose 全屏页里落成黑块。
    return WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        setBackgroundColor(Color.TRANSPARENT)
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            textZoom = 100
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        webViewClient = LyricMvAssetClient(packManager, onPageError)
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                val line = "[lyricmv][web] ${consoleMessage.message()} " +
                    "@${consoleMessage.sourceId()}:${consoleMessage.lineNumber()}"
                when (consoleMessage.messageLevel()) {
                    ConsoleMessage.MessageLevel.ERROR -> Log.e(MV_WEB_TAG, line)
                    ConsoleMessage.MessageLevel.WARNING -> Log.w(MV_WEB_TAG, line)
                    else -> Log.d(MV_WEB_TAG, line)
                }
                return true
            }
        }
        addJavascriptInterface(CoomiVisualizerJsBridge(controller), "CoomiVisualizerBridge")
        controller.attach(this)
    }
}

/** 生成与参考项目同风格的合成频谱帧；播放时驱动 Folia 的音频响应效果。 */
internal data class MvSyntheticAudio(
    val power: Float,
    val bass: Int,
    val lowMid: Int,
    val mid: Int,
    val vocal: Int,
    val treble: Int,
    val spectrum: IntArray,
)

internal fun buildSyntheticAudio(phaseSeconds: Double): MvSyntheticAudio {
    val t = phaseSeconds
    fun wave(freq: Double, freq2: Double, phase: Double): Double =
        (0.5 + 0.5 * kotlin.math.sin(t * freq + phase)) * 0.65 +
            (0.5 + 0.5 * kotlin.math.sin(t * freq2 + phase * 1.7)) * 0.35

    val power = (0.46 + 0.18 * kotlin.math.sin(t * 2.1) + 0.10 * kotlin.math.sin(t * 5.3 + 1.2))
        .toFloat().coerceIn(0.16f, 0.92f)
    val bass = (wave(1.4, 2.9, 0.2) * 190 + 35).roundToInt().coerceIn(0, 255)
    val lowMid = (wave(2.2, 4.1, 1.1) * 170 + 30).roundToInt().coerceIn(0, 255)
    val mid = (wave(2.9, 5.7, 2.0) * 165 + 28).roundToInt().coerceIn(0, 255)
    val vocal = (wave(3.6, 6.3, 2.8) * 150 + 24).roundToInt().coerceIn(0, 255)
    val treble = (wave(4.8, 8.1, 3.4) * 140 + 16).roundToInt().coerceIn(0, 255)
    val spectrum = IntArray(64) { i ->
        val band = i / 63.0
        val shape = (1.0 - band * 0.55)
        val v = (wave(1.8 + band * 2.4, 3.1 + band * 4.0, i * 0.37) * 205 + 20) * shape
        v.roundToInt().coerceIn(0, 255)
    }
    return MvSyntheticAudio(power, bass, lowMid, mid, vocal, treble, spectrum)
}

private const val MV_WEB_TAG = "LyricMvWeb"