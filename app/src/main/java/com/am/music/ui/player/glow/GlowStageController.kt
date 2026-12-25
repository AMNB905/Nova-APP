package com.am.music.ui.player.glow

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/** 舞台四周被原生控件占住的宽度（单位是 WebView 的 CSS px，也就是 dp）。 */
internal data class GlowStageInsets(
    val topPx: Int = 0,
    val bottomPx: Int = 0,
    val leftPx: Int = 0,
    val rightPx: Int = 0,
)

/** 舞台主动回传的事件。回调都发生在主线程。 */
internal interface GlowStageEvents {
    fun onSeek(positionSec: Double, trackKey: String)
    fun onBrowsingChanged(isBrowsing: Boolean)
    fun onPalette(highlightHex: String, colors: List<String>)
    fun onFailure(reason: String)
}

/**
 * GlowMusic 歌词舞台（WebGL2，离线单页）在 Android 侧的宿主。
 *
 * 舞台页面来自 `assets/glow_stage/stage.html`（由 tools/glow_stage/build_stage.mjs 从
 * GlowMusic 的 ios-stage 离线产物注入桥垫片得到），它和 GlowMusic iOS 端是同一套
 * JS 协议，只是把 `window.webkit.messageHandlers.amBridge.postMessage` 转成了
 * `AmStageNative.postMessage(JSON)`。方向反过来，原生调 `window.__AM_STAGE__` 上的
 * 三个方法：
 *
 * - `updateOptions(patch)`：布局 insets、暂停渲染（`pausedVisual`）等；
 * - `loadTrack(payload)`：曲目信息 + 封面 dataURL + 增强 LRC 歌词；
 * - `syncClock(payload)`：播放时钟（每 0.5 秒校准 + 拖动/暂停/恢复时 `discontinuity`）。
 *
 * 页面加载是异步的：ready 之前调用的东西都会记在 pending 里，ready 时按
 * 「options → loadTrack → syncClock」的顺序补发，调用方不用关心时序。
 *
 * 线程约定：公开方法都在主线程调；JS 桥回调在后台线程，统一转回主线程处理。
 */
internal class GlowStageController(context: Context) {

    private val hostContext = context
    private val main = Handler(Looper.getMainLooper())

    private var webView: WebView? = null
    @Volatile
    private var released = false
    private var timelineSeq = 0L
    private var currentTrackId: String? = null
    private var pendingOptions = JSONObject()
    private var pendingTrack: JSONObject? = null
    private var pendingClock: JSONObject? = null

    /** 舞台页面是否已报到 ready（Compose 可读，用于把旧歌词切走 / 收起加载态）。 */
    var isReady by mutableStateOf(false)
        private set

    /** 舞台起不来（WebGL 不可用 / 渲染进程崩溃 / 歌词解析不出来）时的原因，null = 正常。 */
    var failure by mutableStateOf<String?>(null)
        private set

    var events: GlowStageEvents? = null

    /**
     * 给 Compose AndroidView 用的视图。同一个 PlayerScreen 生命周期里只有这一个 WebView：
     * 离开歌词页时 Compose 把它从父容器摘下来，但不清掉；再进歌词页直接挂回去，
     * 页面不用重新加载（GL 上下文、字形图集都还在）。
     */
    fun view(): WebView {
        val existing = webView
        if (existing != null) {
            (existing.parent as? ViewGroup)?.removeView(existing)
            return existing
        }
        return createView().also { webView = it }
    }

    fun updateOptions(patch: JSONObject) {
        if (released) return
        mergeInto(pendingOptions, patch)
        if (isReady) evaluate("updateOptions", patch.toString())
    }

    /** 只切渲染开关：pausedVisual=true 时舞台停止绘制（页面不可见 / 进入清屏 / 离开歌词页）。 */
    fun setPaused(paused: Boolean) {
        if (released) return
        val patch = JSONObject().put("pausedVisual", paused)
        pendingOptions.put("pausedVisual", paused)
        // 暂停态是瞬时状态，直接发给页面；ready 前的会在 flush 时按 pendingOptions 补上
        if (isReady) evaluate("updateOptions", patch.toString())
    }

    fun loadTrack(
        id: String,
        title: String,
        artist: String,
        album: String,
        durationSec: Double,
        lyricContent: String,
        coverDataUrl: String? = null,
    ) {
        if (released) return
        val payload = JSONObject()
            .put("id", id)
            .put("title", title)
            .put("artist", artist)
            .put("album", album)
            .put("durationSec", durationSec.coerceAtLeast(0.0))
            .put("lyricFormat", "lrc")
            .put("lyricContent", lyricContent)
        if (!coverDataUrl.isNullOrEmpty()) payload.put("coverDataUrl", coverDataUrl)
        currentTrackId = id
        pendingTrack = payload
        if (isReady) evaluate("loadTrack", payload.toString())
    }

