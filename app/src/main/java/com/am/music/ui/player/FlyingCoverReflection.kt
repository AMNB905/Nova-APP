package com.am.music.ui.player

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.am.music.data.cover.CustomCover
import com.am.music.data.model.Song
import com.am.music.ui.components.rememberCoverArtRequest
import com.am.music.ui.components.rememberUriModel
import java.io.File

/**
 * 一镜到底飞行层的封面倒影：和封面页里的 [Reflection] 使用同一套规则——
 * 素材上下翻转、只露顶部 30%、从 30% 黑向下淡到透明。
 *
 * 调用方按「大封面原始边长 × 30%」给它固定约束，再整层按当前封面宽度缩放，
 * 这样倒影的间距、高度和圆角会和封面一起同步放大/缩小，不会落位时突然出现。
 */
@Composable
internal fun FlyingCoverReflectionArt(
    song: Song,
    customCover: CustomCover?,
    baseSidePx: Int,
    modifier: Modifier = Modifier,
) {
    if (baseSidePx <= 0) return
    val density = LocalDensity.current
    val baseSideDp = with(density) { baseSidePx.toDp() }
    val shape = RoundedCornerShape(10.dp)
    val custom = customCover?.takeIf { it.songKey == song.key && it.fileExists() }
    val artUri = remember(song.key, song.artworkUri, custom?.path) {
        resolveAmArtworkUri(song, customCover)
    }
    val model = rememberUriModel(artUri)
    val flightPx = (baseSidePx * 2).coerceAtLeast(1)
    val request = rememberCoverArtRequest(
        model = model.takeIf { custom == null },
        px = flightPx,
        crossfade = false,
    )

    Box(
        modifier = modifier
            .clipToBounds()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.30f),
                        0.40f to Color.Black.copy(alpha = 0.10f),
                        1f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            modifier = Modifier
                // 和封面页里的 Reflection 一致：超高的 requiredSize 必须顶部对齐，
                // 否则会被居中裁剪成封面中间 30%，落位时倒影会跳一下。
                .wrapContentHeight(Alignment.Top, unbounded = true)
                .requiredSize(baseSideDp)
                // 绘制阶段同步翻转，避免首帧图层变换未生效时倒影先显示成未翻转的封面。
                .drawWithContent {
                    val content = { drawContent() }
                    withTransform({
                        scale(
                            scaleX = 1f,
                            scaleY = -1f,
                            pivot = Offset(size.width / 2f, size.height / 2f),
                        )
                    }) {
                        content()
                    }
                },
        ) {
            when {
                custom != null -> {
                    val transform = custom.transform
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(shape)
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
                }

                request != null -> {
                    AsyncImage(
                        model = request,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(shape),
                    )
                }
            }
        }
    }
}

/**
 * 跨页共享封面飞行时的倒影：和封面页里的 [Reflection] 使用同一套绘制阶段翻转、
 * Offscreen 遮罩和顶部对齐裁剪，只是素材换成已经解码好的共享位图。
 *
 * 调用方按「大封面边长 × 30%」给它固定约束，再通过 graphicsLayer 的缩放/位移
 * 跟随飞行封面逐帧移动，倒影方向和落位后完全一致。
 */
@Composable
internal fun FlyingCoverBitmapReflection(
    bitmap: ImageBitmap,
    baseSidePx: Int,
    modifier: Modifier = Modifier,
) {
    if (baseSidePx <= 0) return
    val density = LocalDensity.current
    val baseSideDp = with(density) { baseSidePx.toDp() }
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .clipToBounds()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.30f),
                        0.40f to Color.Black.copy(alpha = 0.10f),
                        1f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            modifier = Modifier
                .wrapContentHeight(Alignment.Top, unbounded = true)
                .requiredSize(baseSideDp)
                // 与封面页倒影一致：绘制阶段同步翻转，避免首帧图层变换未生效时先露出原图。
                .drawWithContent {
                    val content = { drawContent() }
                    withTransform({
                        scale(
                            scaleX = 1f,
                            scaleY = -1f,
                            pivot = Offset(size.width / 2f, size.height / 2f),
                        )
                    }) {
                        content()
                    }
                },
        ) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape),
            )
        }
    }
}

internal const val CoverReflectionHeightRatio = 0.30f
internal val CoverReflectionGap = 4.dp

/**
 * 飞行倒影的淡入淡出曲线：0 = 小播放器/无倒影端，1 = 封面页/完整倒影端。
 * 用 smoothstep 让倒影在起步和收尾都柔一点，不会在起飞/落位那一帧突然亮出来。
 */
internal fun coverReflectionAlpha(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    return p * p * (3f - 2f * p)
}