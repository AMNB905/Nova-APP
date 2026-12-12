package com.am.music.service

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import coil.ImageLoader
import coil.decode.DataSource
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.am.music.AMMusicApp
import com.am.music.MainActivity
import com.am.music.data.float3d.Float3DPrefs
import com.am.music.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 3D 悬浮窗：一块浮在任何 App 上面的 3D 迷你播放器。
 *
 * 移植自 3D-Float-for-iOS 的悬浮面板，只留下跟音乐有关的那部分：
 * - 封面按「模糊深层 + 主体 + 高光」三层放置，手机姿态驱动反向位移，转动时有景深；
 * - 单指拖动整个窗，两指拖动转视角（松手带惯性，停下来自己回正），双击回正；
 * - 点头像进 App、长按收起成球，球点一下展开、长按关掉；
 * - 三个按钮直接控播放。
 *
 * 为什么用系统悬浮窗：这个功能的意义就是「退出播放页也看得见、摸得到」，
 * 代价是必须开「显示在其他应用上层」，和悬浮歌词同一套权限。
 */
class Float3DPlayerService : Service() {

    private lateinit var windowManager: WindowManager
    private var root: FrameLayout? = null
    private var params: WindowManager.LayoutParams? = null

    private var expanded: LinearLayout? = null
    private var cardWrap: FrameLayout? = null
    private var deepImage: ImageView? = null
    private var coverImage: ImageView? = null
    private var sheen: View? = null
    private var titleView: TextView? = null
    private var artistView: TextView? = null
    private var playButton: ImageButton? = null
    private var ball: FrameLayout? = null
    private var ballImage: ImageView? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val imageLoader by lazy { ImageLoader(this) }
    private val handler = Handler(Looper.getMainLooper())

    private var density = 1f
    private var expandedWidth = 0
    private var expandedHeight = 0

    /** 用户两指转出来的角度（度）；松手后靠惯性继续走，最后自己回正。 */
    private var userYaw = 0f
    private var userPitch = 0f
    private var yawVelocity = 0f
    private var pitchVelocity = 0f

    /** 陀螺仪姿态，-1..1，和播放页封面共用同一套归一化规则。 */
    private var tiltX = 0f
    private var tiltY = 0f

    private var sensorManager: SensorManager? = null
    private var tiltListener: SensorEventListener? = null

    private var loadedKey: String? = null
    private var coverScopeKey: String? = null
    private var userStop = false
    private var collapsed = false

    private val tick = object : Runnable {
        override fun run() {
            syncPlayback()
            handler.postDelayed(this, 200)
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        isRunning = true
        if (!FloatingLyricsService.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        density = resources.displayMetrics.density
        collapsed = Float3DPrefs.isCollapsed(this)
        showOverlay()
        startTilt()
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                userStop = true
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_REFRESH -> {
                rebuildOverlay()
                return START_STICKY
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        stopTilt()
        root?.let { view -> runCatching { windowManager.removeView(view) } }
        root = null
        if (userStop) Float3DPrefs.setEnabled(this, false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ------------------------------------------------------------------ 窗口

    private fun rebuildOverlay() {
        root?.let { runCatching { windowManager.removeView(it) } }
        root = null
        showOverlay()
    }

    private fun dp(value: Float): Int = (value * density).toInt()

    private fun showOverlay() {
        if (root != null) return
        expandedWidth = dp(CARD_DP)
        expandedHeight = ViewGroup.LayoutParams.WRAP_CONTENT

        val shell = FrameLayout(this)
        expanded = buildExpanded()
        ball = buildBall()
        shell.addView(
            expanded,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        shell.addView(
            ball,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        attachGestures(shell)

        val lp = WindowManager.LayoutParams(
            if (collapsed) dp(BALL_DP) else expandedWidth,
            if (collapsed) dp(BALL_DP) else expandedHeight,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val metrics = resources.displayMetrics
            val savedX = Float3DPrefs.x(this@Float3DPlayerService)
            val savedY = Float3DPrefs.y(this@Float3DPlayerService)
            x = if (savedX >= 0) savedX.coerceIn(0, (metrics.widthPixels - width).coerceAtLeast(0))
            else (metrics.widthPixels - width - dp(12f)).coerceAtLeast(0)
            y = if (savedY >= 0) savedY.coerceIn(0, (metrics.heightPixels - dp(120f)).coerceAtLeast(0))
            else dp(96f)
        }

        runCatching { windowManager.addView(shell, lp) }.onFailure { stopSelf() }
        root = shell
        params = lp
        applyCollapsed(collapsed, animate = false)
        syncPlayback()
    }

    private fun buildExpanded(): LinearLayout {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, 0, dp(6f))
        }

        // 3D 变换只落在这块卡片上：字和按钮留在平面上，转起来才不难读
        val card = FrameLayout(this).apply {
            // 相机距离按 dp 给：太小成鱼眼，太大像平面斜切（播放页封面用的是 80dp）
            cameraDistance = 90f * resources.displayMetrics.density
        }
        cardWrap = card
        val cardSize = dp(CARD_DP - 24f)
        val inner = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(0xFF141210.toInt())
            }
            clipToOutline = true
        }
        deepImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = DEEP_ALPHA
            scaleX = 1.18f
            scaleY = 1.18f
        }
        coverImage = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        sheen = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0x2AFFFFFF, 0x0AFFFFFF, 0x00FFFFFF),
            )
        }
        inner.addView(deepImage, FrameLayout.LayoutParams(cardSize, cardSize))
        inner.addView(coverImage, FrameLayout.LayoutParams(cardSize, cardSize))
        inner.addView(sheen, FrameLayout.LayoutParams(cardSize, cardSize))
        card.addView(inner, FrameLayout.LayoutParams(cardSize, cardSize))
        column.addView(
            card,
            LinearLayout.LayoutParams(cardSize, cardSize).apply { gravity = Gravity.CENTER_HORIZONTAL },
        )

