package com.am.music.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.am.music.AMMusicApp
import com.am.music.data.island.IslandAppearance
import com.am.music.data.island.IslandPrefs
import com.am.music.service.island.IslandBackdrop
import com.am.music.service.island.IslandGeometry
import com.am.music.service.island.IslandGestureHost
import com.am.music.service.island.IslandGestures
import com.am.music.service.island.IslandLocateController
import com.am.music.service.island.IslandOverlay
import com.am.music.service.island.IslandOverlayFactory
import com.am.music.service.island.IslandScreen
import com.am.music.service.island.IslandSpectrumAnimator
import com.am.music.service.island.IslandStatusRenderer
import com.am.music.service.island.IslandWindowAnimator
import com.am.music.service.island.IslandWindowHost
import com.am.music.ui.island.IslandDebug
import com.am.music.ui.island.IslandNavigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * 灵动岛（系统级悬浮窗，仿 iOS Dynamic Island）。
 *
 * 形态：
 * - 收起：黑色胶囊，[封面 20dp | 锚点 | 12 根模拟频谱]，宽 = max(长度, 56+锚点)，
 *   圆角 = 高的一半，视觉上是一颗药丸。
 * - 展开：顶边钉在锚点，向下弹出播放卡（56dp 封面 + 歌名/歌手 + 可拖进度条 +
 *   当前/总时长 + 上一首/播放/下一首），3 秒无操作自动收回。
 *
 * 外观两档（设置页可切）：
 * - 纯黑：0.95 黑底，最省电，任何壁纸下都稳。
 * - 自定义：用户选的图片或视频铺底（视频静音循环），上面压一层暗色 scrim 保证白字可读。
 *
 * 展开/收起只改一次窗口几何（fillGeometry + 一次 updateViewLayout），动画只作用在
 * 内容层的 alpha/scale：逐帧改 WindowManager 尺寸在不少 ROM 上会被直接忽略，
 * 那就是「点了展不开」的根因。
 *
 * 坐标系：窗口用 FLAG_LAYOUT_IN_SCREEN，y=0 对齐物理屏幕顶，锚点百分比才能精确
 * 对齐摄像头挖孔（否则永远差一个状态栏高度）。
 *
 * 与系统媒体岛的关系：设置页把系统媒体通知降级为普通通知后，这里才有意义——
 * 否则两套岛会同时出现在屏幕上。
 *
 * 视图树在 [IslandOverlayFactory]，背景在 [IslandBackdrop]，几何在 [IslandGeometry]；
 * 这个类只留生命周期、状态同步和窗口挂载。
 */
@OptIn(UnstableApi::class)
internal class DynamicIslandService : Service(), IslandWindowHost, IslandGestureHost {

    private lateinit var wm: WindowManager

    private var overlay: IslandOverlay? = null
    private var geometry: IslandGeometry? = null
    private var backdrop: IslandBackdrop? = null
    private var locateController: IslandLocateController? = null

    // 视图引用统一从 overlay 取：重建时整体换掉，不用逐个字段置 null。
    private val rootBox: View? get() = overlay?.root
    private val contentBox: LinearLayout? get() = overlay?.content
    private val bgStack: View? get() = overlay?.backgroundLayer
    private val anchorDot: View? get() = overlay?.anchorDot
    private val coverImg: ImageView? get() = overlay?.cover
    private val anchorView: View? get() = overlay?.anchor
    private val leftPad: View? get() = overlay?.leftPad
    private val rightPad: View? get() = overlay?.rightPad
    private val collapsedBar: View? get() = overlay?.collapsedBar
    private val spectrumView get() = overlay?.collapsedBar
    private val collapsedProgress get() = overlay?.collapsedProgress
    private val expandedContent: LinearLayout? get() = overlay?.expandedContent
    private val titleTv get() = overlay?.title
    private val artistTv get() = overlay?.artist
    private val progressBar get() = overlay?.progressBar
    private val prevBtn get() = overlay?.previousButton
    private val playBtn get() = overlay?.playButton
    private val nextBtn get() = overlay?.nextButton
    private val layoutParams get() = overlay?.layoutParams

