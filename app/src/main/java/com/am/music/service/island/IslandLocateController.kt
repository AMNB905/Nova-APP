package com.am.music.service.island

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import com.am.music.data.island.IslandPrefs
import kotlin.math.roundToInt

/**
 * 定位模式：一颗可拖动的黑点，用来对齐摄像头/挖孔。
 *
 * 定位是独立的窗口形态，和岛的胶囊几何没有关系；把它从服务里拿走后，
 * `DynamicIslandService` 只需要在 ACTION_LOCATE 时创建一次，并在关窗时 hide。
 */
internal class IslandLocateController(
    private val context: Context,
    private val wm: WindowManager,
    private val onLocated: () -> Unit,
    private val onStopped: () -> Unit,
) {

    private var overlay: IslandLocateOverlay? = null

    val root: View? get() = overlay?.root

    fun show(autoStart: Boolean) {
        val density = context.resources.displayMetrics.density
        val dotSize = (IslandPrefs.anchorSize(context) * density).toInt()
        val built = IslandLocateOverlayFactory.build(context, dotSize)
        overlay = built

        val box = built.root
        val lp = built.layoutParams
        val hot = built.hotPx

        // 定位窗口只有 hot×hot：这里不能走岛那套几何（否则会被改成胶囊尺寸），
        // 直接把黑点中心摆到已存的百分比坐标上（Y 允许越界，方便对齐摄像头）。
        val (ax, cy) = IslandGeometry.anchorCenterPx(context)
        lp.x = (ax - hot / 2f).roundToInt()
            .coerceIn(0, (IslandScreen.width(context) - hot).coerceAtLeast(0))
        lp.y = (cy - hot / 2f).roundToInt().coerceIn(-hot, IslandScreen.height(context))

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        // 窗口本身只有几十 dp，slop 给 10dp：跟手，又不至于把轻点误判成拖动
        val slop = 10f * density
        box.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = e.rawX
                    downRawY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downRawX
                    val dy = e.rawY - downRawY
                    if (!dragging && dx * dx + dy * dy > slop * slop) dragging = true
                    if (dragging) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        clamp(lp, hot)
                        runCatching { wm.updateViewLayout(box, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        val sw = IslandScreen.width(context).coerceAtLeast(1)
                        val sh = IslandScreen.height(context).coerceAtLeast(1)
                        val cx = lp.x + hot / 2f
                        val cy = lp.y + hot / 2f
                        IslandPrefs.setAnchorPos(context, cx / sw * 100f, cy / sh * 100f)
                    } else if (e.actionMasked == MotionEvent.ACTION_UP) {
                        if (autoStart) {
                            Toast.makeText(context, "已定位，岛已开启", Toast.LENGTH_SHORT).show()
                            onLocated()
                        } else {
                            Toast.makeText(context, "锚点已定位", Toast.LENGTH_SHORT).show()
                            onStopped()
                        }
                    }
                    dragging = false
                    true
                }
                else -> false
            }
        }
        wm.addView(box, lp)
    }

    fun hide() {
        overlay?.let { runCatching { wm.removeView(it.root) } }
        overlay = null
    }

    private fun clamp(lp: WindowManager.LayoutParams, hot: Int) {
        val sw = IslandScreen.width(context)
        val sh = IslandScreen.height(context)
        if (sw <= 0 || sh <= 0) return
        // 分屏 / 小窗里视图可能比可用宽高还大，区间反转会让 coerceIn 直接抛异常
        lp.x = lp.x.coerceIn(0, (sw - hot).coerceAtLeast(0))
        lp.y = lp.y.coerceIn(-hot, (sh - hot).coerceAtLeast(-hot))
    }
}
