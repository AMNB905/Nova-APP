package com.am.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.data.model.Song
import com.am.music.ui.online.CodaPlatformMark
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressFeedback
import com.am.music.util.formatDuration

/**
 * Coda iPhone 列表的公共度量（Theme.swift / TrackList.swift）：
 * 页面边距 20dp，行自身左右缩进 12dp，整张列表横向再缩 8dp，使封面正好停在 20dp 页边；
 * 行高 64dp、封面 48dp / 6dp 圆角；分隔线从封面右侧文字起点开始，不切过封面。
 */
val CodaTrackListInset = 8.dp
val CodaTrackRowHorizontalInset = 12.dp
val CodaTrackRowHeight = 64.dp
val CodaTrackArtworkSize = 48.dp
val CodaTrackSeparatorStart = 72.dp
val CodaTrackSeparatorEnd = 12.dp

/** Coda TrackRow 里的四根跳动的播放条（PlayingIndicator / SpectrumBars）。 */
@Composable
fun CodaPlayingBars(
    animating: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    if (animating) {
        val transition = rememberInfiniteTransition(label = "codaPlayingBars")
        val levels = listOf(0, 1, 2, 3).map { index ->
            val value by transition.animateFloat(
                initialValue = 0.28f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 360 + index * 90, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "codaBar$index",
            )
            value
        }
        Row(
            modifier = modifier.size(width = 14.dp, height = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            levels.forEach { level ->
                Box(
                    Modifier
                        .width(2.dp)
                        .height((14f * level).dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(color),
                )
            }
        }
    } else {
        val heights = listOf(5, 11, 7, 4)
        Row(
            modifier = modifier.size(width = 14.dp, height = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            heights.forEach { h ->
                Box(
                    Modifier
                        .width(2.dp)
                        .height(h.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(color.copy(alpha = 0.75f)),
                )
            }
        }
    }
}

/** Coda 列表行的分隔线：左侧对齐标题文字而不是封面左缘。 */
@Composable
fun CodaTrackSeparator(
    modifier: Modifier = Modifier,
    leadingInset: Dp = CodaTrackSeparatorStart,
    trailingInset: Dp = CodaTrackSeparatorEnd,
) {
    HorizontalDivider(
        modifier = modifier.padding(start = leadingInset, end = trailingInset),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
    )
}

/**
 * 直接移植 Coda Features/Shared/TrackList.swift 的 TrackRow（iPhone 样式）：
 * 封面 48dp / 6dp 圆角 → 15sp medium 歌名 + 12sp 次要歌手（聚合结果前带音源徽标）
 * → 右侧 12sp 等宽时长；正在播放时右侧换成四根跳动条、歌名换强调色。
 * 行高 64dp，行距 1dp，点击整行播放，长按出操作菜单。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CodaTrackRow(
    song: Song,
    isCurrent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = false,
    showPlatformMark: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailingText: String? = formatDuration(song.durationMs).takeIf { it != "0:00" },
    trailingContent: (@Composable () -> Unit)? = null,
    horizontalPadding: Dp = CodaTrackRowHorizontalInset,
    rowHeight: Dp = CodaTrackRowHeight,
    separator: Boolean = true,
    separatorLeadingInset: Dp = CodaTrackSeparatorStart,
    separatorTrailingInset: Dp = CodaTrackSeparatorEnd,
    dimOnPress: Boolean = true,
) {
    val titleColor by animateColorAsState(
        targetValue = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(Motion.SWAP),
        label = "codaTrackTitle",
    )
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowHeight)
                .pressFeedback(scale = 1f, dim = if (dimOnPress) 0.05f else 0f)
                .let { base ->
                    if (onLongClick != null) {
                        base.combinedClickable(onClick = onClick, onLongClick = onLongClick)
                    } else {
                        base.combinedClickable(onClick = onClick, onLongClick = {})
                    }
                }
                .padding(horizontal = horizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(10.dp))
            }
            AlbumArt(
                uri = song.artworkUri,
                songKey = song.key,
                size = CodaTrackArtworkSize,
                shape = RoundedCornerShape(6.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    style = TextStyle(
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val platform = song.platform
                    if (showPlatformMark && platform != null) {
                        CodaPlatformMark(platform = platform, size = 14.dp)
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        text = song.artist,
                        style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailingContent != null) {
                Spacer(Modifier.width(8.dp))
                trailingContent()
            } else if (isCurrent) {
                Spacer(Modifier.width(12.dp))
                Box(Modifier.widthIn(min = 30.dp), contentAlignment = Alignment.CenterEnd) {
                    CodaPlayingBars(
                        animating = isPlaying,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else if (!trailingText.isNullOrBlank()) {
                Spacer(Modifier.width(12.dp))
                Text(
                    text = trailingText,
                    style = TextStyle(
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontFeatureSettings = "tnum",
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier.widthIn(min = 30.dp),
                )
            }
        }
        if (separator) {
            CodaTrackSeparator(
                leadingInset = separatorLeadingInset,
                trailingInset = separatorTrailingInset,
            )
        }
    }
}

/** Coda 列表骨架行：48dp 封面 + 两行文字 + 右侧时长，尺寸与真实行一致。 */
@Composable
fun CodaTrackRowSkeleton(
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = CodaTrackRowHorizontalInset,
    rowHeight: Dp = CodaTrackRowHeight,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(rowHeight)
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SkeletonBlock(modifier = Modifier.size(CodaTrackArtworkSize), corner = 6.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            SkeletonBlock(
                modifier = Modifier.fillMaxWidth(0.56f).height(14.dp),
                corner = 4.dp,
            )
            Spacer(Modifier.height(7.dp))
            SkeletonBlock(
                modifier = Modifier.fillMaxWidth(0.34f).height(11.dp),
                corner = 4.dp,
            )
        }
        Spacer(Modifier.width(12.dp))
        SkeletonBlock(modifier = Modifier.width(30.dp).height(10.dp), corner = 3.dp)
    }
}

/** 一整段 Coda 歌曲列表骨架（搜索加载、歌单加载共用）。 */
@Composable
fun CodaTrackListSkeleton(
    rows: Int = 6,
    modifier: Modifier = Modifier,
    horizontalInset: Dp = CodaTrackListInset,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = horizontalInset)) {
        repeat(rows) { index ->
            CodaTrackRowSkeleton()
            if (index < rows - 1) CodaTrackSeparator()
        }
    }
}