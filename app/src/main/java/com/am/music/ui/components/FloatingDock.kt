package com.am.music.ui.components

import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.catalog.utils.InteractiveHighlight
import com.kyant.backdrop.regular.regularGlass
import com.kyant.shapes.Capsule
import dev.amenhancer.glass.GlassBarCollapseLayout
import dev.amenhancer.glass.GlassBarCollapsePolicy
import dev.amenhancer.glass.GlassNavigation
import dev.amenhancer.glass.GlassNavigationStyle
import dev.amenhancer.glass.GlassPolicy
import dev.amenhancer.glass.GlassPressGeometry.applyDragScale
import dev.amenhancer.glass.GlassTab
import kotlin.math.max
import kotlin.math.roundToInt

/** 底部导航每个 tab 的图标与标题。 */
data class FloatingTabSpec(val icon: ImageVector, val label: String)

/**
 * 底部浮岛：直接接入 AM++ 的液态玻璃导航栏（GlassNavigation / LiquidBottomTabs）和
 * regularGlass 小播放器材质，尺寸与滚动收拢几何沿用 GlassPolicy / GlassBarCollapsePolicy。
 */
@Composable
fun FloatingDock(
    backdrop: LayerBackdrop,
    collapsed: Boolean,
    selectedIndex: Int,
    items: List<FloatingTabSpec>,
    onTabSelected: (Int) -> Unit,
    onExpand: () -> Unit,
    miniVisible: Boolean,
    miniPlayer: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    // GlassBarCollapsePolicy 的进度是原始弹簧值（允许极小过冲），透明度等内部会自行夹紧。
    val collapseProgress by animateFloatAsState(
        targetValue = if (collapsed) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 360f),
        label = "amGlassCollapse",
    )
    val present by animateFloatAsState(
        targetValue = if (miniVisible) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = 380f),
        label = "amGlassMiniPresent",
    )
    val context = LocalContext.current
    val glassTabs = items.mapIndexed { index, spec ->
        val painter = rememberVectorPainter(spec.icon)
        val drawable: Drawable = remember(painter, context) {
            val px = 96
            val image = ImageBitmap(px, px)
            val canvas = androidx.compose.ui.graphics.Canvas(image)
            CanvasDrawScope().draw(
                density = Density(1f),
                layoutDirection = LayoutDirection.Ltr,
                canvas = canvas,
                size = androidx.compose.ui.geometry.Size(px.toFloat(), px.toFloat()),
            ) {
                with(painter) { draw(size) }
            }
            BitmapDrawable(context.resources, image.asAndroidBitmap())
        }
        GlassTab(id = index, title = spec.label, icon = drawable, enabled = true)
    }

    val density = LocalDensity.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val accent = MaterialTheme.colorScheme.primary
    val foreground = MaterialTheme.colorScheme.onSurface

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val fullWidthPx = with(density) { maxWidth.toPx() }
        val navHeightPx = with(density) { GlassPolicy.NAV_HEIGHT_DP.dp.toPx() }
        val gapPx = GlassPolicy.GAP_DP * density.density
        val miniStartPx = GlassBarCollapsePolicy.miniStartMargin(
            expandedMargin = 0f,
            capsuleWidth = GlassBarCollapsePolicy.CAPSULE_DP * density.density,
            gap = gapPx,
            p = collapseProgress,
        )
        val miniWidthPx = (fullWidthPx - miniStartPx).coerceAtLeast(0f)
        val t = collapseProgress.coerceIn(0f, 1f)
        val expandedHeight = GlassPolicy.NAV_HEIGHT_DP.dp +
            (GlassPolicy.MINI_HEIGHT_DP.dp + GlassPolicy.GAP_DP.dp) * present
        val stackHeight = lerp(expandedHeight, GlassPolicy.MINI_HEIGHT_DP.dp, t)
        val miniStartDp = with(density) { miniStartPx.toDp() }
        val miniWidthDp = with(density) { miniWidthPx.toDp() }
        val miniLayerSize = remember(fullWidthPx, density) {
            IntSize(fullWidthPx.roundToInt(), with(density) { GlassPolicy.MINI_HEIGHT_DP.dp.toPx() }.roundToInt())
        }

        val scope = rememberCoroutineScope()
        val longSizeDp = remember { mutableFloatStateOf(GlassPolicy.MINI_HEIGHT_DP.toFloat()) }
        val highlight = remember(scope, longSizeDp) {
            InteractiveHighlight(scope, flexLongSizeDp = { longSizeDp.floatValue })
        }
        val miniLayerBlock: GraphicsLayerScope.() -> Unit = remember(highlight) {
            { applyDragScale(highlight.pressProgress, highlight.offset) }
        }
        val miniMaterial = remember(backdrop, isDark, miniLayerSize, highlight) {
            Modifier.regularGlass(
                backdrop = backdrop,
                shape = { Capsule() },
                isDark = isDark,
                diffusion = GlassPolicy.DIFFUSION,
                minLayerSize = miniLayerSize,
                pressGlow = highlight.sampleGlow,
                layerBlock = miniLayerBlock,
                clipContent = false,
            )
        }

        Box(modifier = Modifier.fillMaxWidth().height(stackHeight)) {
            if (present > 0.001f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = miniStartDp)
                        .width(miniWidthDp)
                        .height(GlassPolicy.MINI_HEIGHT_DP.dp)
                        .graphicsLayer { alpha = present }
                        .onSizeChanged {
                            longSizeDp.floatValue = max(it.width, it.height) / density.density
                        }
                        .then(miniMaterial)
                        .then(highlight.gestureModifier),
                ) {
                    miniPlayer(Modifier.fillMaxSize())
                }
            }
            // 导航胶囊始终 56dp 高、底边对齐：展开时落在小播放器下方，收拢时圆钮沉到与小播放器同一底边。
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(GlassPolicy.NAV_HEIGHT_DP.dp),
            ) {
                GlassNavigation(
                    tabs = glassTabs,
                    selectedId = selectedIndex,
                    accent = accent,
                    foreground = foreground,
                    backdrop = backdrop,
                    onSelect = { id ->
                        if (id != selectedIndex) onTabSelected(id)
                        id
                    },
                    panelHeight = GlassPolicy.NAV_HEIGHT_DP.dp,
                    diffusion = GlassPolicy.DIFFUSION,
                    clear = false,
                    style = GlassNavigationStyle.Stacked,
                    collapseProgress = { collapseProgress },
                    onExpandRequest = onExpand,
                    adaptiveForeground = true,
                    isDark = isDark,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}