    /** 主题色（ARGB）：进度条、频谱、播放键用它上色。 */
    private var accentColor = Color.WHITE

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val spectrum = IslandSpectrumAnimator { spectrumView }
    private val windowAnimator = IslandWindowAnimator(this)
    private val gestures = IslandGestures(this)
    private var statusRenderer: IslandStatusRenderer? = null

    private var currentExpanded = false
    private var animating = false
    private var geometryRecoveryUsed = false
    private var locateMode = false
    private var locateAutoStart = false
    private var entryAnimated = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        IslandDebug.log(
            "service onCreate canDraw=${Settings.canDrawOverlays(this)} " +
                "sw=${IslandScreen.width(this)} sh=${IslandScreen.height(this)} " +
                "density=${resources.displayMetrics.density}"
        )
        showOverlay()
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        IslandDebug.log("onStartCommand action=${intent?.action}")
        when (intent?.action) {
            ACTION_STOP -> stopSelf()
            ACTION_REFRESH -> rebuild()
            ACTION_LOCATE -> {
                if (isLandscape()) {
                    Toast.makeText(this, "横屏不显示岛，转竖屏再定位", Toast.LENGTH_SHORT).show()
                    return START_NOT_STICKY
                }
                locateAutoStart = intent.getBooleanExtra(EXTRA_AUTO_START, false)
                locateMode = true
                rebuild()
            }
            ACTION_SET_WIDTH -> applyWidth()
            ACTION_SET_ANCHOR -> applyAnchor()
            ACTION_SET_ACCENT -> applyAccent()
            ACTION_SET_ANCHOR_POS -> applyAnchorPos(
                intent.getFloatExtra(EXTRA_ANCHOR_X, -1f),
                intent.getFloatExtra(EXTRA_ANCHOR_Y, -1f),
            )
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        spectrum.stop()
        removeOverlay()
        // 定位模式关闭服务不关总开关（只有正常模式才算「关掉岛」）
        if (!locateMode) IslandPrefs.setEnabled(this, false)
        super.onDestroy()
    }

    private fun rebuild() {
        removeOverlay()
        showOverlay()
    }

