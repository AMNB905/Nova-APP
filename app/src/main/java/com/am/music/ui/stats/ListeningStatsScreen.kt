package com.am.music.ui.stats

import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.stats.ListeningStats
import com.am.music.data.stats.StatsPeriod
import com.am.music.data.stats.StatsRankItem
import com.am.music.data.stats.canGoNext
import com.am.music.data.stats.formatListeningDuration
import com.am.music.data.stats.heroDuration
import com.am.music.ui.components.AlbumArt
import com.am.music.ui.components.InlineLoading
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius
import com.am.music.ui.theme.pressFeedback
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ListeningStatsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ListeningStatsViewModel = viewModel { ListeningStatsViewModel(container) },
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val accent = MaterialTheme.colorScheme.primary
    val background = MaterialTheme.colorScheme.background
    val backgroundBrush = remember(dark, accent, background) {
        Brush.verticalGradient(
            colors = listOf(
                accent.copy(alpha = if (dark) 0.10f else 0.08f),
                background.copy(alpha = 0.65f),
                background,
            ),
            endY = 920f,
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundBrush)
            .padding(top = statusBarTopPadding()),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MotionIconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                PeriodSwitcher(
                    selected = state.period,
                    onSelect = viewModel::selectPeriod,
                )
            }
            // 右侧留出和返回键等宽的占位，让中间的周期切换真正居中
            Spacer(Modifier.size(44.dp))
        }

        val stats = state.stats
        if (stats == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                InlineLoading("正在读取听歌统计")
            }
        } else {
            AnimatedContent(
                targetState = stats,
                contentKey = { "${it.period.name}-${it.anchor}" },
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    val forward = when {
                        targetState.period == initialState.period -> targetState.anchor > initialState.anchor
                        else -> targetState.period.ordinal > initialState.period.ordinal
                    }
                    val direction = if (forward) 1 else -1
                    (
                        fadeIn(tween(Motion.SWAP, delayMillis = 30)) +
                            slideInHorizontally(tween(Motion.ENTER, easing = Motion.EmphasizedDecel)) {
                                it / 9 * direction
                            }
                        ) togetherWith (
                        fadeOut(tween(Motion.FAST, easing = Motion.EmphasizedAccel)) +
                            slideOutHorizontally(tween(Motion.FAST, easing = Motion.EmphasizedAccel)) {
                                -it / 14 * direction
                            }
                        ) using SizeTransform(clip = false)
                },
                label = "statsContent",
            ) { shown ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp),
                ) {
                    Spacer(Modifier.height(4.dp))
                    DateNavigator(
                        label = shown.rangeLabel,
                        canGoNext = shown.period.canGoNext(shown.anchor, shown.today),
                        onPrevious = viewModel::previous,
                        onNext = viewModel::next,
                    )
                    Spacer(Modifier.height(12.dp))
                    StatsCard(stats = shown)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun PeriodSwitcher(
    selected: StatsPeriod,
    onSelect: (StatsPeriod) -> Unit,
) {
    val containerShape = RoundedCornerShape(Radius.Panel)
    Row(
        modifier = Modifier
            .clip(containerShape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, containerShape)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatsPeriod.entries.forEach { period ->
            val active = period == selected
            val itemBackground by animateColorAsState(
                targetValue = if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                animationSpec = tween(Motion.EXIT, easing = Motion.EmphasizedDecel),
                label = "periodItemBg",
            )
            val itemContent by animateColorAsState(
                targetValue = if (active) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                animationSpec = tween(Motion.EXIT),
                label = "periodItemFg",
            )
            // 选中态轻轻弹一下：比单纯换底色更像「按下去落位」
            val itemScale by animateFloatAsState(
                targetValue = if (active) 1f else 0.94f,
                animationSpec = Motion.pop(),
                label = "periodItemScale",
            )
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .height(28.dp)
                    .graphicsLayer {
                        scaleX = itemScale
                        scaleY = itemScale
                    }
                    .clip(RoundedCornerShape(Radius.Card))
                    .background(itemBackground)
                    .clickable { onSelect(period) }
                    .pressFeedback(scale = 0.94f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = period.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = itemContent,
                )
            }
        }
    }
}

@Composable
private fun DateNavigator(
    label: String,
    canGoNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MotionIconButton(onClick = onPrevious, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = Icons.Default.ChevronLeft,
                contentDescription = "上一个周期",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        MotionIconButton(
            onClick = onNext,
            enabled = canGoNext,
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = "下一个周期",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (canGoNext) 1f else 0.28f),
            )
        }
    }
}

