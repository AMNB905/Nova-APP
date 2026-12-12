package com.am.music.ui.playlists

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.am.music.ui.components.rememberCoverModel
import com.am.music.ui.theme.Layout
import kotlin.math.abs

/**
 * 导入歌单的进度画：一叠扇开的卡片。
 *
 * 取数阶段卡片还没有内容，就是三块会呼吸的骨架——「正在往里装东西」比一个转圈具体；
 * 歌单到手之后中心换成歌单封面、两侧换成前两首的封面，卡片轻微浮动，
 * 导入完成的瞬间补一个对勾。全程只用封面本身，不加插画。
 */
@Composable
internal fun ImportProgressArt(
    coverUrl: String?,
    songCovers: List<String>,
    done: Boolean,
    modifier: Modifier = Modifier,
) {
    val cardUrls = remember3(coverUrl, songCovers)
    val float = rememberInfiniteTransition(label = "importArt")
    val phase by float.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "importFloat",
    )
    // -1 → 1 的往复：中间的卡片不动，两侧的错开相位，看起来像被风轻轻掀着
    val wave = (phase * 2f - 1f)

    Box(
        modifier = modifier.size(width = 176.dp, height = 132.dp),
        contentAlignment = Alignment.Center,
    ) {
        // 后面的两张先画，再画中间的，叠放顺序才是「中心在最上」
        ArtCard(
            url = cardUrls.getOrNull(1),
            rotation = -11f + wave * 2.2f,
            offsetX = -42f,
            offsetY = 8f + abs(wave) * 3f,
            done = false,
        )
        ArtCard(
            url = cardUrls.getOrNull(2),
            rotation = 11f - wave * 2.2f,
            offsetX = 42f,
            offsetY = 8f + abs(wave) * 3f,
            done = false,
        )
        ArtCard(
            url = cardUrls.getOrNull(0),
            rotation = wave * 0.8f,
            offsetX = 0f,
            offsetY = -wave * 2f,
            done = done,
        )
    }
}

@Composable
private fun ArtCard(
    url: String?,
    rotation: Float,
    offsetX: Float,
    offsetY: Float,
    done: Boolean,
) {
    val model = rememberCoverModel(url)
    val shape = RoundedCornerShape(Layout.ArtRadius)
    Box(
        modifier = Modifier
            .graphicsLayer {
                rotationZ = rotation
                translationX = offsetX.dp.toPx()
                translationY = offsetY.dp.toPx()
            }
            .size(92.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), shape),
        contentAlignment = Alignment.Center,
    ) {
        // 封面是「边取边长出来」的：每页回来这张卡的地址就换一张，
        // 用淡入淡出而不是硬切，看起来像封面一张张翻过去
        Crossfade(
            targetState = model,
            animationSpec = tween(durationMillis = 380),
            label = "importArtCover",
        ) { cover ->
            if (cover == null) {
                // 还没拿到封面：一块呼吸的灰 + 一个音符，别让人以为卡住了
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.10f)),
                )
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            } else {
                AsyncImage(
                    model = cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                // 一道很淡的斜向高光：真封面进来之后，卡片也有「塑料壳」的厚度
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                0f to Color.White.copy(alpha = 0.10f),
                                0.5f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.10f),
                            ),
                        ),
                )
            }
        }

        if (done) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

/** 三张卡片的地址：中心是歌单封面，两侧补前两首，凑不满就留空（画骨架）。 */
@Composable
private fun remember3(coverUrl: String?, songCovers: List<String>): List<String?> =
    remember(coverUrl, songCovers) {
        listOf(coverUrl, songCovers.getOrNull(0), songCovers.getOrNull(1))
    }

