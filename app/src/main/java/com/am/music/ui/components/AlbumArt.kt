package com.am.music.ui.components
import com.am.music.ui.theme.Radius

import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.runtime.collectAsState
import com.am.music.data.cover.CoverOverrideStore
import com.am.music.data.cover.CustomCover
import com.am.music.ui.player.CustomCoverArt
import com.am.music.ui.theme.Motion

/**
 * 订阅「这首歌有没有自定义封面」（0.7.46）。
 *
 * 以前只有播放页自己读一次 prefs，改完封面要杀进程才全局刷新。
 * 现在统一从这里拿，保存/恢复默认会通过 [CoverOverrideStore.covers] 广播，
 * 所有用到它的地方（迷你条、队列、歌单、播放页）一起重组。
 */
@Composable
fun rememberCustomCover(songKey: String?): CustomCover? {
    if (songKey == null) return null
    val context = LocalContext.current
    val store = remember(context) { CoverOverrideStore.of(context) }
    val covers by store.covers.collectAsState()
    return covers[songKey]
}

/**
 * 封面统一按「布局尺寸 × 2」解码成正方形，并固定 memoryCacheKey：
 * 封面页、歌词页头部和一镜到底的飞行层只要拿到同一张图的同一档 px，
 * 就能直接命中 Coil 内存缓存，不会在转场中重新解码出一帧空白。
 */
internal fun coverArtDecodePx(size: Dp, density: Density): Int =
    with(density) { (size.roundToPx() * 2).coerceAtLeast(1) }

internal fun coverArtMemoryCacheKey(model: Any, px: Int): String =
    "art:$model:${px.coerceAtLeast(1)}"

@Composable
internal fun rememberCoverArtRequest(
    model: Any?,
    px: Int,
    crossfade: Boolean = true,
): ImageRequest? {
    if (model == null) return null
    val context = LocalContext.current
    val decodePx = px.coerceAtLeast(1)
    return remember(context, model, decodePx, crossfade) {
        ImageRequest.Builder(context)
            .data(model)
            .size(decodePx, decodePx)
            .memoryCacheKey(coverArtMemoryCacheKey(model, decodePx))
            .apply { if (crossfade) crossfade(200) }
            .build()
    }
}

@Composable
fun AlbumArt(
    uri: Uri?,
    size: Dp,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Radius.Card),
    // 慢漂移：播放页那张大封面在播放时以 14 秒为周期极缓推近再退回。
    // 静态图放在那儿本来一动不动，加一层几乎察觉不到的镜头推进，
    // 画面就从「一张图」变成「一个镜头」。列表小图不开，开了一屏都在晃。
    drift: Boolean = false,
    // 传了 songKey 就先查自定义封面：换封面后这里会跟着立刻换图
    songKey: String? = null,
) {
    rememberCustomCover(songKey)?.let { cover ->
        CustomCoverArt(cover = cover, size = size, shape = shape, modifier = modifier)
        return
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.MusicNote,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(size / 2),
        )
        // 先查本地文件（在线看过一次就落盘），没有才让 Coil 走网络：
        // 这样离线时列表、播放页、队列里的封面一样在，不会只剩一个音符图标。
        // 大图（播放页封面）先把封面落盘，保证离线也有；列表里的小缩略图只认已缓存的，
        // 没缓存交给 Coil 现场按显示尺寸拉一张——这才是「滚到哪加载哪」。
        val model = rememberUriModel(uri, prefetch = size >= 120.dp)
        if (model != null) {
            // 封面落位不要「啪」地贴上：200ms 淡入打底，再叠一层 0.92 → 1 的缩放，
            // 图从中间「长」到位，列表滚动时整屏都柔和一档。
            // 只解码到显示尺寸（×2 给高分屏），一张列表缩略图不必占一张原图的内存
            val density = LocalDensity.current
            val px = coverArtDecodePx(size, density)
            val request = rememberCoverArtRequest(model, px)
            // 换图（换歌）时随 model 一起重置，自然又是一次落位动画
            var loaded by remember(model) { mutableStateOf(false) }
            val scale by animateFloatAsState(
                targetValue = if (loaded) 1f else 0.92f,
                animationSpec = Motion.settle(),
                label = "coverScale",
            )
            // 大封面（播放页）多转一点：0.88 的缩放入场 + 绕 Y 轴回正，像一张卡片被摆正；
            // 列表里的小图只转 6°，扫过去不至于整屏都在晃
            val flip by animateFloatAsState(
                targetValue = if (loaded) 0f else if (size >= 160.dp) -16f else -6f,
                animationSpec = Motion.settle(),
                label = "coverFlip",
            )
            // 列表缩略图 drift=false，不创建永不停止的时钟；大封面暂停时等回缩动画
            // 结束后再销毁时钟，保留原来的柔和收尾。
            var driftClockEnabled by remember(model) { mutableStateOf(drift) }
            LaunchedEffect(drift, model) {
                if (drift) driftClockEnabled = true
            }
            val driftOn by animateFloatAsState(
                targetValue = if (drift) 1f else 0f,
                animationSpec = tween(700),
                label = "coverDriftOn",
                finishedListener = { value ->
                    if (!drift && value == 0f) driftClockEnabled = false
                },
            )
            val driftRaw = if (driftClockEnabled) {
                val driftClock = rememberInfiniteTransition(label = "coverDrift")
                val value by driftClock.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(14000, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "coverDriftValue",
                )
                value
            } else {
                0f
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onSuccess = { loaded = true },
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        // 漂移最大只到 1.05：边缘还在裁剪里，不会被看出「图在放大」
                        val d = 1f + 0.05f * driftRaw * driftOn
                        scaleX = scale * d
                        scaleY = scale * d
                        rotationY = flip
                        cameraDistance = 28.dp.toPx()
                    },
            )
        }
    }
}
