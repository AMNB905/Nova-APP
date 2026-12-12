package com.am.music.ui.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.am.music.data.settings.EqAnchors
import com.am.music.data.settings.EqPreset
import com.am.music.data.settings.SoundEffectProfile
import com.am.music.playback.SoundEffects
import com.am.music.ui.components.Chip
import com.am.music.ui.components.DialogImmersive
import com.am.music.ui.theme.Layout
import com.am.music.ui.theme.Radius
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 播放页「音效」面板：预设一条横排，下面是可拖的均衡曲线 + 低音增强。
 *
 * 交互上用一条曲线替掉 10 条并排的滑块：滑块一多就没法一眼看出「现在是什么声音」，
 * 曲线能直接读出形状；拖动时按最近的频点吸附，松手才落盘（拖动过程中只推给播放服务试听，
 * 不每帧写 SharedPreferences）。
 */
@Composable
fun SoundEffectDialog(
    profile: SoundEffectProfile,
    support: SoundEffects.Support,
    onPreview: (SoundEffectProfile) -> Unit,
    onCommit: (SoundEffectProfile) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember { mutableStateOf(profile) }

    fun commit(next: SoundEffectProfile) {
        draft = next
        onCommit(next)
    }

    Dialog(
        onDismissRequest = onDismiss,
        // 默认弹窗宽度只有 280dp 左右，10 段曲线挤进去每个锚点只剩十几 dp，拖不准
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        DialogImmersive()
        Surface(
            shape = RoundedCornerShape(Radius.Panel),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "音效",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.weight(1f))
                    // 按住听原声：调音时最需要的就是「和没开比一比」，松手立刻切回自己的曲线
                    if (draft.enabled) {
                        CompareButton { original ->
                            onPreview(if (original) draft.copy(enabled = false) else draft)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Chip("关闭", !draft.enabled) {
                            commit(draft.copy(enabled = false))
                        }
                    }
                    items(EqPreset.entries.size) { index ->
                        val preset = EqPreset.entries[index]
                        Chip(preset.label, draft.enabled && draft.preset == preset) {
                            // 点「自定义」回到自己上次调的那条曲线，没调过就是平直
                            commit(draft.withPreset(preset))
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))

                EqCurveEditor(
                    curve = draft.curve,
                    enabled = draft.enabled,
                    onDrag = { index, gainDb ->
                        val next = draft.withBand(index, gainDb).copy(enabled = true)
                        draft = next
                        onPreview(next)
                    },
                    onRelease = { commit(draft) },
                )

                Spacer(Modifier.height(8.dp))

                Row(modifier = Modifier.fillMaxWidth()) {
                    EqAnchors.labels.forEach { label ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "低音增强",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.width(72.dp),
                    )
                    ThinSlider(
                        fraction = draft.bassBoost / 1000f,
                        enabled = draft.enabled,
                        onDrag = { next ->
                            val p = draft.copy(
                                enabled = true,
                                bassBoost = (next * 1000f).roundToInt().coerceIn(0, 1000),
                            )
                            draft = p
                            onPreview(p)
                        },
                        onRelease = { commit(draft) },
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${(draft.bassBoost / 10f).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(44.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    )
                }

                if (support.probed && !support.any) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "当前设备不支持音效调节",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }
}

/**
 * 「对比」：按住切回原声，松手回到自己的曲线。
 * 用按住而不是点一下切换，是因为调音时来回点的次数很密，按住更好控制节奏。
 */
@Composable
private fun CompareButton(onCompare: (Boolean) -> Unit) {
    var holding by remember { mutableStateOf(false) }
    val background by animateColorAsState(
        targetValue = if (holding) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        animationSpec = tween(120),
        label = "compareBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (holding) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        animationSpec = tween(120),
        label = "compareFg",
    )
    Text(
        text = if (holding) "原声" else "对比",
        style = MaterialTheme.typography.labelMedium,
        color = contentColor,
        modifier = Modifier
            .clip(RoundedCornerShape(Radius.Control))
            .background(background)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        holding = true
                        onCompare(true)
                        tryAwaitRelease()
                        holding = false
                        onCompare(false)
                    },
                )
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/**
 * 10 段曲线：横向是频率（对数刻度按等距锚点摆），纵向是 ±[EqAnchors.MAX_DB] dB。
 * 拖动按最近锚点吸附，纵向位置直接换算增益。
 */
@Composable
private fun EqCurveEditor(
    curve: List<Float>,
    enabled: Boolean,
    onDrag: (Int, Float) -> Unit,
    onRelease: () -> Unit,
) {
    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.onSurfaceVariant
    val fillColor = MaterialTheme.colorScheme.primary
    val dotHoleColor = MaterialTheme.colorScheme.surface
    val count = curve.size
    var activeIndex by remember { mutableStateOf(-1) }

    fun indexOf(x: Float, width: Float): Int =
        (((x / width) * count) - 0.5f).roundToInt().coerceIn(0, count - 1)

    fun gainOf(y: Float, height: Float): Float {
        val center = height / 2f
        val ratio = ((center - y) / center).coerceIn(-1f, 1f)
        return ratio * EqAnchors.MAX_DB
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(132.dp)
            .clip(RoundedCornerShape(Layout.ArtRadius))
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val i = indexOf(offset.x, size.width.toFloat())
                    activeIndex = i
                    onDrag(i, gainOf(offset.y, size.height.toFloat()))
                    onRelease()
                    activeIndex = -1
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset ->
                        activeIndex = indexOf(offset.x, size.width.toFloat())
                    },
                    onDragEnd = {
                        activeIndex = -1
                        onRelease()
                    },
                    onDragCancel = { activeIndex = -1 },
                ) { change, _ ->
                    val i = if (activeIndex < 0) {
                        indexOf(change.position.x, size.width.toFloat())
                    } else {
                        activeIndex
                    }
                    onDrag(i, gainOf(change.position.y, size.height.toFloat()))
                }
            },
    ) {
        val alpha = if (enabled) 1f else 0.35f
        val mid = size.height / 2f
        val stepX = size.width / count

        // 参考线：0 dB 一条实一点，其余两条只做视觉刻度
        listOf(0.15f, 0.5f, 0.85f).forEach { ratio ->
            val y = size.height * ratio
            drawLine(
                color = gridColor.copy(alpha = if (ratio == 0.5f) 0.28f else 0.12f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = if (ratio == 0.5f) 1.2f else 1f,
            )
        }

        val points = curve.mapIndexed { index, gain ->
            val x = stepX * (index + 0.5f)
            val y = mid - (gain / EqAnchors.MAX_DB) * (mid - 8f)
            Offset(x, y.coerceIn(2f, size.height - 2f))
        }

        // 曲线下方淡淡填一层，让「抬起来 / 压下去」在视觉上更明显
        val area = Path().apply {
            moveTo(points.first().x, mid)
            points.forEach { lineTo(it.x, it.y) }
            lineTo(points.last().x, mid)
            close()
        }
        drawPath(area, color = fillColor.copy(alpha = 0.10f * alpha))

        val line = Path().apply {
            moveTo(points.first().x, points.first().y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
        }
        drawPath(
            path = line,
            color = lineColor.copy(alpha = alpha),
            style = Stroke(width = 2.dp.toPx()),
        )

        points.forEachIndexed { index, point ->
            val isActive = index == activeIndex
            drawCircle(
                color = lineColor.copy(alpha = alpha),
                radius = (if (isActive) 6f else 4f).dp.toPx() / 2f + 1.5f.dp.toPx(),
                center = point,
            )
            drawCircle(
                color = dotHoleColor.copy(alpha = alpha),
                radius = (if (isActive) 3.4f else 2.2f).dp.toPx(),
                center = point,
            )
        }
    }
}

/**
 * 极简滑杆：2dp 轨道 + 6dp 圆点。M3 的 Slider 自带 48dp 触摸区和一大堆留白，
 * 塞在这行里会把间距全顶开。
 */
@Composable
private fun ThinSlider(
    fraction: Float,
    enabled: Boolean,
    onDrag: (Float) -> Unit,
    onRelease: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val trackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.22f)
    val activeColor = MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else 0.35f)

    Box(
        modifier = modifier
            .height(32.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    onDrag((offset.x / size.width.toFloat()).coerceIn(0f, 1f))
                    onRelease()
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragEnd = { onRelease() },
                    onDragCancel = { onRelease() },
                ) { change, _ ->
                    onDrag((change.position.x / size.width.toFloat()).coerceIn(0f, 1f))
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(CircleShape)
                .background(trackColor),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(2.dp)
                .clip(CircleShape)
                .background(activeColor),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f)),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(activeColor),
            )
        }
    }
}
