package com.am.music.ui.components
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.am.music.data.model.Song
import com.am.music.ui.artist.ArtistNavigator
import com.am.music.ui.theme.pressScale
import com.am.music.util.formatDuration
import com.am.music.ui.components.IconAppear
import com.am.music.ui.components.MotionIconButton

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongItem(
    song: Song,
    isCurrent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onMoreClick: (() -> Unit)? = null,
    /** 右侧的小角标（已下载的档位、实测码率等）；null 就不占位置。 */
    badge: String? = null,
    /** 长按：列表里的多选入口。没有长按行为的列表传 null，点击手感一点不变。 */
    onLongClick: (() -> Unit)? = null,
    /** 进入多选后每行左侧出现勾选圈，点整行就是选/取消，而不是播放。 */
    selectionMode: Boolean = false,
    selected: Boolean = false,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(0.985f)
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
                } else {
                    Modifier.clickable(onClick = onClick)
                }
            )
            .padding(horizontal = 24.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectionMode) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .border(
                        width = 1.5.dp,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
        }

        // 正在播的那行：封面套一圈主色细框并微微放大（弹簧），切歌时从上一行「走」到下一行，
        // 比只在右边多一个 ▶ 更能一眼找到当前是哪首
        val currentEmphasis by animateFloatAsState(
            targetValue = if (isCurrent) 1f else 0f,
            animationSpec = spring(dampingRatio = 0.62f, stiffness = 420f),
            label = "songRowEmphasis",
        )
        Box(
            modifier = Modifier
                .size(44.dp)
                .graphicsLayer {
                    val s = 1f + 0.04f * currentEmphasis
                    scaleX = s
                    scaleY = s
                }
                .clip(RoundedCornerShape(Radius.Control))
                .border(
                    width = 1.5.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f * currentEmphasis),
                    shape = RoundedCornerShape(Radius.Control),
                ),
        ) {
            AlbumArt(
                uri = song.artworkUri,
                songKey = song.key,
                size = 44.dp,
                shape = RoundedCornerShape(Radius.Control),
            )
        }
        Spacer(Modifier.width(14.dp))
        // 标题颜色跟着「是否正在播」渐变：切歌时是慢慢亮起来，而不是一帧之内换色
        val titleColor by animateColorAsState(
            targetValue = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            animationSpec = tween(Motion.SWAP),
            label = "songTitleColor",
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyLarge,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            // 歌手名点得动：在线歌直接进歌手主页（QQ / 网易云才有歌手接口）。
            // 时长单独一段，别跟着歌手名一起变成可点区域。
            val artistClickable = ArtistNavigator.canOpen(song.platform, song.artist)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (song.artist.isNotBlank()) {
                    Text(
                        text = song.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .then(
                                if (artistClickable) {
                                    Modifier.clickable { ArtistNavigator.open(song.platform, song.artist) }
                                } else {
                                    Modifier
                                }
                            ),
                    )
                }
                val duration = formatDuration(song.durationMs)
                if (duration != "0:00") {
                    if (song.artist.isNotBlank()) {
                        Text(
                            text = " · ",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = duration,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
        badge?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        // 播放中的小三角：开始播这首时弹出来，切走时缩回去，而不是凭空多一个字
        IconAppear(visible = isCurrent) {
            Text(
                text = "▶",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        if (onMoreClick != null) {
            MotionIconButton(onClick = onMoreClick, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Default.MoreHoriz,
                    contentDescription = "更多操作",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.secondary,
                )
            }
        }
    }
}



