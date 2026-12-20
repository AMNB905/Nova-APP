package com.am.music.ui.player.lyricmv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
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
import org.json.JSONObject
import java.io.ByteArrayInputStream

/**
 * 本地壳页面的 WebView 客户端：
 * - `https://appassets.androidplatform.net/lyric-mv/` 下从 APK assets 读取最小播放器壳（不含任何效果脚本/预览图）；
 * - 壳页面里的 fetch 直接访问 `https://music.xiaorou.top/mv/...`（云端清单与效果包）；
 * - 只允许停留在本地壳，任何外部跳转一律拦截。
 */
internal class LyricMvAssetClient(
    private val appContext: Context,
    private val onPageError: ((String) -> Unit)? = null,
) : WebViewClient() {
    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
        val uri: Uri = request?.url ?: return null
        if (uri.host != LYRIC_MV_HOST) return null
        val path = uri.path ?: return notFound()
        if (!path.startsWith(LYRIC_MV_ASSET_PREFIX)) return notFound()
        val rel = path.removePrefix(LYRIC_MV_ASSET_PREFIX)
        if (rel.isBlank() || rel.contains("..") || rel.startsWith("/") || rel.contains("\\")) {
            return notFound()
        }
        return try {
            val stream = appContext.assets.open("lyric-mv/$rel")
            WebResourceResponse(
                mimeOf(rel),
                "utf-8",
                200,
                "OK",
                mapOf(
                    "Cache-Control" to "no-cache",
                    "Access-Control-Allow-Origin" to "*",
                    "Cross-Origin-Resource-Policy" to "cross-origin",
                ),
                stream,
            )
        } catch (_: Exception) {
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
        Log.w(MV_WEB_TAG, "HTTP $status url=$url")
        if (request?.isForMainFrame == true && status >= 400) {
            onPageError?.invoke("页面加载失败：HTTP $status")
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
        path.endsWith(".svg", ignoreCase = true) -> "image/svg+xml"
        else -> "application/octet-stream"
    }
}

internal class LyricMvBridge(private val controller: LyricMvWebController) {
    @JavascriptInterface
    fun postMessage(message: String) {
        controller.dispatch(message)
    }
}

internal class LyricMvWebController {
    private var webView: WebView? = null
    private val main = Handler(Looper.getMainLooper())
    var onEvent: (JSONObject) -> Unit = {}

    fun attach(view: WebView) {
        webView = view
    }

    fun load(url: String) {
        webView?.loadUrl(url)
    }

    fun dispatch(raw: String) {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return
        main.post { onEvent(json) }
    }

    fun eval(script: String) {
        runCatching { webView?.evaluateJavascript(script, null) }
    }

    /**
     * 调用 LyricMVHub 上的异步方法；失败时把错误通过桥回传，避免 Promise 拒绝无声丢失。
     */
    fun callHub(expression: String, action: String, effectId: String = "") {
        val view = webView ?: return
        val actionQ = JSONObject.quote(action)
        val effectQ = JSONObject.quote(effectId)
        val script = "(function(){" +
            "function fail(e){try{window.LyricMVHost&&window.LyricMVHost.postMessage(JSON.stringify({" +
            "type:'nova-call-error',action:$actionQ,effect:$effectQ,message:String((e&&e.message)||e)" +
            "}));}catch(_){}}" +
            "try{var r=($expression);if(r&&typeof r.catch==='function'){r.catch(fail);}}catch(e){fail(e);}" +
            "})();"
        runCatching { view.evaluateJavascript(script, null) }
    }

    fun requestSnapshot() {
        eval(SNAPSHOT_JS)
    }

    /**
     * 按 WebView 实际像素尺寸重建画布，再注入歌曲配置。
     * 横竖屏切换后 WebView 尺寸会变，串行调用 resize -> configure，
     * 确保 renderer 用新尺寸重绘，而不是沿用进入页面前缓存的旧画布。
     */
    fun resizeAndConfigure(width: Int, height: Int, configJson: String) {
        val expression = "(function(){" +
            "var h=window.LyricMVHub;if(!h||!h.ready())return Promise.resolve(null);" +
            "var run=function(){" +
            "var p=(typeof h.resize==='function')?h.resize($width,$height):Promise.resolve(null);" +
            "return Promise.resolve(p).then(function(){return h.configure($configJson);});" +
            "};" +
            "var q=(window.__novaMvApplyQueue||Promise.resolve()).catch(function(){}).then(run);" +
            "window.__novaMvApplyQueue=q.catch(function(){});" +
            "return q;" +
            "})()"
        callHub(expression, "configure")
    }

    fun setTime(seconds: Double) {
        if (!seconds.isFinite()) return
        eval("(function(){try{var h=window.LyricMVHub;if(h&&h.ready&&h.ready()){h.setTime($seconds);}}catch(_){}})();")
    }

    fun dismissShellOverlay() {
        eval(DISMISS_OVERLAY_JS)
    }

    fun release() {
        val view = webView ?: return
        webView = null
        onEvent = {}
        runCatching { (view.parent as? ViewGroup)?.removeView(view) }
        runCatching { view.stopLoading() }
        runCatching { view.loadUrl("about:blank") }
        runCatching { view.removeJavascriptInterface("LyricMVHost") }
        runCatching { view.webViewClient = WebViewClient() }
        runCatching { view.destroy() }
    }

    companion object {
        private const val SNAPSHOT_JS =
            "(function(){try{var h=window.LyricMVHub;if(!h||!h.ready())return;" +
                "var e=h.listEffects(),c=h.listCached(),s=h.getState();" +
                "window.LyricMVHost&&window.LyricMVHost.postMessage(JSON.stringify(" +
                "{type:'nova-snapshot',effects:e,cached:c,state:s}));}catch(_){}})();"

        private const val DISMISS_OVERLAY_JS =
            "(function(){var o=document.getElementById('player-overlay');" +
                "if(o){o.classList.add('hidden');o.classList.remove('error');}})();"
    }
}

@SuppressLint("SetJavaScriptEnabled")
internal fun createLyricMvWebView(
    context: Context,
    controller: LyricMvWebController,
    onPageError: ((String) -> Unit)? = null,
): WebView {
    // 配置与参考项目 FoliaWebVisualizerView 对齐：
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
        }
        webViewClient = LyricMvAssetClient(context.applicationContext, onPageError)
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
        addJavascriptInterface(LyricMvBridge(controller), "LyricMVHost")
        controller.attach(this)
    }
}

private const val MV_WEB_TAG = "LyricMvWeb"