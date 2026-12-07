package com.am.music.ui.player
import com.am.music.ui.theme.Radius

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.am.music.data.cover.CustomCover
import java.io.File

/**
 * 自定义封面（0.7.44；0.7.45 起只支持图片）。
 *
 * 尺寸、圆角、裁剪比例都跟原来的 [AlbumArt] 大封面对齐：正方形 1:1、
 * 圆角 3dp、260dp 见方——用户换了图只是换了「图」，不该连版式一起变。
 *
 * 裁剪参数按「正方形视窗」的归一化比例存（[CustomCover.transform]），
 * 这里用 graphicsLayer 还原：先按 scale 放大，再按 offset 平移。
 *
 * 0.7.44 的视频封面（TextureView + 独立 ExoPlayer）在部分机型上取景错位，
 * 已按用户反馈整体移除；封面只支持静态图片，各机型行为一致。
 */
@Composable
internal fun CustomCoverArt(
    cover: CustomCover,
    size: Dp,
    shape: Shape = RoundedCornerShape(Radius.Control),
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val boxPx = with(density) { size.toPx() }
    val t = cover.transform
    AsyncImage(
        model = File(cover.path),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(Color.Black)
            .graphicsLayer {
                scaleX = t.scale
                scaleY = t.scale
                translationX = t.offsetX * boxPx
                translationY = t.offsetY * boxPx
            },
    )
}
