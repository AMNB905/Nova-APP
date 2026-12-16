package com.am.music.service.island

import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout

/**
 * 展开/收起动画需要向服务借的状态与窗口操作。
 *
 * 动画本身只改变内容层的 alpha/scale，窗口几何仍由服务里的
 * `applyWindowGeometry` 走一次 `updateViewLayout`。
 */
internal interface IslandWindowHost {
    val windowRoot: View?
    val windowContent: LinearLayout?
    val windowBackground: View?
    val windowExpandedCard: LinearLayout?
    val windowParams: WindowManager.LayoutParams?
    val windowDensity: Float
    var windowExpanded: Boolean
    var windowAnimating: Boolean
    fun onExpansionChanged()
    fun applyWindowGeometry()
    fun persistExpanded(expanded: Boolean)
    fun scheduleAutoCollapse()
    fun cancelAutoCollapse()
    fun postDelayed(action: Runnable, delayMs: Long)
    fun anchorCenterX(): Int
    fun anchorSizePx(): Int
    fun logWindow(message: String)
}

/**
 * 胶囊 ↔ 展开卡的过渡动画。
 *
 * 这里刻意不碰 WindowManager：展开时先把内容压到锚点附近并透明，再让服务
 * 一次性把窗口改成卡片几何，最后把内容长出来——避免「窗口瞬间变宽」的那一帧。
 */
internal class IslandWindowAnimator(
    private val host: IslandWindowHost,
) {

    fun setExpanded(expanded: Boolean) {
        val root = host.windowRoot ?: return
        if (expanded == host.windowExpanded || host.windowAnimating) return
        host.windowExpanded = expanded
        host.persistExpanded(expanded)
        host.onExpansionChanged()
        if (expanded) host.scheduleAutoCollapse() else host.cancelAutoCollapse()

        val content = host.windowContent
        val density = host.windowDensity
        val anchorPx = host.anchorSizePx().toFloat()
        host.logWindow("setExpanded($expanded) winBefore=${root.width}x${root.height}")

        if (expanded) {
            // 之前收起/重建如果留下了淡出残影（alpha=0），这里先掰回不透明再展开，
            // 否则会「展开了但看不见」。
            root.animate().cancel()
            root.alpha = 1f
            val bg = host.windowBackground
            // 先把整块卡片（背景+内容）压到锚点附近并透明，改成展开几何后再长出来，
            // 这样「窗口瞬间变宽」那一帧是看不见的，看起来就是胶囊原地长成卡片。
            if (bg != null) {
                bg.animate().cancel()
                bg.alpha = 0f
                bg.scaleX = 0.86f
                bg.scaleY = 0.86f
            }
            if (content != null) {
                content.animate().cancel()
                content.alpha = 0f
                content.scaleX = 0.94f
                content.scaleY = 0.96f
            }
            // 走 updateViewLayout 改尺寸，**不摘窗**：摘了重挂会销毁 TextureView 的
            // SurfaceTexture，视频背景要重新建 surface 才能继续出帧——那就是「展开后卡一下」。
            host.applyWindowGeometry()
            val anchorDx = (host.anchorCenterX() - (host.windowParams?.x ?: 0)).toFloat()
            if (bg != null) {
                bg.pivotX = anchorDx
                bg.pivotY = 0f
                bg.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(240)
                    .setInterpolator(DecelerateInterpolator(1.6f))
                    .start()
            }
            if (content != null) {
                content.translationY = anchorPx * 0.5f
                content.pivotX = anchorDx
                content.pivotY = 0f
                content.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(anchorPx)
                    .setDuration(240)
                    .setInterpolator(DecelerateInterpolator(1.6f))
                    .start()
            }
            // 卡片里的四行不一起「啪」地出现：歌名 → 进度 → 时间 → 三键依次上浮，
            // 中间隔 38ms，眼睛能看出这一块是「展开出来的」
            host.windowExpandedCard?.let { card ->
                for (i in 0 until card.childCount) {
                    val v = card.getChildAt(i)
                    v.animate().cancel()
                    v.alpha = 0f
                    v.translationY = 12f * density
                    v.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(300)
                        .setStartDelay(60L + i * 38L)
                        .setInterpolator(DecelerateInterpolator(1.4f))
                        .start()
                }
            }
            host.logWindow(
                "expanded winAfter=${root.width}x${root.height} " +
                    "lp=${host.windowParams?.width}x${host.windowParams?.height}@" +
                    "${host.windowParams?.x},${host.windowParams?.y}"
            )
        } else {
            // 收起：整块卡片缩回锚点（背景+内容一起缩+淡出），动画跑完再改回胶囊几何。
            // 不再动窗口/根视图的 alpha —— 那是「收起后整颗消失」的根因。
            host.windowAnimating = true
            // 兜底：动画被打断（视图被摘/窗口重建）时别把 animating 永远卡在 true
            host.postDelayed({ host.windowAnimating = false }, 500)
            val dur = 180L
            val bg = host.windowBackground
            var finished = false
            val finish = Runnable {
                if (finished) return@Runnable
                finished = true
                host.windowAnimating = false
                root.alpha = 1f
                host.applyWindowGeometry()
                if (bg != null) {
                    bg.animate().cancel()
                    bg.alpha = 1f
                    bg.scaleX = 1f
                    bg.scaleY = 1f
                }
                content?.animate()?.cancel()
                content?.alpha = 1f
                content?.scaleX = 1f
                content?.scaleY = 1f
                content?.translationY = 0f
                // 展开时给每行设过 alpha/translationY，收起后要复原，否则下次展开前会先闪一下
                host.windowExpandedCard?.let { card ->
                    for (i in 0 until card.childCount) {
                        val v = card.getChildAt(i)
                        v.animate().cancel()
                        v.alpha = 1f
                        v.translationY = 0f
                    }
                }
                host.logWindow(
                    "collapsed winAfter=${root.width}x${root.height} " +
                        "alpha=${root.alpha} lp=${host.windowParams?.width}x${host.windowParams?.height}"
                )
            }
            if (bg != null) {
                bg.pivotX = (host.anchorCenterX() - (host.windowParams?.x ?: 0)).toFloat()
                bg.pivotY = 0f
                bg.animate()
                    .alpha(0f)
                    .scaleX(0.88f)
                    .scaleY(0.88f)
                    .setDuration(dur)
                    .setInterpolator(DecelerateInterpolator())
                    .withEndAction(finish)
                    .start()
            } else {
                host.postDelayed(finish, dur)
            }
            if (content != null) {
                content.animate()
                    .alpha(0f)
                    .scaleX(0.95f)
                    .scaleY(0.95f)
                    .setDuration(dur)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }
    }
}