    // ==================== 悬浮窗 ====================

    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        removeOverlay()
        if (locateMode) {
            showLocateOverlay()
        } else {
            showIslandOverlay()
        }
    }

    /** 定位模式：只有一个黑点，拖它对齐摄像头/挖孔，轻点完成。 */
    private fun showLocateOverlay() {
        locateController = IslandLocateController(
            context = this,
            wm = wm,
            onLocated = {
                locateMode = false
                rebuild()
            },
            onStopped = { stopSelf() },
        ).also { it.show(locateAutoStart) }
    }
    /** 正常模式：胶囊 + 三种可选外观。 */
    private fun showIslandOverlay() {
        val appearance = IslandPrefs.appearance(this)
        // 主题色：只染进度条 / 频谱 / 播放键，文字保持白色
        accentColor = IslandPrefs.accentColor(this)

        val built = IslandOverlayFactory.build(
            context = this,
            appearance = appearance,
            accentColor = accentColor,
            anchorSizeDp = IslandPrefs.anchorSize(this),
            hasCustomUri = IslandPrefs.customUri(this) != null,
        )
        overlay = built
        val geo = IslandGeometry(this, built)
        geometry = geo
        backdrop = IslandBackdrop(this, scope, built.backgroundLayer, built.backgroundScrim)
        statusRenderer = IslandStatusRenderer(
            context = this,
            scope = scope,
            overlay = built,
            playbackState = { playbackState() },
            isExpanded = { currentExpanded },
            accentColor = { accentColor },
            loadCoverFile = { url -> app().container.coverCache.ensure(url) },
            startSpectrum = { spectrum.start() },
            stopSpectrum = { spectrum.stop() },
            seekTo = { app().container.playbackManager.seekTo(it) },
            scheduleAutoCollapse = { scheduleAutoCollapse() },
        ).also { it.bindSeekBar() }

        currentExpanded = IslandPrefs.isExpanded(this)
        applyStateToViews()
        geo.fill(currentExpanded)
        if (currentExpanded) scheduleAutoCollapse()

        gestures.attach(built.root, resources.displayMetrics.density)
        wm.addView(built.root, built.layoutParams)
        built.root.visibility = View.GONE
        IslandDebug.log(
            "overlay added expanded=$currentExpanded " +
                "lp=${built.layoutParams.width}x${built.layoutParams.height}@" +
                "${built.layoutParams.x},${built.layoutParams.y} anchor=${IslandPrefs.anchorSize(this)}dp"
        )
        built.root.post {
            val p = IntArray(2)
            runCatching { built.root.getLocationOnScreen(p) }
            IslandDebug.log(
                "onScreen=${p[0]},${p[1]} real=${built.root.width}x${built.root.height} " +
                    "vis=${if (built.root.visibility == View.VISIBLE) "V" else "G"} att=${built.root.isAttachedToWindow}"
            )
            // 让悬浮窗自己试着藏状态栏：状态栏窗口在，摄像头那条带的触摸就归 SystemUI。
            // 非焦点窗口的系统栏请求，部分 ROM 会忽略——成功与否都记一条。
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val c = built.root.windowInsetsController
                if (c == null) {
                    IslandDebug.log("insetsController=null（ROM 不给悬浮窗控系统栏）")
                } else {
                    val ok = runCatching { c.hide(WindowInsets.Type.statusBars()) }.isSuccess
                    IslandDebug.log("insets hide statusBars requested=$ok")
                }
            }
        }

        if (appearance == IslandAppearance.CUSTOM) {
            backdrop?.apply(IslandPrefs.customUri(this))
        }

        if (!currentExpanded && !entryAnimated) {
            if (IslandPrefs.isAnchorSet(this) && !isLandscape()) {
                entryAnimated = true
                built.root.post { geo.entryScaleIn(built.root) }
            }
        }
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /** 横屏不显示岛：旋转时立刻收起并隐藏，不用等 200ms 轮询。 */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val box = rootBox ?: locateController?.root ?: return
        if (newConfig.orientation != Configuration.ORIENTATION_LANDSCAPE) return
        cancelAutoCollapse()
        if (currentExpanded) {
            currentExpanded = false
            IslandPrefs.setExpanded(this, false)
            applyStateToViews()
            applyGeometry()
        }
        setShown(box, false, "landscape(rotate)")
    }

    // ==================== 定位与几何 ====================

    private fun applyStateToViews() {
        expandedContent?.visibility = if (currentExpanded) View.VISIBLE else View.GONE
        collapsedBar?.visibility = if (currentExpanded) View.GONE else View.VISIBLE
        anchorView?.visibility = if (currentExpanded) View.GONE else View.VISIBLE
        leftPad?.visibility = if (currentExpanded) View.GONE else View.VISIBLE
        rightPad?.visibility = if (currentExpanded) View.GONE else View.VISIBLE
        // 收起看细线，展开看 SeekBar，两者不同时出现
        collapsedProgress?.visibility = if (currentExpanded) View.GONE else View.VISIBLE
        contentBox?.gravity = if (currentExpanded) Gravity.TOP else Gravity.CENTER_VERTICAL
        val density = resources.displayMetrics.density
        // 内边距只加在内容层：加在 root 上会把背景层（自定义图片/视频）挤成不满铺，
        // 展开态还会把底部三键裁掉。
        rootBox?.setPadding(0, 0, 0, 0)
        contentBox?.setPadding(
            if (currentExpanded) (12 * density).toInt() else (8 * density).toInt(),
            if (currentExpanded) (6 * density).toInt() else 0,
            if (currentExpanded) (12 * density).toInt() else (8 * density).toInt(),
            if (currentExpanded) (8 * density).toInt() else 0,
        )
    }

    private fun removeOverlay() {
        spectrum.stop()
        statusRenderer?.release()
        statusRenderer = null
        backdrop?.release()
        backdrop = null
        overlay?.let { runCatching { wm.removeView(it.root) } }
        overlay = null
        geometry = null
        locateController?.hide()
        locateController = null
    }

    // ==================== 展开 / 收起 ====================

    private val autoCollapseTask = Runnable {
        if (currentExpanded && !animating) windowAnimator.setExpanded(false)
    }

    override fun scheduleAutoCollapse() {
        handler.removeCallbacks(autoCollapseTask)
        handler.postDelayed(autoCollapseTask, 3000)
    }

    override fun cancelAutoCollapse() {
        handler.removeCallbacks(autoCollapseTask)
    }

    /**
     * 把窗口几何一次性摆到当前状态（展开 / 收起）。
     *
     * 只调用一次 updateViewLayout，**不摘窗**：
     * ① 摘窗重挂会销毁 TextureView 的 SurfaceTexture，视频背景要重建 surface 才继续出帧，
     *    表现就是「收纳后再展开卡一下」——所以正常路径不走重挂；
     * ② 真遇到 ROM 忽略 resize（下面 post 里量出宽高不对），才退到 recoverWindow 兜底。
     */
    private fun applyGeometry() {
        val root = rootBox ?: return
        val geo = geometry ?: return
        geo.fill(currentExpanded)
        root.invalidateOutline()
        bgStack?.invalidateOutline()
        val lp = layoutParams ?: return
        geometryRecoveryUsed = false
        runCatching { wm.updateViewLayout(root, lp) }.onFailure {
            IslandDebug.log("updateViewLayout fail: ${it.message}")
            recoverWindow(root, lp)
        }
        // 有些 ROM 的 WindowManager 会「接受」这次 updateViewLayout 但根本不改尺寸，
        // 表现就是点了没反应。下一帧量一下真实宽高，对不上就摘了重挂一次（每个状态只救一次）。
        root.post {
            if (!root.isAttachedToWindow) return@post
            if (root.width != lp.width || root.height != lp.height) {
                IslandDebug.log("size mismatch want=${lp.width}x${lp.height} got=${root.width}x${root.height}, 重挂")
                recoverWindow(root, lp)
            }
        }
    }

    private fun recoverWindow(root: View, lp: WindowManager.LayoutParams) {
        if (geometryRecoveryUsed) return
        geometryRecoveryUsed = true
        runCatching {
            wm.removeView(root)
            wm.addView(root, lp)
        }
        // 兜底重挂会重建 SurfaceTexture：把视频重新绑一次，避免等它自己发现 surface 变了
        root.post { backdrop?.reattachVideo() }
    }

    // ==================== 轮询 ====================

    private val tick = object : Runnable {
        override fun run() {
            update()
            handler.postDelayed(this, 200)
        }
    }

    private fun playbackState() = app().container.playbackManager.state.value

    /** 岛的显示/隐藏只在变化时记一条：点不动的时候，先确认「你点的是不是我们这颗」。 */
    private fun setShown(box: View, shown: Boolean, why: String) {
        val want = if (shown) View.VISIBLE else View.GONE
        if (box.visibility == want) return
        box.visibility = want
        if (!shown) spectrum.stop()
        IslandDebug.log("island ${if (shown) "SHOW" else "HIDE"} ($why)")
    }

    private fun app(): AMMusicApp = application as AMMusicApp

    private fun update() {
        if (locateMode) return
        statusRenderer?.update()
    }
    // ==================== 滑块热更新 ====================

    private fun applyWidth() = refreshGeometry()

    /** 主题色热更新：不重建视图，只换三处着色（改色时岛不会闪一下）。 */
    private fun applyAccent() {
        val color = IslandPrefs.accentColor(this)
        if (color == accentColor) return
        accentColor = color
        progressBar?.apply {
            progressTintList = android.content.res.ColorStateList.valueOf(color)
            thumbTintList = android.content.res.ColorStateList.valueOf(color)
        }
        spectrumView?.barColor = color
        collapsedProgress?.color = color
        playBtn?.setColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN)
        val b = playBtn
        if (b != null) b.invalidate()
    }

    private fun applyAnchor() {
        val density = resources.displayMetrics.density
        val s = (IslandPrefs.anchorSize(this) * density).toInt()
        anchorView?.let {
            it.layoutParams = LinearLayout.LayoutParams(s, s)
            it.requestLayout()
        }
        anchorDot?.let { it.layoutParams = FrameLayout.LayoutParams(s, s) }
        refreshGeometry()
    }

    private fun applyAnchorPos(xPercent: Float, yPercent: Float) {
        if (locateMode) return
        refreshGeometry()
    }

    /** 设置页拖滑块 / 重新定位后的统一入口：按当前 prefs 重摆一次窗口。 */
    private fun refreshGeometry() {
        // 定位模式下窗口是那颗黑点，几何完全不同，不能按岛来算
        if (locateMode || animating) return
        applyGeometry()
    }

    // ==================== 协作类宿主接口 ====================

    override val windowRoot: View? get() = rootBox
    override val windowContent: LinearLayout? get() = contentBox
    override val windowBackground: View? get() = bgStack
    override val windowExpandedCard: LinearLayout? get() = expandedContent
    override val windowParams: WindowManager.LayoutParams? get() = layoutParams
    override val windowDensity: Float get() = resources.displayMetrics.density
    override var windowExpanded: Boolean
        get() = currentExpanded
        set(value) { currentExpanded = value }
    override var windowAnimating: Boolean
        get() = animating
        set(value) { animating = value }
    override fun onExpansionChanged() = applyStateToViews()
    override fun applyWindowGeometry() = applyGeometry()
    override fun persistExpanded(expanded: Boolean) = IslandPrefs.setExpanded(this, expanded)
    override fun postDelayed(action: Runnable, delayMs: Long) {
        handler.postDelayed(action, delayMs)
    }
    override fun anchorCenterX(): Int = IslandGeometry.anchorCenterPx(this).first
    override fun anchorSizePx(): Int =
        (IslandPrefs.anchorSize(this) * resources.displayMetrics.density).toInt()
    override fun logWindow(message: String) = IslandDebug.log(message)

    override val gestureContent: LinearLayout? get() = contentBox
    override val gestureCover: View? get() = coverImg
    override val gestureTitle: View? get() = titleTv
    override val gestureArtist: View? get() = artistTv
    override val gesturePrevious: View? get() = prevBtn
    override val gesturePlay: View? get() = playBtn
    override val gestureNext: View? get() = nextBtn
    override val gestureExpanded: Boolean get() = currentExpanded
    override val gestureAnimating: Boolean get() = animating
    override fun onPreviousTrack() {
        app().container.playbackManager.previous()
    }
    override fun onTogglePlayPause() {
        app().container.playbackManager.togglePlayPause()
    }
    override fun onNextTrack() {
        app().container.playbackManager.next()
    }
    override fun setExpanded(expanded: Boolean) = windowAnimator.setExpanded(expanded)
    override fun openPlayer() = IslandNavigator.requestOpenPlayer(this)
    override fun logGesture(message: String) = IslandDebug.log(message)

    companion object {
        const val ACTION_STOP = "com.am.music.island.STOP"
        const val ACTION_LOCATE = "com.am.music.island.LOCATE"
        const val ACTION_REFRESH = "com.am.music.island.REFRESH"
        const val ACTION_SET_WIDTH = "com.am.music.island.SET_WIDTH"
        const val ACTION_SET_ANCHOR = "com.am.music.island.SET_ANCHOR"
        const val ACTION_SET_ACCENT = "com.am.music.island.SET_ACCENT"
        const val ACTION_SET_ANCHOR_POS = "com.am.music.island.SET_ANCHOR_POS"
        const val EXTRA_ANCHOR_X = "anchor_x"
        const val EXTRA_ANCHOR_Y = "anchor_y"
        const val EXTRA_AUTO_START = "auto_start"

        /** 服务是否活着：MainActivity 回前台时据此决定要不要补启（同进程，直接读内存即可）。 */
        @Volatile
        var isRunning: Boolean = false
            private set

        fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

        /**
         * 开 / 关岛。开启时若没定位过锚点，先以定位模式起来（对齐摄像头后自动开岛）；
         * 关闭直接把服务停掉（服务 onDestroy 会回写开关）。
         */
        fun setEnabled(context: Context, enabled: Boolean) {
            val intent = Intent(context, DynamicIslandService::class.java)
            if (enabled) {
                IslandPrefs.setEnabled(context, true)
                if (!IslandPrefs.isAnchorSet(context)) {
                    context.startService(
                        intent.setAction(ACTION_LOCATE).putExtra(EXTRA_AUTO_START, true)
                    )
                } else {
                    context.startService(intent.setAction(ACTION_REFRESH))
                }
            } else {
                context.stopService(intent)
                IslandPrefs.setEnabled(context, false)
            }
        }

        /** 外观变了（黑/玻璃/自定义、换图换视频）：让服务整窗重建一次。 */
        fun refresh(context: Context) {
            if (!IslandPrefs.isEnabled(context)) return
            runCatching {
                context.startService(Intent(context, DynamicIslandService::class.java).setAction(ACTION_REFRESH))
            }
        }
    }
}
