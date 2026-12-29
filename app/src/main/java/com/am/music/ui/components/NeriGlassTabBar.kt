package com.am.music.ui.components

import android.app.Activity
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.ui.glass.AdvancedGlassRole
import com.am.music.ui.glass.AdvancedGlassSurface
import com.am.music.ui.glass.enhancedGlassRim
import kotlinx.coroutines.flow.first
import kotlin.reflect.KClass

/** 与 NeriPlayer 一致的弹簧词汇，避免 Float 动画末帧跳变。 */
internal object NeriTabMotion {
    const val SmoothDamping = 0.88f
    const val SmoothStiffness = 380f
    const val BouncyDamping = 0.7f
    const val BouncyStiffness = 460f
    const val FloatRestThreshold = 0.0005f

    inline fun <reified T : Any> spring(
        dampingRatio: Float = Spring.DampingRatioNoBouncy,
        stiffness: Float = Spring.StiffnessMedium,
        visibilityThreshold: T? = null
    ): SpringSpec<T> = restingSpring(dampingRatio, stiffness, visibilityThreshold, T::class)

    inline fun <reified T : Any> smooth(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(SmoothDamping, SmoothStiffness, visibilityThreshold)

    inline fun <reified T : Any> bouncy(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(BouncyDamping, BouncyStiffness, visibilityThreshold)

    @PublishedApi
    internal fun <T : Any> restingSpring(
        dampingRatio: Float,
        stiffness: Float,
        visibilityThreshold: T?,
        type: KClass<T>
    ): SpringSpec<T> {
        @Suppress("UNCHECKED_CAST")
        val rest = visibilityThreshold ?: if (type == Float::class) FloatRestThreshold as T else null
        return SpringSpec(dampingRatio, stiffness, rest)
    }
}

data class NeriTabItem(
    val key: String,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon,
)

internal fun android.content.Context.performHapticFeedback() {
    val activity = this as? Activity ?: return
    runCatching {
        activity.window?.decorView?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }
}

private val FloatingBarHeight = 64.dp
private val FloatingBarHorizontalMargin = 16.dp
private val FloatingBarBottomMargin = 16.dp

/**
 * 完整移植自 NeriPlayer 的 CleanFloatingTabBar：
 * 悬浮胶囊玻璃底栏 + 选中静默药丸 + 长按拖动时抬起并放大折射下方图标的液态玻璃透镜。
 */
@Composable
internal fun NeriGlassTabBar(
    items: List<NeriTabItem>,
    selectedKey: String,
    onItemSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    enhanced: Boolean = true,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val selectedIndex = items.indexOfFirst { it.key == selectedKey }
    val tabDrag = remember { CleanTabDragState() }
    val host = remember { LensHost() }
    val latestItems by rememberUpdatedState(items)
    val latestOnItemSelected by rememberUpdatedState(onItemSelected)
    val latestSelectedIndex by rememberUpdatedState(selectedIndex)
    val density = LocalDensity.current
    val barHeightPx = with(density) { FloatingBarHeight.toPx() }
    val barLayer = rememberGraphicsLayer()
    val lensPath = remember { Path() }
    SideEffect { tabDrag.trimItems(items.size) }
    LaunchedEffect(selectedIndex, tabDrag.layoutVersion) {
        if (selectedIndex >= 0) tabDrag.settleOn(selectedIndex)
    }
    if (enhanced) {
        LaunchedEffect(tabDrag) {
            while (true) {
                snapshotFlow { tabDrag.jellyActive() }.first { it }
                tabDrag.runJelly()
            }
        }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(
                start = FloatingBarHorizontalMargin,
                end = FloatingBarHorizontalMargin,
                bottom = FloatingBarBottomMargin
            )
            .onGloballyPositioned { host.coordinates = it }
    ) {
        AdvancedGlassSurface(
            role = AdvancedGlassRole.BottomNavigation,
            modifier = Modifier
                .fillMaxWidth()
                .height(FloatingBarHeight)
                .shadow(
                    elevation = if (enhanced) 26.dp else 18.dp,
                    shape = CircleShape,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = 0.06f),
                    spotColor = Color.Black.copy(alpha = if (dark) 0.3f else 0.12f)
                )
                .then(
                    if (enhanced) Modifier.enhancedGlassRim(CircleShape, dark) else Modifier.border(
                        width = 0.5.dp,
                        color = if (dark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.7f),
                        shape = CircleShape
                    )
                ),
            shape = CircleShape,
            fallbackColor = colors.surfaceContainerLow,
            tintColor = colors.surfaceContainerLow
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .padding(horizontal = 6.dp)
                    .onGloballyPositioned { tabDrag.bar = it }
                    .cleanTabDragGesture(tabDrag, enhanced) { index ->
                        if (index == latestSelectedIndex) return@cleanTabDragGesture
                        latestItems.getOrNull(index)?.let { latestOnItemSelected(it.key) }
                    }
                    .drawWithContent {
                        drawBarContentAroundIndicator(
                            layer = barLayer,
                            indicator = tabDrag.indicatorRect(barHeightPx, density, enhanced),
                            path = lensPath
                        )
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEachIndexed { index, item ->
                    val selected = index == selectedIndex
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .onGloballyPositioned { tabDrag.reportItem(index, it) }
                            .semantics {
                                role = Role.Tab
                                this.selected = selected
                            }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                context.performHapticFeedback()
                                onItemSelected(item.key)
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        NeriTabGlyph(item, selected)
                    }
                }
            }
        }

        CleanTabIndicator(
            tabDrag = tabDrag,
            hostCoordinates = { host.coordinates },
            barLayer = barLayer,
            barHeightPx = barHeightPx,
            dark = dark,
            enhanced = enhanced
        )
    }
}

@Composable
private fun NeriTabGlyph(
    item: NeriTabItem,
    selected: Boolean
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (selected) colors.primary else colors.onSurface.copy(alpha = 0.72f)
    CompositionLocalProvider(LocalContentColor provides tint) {
        CleanTabIcon(item, item.icon, selected, item.label)
    }
    Text(
        text = item.label,
        style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        ),
        color = tint,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
    )
}

/** 选中态实心圆角图标 + 小弹簧弹跳，未选中显示描边图标。 */
@Composable
internal fun CleanTabIcon(
    item: NeriTabItem,
    outlinedIcon: ImageVector,
    selected: Boolean,
    contentDescription: String
) {
    val pop = remember { Animatable(1f) }
    LaunchedEffect(selected) {
        if (selected) {
            pop.snapTo(0.84f)
            pop.animateTo(1f, NeriTabMotion.bouncy())
        }
    }
    val popping = Modifier.graphicsLayer {
        scaleX = pop.value
        scaleY = pop.value
    }
    Icon(
        imageVector = if (selected) item.selectedIcon else outlinedIcon,
        contentDescription = contentDescription,
        modifier = popping
    )
}

private class LensHost {
    var coordinates: LayoutCoordinates? = null
}