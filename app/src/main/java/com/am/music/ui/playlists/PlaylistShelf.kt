package com.am.music.ui.playlists

import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.am.music.ui.components.rememberCoverModel
import com.am.music.ui.components.rememberUriModel
import com.am.music.ui.theme.Layout
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressScale
import kotlin.math.abs
import kotlin.math.min

/**
 * 唱片架上的一格。
 *
 * 和海报墙不同，这里要的是一张「能翻的唱片」：封面、名字、首数、点开之后去哪。
 * 前两项（我喜欢 / 最近）没有封面，就给个图标当占位。
 */
internal data class ShelfEntry(
    val key: String,
    val title: String,
    val subtitle: String,
    val onOpen: () -> Unit,
    val coverPath: String? = null,
    val coverUrl: String? = null,
    val coverUri: String? = null,
    val placeholder: ImageVector = Icons.AutoMirrored.Filled.QueueMusic,
    val placeholderTint: Color? = null,
    val placeholderBackground: Color? = null,
)

/**
 * 3D 唱片架：把歌单横向摆成一条斜插在空间里的架子。
 *
 * 做法和播放页的 3D 封面同源——都是「透视 + 分层」，只是这里每张卡片的转角
 * 由它在列表里的位置决定：正中间是正面，往两边依次斜过去、缩小、压暗、沉下去，
 * 松手吸附到最近的一格。翻到底时手指停下来，画面正好落在某张封面上，
 * 不会卡在两张之间那种半张脸的状态。
 */
@Composable
internal fun PlaylistShelf(
    entries: List<ShelfEntry>,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val state = rememberLazyListState()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val screenWidthPx = constraints.maxWidth.toFloat()
        // 卡片宽度按屏宽取：手机上留出两侧各一张半的脸，视线自然落在中间那张
        val cardSizePx = min(screenWidthPx * 0.56f, with(density) { 300.dp.toPx() })
        val sidePx = ((screenWidthPx - cardSizePx) / 2f).coerceAtLeast(0f)

        // 正中间是哪一张：吸附之后就是 firstVisible 附近，用「离视口中心最近」算更准
        val centeredIndex by remember(state) {
            derivedStateOf {
                val info = state.layoutInfo
                val center = (info.viewportStartOffset + info.viewportEndOffset) / 2f
                info.visibleItemsInfo
                    .minByOrNull { abs(it.offset + it.size / 2f - center) }
                    ?.index
                    ?: 0
            }
        }

        Column(modifier = Modifier.fillMaxSize()) {
            LazyRow(
                state = state,
                // 松手吸附：唱片架的「啪」一下归位，是这套交互的手感来源
                flingBehavior = rememberSnapFlingBehavior(state),
                contentPadding = PaddingValues(
                    start = with(density) { sidePx.toDp() },
                    end = with(density) { sidePx.toDp() },
                    top = contentPadding.calculateTopPadding(),
                    bottom = 0.dp,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(entries, key = { _, entry -> entry.key }) { index, entry ->
                    Box(
                        modifier = Modifier
                            .width(with(density) { cardSizePx.toDp() })
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        ShelfCard(
                            entry = entry,
                            state = state,
                            index = index,
                            cardSizePx = cardSizePx,
                            centered = index == centeredIndex,
                            // 点侧边的唱片先把它转到正中（像从架子上抽出来看一眼），
                            // 点正中的那张才真的进去——不然滑动过程中很容易误开
                            onTap = {
                                if (index == centeredIndex) {
                                    entry.onOpen()
                                } else {
                                    scope.launch { state.animateScrollToItem(index) }
                                }
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // 中间那张的名字：跟着吸附换，换的时候淡一下，眼睛知道「换了一张」
            val current = entries.getOrNull(centeredIndex)
            AnimatedContent(
                targetState = current,
                transitionSpec = {
                    fadeIn(tween(Motion.SWAP)) togetherWith fadeOut(tween(Motion.EXIT))
                },
                label = "shelfLabel",
                modifier = Modifier.fillMaxWidth(),
            ) { entry ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = entry?.title.orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 48.dp),
                    )
                    Text(
                        text = entry?.subtitle.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = "左右滑动翻唱片 · 点中间的打开",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            )
            Spacer(Modifier.height(contentPadding.calculateBottomPadding() - 8.dp))
        }
    }
}

@Composable
private fun ShelfCard(
    entry: ShelfEntry,
    state: LazyListState,
    index: Int,
    cardSizePx: Float,
    centered: Boolean,
    onTap: () -> Unit,
) {
    val density = LocalDensity.current
    Box(
        modifier = Modifier
            .graphicsLayer {
                // 关键：只在绘制阶段读列表位置，滚动时不做重组，一屏十几张也不掉帧
                val info = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                if (info != null) {
                    val center = (state.layoutInfo.viewportStartOffset + state.layoutInfo.viewportEndOffset) / 2f
                    val distance = (info.offset + info.size / 2f - center) / cardSizePx
                    val clamped = distance.coerceIn(-2.4f, 2.4f)
                    // 往两侧斜过去：正对观众的那张是 0°，隔一张就到 38° 左右，像从架子上抽出来
                    rotationY = -clamped * 38f
                    val scale = (1f - 0.13f * abs(clamped)).coerceIn(0.62f, 1f)
                    scaleX = scale
                    scaleY = scale
                    translationY = abs(clamped) * 16.dp.toPx()
                    alpha = (1f - 0.42f * abs(clamped)).coerceIn(0.18f, 1f)
                    // 相机贴近一点，斜过去的边缘才有厚度，不然只是「压扁」
                    cameraDistance = 26.dp.toPx()
                }
            }
            .pressScale(0.97f)
            .clickable(onClick = onTap),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .aspectRatio(1f)
                .clip(RoundedCornerShape(Layout.ArtRadius))
                .background(
                    entry.placeholderBackground ?: MaterialTheme.colorScheme.surfaceVariant,
                )
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(Layout.ArtRadius),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = entry.placeholder,
                contentDescription = null,
                modifier = Modifier.width(with(density) { (cardSizePx * 0.22f).toDp() }),
                tint = entry.placeholderTint ?: MaterialTheme.colorScheme.secondary,
            )
            val context = LocalContext.current
            val custom = entry.coverPath?.let { java.io.File(it) }?.takeIf { it.isFile }?.let { Uri.fromFile(it) }

            val model = rememberUriModel(custom)
                ?: rememberCoverModel(entry.coverUrl)
                ?: rememberUriModel(entry.coverUri?.let { Uri.parse(it) })
            if (model != null) {
                val request = remember(model) {
                    ImageRequest.Builder(context).data(model).crossfade(220).build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
                // 内侧压一道很淡的暗边：斜过来的时候像唱片的塑料壳，不是一张贴纸
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            androidx.compose.ui.graphics.Brush.linearGradient(
                                0f to Color.Black.copy(alpha = 0.16f),
                                0.35f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.10f),
                            ),
                        ),
                )
            }
            // 正中间那张盖一道很细的主题色边：不用额外指示器，也知道现在停在哪张
            if (centered) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .border(
                            width = 1.5.dp,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.32f),
                            shape = RoundedCornerShape(Layout.ArtRadius),
                        ),
                )
            }
        }
    }
}

