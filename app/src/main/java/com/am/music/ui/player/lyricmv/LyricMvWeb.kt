package com.am.music.ui.player.lyricmv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.io.ByteArrayInputStream

/**
 * 本地壳页面的 WebView 客户端：
 * - `https://nova.local/lyric-mv/` 下从 APK assets 读取最小播放器壳（不含任何效果脚本/预览图）；
 * - 壳页面里的 fetch 直接访问 `https://music.xiaorou.top/mv/...`（云端清单与效果包）；
 * - 只允许停留在本地壳，任何外部跳转一律拦截。
 */
internal class LyricMvAssetClient(private val appContext: Context) : WebViewClient() {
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
                mapOf("Cache-Control" to "no-cache"),
                stream,
            )
        } catch (_: Exception) {
            notFound()
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        return request?.url?.host != LYRIC_MV_HOST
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
internal fun createLyricMvWebView(context: Context, controller: LyricMvWebController): WebView {
    return WebView(context).apply {
        setBackgroundColor(Color.BLACK)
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
        webViewClient = LyricMvAssetClient(context.applicationContext)
        addJavascriptInterface(LyricMvBridge(controller), "LyricMVHost")
        controller.attach(this)
    }
}