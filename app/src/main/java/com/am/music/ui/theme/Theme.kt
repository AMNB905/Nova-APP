package com.am.music.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

private val LightColors = lightColorScheme(
    primary = Ink,
    onPrimary = Paper,
    primaryContainer = Fog,
    onPrimaryContainer = Ink,
    secondary = Graphite,
    onSecondary = Paper,
    secondaryContainer = Fog,
    onSecondaryContainer = Ink,
    tertiary = Ink,
    onTertiary = Paper,
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    surfaceVariant = Fog,
    onSurfaceVariant = Graphite,
    surfaceContainer = Fog,
    outline = Line,
    outlineVariant = Line,
    error = Ink,
    onError = Paper,
)

private val DarkColors = darkColorScheme(
    primary = Chalk,
    onPrimary = NightInk,
    primaryContainer = NightFog,
    onPrimaryContainer = Chalk,
    secondary = ChalkMuted,
    onSecondary = NightInk,
    secondaryContainer = NightFog,
    onSecondaryContainer = Chalk,
    tertiary = Chalk,
    onTertiary = NightInk,
    background = NightInk,
    onBackground = Chalk,
    surface = NightInk,
    onSurface = Chalk,
    surfaceVariant = NightSurface,
    onSurfaceVariant = ChalkMuted,
    surfaceContainer = NightFog,
    outline = NightLine,
    outlineVariant = NightLine,
    error = Chalk,
    onError = NightInk,
)

/** 直角/微圆角，避免卡片化。五档口径见 [Radius]。 */
private val MinimalShapes = Shapes(
    extraSmall = RoundedCornerShape(Radius.Control),
    small = RoundedCornerShape(Radius.Thumb),
    medium = RoundedCornerShape(Radius.Card),
    large = RoundedCornerShape(Radius.Panel),
    extraLarge = RoundedCornerShape(Radius.Sheet),
)

@Composable
fun AMMusicTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    accent: Color? = null,
    content: @Composable () -> Unit,
) {
    val base = if (darkTheme) DarkColors else LightColors
    val target = accent?.let { accentScheme(base, it) } ?: base
    MaterialTheme(
        colorScheme = target.animatedScheme(),
        typography = Typography,
        shapes = MinimalShapes,
    ) {
        // LocalContentColor 的默认值是黑色，只有 Surface 会重设它。这个 App 大量
        // 直接用 Box 布局（播放页、设置分区、底部 Tab），没显式给颜色的文字/图标
        // 会继承这个默认值——浅色下恰好和 onSurface 一样看不出，深色下就成了
        // 黑字贴黑底。在主题根部统一兜底成 onSurface。
        CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.colorScheme.onSurface,
            content = content,
        )
    }
}

/**
 * 主题色（换色、深浅色切换）时整套颜色平滑过渡，而不是「唰」地整体跳变。
 * 首次组合直接取初值不播动画，冷启动不会闪一下渐变。
 */
@Composable
private fun ColorScheme.animatedScheme(): ColorScheme {
    val spec = tween<Color>(Motion.ENTER, easing = Motion.EmphasizedDecel)
    return copy(
        primary = animateColorAsState(primary, spec, label = "themePrimary").value,
        onPrimary = animateColorAsState(onPrimary, spec, label = "themeOnPrimary").value,
        primaryContainer = animateColorAsState(primaryContainer, spec, label = "themePrimaryContainer").value,
        onPrimaryContainer = animateColorAsState(onPrimaryContainer, spec, label = "themeOnPrimaryContainer").value,
        secondary = animateColorAsState(secondary, spec, label = "themeSecondary").value,
        onSecondary = animateColorAsState(onSecondary, spec, label = "themeOnSecondary").value,
        secondaryContainer = animateColorAsState(secondaryContainer, spec, label = "themeSecondaryContainer").value,
        onSecondaryContainer = animateColorAsState(onSecondaryContainer, spec, label = "themeOnSecondaryContainer").value,
        tertiary = animateColorAsState(tertiary, spec, label = "themeTertiary").value,
        onTertiary = animateColorAsState(onTertiary, spec, label = "themeOnTertiary").value,
        background = animateColorAsState(background, spec, label = "themeBackground").value,
        onBackground = animateColorAsState(onBackground, spec, label = "themeOnBackground").value,
        surface = animateColorAsState(surface, spec, label = "themeSurface").value,
        onSurface = animateColorAsState(onSurface, spec, label = "themeOnSurface").value,
        surfaceVariant = animateColorAsState(surfaceVariant, spec, label = "themeSurfaceVariant").value,
        onSurfaceVariant = animateColorAsState(onSurfaceVariant, spec, label = "themeOnSurfaceVariant").value,
        surfaceContainer = animateColorAsState(surfaceContainer, spec, label = "themeSurfaceContainer").value,
        surfaceContainerLow = animateColorAsState(surfaceContainerLow, spec, label = "themeSurfaceContainerLow").value,
        surfaceContainerHigh = animateColorAsState(surfaceContainerHigh, spec, label = "themeSurfaceContainerHigh").value,
        outline = animateColorAsState(outline, spec, label = "themeOutline").value,
        outlineVariant = animateColorAsState(outlineVariant, spec, label = "themeOutlineVariant").value,
        error = animateColorAsState(error, spec, label = "themeError").value,
        onError = animateColorAsState(onError, spec, label = "themeOnError").value,
    )
}

/**
 * 主题色只替换 primary / tertiary 这一路（图标、选中态、进度、收藏红心这些都用它），
 * 背景、文字、描边仍走黑白灰，所以换任何颜色都不会破坏极简的观感。
 * onPrimary 按亮度自动取黑或白，保证按钮上的字始终看得清。
 */
private fun accentScheme(base: ColorScheme, accent: Color): ColorScheme {
    val darkBackground = base.background.luminance() < 0.5f
    val onAccent = if (accent.luminance() > 0.62f) {
        // 亮色底 → 深字
        if (darkBackground) NightInk else Ink
    } else {
        // 暗色底 → 浅字
        if (darkBackground) Chalk else Paper
    }
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = accent.copy(alpha = 0.16f),
        onPrimaryContainer = accent,
        // secondary 专门留给「次级控件（图标、操作）」：默认主题下它就是原来的灰，
        // 选了主题色后才跟着变色，这样控件覆盖面能做大，正文仍保持黑白。
        secondary = accent,
        onSecondary = onAccent,
        secondaryContainer = accent.copy(alpha = 0.12f),
        onSecondaryContainer = accent,
        tertiary = accent,
        onTertiary = onAccent,
    )
}
