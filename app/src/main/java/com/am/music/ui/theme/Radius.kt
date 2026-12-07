package com.am.music.ui.theme

import androidx.compose.ui.unit.dp

/**
 * 全 App 的圆角口径。
 *
 * 之前每个页面各写各的 RoundedCornerShape：2dp、8dp、14dp、18dp……
 * 单独看都还行，串起来就「有的方有的圆」。这里收敛成五档，
 * 想要整体再利落一点或再圆一点，改一个常量就够了。
 *
 * 放在顶层而不是 MaterialTheme.shapes，是因为「默认 shape 参数」这类
 * 非 Composable 上下文里也能直接用（不依赖 CompositionLocal）。
 */
object Radius {

    /** 输入框、按钮、标签、筛选 Chip 等小控件。 */
    val Control = 2.dp

    /** 封面缩略图、头像占位、小图块。 */
    val Thumb = 6.dp

    /** 卡片、列表块、可点整块。 */
    val Card = 10.dp

    /** 面板、浮岛、弹层。 */
    val Panel = 16.dp

    /** 底部抽屉、大弹层、全屏遮罩里的主体。 */
    val Sheet = 20.dp
}
