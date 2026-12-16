package com.am.music.service.island

import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.am.music.ui.island.IslandProgressLineView
import com.am.music.ui.island.SpectrumBarView

/**
 * 一套已搭好的岛视图引用。
 *
 * 服务不再自己持有二十多个 View 字段，而是拿着这个集合；重建窗口时整体换掉，
 * 不需要逐个置 null。背景的图片/视频由 [IslandBackdrop] 单独管理，不在这里。
 */
internal class IslandOverlay(
    val root: FrameLayout,
    val content: LinearLayout,
    val backgroundLayer: FrameLayout,
    val backgroundScrim: View?,
    val anchorDot: View,
    val cover: ImageView,
    val anchor: View,
    val leftPad: View,
    val rightPad: View,
    val collapsedBar: SpectrumBarView,
    val collapsedProgress: IslandProgressLineView,
    val expandedContent: LinearLayout,
    val title: TextView,
    val artist: TextView,
    val progressBar: SeekBar,
    val currentTime: TextView,
    val totalTime: TextView,
    val previousButton: ImageButton,
    val playButton: ImageButton,
    val nextButton: ImageButton,
    val layoutParams: WindowManager.LayoutParams,
) {
    /** 当前圆角（px）：背景 + 内容一起被这个圆角裁切，展开/收起时由几何层更新。 */
    var cornerRadiusPx: Float = 0f
}
