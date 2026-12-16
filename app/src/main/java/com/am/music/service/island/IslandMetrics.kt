package com.am.music.service.island

/**
 * 灵动岛布局常量（dp）。
 *
 * 视图工厂负责按这些尺寸搭树，几何计算负责把它们换成 px，两边共用一份，
 * 避免以前「工厂里写 56、几何里写 56」的重复。
 */
internal object IslandMetrics {
    const val COLLAPSED_COVER_DP = 20
    const val EXPAND_GAP_DP = 8
    const val EXPANDED_HEIGHT_DP = 144
    const val EXPANDED_COVER_DP = 56
    const val EXPANDED_RADIUS_DP = 20

    /** 收起态触摸区左右各多出来的透明留白（dp）。视觉胶囊尺寸不变。 */
    const val TOUCH_PAD_X_DP = 10

    /** 收起态触摸区在胶囊下方多出来的透明高度（dp）：状态栏吃掉的那条带靠它兜住。 */
    const val TOUCH_PAD_BOTTOM_DP = 44

    /** 进度条千分比上限：0..1000 表示 0%..100%，比 0..100 更细。 */
    const val PROGRESS_MAX = 1000
}
