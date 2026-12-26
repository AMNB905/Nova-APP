package com.am.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.am.music.data.cover.CustomCover
import com.am.music.data.model.Song
import com.am.music.ui.components.rememberUriModel
import java.io.File
import kotlin.math.roundToInt

/**
 * 「一镜到底」的飞行封面：同一颗封面从大封面页的原位连续缩到歌词页头部的小封面里，
 * 返程时再原路长回去。只动位置、尺寸与圆角，不做缩放淡出的替身切换。
 */
@Composable
internal fun FlyingCoverOverlay(
    song: Song,
    customCover: CustomCover?,
    source: Rect,
    target: Rect,
    progress: Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val t = progress.coerceIn(0f, 1f)
    val rect = lerpRect(source, target, t)
    val sidePx = rect.width.coerceAtLeast(1f)
    val sideDp = with(density) { sidePx.toDp() }
    val cornerDp = with(density) {
        lerpFloat(with(density) { 2.dp.toPx() }, with(density) { 10.dp.toPx() }, t).toDp()
    }
    val shape = RoundedCornerShape(cornerDp)
    val artUri = remember(song.key, song.artworkUri, customCover?.path) {
        resolveAmArtworkUri(song, customCover)
    }
    val model = rememberUriModel(artUri)
    val custom = customCover?.takeIf { it.songKey == song.key && it.fileExists() }

    Box(
        modifier = modifier
            .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
            .size(sideDp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (custom != null) {
            val boxPx = with(density) { sideDp.toPx() }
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
                            translationX = transform.offsetX * boxPx
                            translationY = transform.offsetY * boxPx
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

private fun lerpRect(from: Rect, to: Rect, fraction: Float): Rect {
    val t = fraction.coerceIn(0f, 1f)
    return Rect(
        left = lerpFloat(from.left, to.left, t),
        top = lerpFloat(from.top, to.top, t),
        right = lerpFloat(from.right, to.right, t),
        bottom = lerpFloat(from.bottom, to.bottom, t),
    )
}

private fun lerpFloat(from: Float, to: Float, fraction: Float): Float =
    from + (to - from) * fraction