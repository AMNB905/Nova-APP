package com.am.music.service.island

import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout

/** 手势识别需要向服务借的视图与动作。 */
internal interface IslandGestureHost {
    val gestureContent: LinearLayout?
    val gestureCover: View?
    val gestureTitle: View?
    val gestureArtist: View?
    val gesturePrevious: View?
    val gesturePlay: View?
    val gestureNext: View?
    val gestureExpanded: Boolean
    val gestureAnimating: Boolean
    fun onPreviousTrack()
    fun onTogglePlayPause()
    fun onNextTrack()
    fun setExpanded(expanded: Boolean)
    fun scheduleAutoCollapse()
    fun openPlayer()
    fun logGesture(message: String)
}

/**
 * 悬浮窗的手势层：按压回弹、轻点展开/收起、点卡片进播放页。
 *
 * 触点在 WindowManager 窗口坐标里拿（rawX/rawY），和普通 View 的
 * dispatchTouchEvent 不是一套，所以这里用 OnTouchListener 自己算 slop。
 */
internal class IslandGestures(
    private val host: IslandGestureHost,
) {

    fun attach(box: View, density: Float) {
        var downRawX = 0f
        var downRawY = 0f
        var moved = false
        val touchSlop = 25f * density

        host.gesturePrevious?.setOnClickListener {
            host.scheduleAutoCollapse()
            host.onPreviousTrack()
        }
        host.gesturePlay?.setOnClickListener {
            host.scheduleAutoCollapse()
            host.onTogglePlayPause()
        }
        host.gestureNext?.setOnClickListener {
            host.scheduleAutoCollapse()
            host.onNextTrack()
        }

        box.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    host.logGesture(
                        "touch DOWN (${e.rawX},${e.rawY}) expanded=${host.gestureExpanded} " +
                            "animating=${host.gestureAnimating}"
                    )
                    downRawX = e.rawX
                    downRawY = e.rawY
                    moved = false
                    host.scheduleAutoCollapse()
                    // 按下时胶囊轻微「按下去」：悬浮窗没有水波纹，这一下压缩是唯一的触觉反馈
                    if (!host.gestureExpanded) {
                        host.gestureContent?.animate()?.cancel()
                        host.gestureContent?.animate()
                            ?.scaleX(0.984f)
                            ?.scaleY(0.972f)
                            ?.setDuration(80)
                            ?.setInterpolator(DecelerateInterpolator())
                            ?.start()
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downRawX
                    val dy = e.rawY - downRawY
                    if (!moved && dx * dx + dy * dy > touchSlop * touchSlop) moved = true
                    true
                }
                MotionEvent.ACTION_UP -> {
                    host.logGesture("touch UP moved=$moved animating=${host.gestureAnimating}")
                    if (!host.gestureExpanded) {
                        host.gestureContent?.animate()
                            ?.scaleX(1f)
                            ?.scaleY(1f)
                            ?.setDuration(220)
                            ?.setInterpolator(OvershootInterpolator(1.3f))
                            ?.start()
                    }
                    if (!moved && !host.gestureAnimating) onTap(e.rawX, e.rawY)
                    true
                }
                MotionEvent.ACTION_OUTSIDE -> {
                    if (host.gestureExpanded && !host.gestureAnimating) host.setExpanded(false)
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (!host.gestureExpanded) {
                        host.gestureContent?.animate()
                            ?.scaleX(1f)
                            ?.scaleY(1f)
                            ?.setDuration(200)
                            ?.setInterpolator(OvershootInterpolator(1.2f))
                            ?.start()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun onTap(rawX: Float, rawY: Float) {
        host.logGesture(
            "tap ($rawX,$rawY) expanded=${host.gestureExpanded} animating=${host.gestureAnimating}"
        )
        if (host.gestureExpanded) {
            val inInfo = isPointInView(host.gestureCover, rawX, rawY) ||
                isPointInView(host.gestureTitle, rawX, rawY) ||
                isPointInView(host.gestureArtist, rawX, rawY)
            if (inInfo) {
                host.openPlayer()
                host.setExpanded(false)
            } else {
                host.setExpanded(false)
            }
        } else {
            host.setExpanded(true)
        }
    }

    private fun isPointInView(v: View?, rawX: Float, rawY: Float): Boolean {
        if (v == null || v.visibility != View.VISIBLE || v.width <= 0) return false
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + v.width &&
            rawY >= loc[1] && rawY <= loc[1] + v.height
    }
}
