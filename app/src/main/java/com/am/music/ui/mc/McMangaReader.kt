package com.am.music.ui.mc

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.ImageLoader
import coil.compose.AsyncImagePainter
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import coil.request.ImageRequest
import com.am.music.data.mc.McBook
import com.am.music.data.mc.McChapterContent
import com.am.music.data.mc.McPage
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.pressScale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

/**
 * 漫画阅读器：横向翻页 + 双指缩放 / 双击放大 + 点按显隐控件。
 * 背景纯黑沉浸，页码与上下话入口压在渐变遮罩上；章节结束时可直接翻下一话。
 */
@Composable
fun McMangaReader(
    book: McBook,
    content: McChapterContent,
    chapterIndex: Int,
    initialProgress: Float,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    onPrev: (() -> Unit)?,
    onNext: (() -> Unit)?,
    onProgress: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pages = remember(content) { content.pages.sortedBy { it.index } }
    val chapterTitle = content.chapter?.title?.takeIf { it.isNotBlank() }
        ?: book.chapters.getOrNull(chapterIndex)?.title
        ?: "第 ${chapterIndex + 1} 话"
    if (pages.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "本话暂无图片",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.72f),
                )
                Spacer(Modifier.size(12.dp))
                MangaChip(
                    text = "返回",
                    enabled = true,
                    selected = true,
                    onClick = onBack,
                )
            }
        }
        return
    }

    val startPage = ((pages.size - 1) * initialProgress.coerceIn(0f, 1f)).roundToInt()
        .coerceIn(0, pages.lastIndex)
    val pagerState = rememberPagerState(initialPage = startPage, pageCount = { pages.size })
    var chromeVisible by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    val progressCallback by rememberUpdatedState(onProgress)

    LaunchedEffect(pagerState, pages.size) {
        snapshotFlow {
            if (pages.size <= 1) 1f else {
                (pagerState.currentPage.toFloat() / (pages.size - 1).toFloat()).coerceIn(0f, 1f)
            }
        }.collectLatest { value ->
            delay(220)
            progressCallback(value)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            beyondViewportPageCount = 1,
            userScrollEnabled = !zoomed,
        ) { pageIndex ->
            ZoomablePage(
                page = pages[pageIndex],
                imageLoader = imageLoader,
                onTap = { chromeVisible = !chromeVisible },
                onZoomChanged = { isZoomed ->
                    if (pageIndex == pagerState.currentPage) zoomed = isZoomed
                },
            )
        }

        // 顶部栏（半透明黑色材质）
        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .zIndex(1f),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.78f),
                                Color.Black.copy(alpha = 0.42f),
                                Color.Transparent,
                            ),
                        ),
                    )
                    .padding(top = statusBarTopPadding(), bottom = 18.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 16.dp, top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MotionIconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = Color.White,
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 4.dp),
                    ) {
                        Text(
                            text = book.title.ifBlank { chapterTitle },
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-0.1).sp,
                            ),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = chapterTitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                }
            }
        }

        // 底部栏：上一话 / 页码 / 下一话
        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .zIndex(1f),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.5f),
                                Color.Black.copy(alpha = 0.82f),
                            ),
                        ),
                    )
                    .navigationBarsPadding()
                    .padding(top = 22.dp, bottom = 12.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MangaChip(
                        text = "上一话",
                        enabled = onPrev != null,
                        onClick = onPrev,
                    )
                    Spacer(Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.14f))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = "${pagerState.currentPage + 1} / ${pages.size}",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.2.sp,
                            ),
                            color = Color.White,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    MangaChip(
                        text = "下一话",
                        enabled = onNext != null,
                        selected = true,
                        onClick = onNext,
                    )
                }
            }
        }
    }
}

@Composable
private fun MangaChip(
    text: String,
    enabled: Boolean,
    onClick: (() -> Unit)?,
    selected: Boolean = false,
) {
    val bg = when {
        !enabled -> Color.White.copy(alpha = 0.08f)
        selected -> Color.White
        else -> Color.White.copy(alpha = 0.16f)
    }
    val fg = when {
        !enabled -> Color.White.copy(alpha = 0.34f)
        selected -> Color.Black
        else -> Color.White
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .then(
                if (enabled && onClick != null) {
                    Modifier
                        .pressScale(0.94f)
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                letterSpacing = 0.1.sp,
            ),
            color = fg,
            maxLines = 1,
        )
    }
}

/** 单页漫画：支持双击放大 / 还原，放大后双指缩放与拖动并限制在图内。 */
@Composable
private fun ZoomablePage(
    page: McPage,
    imageLoader: ImageLoader,
    onTap: () -> Unit,
    onZoomChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var scale by remember(page.url) { mutableFloatStateOf(1f) }
    var offset by remember(page.url) { mutableStateOf(Offset.Zero) }
    val zoomCallback by rememberUpdatedState(onZoomChanged)

    LaunchedEffect(scale) {
        zoomCallback(scale > 1.01f)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val maxW = constraints.maxWidth.toFloat()
        val maxH = constraints.maxHeight.toFloat()
        val request = remember(page.url, page.referer) {
            ImageRequest.Builder(context)
                .data(page.url)
                .apply {
                    if (page.referer.isNotBlank()) addHeader("Referer", page.referer)
                    addHeader("User-Agent", "Mozilla/5.0 (Linux; Android 14) Nova/1.0")
                }
                .build()
        }
        val transformModifier = if (scale > 1.01f) {
            Modifier.pointerInput(page.url) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val next = (scale * zoom).coerceIn(1f, 4f)
                    scale = next
                    if (next <= 1.01f) {
                        offset = Offset.Zero
                    } else {
                        val maxX = maxW * (next - 1f) / 2f
                        val maxY = maxH * (next - 1f) / 2f
                        offset = Offset(
                            (offset.x + pan.x).coerceIn(-maxX, maxX),
                            (offset.y + pan.y).coerceIn(-maxY, maxY),
                        )
                    }
                }
            }
        } else {
            Modifier
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(page.url) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = {
                            if (scale > 1.01f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2f
                                offset = Offset.Zero
                            }
                        },
                    )
                }
                .then(transformModifier),
            contentAlignment = Alignment.Center,
        ) {
            SubcomposeAsyncImage(
                model = request,
                imageLoader = imageLoader,
                contentDescription = "漫画第 ${page.index + 1} 页",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            ) {
                when (painter.state) {
                    is AsyncImagePainter.State.Loading -> CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                        color = Color.White.copy(alpha = 0.6f),
                    )
                    is AsyncImagePainter.State.Error -> Text(
                        text = "图片加载失败，点按翻页",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.6f),
                    )
                    else -> SubcomposeAsyncImageContent()
                }
            }
        }
    }
}
