package com.am.music.service.island

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.am.music.data.island.IslandAppearance
import com.am.music.ui.island.IslandProgressLineView
import com.am.music.ui.island.SpectrumBarView

/**
 * 灵动岛的视图树工厂。
 *
 * 只负责「把 View 搭出来并量好静态尺寸」，不碰 WindowManager、不读播放状态、
 * 不注册手势——那些留在服务里。返回的 [IslandOverlay] 就是这一整棵树。
 */
internal object IslandOverlayFactory {

    fun build(
        context: Context,
        appearance: IslandAppearance,
        accentColor: Int,
        anchorSizeDp: Int,
        hasCustomUri: Boolean,
    ): IslandOverlay {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val matchParent = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

        // ---- 封面：收起 20dp / 展开 56dp，圆角 = 边长的 20% ----
        val cover = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { setColor(Color.BLACK) }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val r = (view.width * 0.2f).coerceAtLeast(1f)
                    outline.setRoundRect(0, 0, view.width, view.height, r)
                }
            }
        }

        val anchorSize = (anchorSizeDp * density).toInt()
        val anchor = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(anchorSize, anchorSize)
        }

        val barView = SpectrumBarView(context)

        val tTitle = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 15.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
        }
        val tArtist = TextView(context).apply {
            setTextColor(0xB3FFFFFF.toInt())
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        val tProgress = SeekBar(context, null, android.R.attr.seekBarStyle).apply {
            max = IslandMetrics.PROGRESS_MAX
            progressTintList = ColorStateList.valueOf(accentColor)
            progressBackgroundTintList = ColorStateList.valueOf(0x33FFFFFF.toInt())
            thumbTintList = ColorStateList.valueOf(accentColor)
            // 展开卡高度是死的（锚点 + 144dp），SeekBar 默认最小高度能到 48dp，
            // 不压住它就会把三键顶出卡片外
            minimumHeight = 0
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(28),
            )
        }
        val tCur = TextView(context).apply {
            setTextColor(0x99FFFFFF.toInt())
            textSize = 10.5f
            includeFontPadding = false
        }
        val tTotal = TextView(context).apply {
            setTextColor(0x99FFFFFF.toInt())
            textSize = 10.5f
            includeFontPadding = false
        }
        val timeSpacer = View(context)
        val timeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(tCur, LinearLayout.LayoutParams(wrap, wrap))
            addView(timeSpacer, LinearLayout.LayoutParams(0, 1, 1f))
            addView(tTotal, LinearLayout.LayoutParams(wrap, wrap))
        }

        fun controlBtn(resId: Int): ImageButton = ImageButton(context).apply {
            setImageResource(resId)
            setBackgroundColor(Color.TRANSPARENT)
            setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            setPadding(0, 0, 0, 0)
            scaleType = ImageView.ScaleType.CENTER
            minimumWidth = 0
            minimumHeight = 0
            // 三键各占 1/3 宽铺满整行，图标按原始尺寸居中（不拉伸）
            layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f)
        }
        val bPrev = controlBtn(android.R.drawable.ic_media_previous)
        val bPlay = controlBtn(android.R.drawable.ic_media_play).apply {
            setColorFilter(accentColor, PorterDuff.Mode.SRC_IN)
        }
        val bNext = controlBtn(android.R.drawable.ic_media_next)
        val controlsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(bPrev); addView(bPlay); addView(bNext)
        }

        val titleArtistCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tTitle, LinearLayout.LayoutParams(matchParent, wrap))
            addView(tArtist, LinearLayout.LayoutParams(matchParent, wrap).apply { topMargin = dp(3) })
        }
        val infoRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(titleArtistCol, LinearLayout.LayoutParams(matchParent, dp(48)))
        }
        // 展开卡排版：封面（左）+ 右侧一列（歌名/歌手、进度条、时间、三键）
        val expanded = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setPadding(dp(10), 0, 0, 0)
            addView(infoRow, LinearLayout.LayoutParams(matchParent, dp(48)))
            addView(tProgress, LinearLayout.LayoutParams(matchParent, dp(18)).apply { topMargin = dp(4) })
            addView(timeRow, LinearLayout.LayoutParams(matchParent, wrap).apply { topMargin = dp(1) })
            addView(controlsRow, LinearLayout.LayoutParams(matchParent, dp(32)).apply { topMargin = dp(2) })
        }
        expanded.visibility = View.GONE

        val leftPadView = View(context)
        val rightPadView = View(context)

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(cover, LinearLayout.LayoutParams(dp(IslandMetrics.COLLAPSED_COVER_DP), dp(IslandMetrics.COLLAPSED_COVER_DP)))
            addView(leftPadView, LinearLayout.LayoutParams(0, matchParent))
            addView(anchor, LinearLayout.LayoutParams(anchorSize, anchorSize))
            addView(rightPadView, LinearLayout.LayoutParams(0, matchParent))
            addView(barView, LinearLayout.LayoutParams(dp(IslandMetrics.COLLAPSED_COVER_DP), matchParent))
            addView(expanded, LinearLayout.LayoutParams(0, matchParent, 1f))
        }

        // ---- 背景层：图片/视频 + scrim，全部在内容之下；纯黑就是一层纯色 ----
        val bgLayer = FrameLayout(context)
        var scrim: View? = null
        if (appearance == IslandAppearance.CUSTOM) {
            scrim = View(context).apply {
                setBackgroundColor(0x8C000000.toInt())
                visibility = View.GONE
            }
            bgLayer.addView(scrim, FrameLayout.LayoutParams(matchParent, matchParent))
        }

        val root = FrameLayout(context)
        val solid = when (appearance) {
            IslandAppearance.BLACK -> 0xF20A0A0A.toInt()
            IslandAppearance.CUSTOM -> if (!hasCustomUri) 0xF20A0A0A.toInt() else Color.TRANSPARENT
        }
        // 底色和圆角都做在「背景层」上，不做在 root 上：
        // 收起态窗口为了放大触摸区比胶囊大一圈（左右 10dp、下方 44dp），
        // 底色铺在 root 上就会把整个窗口涂满 → 看起来成了长方形。
        // 背景层尺寸 = 可见胶囊，圆角 = 胶囊高度一半，形状才是真胶囊。
        if (solid != Color.TRANSPARENT) {
            bgLayer.background = GradientDrawable().apply { setColor(solid) }
        }
        root.addView(bgLayer, FrameLayout.LayoutParams(matchParent, matchParent))
        root.addView(content, FrameLayout.LayoutParams(matchParent, matchParent))
        val anchorDotView = View(context).apply {
            layoutParams = FrameLayout.LayoutParams(anchorSize, anchorSize)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.BLACK)
            }
        }
        // 锚点黑点只在「拖动定位」时出现；日常收起/展开都不显示，
        // 否则每次起播都会在胶囊上多一颗黑点（用户看到的就是「岛把锚点露出来了」）。
        anchorDotView.visibility = View.GONE
        root.addView(anchorDotView)

        // 收起态底部的进度线：叠在内容之上，但只在收起时显示
        val progressLine = IslandProgressLineView(context).apply {
            visibility = View.GONE
            color = accentColor
        }
        root.addView(progressLine, FrameLayout.LayoutParams(matchParent, matchParent))

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                // 关键：让这个悬浮窗自己要求全屏。状态栏窗口在，摄像头那条带的触摸就归 SystemUI；
                // 窗口活着期间把状态栏按住，退出 App 后贴摄像头的位置也还能点。
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
            android.graphics.PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // 岛要落在挖孔/摄像头那一带：不加这一条，窗口与屏幕切口相交时可能被挪开或被切，
            // 表现为「看得见但位置/尺寸跟 lp 对不上」
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }

        barView.barColor = accentColor

        val overlay = IslandOverlay(
            root = root,
            content = content,
            backgroundLayer = bgLayer,
            backgroundScrim = scrim,
            anchorDot = anchorDotView,
            cover = cover,
            anchor = anchor,
            leftPad = leftPadView,
            rightPad = rightPadView,
            collapsedBar = barView,
            collapsedProgress = progressLine,
            expandedContent = expanded,
            title = tTitle,
            artist = tArtist,
            progressBar = tProgress,
            currentTime = tCur,
            totalTime = tTotal,
            previousButton = bPrev,
            playButton = bPlay,
            nextButton = bNext,
            layoutParams = lp,
        )

        // 圆角是动态值（收起 = 高度一半，展开 = 20dp），provider 每次取当前值。
        bgLayer.clipToOutline = true
        bgLayer.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, overlay.cornerRadiusPx.coerceAtLeast(0.1f))
            }
        }

        return overlay
    }
}

/** 悬浮窗类型：8.0 起必须用应用级 overlay，之前的版本回落到 PHONE。 */
internal fun overlayWindowType(): Int = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
} else {
    @Suppress("DEPRECATION")
    WindowManager.LayoutParams.TYPE_PHONE
}
