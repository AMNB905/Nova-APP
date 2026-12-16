package com.am.music.service.island

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout

/** 定位模式的一颗可拖动黑点（只用于对齐摄像头/挖孔）。 */
internal class IslandLocateOverlay(
    val root: LinearLayout,
    val dot: View,
    val layoutParams: WindowManager.LayoutParams,
    val hotPx: Int,
)

/** 定位窗的视图树：一个 hot×hot 的透明触摸区 + 中间的黑点。 */
internal object IslandLocateOverlayFactory {

    fun build(context: Context, dotSizePx: Int): IslandLocateOverlay {
        val density = context.resources.displayMetrics.density
        val hot = dotSizePx.coerceAtLeast((48 * density).toInt())

        val box = LinearLayout(context).apply { gravity = Gravity.CENTER }
        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dotSizePx, dotSizePx)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.BLACK)
            }
        }
        box.addView(dot)

        val lp = WindowManager.LayoutParams(
            hot, hot, overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                // 定位窗也按住状态栏，黑点才能拖进摄像头那条带
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }

        return IslandLocateOverlay(box, dot, lp, hot)
    }
}
