package com.am.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.am.music.data.cover.CustomCover
import com.am.music.data.model.Song
import com.am.music.ui.components.rememberUriModel
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/**
 * 「一镜到底」的飞行封面：同一颗封面从大封面页的原位连续缩到歌词页头部的小封面里，
 * 返程时再原路长回去。
 *
 * 全程只读一次图片、只布局一次：位置、大小与圆角都在 [graphicsLayer] 里用浮点矩阵变换，
 * 不再逐帧重新测量 AsyncImage，也不做整数像素取整，配合弹簧进度会自然落位、轻微回弹。
 */
@Composable
internal fun FlyingCoverOverlay(
    song: Song,
    customCover: CustomCover?,
    source: Rect,
    target: Rect,
    progress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val baseSidePx = remember(source) { source.width.coerceAtLeast(1f) }
    val baseSideDp = with(density) { baseSidePx.toDp() }
    val cornerStartPx = with(density) { 10.dp.toPx() }
    val cornerEndPx = with(density) { 10.dp.toPx() }
    val artUri = remember(song.key, song.artworkUri, customCover?.path) {
        resolveAmArtworkUri(song, customCover)
    }
    val model = rememberUriModel(artUri)
    val custom = customCover?.takeIf { it.songKey == song.key && it.fileExists() }

    Box(
        modifier = modifier
            .size(baseSideDp)
            .graphicsLayer {
                // 只在这里读动画值：触发图层属性更新，不触发整棵界面重组
                val raw = progress()
                val p = raw.coerceIn(-0.06f, 1.06f)
                val rect = lerpCoverRect(source, target, p)
                val scale = (rect.width / baseSidePx).coerceAtLeast(0.02f)
                translationX = rect.left
                translationY = rect.top
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0f)
                val settled = raw.coerceIn(0f, 1f)
                val cornerScreenPx = lerpFloat(cornerStartPx, cornerEndPx, settled)
                // shape 在图层本地坐标里生效，会随 scale 一起缩放，这里换算回屏幕视觉圆角
                shape = RoundedCornerShape((cornerScreenPx / scale).toDp())
                clip = true
                // 飞行中段轻轻抬起一点投影，落位时归零，让一层到底的切换更有前后层次
                shadowElevation = sin(settled * PI.toFloat()).coerceAtLeast(0f) * 9.dp.toPx()
            }
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (custom != null) {
            val transform = custom.transform
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
            ) {
                AsyncImage(
                    model = File(custom.path),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = transform.scale
                            scaleY = transform.scale
                            translationX = transform.offsetX * baseSidePx
                            translationY = transform.offsetY * baseSidePx
                        },
                )
            }
        } else if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.secondary,
            )
        }
    }
}

private fun lerpCoverRect(from: Rect, to: Rect, fraction: Float): Rect {
    return Rect(
        left = lerpFloat(from.left, to.left, fraction),
        top = lerpFloat(from.top, to.top, fraction),
        right = lerpFloat(from.right, to.right, fraction),
        bottom = lerpFloat(from.bottom, to.bottom, fraction),
    )
}

private fun lerpFloat(from: Float, to: Float, fraction: Float): Float =
    from + (to - from) * fraction