        titleView = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 12.5f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setShadowLayer(8f, 0f, 2f, 0xB3000000.toInt())
            setPadding(dp(4f), dp(7f), dp(4f), 0)
        }
        artistView = TextView(this).apply {
            setTextColor(0xB3FFFFFF.toInt())
            textSize = 10.5f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setShadowLayer(7f, 0f, 2f, 0xB3000000.toInt())
            setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
        }
        column.addView(titleView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        column.addView(artistView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val previous = mediaButton(android.R.drawable.ic_media_previous) {
            app().container.playbackManager.previous()
        }
        playButton = mediaButton(android.R.drawable.ic_media_pause) {
            app().container.playbackManager.togglePlayPause()
        }
        val next = mediaButton(android.R.drawable.ic_media_next) {
            app().container.playbackManager.next()
        }
        listOf(previous, playButton!!, next).forEach { button ->
            controls.addView(button, LinearLayout.LayoutParams(dp(44f), dp(40f)))
        }
        column.addView(controls, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return column
    }

    private fun buildBall(): FrameLayout {
        val wrap = FrameLayout(this).apply { visibility = View.GONE }
        ballImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF1C1916.toInt())
                setStroke(dp(1f), 0x33FFFFFF)
            }
            clipToOutline = true
        }
        wrap.addView(ballImage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return wrap
    }

    private fun mediaButton(icon: Int, onClick: () -> Unit): ImageButton =
        ImageButton(this).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            background = null
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            contentDescription = "播放控制"
            setOnClickListener { onClick() }
        }

    private fun applyCollapsed(value: Boolean, animate: Boolean) {
        collapsed = value
        val lp = params ?: return
        val shell = root ?: return
        Float3DPrefs.setCollapsed(this, value)
        expanded?.visibility = if (value) View.GONE else View.VISIBLE
        ball?.visibility = if (value) View.VISIBLE else View.GONE
        lp.width = if (value) dp(BALL_DP) else expandedWidth
        lp.height = if (value) dp(BALL_DP) else expandedHeight
        // 从卡片缩成球时别把左上角生硬地剪掉：先缩再换尺寸，观感上是「收进去」
        if (animate) {
            val target = if (value) 0.72f else 1f
            shell.animate().cancel()
            shell.scaleX = if (value) 1f else 0.72f
            shell.scaleY = if (value) 1f else 0.72f
            shell.animate().scaleX(target).scaleY(target).setDuration(200)
                .setInterpolator(DecelerateInterpolator()).start()
        }
        runCatching { windowManager.updateViewLayout(shell, lp) }
    }

    // ------------------------------------------------------------------ 手势

    @SuppressLint("ClickableViewAccessibility")
    private fun attachGestures(shell: FrameLayout) {
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (collapsed) applyCollapsed(false, animate = true) else openApp()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!collapsed) resetAngle()
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (collapsed) {
                    Toast.makeText(this@Float3DPlayerService, "已关闭 3D 悬浮窗", Toast.LENGTH_SHORT).show()
                    userStop = true
                    stopSelf()
                } else {
                    applyCollapsed(true, animate = true)
                }
            }
        })

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        var rotating = false

        shell.setOnTouchListener { _, event ->
            val lp = params ?: return@setOnTouchListener false
            detector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    rotating = false
                }

                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (event.pointerCount >= 2 && !collapsed) {
                        rotating = true
                        dragging = false
                        downX = event.rawX
                        downY = event.rawY
                    }
                }

                MotionEvent.ACTION_MOVE -> {
                    if (rotating && event.pointerCount >= 2) {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        downX = event.rawX
                        downY = event.rawY
                        userYaw = (userYaw + dx * 0.28f).coerceIn(-MAX_ANGLE, MAX_ANGLE)
                        userPitch = (userPitch - dy * 0.22f).coerceIn(-MAX_ANGLE, MAX_ANGLE)
                        yawVelocity = dx * 0.28f
                        pitchVelocity = -dy * 0.22f
                        applyTransform()
                    } else {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        if (!dragging && hypot(dx, dy) > dp(8f)) dragging = true
                        if (dragging) {
                            lp.x = startX + dx.toInt()
                            lp.y = startY + dy.toInt()
                            runCatching { windowManager.updateViewLayout(shell, lp) }
                        }
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) Float3DPrefs.setPosition(this, lp.x, lp.y)
                    if (rotating) {
                        // 手快甩出去的时候给一点额外初速，惯性才接得住
                        if (abs(yawVelocity) > 14f || abs(pitchVelocity) > 14f) {
                            yawVelocity *= 1.1f
                            pitchVelocity *= 1.1f
                        }
                        handler.removeCallbacks(inertiaStep)
                        handler.post(inertiaStep)
                    }
                    dragging = false
                    rotating = false
                }
            }
            true
        }
    }

    private fun resetAngle() {
        yawVelocity = 0f
        pitchVelocity = 0f
        val startYaw = userYaw
        val startPitch = userPitch
        val startedAt = System.currentTimeMillis()
        val step = object : Runnable {
            override fun run() {
                val t = ((System.currentTimeMillis() - startedAt) / 260f).coerceAtMost(1f)
                val eased = 1f - (1f - t) * (1f - t)
                userYaw = startYaw * (1f - eased)
                userPitch = startPitch * (1f - eased)
                applyTransform()
                if (t < 1f) handler.postDelayed(this, 16)
            }
        }
        handler.post(step)
    }

    /**
     * 惯性 + 回正：松手后按速度继续滑，速度衰减到看不见时再被一点点拉回正面。
     * 16ms 一帧自己续播，只在有速度或有角度时才跑，静止的窗不占 CPU。
     */
    private val inertiaStep = object : Runnable {
        override fun run() {
            val moving = abs(yawVelocity) > 0.4f || abs(pitchVelocity) > 0.4f
            if (moving) {
                userYaw = (userYaw + yawVelocity).coerceIn(-MAX_ANGLE, MAX_ANGLE)
                userPitch = (userPitch + pitchVelocity).coerceIn(-MAX_ANGLE, MAX_ANGLE)
                yawVelocity *= 0.92f
                pitchVelocity *= 0.92f
                applyTransform()
                handler.postDelayed(this, 16)
                return
            }
            yawVelocity = 0f
            pitchVelocity = 0f
            if (abs(userYaw) > 0.05f || abs(userPitch) > 0.05f) {
                userYaw *= 0.88f
                userPitch *= 0.88f
                applyTransform()
                handler.postDelayed(this, 16)
            }
        }
    }

    private fun applyTransform() {
        val card = cardWrap ?: return
        val rotationY = userYaw + tiltY * GYRO_Y
        val rotationX = userPitch - tiltX * GYRO_X
        card.rotationY = rotationY
        card.rotationX = rotationX
        // 视差：深层和高光跟着视角反着挪，才有「看进去」的厚度
        deepImage?.translationX = -rotationY * 1.6f * density
        deepImage?.translationY = rotationX * 1.4f * density
        sheen?.translationX = -rotationY * 2.6f * density
    }

    // ------------------------------------------------------------------ 姿态

    private fun startTilt() {
        val manager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val sensor = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return
        sensorManager = manager
        val rotation = FloatArray(9)
        val angles = FloatArray(3)
        var basePitch = 0f
        var baseRoll = 0f
        var hasBase = false
        tiltListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(rotation, event.values)
                SensorManager.getOrientation(rotation, angles)
                if (!hasBase) {
                    basePitch = angles[1]
                    baseRoll = angles[2]
                    hasBase = true
                }
                val targetX = (wrap(angles[1] - basePitch) / 0.45f).coerceIn(-1f, 1f)
                val targetY = (wrap(angles[2] - baseRoll) / 0.45f).coerceIn(-1f, 1f)
                tiltX += (targetX - tiltX) * 0.18f
                tiltY += (targetY - tiltY) * 0.18f
                applyTransform()
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        runCatching {
            manager.registerListener(tiltListener, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    private fun stopTilt() {
        val manager = sensorManager ?: return
        tiltListener?.let { runCatching { manager.unregisterListener(it) } }
        sensorManager = null
        tiltListener = null
    }

    private fun wrap(value: Float): Float {
        var v = value
        while (v > Math.PI.toFloat()) v -= (Math.PI * 2).toFloat()
        while (v < -Math.PI.toFloat()) v += (Math.PI * 2).toFloat()
        return v
    }

    // ------------------------------------------------------------------ 内容

    private fun syncPlayback() {
        val state = app().container.playbackManager.state.value
        val song = state.currentSong
        val playIcon = if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        playButton?.setImageResource(playIcon)

        if (song == null) {
            titleView?.text = "Nova"
            artistView?.text = "还没有播放"
            return
        }
        titleView?.text = song.title
        artistView?.text = song.artist.ifBlank { "未知歌手" }
        if (song.key != loadedKey) {
            loadedKey = song.key
            loadCover(song)
        }
    }

    private fun loadCover(song: Song) {
        // 同一张图在窗口重建时会再要一次：用 key 挡住重复请求
        val key = song.key
        if (coverScopeKey == key) return
        coverScopeKey = key
        scope.launch {
            val bitmap = artworkBitmap(song) ?: withContext(Dispatchers.IO) { placeholderBitmap() }
            if (loadedKey != key) return@launch
            coverImage?.setImageBitmap(bitmap)
            ballImage?.setImageBitmap(bitmap)
            deepImage?.setImageBitmap(bitmap)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // 深层只负责托住主体，糊得越狠越像「里面还有一层」
                deepImage?.setRenderEffect(
                    RenderEffect.createBlurEffect(26f, 26f, Shader.TileMode.MIRROR),
                )
            }
        }
    }

    private suspend fun artworkBitmap(song: Song): Bitmap? {
        val model = song.artworkUri ?: return null
        val request = ImageRequest.Builder(this)
            .data(model)
            .size(dp(CARD_DP * 2f))
            .allowHardware(false)
            .build()
        val result = runCatching { imageLoader.execute(request) }.getOrNull()
        val success = result as? SuccessResult ?: return null
        val drawable = success.drawable
        val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: dp(CARD_DP.toFloat())
        val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: width
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, width, height)
        drawable.draw(canvas)
        return bitmap
    }

    private fun placeholderBitmap(): Bitmap {
        val size = dp(CARD_DP.toFloat())
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(0xFF1B1815.toInt())
        return bitmap
    }

    private fun openApp() {
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }
    }

    private fun app(): AMMusicApp = application as AMMusicApp

    companion object {
        const val ACTION_STOP = "com.am.music.float3d.STOP"
        const val ACTION_REFRESH = "com.am.music.float3d.REFRESH"

        private const val CARD_DP = 208f
        private const val BALL_DP = 62f
        private const val DEEP_ALPHA = 0.55f
        private const val MAX_ANGLE = 32f
        private const val GYRO_Y = 5f
        private const val GYRO_X = 4f

        @Volatile
        var isRunning: Boolean = false
            private set

        fun setEnabled(context: Context, enabled: Boolean) {
            Float3DPrefs.setEnabled(context, enabled)
            val intent = Intent(context, Float3DPlayerService::class.java)
            if (enabled) {
                runCatching { context.startService(intent) }
            } else {
                runCatching { context.stopService(intent) }
            }
        }

        fun refresh(context: Context) {
            if (!isRunning) return
            runCatching {
                context.startService(
                    Intent(context, Float3DPlayerService::class.java).setAction(ACTION_REFRESH),
                )
            }
        }
    }
}