    /**
     * 下发权威播放时钟。位置来自播放器的真实采样（不是动画估值），
     * 所以 `positionCalibrated` 恒为 true；`discontinuity=true` 用于切歌、拖动、
     * 暂停/继续和从后台恢复——舞台收到后会直接对齐时间轴、清掉「点了歌词等时钟」的挂起状态。
     */
    fun syncClock(
        trackKey: String,
        positionSec: Double,
        durationSec: Double,
        isPlaying: Boolean,
        discontinuity: Boolean,
        playbackRate: Double = 1.0,
    ) {
        if (released || trackKey != currentTrackId) return
        timelineSeq += 1
        val payload = JSONObject()
            .put("trackKey", trackKey)
            .put("positionSec", positionSec.coerceAtLeast(0.0))
            .put("durationSec", durationSec.coerceAtLeast(0.0))
            .put("isPlaying", isPlaying)
            .put("timelineSeq", timelineSeq)
            .put("positionCalibrated", true)
            .put("discontinuity", discontinuity)
            // 舞台时钟按倍率推进（Nova 内置舞台补丁：PlaybackClock.setPlaybackRate）
            .put("playbackRate", playbackRate.takeIf { it.isFinite() && it > 0.0 } ?: 1.0)
        pendingClock = payload
        if (isReady) evaluate("syncClock", payload.toString())
    }

    fun release() {
        if (released) return
        released = true
        events = null
        isReady = false
        pendingTrack = null
        pendingClock = null
        // 注意：不能边遍历 keys() 边 remove，会抛 ConcurrentModificationException
        pendingOptions = JSONObject()
        val view = webView
        webView = null
        if (view != null) {
            runCatching { view.stopLoading() }
            runCatching { view.removeJavascriptInterface(BRIDGE_NAME) }
            runCatching { (view.parent as? ViewGroup)?.removeView(view) }
            runCatching { view.destroy() }
        }
    }

    // ---- JS → 原生 ----

    internal fun postFromBridge(json: String?) {
        if (released || json.isNullOrBlank()) return
        main.post {
            if (!released) handleMessage(json)
        }
    }

    private fun handleMessage(json: String) {
        val message = runCatching { JSONObject(json) }.getOrNull() ?: return
        when (message.optString("type")) {
            "ready" -> handleReady()
            "seek" -> {
                val trackKey = message.optString("trackKey")
                val positionSec = message.optDouble("positionSec", Double.NaN)
                if (trackKey == currentTrackId && positionSec.isFinite()) {
                    events?.onSeek(positionSec.coerceAtLeast(0.0), trackKey)
                }
            }
            "browsingChanged" -> events?.onBrowsingChanged(message.optBoolean("isBrowsing"))
            "palette" -> {
                val colors = ArrayList<String>()
                val array = message.optJSONArray("colors")
                if (array != null) {
                    for (i in 0 until array.length()) {
                        val value = array.optString(i)
                        if (value.isNotBlank()) colors.add(value)
                    }
                }
                events?.onPalette(message.optString("highlightHex"), colors)
            }
            "error" -> fail(message.optString("code").ifBlank { "stage-error" })
        }
    }

    private fun handleReady() {
        if (released || isReady) return
        isReady = true
        if (pendingOptions.length() > 0) evaluate("updateOptions", pendingOptions.toString())
        pendingTrack?.let { evaluate("loadTrack", it.toString()) }
        pendingClock?.let { evaluate("syncClock", it.toString()) }
    }

    private fun fail(reason: String) {
        if (released || failure != null) return
        failure = reason
        isReady = false
        events?.onFailure(reason)
    }

    // ---- 建 WebView ----

    @SuppressLint("SetJavaScriptEnabled")
    private fun createView(): WebView {
        // 优先用 Activity Context 建 WebView：部分机型（如荣耀）用 Application Context 建出来的
        // WebView 在合成/硬件加速上表现异常，会只显示黑屏。拿不到 Activity 再退回 Application。
        val viewContext = if (hostContext is android.app.Activity) hostContext else hostContext.applicationContext
        val web = WebView(viewContext)
        web.setBackgroundColor(STAGE_BG)
        web.isVerticalScrollBarEnabled = false
        web.overScrollMode = View.OVER_SCROLL_NEVER
        web.isLongClickable = false
        web.setOnLongClickListener { true }
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            textZoom = 100
        }
        web.addJavascriptInterface(GlowStageBridge(this), BRIDGE_NAME)
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // 返回 true 表示宿主自己兜底（换回旧歌词页），不要让系统把整个进程带走
                fail("renderer-gone")
                return true
            }
        }
        val html = hostContext.assets.open(STAGE_ASSET).use { it.readBytes().toString(Charsets.UTF_8) }
        web.loadDataWithBaseURL(STAGE_BASE_URL, html, "text/html", "utf-8", null)
        return web
    }

    private fun evaluate(method: String, payloadJson: String) {
        if (failure != null) return
        val view = webView ?: return
        val js = "(function(){try{var s=window.__AM_STAGE__;" +
            "if(s&&typeof s.$method==='function'){s.$method($payloadJson);}" +
            "}catch(e){console.error('glow-stage',e);}})();"
        // 渲染进程刚崩过 / WebView 已销毁时 evaluateJavascript 可能抛异常，兜住不让它带走宿主
        runCatching { view.evaluateJavascript(js, null) }
    }

    private fun mergeInto(target: JSONObject, patch: JSONObject) {
        val keys = patch.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            target.put(key, patch.get(key))
        }
    }

    private companion object {
        const val STAGE_ASSET = "glow_stage/stage.html"
        const val STAGE_BASE_URL = "https://glow-stage.local/"
        const val BRIDGE_NAME = "AmStageNative"
        val STAGE_BG: Int = Color.parseColor("#0C0C12")
    }
}

/** `addJavascriptInterface` 暴露给舞台页面的入口（舞台脚本里叫 `window.AmStageNative`）。 */
@Keep
internal class GlowStageBridge(private val controller: GlowStageController) {
    @Keep
    @JavascriptInterface
    fun postMessage(json: String?) {
        controller.postFromBridge(json)
    }
}