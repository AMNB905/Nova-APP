package com.am.music.ui.components

import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.unit.dp

/**
 * 沉浸式页面：内容从屏幕顶端开始画，用「内边距」而不是「窗口 inset」让出状态栏那一条。
 *
 * 区别在于滚动：inset 会让整块内容停在状态栏下方（栏下永远是一条空色带）；
 * 内边距则只有第一屏让位，往下滑内容就从状态栏下面穿过去——这才是全屏的观感。
 * 配合 `enableEdgeToEdge` 与透明状态栏，整页纸白/墨黑一直铺到屏幕边缘。
 */
/**
 * 页面顶部要让出多少。
 *
 * 全 App 状态栏都藏起来之后 `statusBars` 会归 0，直接拿它会发现标题贴到屏幕最上沿；
 * 挖孔屏上更糟——标题会落到摄像头下面。所以这里取「状态栏 / 摄像头切割区 / 最小呼吸位」
 * 三者里最大的那个：全屏时也保底有一点留白，视觉上才像正经的沉浸式，而不是被裁掉一截。
 */
@Composable
fun statusBarTopPadding(): Dp {
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val cutout = WindowInsets.displayCutout.asPaddingValues().calculateTopPadding()
    return maxOf(status, cutout, MIN_TOP_GAP)
}

/** 状态栏隐藏后仍然保留的最小顶部留白。 */
private val MIN_TOP_GAP = 16.dp

/** 系统手势条 / 三键导航占的高度（底部）。 */
@Composable
fun navigationBarBottomPadding(): Dp =
    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

/**
 * 底部浮层（小播放器 + 导航栏）此刻占掉的高度。
 *
 * 这一层是**浮在内容之上**的（内容从它下面滚过去，才叫真沉浸），所以滚动容器必须自己
 * 留出这段内边距，否则最后几行会被浮层盖住、再也滑不到。高度由根布局按
 * 「有没有正在播放的歌」动态算好后放进这个 CompositionLocal，页面只管读。
 */
val LocalBottomBarInset = staticCompositionLocalOf { 0.dp }

/** 滚动内容底部要留的额外空间（不含页面自己的 24dp 留白）。 */
@Composable
fun bottomBarInset(): Dp = LocalBottomBarInset.current

/**
 * 让 Compose 弹窗（AlertDialog 等）也保持「系统小白条隐藏」。
 *
 * 弹窗有自己独立的 window，Activity 上隐藏的导航栏管不到它，弹窗一出现小白条就回来；
 * 用 `ViewCompat.getWindowInsetsController(view)` 拿**本视图所在窗口**的控制器（不需要
 * 冒任何类型转换的风险），在弹窗自己的窗口上再 hide 一次即可。
 */
/**
 * 让 Compose 弹窗（AlertDialog 等）也保持「系统栏全隐藏」。
 *
 * 弹窗有自己独立的 window，Activity 上隐藏的系统栏管不到它，弹窗一出现状态栏/小白条就回来；
 * 用 `ViewCompat.getWindowInsetsController(view)` 拿**本视图所在窗口**的控制器（不需要
 * 冒任何类型转换的风险），在弹窗自己的窗口上再 hide 一次即可。
 */
/** 在当前 View 所在窗口隐藏状态栏、导航栏与标题栏，并允许从边缘滑动临时唤出。 */
fun hideSystemBars(view: View) {
    val controller = ViewCompat.getWindowInsetsController(view) ?: return
    controller.systemBarsBehavior =
        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    controller.hide(WindowInsetsCompat.Type.systemBars())
}

@Composable
fun DialogImmersive() {
    val view = LocalView.current
    val configuration = LocalConfiguration.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // 旋转屏幕、分屏尺寸变化或从后台回到前台时系统可能重新显示导航栏（横屏时贴在侧边），
    // 这些时机都要重新隐藏，不能只在首次进入组合时调一次。
    DisposableEffect(
        view,
        lifecycleOwner,
        configuration.orientation,
        configuration.screenWidthDp,
        configuration.screenHeightDp,
    ) {
        hideSystemBars(view)
        view.post { hideSystemBars(view) }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) hideSystemBars(view)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        // 横屏旋转后系统栏可能晚一两帧才重新出现，布局变化时再兜底藏一次。
        val layoutListener = ViewTreeObserver.OnGlobalLayoutListener {
            val insets = ViewCompat.getRootWindowInsets(view)
            if (insets != null && insets.isVisible(WindowInsetsCompat.Type.systemBars())) {
                hideSystemBars(view)
            }
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            view.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        }
    }
}