@Composable
private fun StatsCard(stats: ListeningStats) {
    val shape = RoundedCornerShape(Radius.Panel)
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val cardColor = if (dark) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface
    val items = stats.topSongs

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(elevation = 2.dp, shape = shape, clip = false)
            .clip(shape)
            .background(cardColor)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f), shape)
            .padding(horizontal = 18.dp, vertical = 18.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            HeroDurationText(stats.totalDurationMs)
            Text(
                text = stats.totalLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(0.88f)) {
                    val activeHour = stats.mostActiveHour
                    // 最活跃时段切换时数字弹一下，避免整块内容硬换
                    AnimatedContent(
                        targetState = activeHour,
                        transitionSpec = {
                            (fadeIn(tween(Motion.FAST)) + scaleIn(Motion.pop(), initialScale = 0.72f)) togetherWith
                                fadeOut(tween(Motion.MICRO))
                        },
                        label = "activeHour",
                    ) { hour ->
                        if (hour != null) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = hour.toString(),
                                    style = MaterialTheme.typography.headlineMedium.copy(
                                        fontSize = 27.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = " 点",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(bottom = 3.dp),
                                )
                            }
                        } else {
                            Text(
                                text = "—",
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        text = "最活跃时段",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AverageLegendIcon(Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "近30日平均值",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                ListeningClockChart(
                    hourlyMs = stats.hourlyMs,
                    averageHourlyMs = stats.average30dHourlyMs,
                    modifier = Modifier
                        .weight(1.12f)
                        .aspectRatio(1f),
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(top = 16.dp, bottom = 14.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
            )

            AnimatedContent(
                targetState = items.isEmpty(),
                transitionSpec = {
                    fadeIn(tween(Motion.SWAP, delayMillis = 30)) togetherWith
                        fadeOut(tween(Motion.FAST))
                },
                label = "rankingContent",
            ) { empty ->
                if (empty) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "这段时间还没有听歌记录",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                } else {
                    Column(Modifier.fillMaxWidth()) {
                        items.forEachIndexed { index, item ->
                            RankRow(
                                item = item,
                                index = index,
                                showDivider = index > 0,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroDurationText(durationMs: Long) {
    // 数字从 0 滚到目标时长；同一周期里统计落库更新时从当前值平滑续上，不重头跳
    val animatedMs = remember { Animatable(0f) }
    LaunchedEffect(durationMs) {
        animatedMs.animateTo(
            targetValue = durationMs.toFloat(),
            animationSpec = tween(durationMillis = 820, easing = Motion.EmphasizedDecel),
        )
    }
    val hero = heroDuration(animatedMs.value.toLong())
    val accent = MaterialTheme.colorScheme.primary
    val unitColor = MaterialTheme.colorScheme.onSurface
    val numberStyle = SpanStyle(
        color = accent,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
    )
    val unitStyle = SpanStyle(
        color = unitColor,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
    )
    val text = buildAnnotatedString {
        when {
            hero.underOneMinute -> {
                withStyle(numberStyle) { append("不足 1") }
                withStyle(unitStyle) { append(" 分钟") }
            }
            hero.hours > 0L -> {
                withStyle(numberStyle) { append(hero.hours.toString()) }
                withStyle(unitStyle) { append(" 小时 ") }
                withStyle(numberStyle) { append(hero.minutes.toString()) }
                withStyle(unitStyle) { append(" 分钟") }
            }
            else -> {
                withStyle(numberStyle) { append(hero.minutes.toString()) }
                withStyle(unitStyle) { append(" 分钟") }
            }
        }
    }
    Text(
        text = text,
        style = MaterialTheme.typography.headlineLarge.copy(lineHeight = 40.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun AverageLegendIcon(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier) {
        val stroke = 1.2.dp.toPx()
        val radius = size.minDimension / 2f - stroke
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(
            color = color.copy(alpha = 0.55f),
            radius = radius,
            center = center,
            style = Stroke(
                width = stroke,
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(1.6.dp.toPx(), 1.8.dp.toPx()),
                    0f,
                ),
            ),
        )
        val dotRadius = 1.7.dp.toPx()
        listOf(-90f, 30f, 150f).forEach { degrees ->
            val radians = Math.toRadians(degrees.toDouble())
            val point = Offset(
                center.x + cos(radians).toFloat() * radius,
                center.y + sin(radians).toFloat() * radius,
            )
            drawCircle(color = color, radius = dotRadius, center = point)
        }
    }
}

@Composable
private fun ListeningClockChart(
    hourlyMs: List<Long>,
    averageHourlyMs: List<Double>,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    val dotEmpty = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    val surface = MaterialTheme.colorScheme.surface
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(
        color = labelColor,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
    )
    // 刻度文字在组合期量一次，动画逐帧重绘时不再反复排版
    val labels = remember(textMeasurer, labelStyle) {
        listOf(0 to "0", 6 to "6", 12 to "12", 18 to "18").map { (hour, text) ->
            hour to textMeasurer.measure(text = text, style = labelStyle)
        }
    }
    // 进场：外圈从 12 点方向顺时针扫一圈，内圈圆点随后依次弹出
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        reveal.animateTo(1f, tween(durationMillis = 780, easing = Motion.EmphasizedDecel))
    }

    Canvas(modifier) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas
        val progress = reveal.value
        val center = Offset(width / 2f, height / 2f)
        val outerRadius = minOf(width, height) / 2f
        val innerRadius = outerRadius * 0.50f
        val ringWidth = outerRadius - innerRadius
        val midRadius = (outerRadius + innerRadius) / 2f
        val maxHour = (hourlyMs.maxOrNull() ?: 0L).coerceAtLeast(1L)
        val sectorSpan = 360f / 24f
        val gap = 1.7f

        // 外圈 24 个时段：颜色深浅跟该小时听歌时长占比走，没听过的时段用浅灰占位
        for (hour in 0 until 24) {
            val sweep = ((progress * 24f) - hour).coerceIn(0f, 1f)
            if (sweep <= 0f) continue
            val eased = 1f - (1f - sweep) * (1f - sweep)
            val value = hourlyMs.getOrElse(hour) { 0L }
            val ratio = (value.toFloat() / maxHour.toFloat()).coerceIn(0f, 1f)
            val color = if (value <= 0L) {
                track
            } else {
                accent.copy(alpha = 0.34f + 0.66f * ratio)
            }
            drawArc(
                color = color,
                startAngle = -90f + hour * sectorSpan + gap / 2f,
                sweepAngle = (sectorSpan - gap) * eased,
                useCenter = false,
                topLeft = Offset(center.x - midRadius, center.y - midRadius),
                size = Size(midRadius * 2f, midRadius * 2f),
                style = Stroke(width = ringWidth, cap = StrokeCap.Butt),
            )
        }

        // 内圈：近 30 日各小时平均时长；有数据的时段是个圆点，越大代表平均听得越多
        val innerAlpha = ((progress - 0.22f) / 0.78f).coerceIn(0f, 1f)
        if (innerAlpha <= 0f) return@Canvas
        val baseAverageRadius = innerRadius * 0.68f
        drawCircle(
            color = labelColor.copy(alpha = 0.30f * innerAlpha),
            radius = baseAverageRadius,
            center = center,
            style = Stroke(
                width = 1.1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(2.4.dp.toPx(), 3.2.dp.toPx()),
                    0f,
                ),
            ),
        )
        val maxAverage = (averageHourlyMs.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
        val dotRadius = 2.5.dp.toPx()
        val dotStroke = Stroke(width = 1.4.dp.toPx())
        for (hour in 0 until 24) {
            // 每个点跟着外圈扫过的节奏依次弹出
            val dotReveal = ((progress * 1.35f) - (hour / 24f)).coerceIn(0f, 1f)
            if (dotReveal <= 0f) continue
            val dotEase = 1f - (1f - dotReveal) * (1f - dotReveal)
            val value = averageHourlyMs.getOrElse(hour) { 0.0 }
            val ratio = (value / maxAverage).coerceIn(0.0, 1.0).toFloat()
            val radius = baseAverageRadius + ratio * innerRadius * 0.20f
            val angle = Math.toRadians((-90f + hour * sectorSpan + sectorSpan / 2f).toDouble())
            val point = Offset(
                center.x + cos(angle).toFloat() * radius,
                center.y + sin(angle).toFloat() * radius,
            )
            val r = dotRadius * (0.35f + 0.65f * dotEase)
            if (value > 0.0) {
                drawCircle(color = surface, radius = r, center = point, alpha = dotEase)
                drawCircle(
                    color = accent.copy(alpha = 0.62f),
                    radius = r,
                    center = point,
                    style = dotStroke,
                    alpha = dotEase,
                )
            } else {
                drawCircle(color = dotEmpty, radius = r * 0.78f, center = point, alpha = dotEase)
            }
        }

        // 中心 0 / 6 / 12 / 18 点刻度
        val labelRadius = innerRadius * 0.44f
        for ((hour, layout) in labels) {
            val angle = Math.toRadians((hour * sectorSpan - 90f).toDouble())
            val point = Offset(
                center.x + cos(angle).toFloat() * labelRadius,
                center.y + sin(angle).toFloat() * labelRadius,
            )
            drawText(
                textLayoutResult = layout,
                topLeft = Offset(
                    point.x - layout.size.width / 2f,
                    point.y - layout.size.height / 2f,
                ),
                alpha = innerAlpha,
            )
        }
    }
}

@Composable
private fun RankRow(
    item: StatsRankItem,
    index: Int,
    showDivider: Boolean,
) {
    // 每次切周期/日期（整块内容重建）或新歌进榜时，按名次错开浮入
    var shown by remember(item.key) { mutableStateOf(false) }
    LaunchedEffect(item.key) {
        if (!shown) {
            if (index > 0) delay(index * 42L)
            shown = true
        }
    }
    val appear by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(durationMillis = Motion.LIST_ENTER, easing = Motion.EmphasizedDecel),
        label = "rankRowAppear",
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = appear
                translationY = (1f - appear) * 14.dp.toPx()
            },
    ) {
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 54.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val coverUri = item.coverUrl
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { Uri.parse(it) }.getOrNull() }
            AlbumArt(
                uri = coverUri,
                size = 42.dp,
                shape = CircleShape,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!item.subtitle.isNullOrBlank()) {
                    Text(
                        text = item.subtitle.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = formatListeningDuration(item.durationMs),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}