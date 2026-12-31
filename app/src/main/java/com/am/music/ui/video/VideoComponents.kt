package com.am.music.ui.video

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.pressScale
import java.util.Calendar
import java.util.Locale

/** 影视模块统一使用的大圆角（Continuous 风格的圆润卡片）。 */
internal val VideoPosterShape = RoundedCornerShape(16.dp)
internal val VideoCardShape = RoundedCornerShape(20.dp)

/** 影视模块统一的顶部栏：可选返回 + 大标题 + 右侧操作。 */
@Composable
internal fun VideoTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    applyTopInset: Boolean = true,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (applyTopInset) Modifier.padding(top = statusBarTopPadding()) else Modifier)
            .padding(start = if (onBack != null) 4.dp else 20.dp, end = 8.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            MotionIconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium.copy(
                fontSize = 30.sp,
                lineHeight = 36.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.6).sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        actions()
    }
}

/**
 * 封面卡片：3:4 海报 + 标题 + 副标题。
 * 海报本身是一块带高光边的沉浸式画面，底部压一层渐变压暗保证标签可读；
 * 传了 [badge] 时在封面右下角叠一个半透明胶囊标签（最近更新里点它直接播放这一集）。
 */
@Composable
internal fun PosterCard(
    title: String,
    image: String,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    badge: String? = null,
    badgeAccent: Boolean = false,
    onClick: () -> Unit,
    onBadgeClick: (() -> Unit)? = null,
) {
    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .shadow(
                    elevation = 8.dp,
                    shape = VideoPosterShape,
                    ambientColor = Color.Black.copy(alpha = 0.16f),
                    spotColor = Color.Black.copy(alpha = 0.18f),
                )
                .clip(VideoPosterShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .pressScale(0.96f)
                .clickable(onClick = onClick),
        ) {
            if (image.isNotEmpty()) {
                AsyncImage(
                    model = image,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // 底部渐变压暗：让叠加的标签和浅色画面也能看清
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.2f)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                        ),
                    ),
            )
            // 材质高光边：顶部一条很淡的亮边，像一块浮起的玻璃
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(
                        width = 0.6.dp,
                        brush = Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.04f)),
                        ),
                        shape = VideoPosterShape,
                    ),
            )
            if (!badge.isNullOrBlank()) {
                val badgeBg by animateColorAsState(
                    targetValue = if (badgeAccent) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color.Black.copy(alpha = 0.52f)
                    },
                    label = "posterBadgeBg",
                )
                val badgeFg = if (badgeAccent) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    Color.White
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(badgeBg)
                        .then(
                            if (onBadgeClick != null) {
                                Modifier
                                    .pressScale(0.92f)
                                    .clickable(onClick = onBadgeClick)
                            } else {
                                Modifier
                            },
                        )
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 10.sp,
                            letterSpacing = 0.1.sp,
                        ),
                        color = badgeFg,
                        maxLines = 1,
                    )
                }
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Medium,
                lineHeight = 18.sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp),
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.1.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp, start = 2.dp, end = 2.dp),
            )
        }
    }
}

/** 胶囊标签：分类 / 剧集 / 线路 / 弹幕等，点按即有缩放与颜色反馈。 */
@Composable
internal fun VideoChip(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    val bg by animateColorAsState(
        targetValue = when {
            selected -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f)
        },
        label = "videoChipBg",
    )
    val fg = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
        selected -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .then(
                if (selected) {
                    Modifier
                } else {
                    Modifier.border(
                        width = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        shape = shape,
                    )
                },
            )
            .then(
                if (onClick != null) {
                    Modifier
                        .pressScale(if (enabled) 0.94f else 1f)
                        .clickable(enabled = enabled, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                letterSpacing = 0.1.sp,
            ),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 评分 + 来源，例如「8.7 分 · bangumi · 1985 人」。 */
@Composable
internal fun RatingLine(score: Double, site: String, count: Int, modifier: Modifier = Modifier) {
    Row(verticalAlignment = Alignment.Bottom, modifier = modifier) {
        Text(
            text = String.format(Locale.US, "%.1f", score),
            style = MaterialTheme.typography.titleLarge.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 26.sp,
                lineHeight = 28.sp,
                letterSpacing = (-0.4).sp,
            ),
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(fontSize = 12.sp)) { append(" 分") }
                append("  ")
                append(site.ifBlank { "评分" })
                if (count > 0) append(" · $count 人")
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 3.dp, start = 4.dp),
        )
    }
}

internal fun formatVideoDate(millis: Long): String {
    if (millis <= 0L) return ""
    val cal = Calendar.getInstance().apply { timeInMillis = millis }
    return String.format(
        Locale.US,
        "%04d-%02d-%02d",
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH) + 1,
        cal.get(Calendar.DAY_OF_MONTH),
    )
}

internal fun formatVideoDuration(seconds: Int): String {
    if (seconds <= 0) return ""
    if (seconds < 60) return "${seconds}秒"
    return "${Math.round(seconds / 60.0)}分钟"
}

internal fun videoStatusLabel(status: String): String = when (status.lowercase()) {
    "airing", "standard" -> "连载中"
    "released", "finale" -> "已完结"
    "upcoming" -> "未开播"
    else -> status
}

/** 播放进度时间：不足 1 小时用 mm:ss，超过 1 小时用 h:mm:ss。 */
internal fun formatClock(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) / 1000L).toInt()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

/** 统一错误/空态块：一句提示 + 可选重试。 */
@Composable
internal fun VideoMessage(
    text: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (actionText != null && onAction != null) {
            VideoChip(text = actionText, onClick = onAction, selected = true)
        }
    }
}

@Composable
internal fun LoadingBox(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().padding(vertical = 52.dp), contentAlignment = Alignment.Center) {
        androidx.compose.material3.CircularProgressIndicator(
            modifier = Modifier.size(24.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
