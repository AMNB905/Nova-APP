package com.am.music.service.island

import android.content.Context
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.am.music.data.island.IslandPrefs
import kotlin.math.roundToInt

/** 屏幕尺寸的唯一入口：收起定位和展开几何都从这里取。 */
internal object IslandScreen {

    fun width(context: Context): Int =
        runCatching { context.resources.displayMetrics.widthPixels }.getOrDefault(1080)

    fun height(context: Context): Int = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
                .maximumWindowMetrics.bounds.height()
        } else {
            context.resources.displayMetrics.heightPixels
        }
    }.getOrDefault(context.resources.displayMetrics.heightPixels)
}

/**
 * 灵动岛的几何换算与落位。
 *
 * 只读写 [IslandOverlay] 里的视图和 lp，不碰 WindowManager——真正的
 * `updateViewLayout` / 兜底重挂留在服务里，方便把「算」和「挂」分开测。
 */
internal class IslandGeometry(
    private val context: Context,
    private val overlay: IslandOverlay,
) {

    private val density: Float get() = context.resources.displayMetrics.density

    fun collapsedHeightDp(): Int = IslandPrefs.anchorSize(context) + 22

    fun collapsedHeightPx(): Int = (collapsedHeightDp() * density).toInt()

    fun collapsedRadiusPx(): Float = collapsedHeightDp() / 2f * density

    fun collapsedWidthPx(): Int {
        val a = IslandPrefs.anchorSize(context)
        return (maxOf(IslandPrefs.width(context), 56 + a) * density).toInt()
    }

    /** 只改 lp / 圆角 / 封面尺寸 / 留白，不碰 WindowManager——首次挂窗和后续切换共用。 */
    fun fill(expanded: Boolean) {
        val lp = overlay.layoutParams
        val a = (IslandPrefs.anchorSize(context) * density).toInt()
        val gap = (IslandMetrics.EXPAND_GAP_DP * density).toInt()
        // 不做任何 Y 方向钳制：锚点要能精确贴到摄像头/挖孔（Y 可越出屏幕上下边缘）
        if (expanded) {
            lp.width = (IslandScreen.width(context) - 2 * gap).coerceAtLeast(1)
            lp.height = a + (IslandMetrics.EXPANDED_HEIGHT_DP * density).toInt()
            lp.x = gap
            lp.y = gap
            overlay.cornerRadiusPx = IslandMetrics.EXPANDED_RADIUS_DP * density
            setCoverSize((IslandMetrics.EXPANDED_COVER_DP * density).toInt())
            overlay.content.translationY = a.toFloat()
            layoutVisuals(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, 0, 0)
        } else {
            val cw = collapsedWidthPx()
            val ch = collapsedHeightPx()
            // 触摸区比可见胶囊大一圈：状态栏那条带的触摸归 SystemUI，所以窗口向下多留
            // 一块「看不见但点得到」的地方，胶囊本身仍然精确贴在锚点（摄像头）上。
            val padX = (IslandMetrics.TOUCH_PAD_X_DP * density).toInt()
            val padBottom = (IslandMetrics.TOUCH_PAD_BOTTOM_DP * density).toInt()
            lp.width = cw + 2 * padX
            lp.height = ch + padBottom
            updateSidePads(cw)
            val (ax, cy) = anchorCenterPx(context)
            lp.x = (ax - cw / 2f - padX).roundToInt()
                .coerceIn(0, (IslandScreen.width(context) - lp.width).coerceAtLeast(0))
            lp.y = (cy - ch / 2f).roundToInt().coerceIn(-ch, IslandScreen.height(context))
            overlay.cornerRadiusPx = collapsedRadiusPx()
            setCoverSize((IslandMetrics.COLLAPSED_COVER_DP * density).toInt())
            overlay.content.translationY = 0f
            layoutVisuals(cw, ch, padX, 0)
        }
        updateDot(expanded)
    }

    private fun updateDot(expanded: Boolean) {
        val dot = overlay.anchorDot
        val lp = overlay.layoutParams
        val a = (IslandPrefs.anchorSize(context) * density).toInt()
        if (expanded) {
            val ax = anchorCenterPx(context).first
            dot.translationX = (ax - a / 2f) - lp.x
            dot.translationY = 0f
        } else {
            // 窗口带了一圈透明留白，锚点仍要对准「可见胶囊」的中心
            val padX = (IslandMetrics.TOUCH_PAD_X_DP * density).toInt()
            dot.translationX = padX + (collapsedWidthPx() - a) / 2f
            dot.translationY = (collapsedHeightPx() - a) / 2f
        }
    }

    private fun updateSidePads(windowW: Int) {
        val a = (IslandPrefs.anchorSize(context) * density).toInt()
        val contentW = (16 * density).toInt() +
            (IslandMetrics.COLLAPSED_COVER_DP * density).toInt() + a +
            (20 * density).toInt()
        val side = ((windowW - contentW) / 2).coerceAtLeast(0)
        overlay.leftPad.layoutParams = LinearLayout.LayoutParams(side, ViewGroup.LayoutParams.MATCH_PARENT)
        overlay.rightPad.layoutParams = LinearLayout.LayoutParams(side, ViewGroup.LayoutParams.MATCH_PARENT)
        overlay.leftPad.requestLayout()
        overlay.rightPad.requestLayout()
    }

    /**
     * 窗口比可见胶囊大一圈时，把视觉层（背景 + 内容）摆到窗口内的偏移位置：
     * 窗口负责「能点到」，视觉层负责「看起来还是那颗胶囊」。
     */
    private fun layoutVisuals(w: Int, h: Int, left: Int, top: Int) {
        for (v in listOf(overlay.backgroundLayer, overlay.content, overlay.collapsedProgress)) {
            val cur = v.layoutParams as? FrameLayout.LayoutParams
            if (cur != null && cur.width == w && cur.height == h &&
                cur.leftMargin == left && cur.topMargin == top
            ) continue
            v.layoutParams = FrameLayout.LayoutParams(w, h).apply {
                leftMargin = left
                topMargin = top
            }
        }
    }

    private fun setCoverSize(size: Int) {
        val cover = overlay.cover
        if (cover.layoutParams?.width == size && cover.layoutParams?.height == size) return
        cover.layoutParams = LinearLayout.LayoutParams(size, size)
        cover.requestLayout()
        cover.invalidateOutline()
    }

    fun entryScaleIn(box: View) {
        val a = (IslandPrefs.anchorSize(context) * density).toInt()
        val leftW = overlay.leftPad.layoutParams?.width ?: 0
        val padX = IslandMetrics.TOUCH_PAD_X_DP * density
        box.pivotX = padX + (8 * density) + (IslandMetrics.COLLAPSED_COVER_DP * density) + leftW + a / 2f
        box.pivotY = collapsedHeightPx() / 2f
        box.scaleX = 0.3f
        box.scaleY = 0.3f
        box.alpha = 0f
        box.animate().scaleX(1f).scaleY(1f).alpha(1f)
            .setDuration(360)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.6f))
            .start()
    }

    companion object {
        /** 锚点中心 = 屏幕百分比坐标；-1 表示还没定位过，按默认 (50, 12) 摆。 */
        fun anchorCenterPx(context: Context): Pair<Int, Int> {
            val sw = IslandScreen.width(context)
            val sh = IslandScreen.height(context)
            val ax = IslandPrefs.anchorX(context).let { if (it == -1f) 50f else it }
            val ay = IslandPrefs.anchorY(context).let { if (it == -1f) 12f else it }
            return (sw * ax / 100f).toInt() to (sh * ay / 100f).toInt()
        }
    }
}
