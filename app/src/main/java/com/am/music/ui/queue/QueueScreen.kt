package com.am.music.ui.queue

import android.os.Build
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.am.music.AppContainer
import com.am.music.data.model.Song
import com.am.music.playback.PlayMode
import com.am.music.playback.PlaybackState
import com.am.music.ui.components.AlbumArt
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.DragReorderState
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.dragToReorder
import com.am.music.ui.components.keyedRows
import com.am.music.ui.components.rememberDragReorderState
import com.am.music.ui.components.rememberUriModel
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.player.AmCoverFlowBackdrop
import com.am.music.ui.player.AmQueueGlyph
import com.am.music.ui.player.AmRoundButton
import com.am.music.ui.player.AmSpeakerGlyph
import com.am.music.ui.player.AmTapBox
import com.am.music.ui.player.rememberCoverFlowPalette
import kotlinx.coroutines.delay

/** 队列行的固定高度：对齐 AM++ 播放队列的 56dp，也是拖动排序换算格子的基准。 */
private val ROW_HEIGHT = 56.dp
private val COVER_SIZE = 46.dp
private val PAGE_INSET = 24.dp

/** 一行「接下来播放」：rowKey 用于重复曲目区分，index 是它在真实播放队列里的绝对下标。 */
private data class QueueEntry(
    val rowKey: String,
    val song: Song,
    val index: Int,
)

private val HeadingColor = Color.White.copy(alpha = 0.92f)
private val SubColor = Color.White.copy(alpha = 0.55f)
private val RowEasing = androidx.compose.animation.core.CubicBezierEasing(0.34f, 0.52f, 0.07f, 1f)

/**
 * 播放列表页：沿用 AM-plus-plus 播放队列的版式与交互思路（独立实现）。
 *
 * - 整页用当前曲目的封面取色流光做底，叠暗角保证白字可读；
 * - 顶部固定「正在播放」当前曲目，下面一排四个玻璃胶囊切换播放模式；
 * - 「继续播放」列表 56dp 行高、46dp 小封面、右侧拖拽手柄，长按可拖动排序；
 * - 当前曲目固定在顶部，不再需要「回到正在播」；移出歌曲仍保留 4 秒撤销。
 */
@Composable
fun QueueScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: QueueViewModel = viewModel { QueueViewModel(container) },
) {
    val state by viewModel.playbackState.collectAsStateWithLifecycle()
    val queue = state.queue
    val currentSong = state.currentSong ?: queue.getOrNull(state.currentIndex)
    val upcoming = remember(queue, state.currentIndex) {
        val keyed = queue.keyedRows { it.key }
        keyed.mapIndexedNotNull { index, (rowKey, song) ->
            if (index == state.currentIndex) null else QueueEntry(rowKey, song, index)
        }
    }
    val upcomingState = rememberUpdatedState(upcoming)
    val queueState = rememberUpdatedState(queue)

    var showClearDialog by remember { mutableStateOf(false) }
    var undoItem by remember { mutableStateOf<RemovedSong?>(null) }
    LaunchedEffect(undoItem) {
        if (undoItem != null) {
            delay(4_000L)
            undoItem = null
        }
    }

    val listState = rememberLazyListState()
    // 拖拽的下标是「继续播放」列表里的位置，提交前换回真实队列下标（当前曲目可能夹在中间）
    val dragState = rememberDragReorderState(
        listState = listState,
        itemCount = { upcomingState.value.size },
        onMove = { from, to ->
            val list = upcomingState.value
            val source = list.getOrNull(from) ?: return@rememberDragReorderState
            val target = list.getOrNull(to) ?: return@rememberDragReorderState
            viewModel.move(source.index, target.index)
        },
        onFinished = { viewModel.commitOrder() },
        rowHeight = ROW_HEIGHT,
    )

    Box(modifier = modifier.fillMaxSize()) {
        QueueBackdrop(song = currentSong, isPlaying = state.isPlaying)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = statusBarTopPadding())
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 540.dp)
                    .fillMaxWidth(),
            ) {
                QueueTopBar(
                    canClear = queue.isNotEmpty(),
                    onBack = onBack,
                    onClear = { showClearDialog = true },
                )

                if (queue.isEmpty() || currentSong == null) {
                    QueueEmptyState()
                } else {
                    QueueCurrentSection(
                        song = currentSong,
                        state = state,
                        onOpenPlayer = onOpenPlayer,
                    )
                    QueueModeRow(
                        playMode = state.playMode,
                        onSelectMode = { mode ->
                            viewModel.setPlayMode(mode)
                        },
                    )
                    QueueListHeading(
                        upcomingCount = upcoming.size,
                        currentNumber = (state.currentIndex + 1).coerceAtLeast(0),
                        totalCount = queue.size,
                    )
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        if (upcoming.isEmpty()) {
                            Text(
                                text = "已经放到最后一首了",
                                color = SubColor,
                                fontSize = 14.sp,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 36.dp),
                            )
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .queueViewportFade(),
                                contentPadding = PaddingValues(
                                    start = PAGE_INSET - 5.dp,
                                    end = PAGE_INSET - 5.dp,
                                    bottom = 104.dp,
                                ),
                            ) {
                                itemsIndexed(
                                    items = upcoming,
                                    key = { _, item -> item.rowKey },
                                ) { position, entry ->
                                    val rowKey = entry.rowKey
                                    val isDragging = dragState.dragging(rowKey)
                                    // 拖动期间不做交换补间：其它行瞬间让位，被拎那行贴着手指走
                                    val dragY = if (isDragging) dragState.offsetFor(rowKey) else dragState.shiftFor(position)
                                    QueueSongRow(
                                        song = entry.song,
                                        rowKey = rowKey,
                                        index = position,
                                        isDragging = isDragging,
                                        onPlay = { viewModel.playAt(entry.index) },
                                        onRemove = {
                                            undoItem = RemovedSong(
                                                song = entry.song,
                                                index = entry.index,
                                                prevKey = queue.getOrNull(entry.index - 1)?.key,
                                            )
                                            viewModel.removeAt(entry.index)
                                        },
                                        dragState = dragState,
                                        modifier = Modifier
                                            .animateItem(
                                                placementSpec = tween(320, easing = RowEasing),
                                                fadeInSpec = tween(260),
                                                fadeOutSpec = tween(180),
                                            )
                                            .zIndex(if (isDragging) 2f else 0f)
                                            .graphicsLayer {
                                                translationY = dragY
                                                if (isDragging) {
                                                    val s = 1.02f
                                                    scaleX = s
                                                    scaleY = s
                                                }
                                            },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 移出歌曲后的撤销条：4 秒内点撤销按原位塞回
        val removed = undoItem
        if (removed != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 22.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF26272C).copy(alpha = 0.96f))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape)
                    .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "已移出「${removed.song.title}」",
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 8.dp),
                )
                Text(
                    text = "撤销",
                    color = Color(0xFF9EC5FF),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            val now = queueState.value
                            val prevAt = removed.prevKey
                                ?.let { key -> now.indexOfFirst { it.key == key }.takeIf { it >= 0 } }
                            viewModel.insert(prevAt?.plus(1) ?: 0, removed.song)
                            undoItem = null
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }

    if (showClearDialog) {
        AmAlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("清空播放队列") },
            text = { Text("会停止播放并清空队列。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clear()
                        showClearDialog = false
                    }
                ) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun QueueTopBar(
    canClear: Boolean,
    onBack: () -> Unit,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AmRoundButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = "播放列表",
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.weight(1f))
        if (canClear) {
            Text(
                text = "清空",
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 14.sp,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onClear)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        } else {
            Spacer(Modifier.width(14.dp))
        }
    }
}

@Composable
private fun QueueEmptyState() {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AmQueueGlyph(
            modifier = Modifier.size(54.dp),
            tint = Color.White.copy(alpha = 0.26f),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "播放列表还是空的",
            color = Color.White.copy(alpha = 0.82f),
            fontSize = 16.sp,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "去放几首歌再回来看看",
            color = Color.White.copy(alpha = 0.48f),
            fontSize = 13.sp,
        )
    }
}

/** 顶部固定的「正在播放」：小封面、歌名歌手、细进度条与声波标记，点一下回播放页。 */
@Composable
private fun QueueCurrentSection(
    song: Song,
    state: PlaybackState,
    onOpenPlayer: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PAGE_INSET),
    ) {
        Text(
            text = "正在播放",
            color = SubColor,
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.09f))
                .clickable(onClick = onOpenPlayer)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlbumArt(
                uri = song.artworkUri,
                size = COVER_SIZE,
                shape = RoundedCornerShape(5.dp),
                songKey = song.key,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = song.artist,
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(5.dp))
                val fraction = if (state.durationMs > 0) {
                    (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
                } else 0f
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.18f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .height(2.dp)
                            .background(Color.White.copy(alpha = 0.88f)),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            AmSpeakerGlyph(
                withWaves = state.isPlaying,
                modifier = Modifier.size(22.dp),
                tint = Color.White.copy(alpha = 0.78f),
            )
        }
    }
}

/** 四个玻璃胶囊：随机 / 列表循环 / 单曲循环 / 顺序播放，对齐 AM++ 队列页顶部模式按钮那一排。 */
@Composable
private fun QueueModeRow(
    playMode: PlayMode,
    onSelectMode: (PlayMode) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PAGE_INSET)
            .padding(top = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        fun choose(mode: PlayMode): PlayMode {
            val current = mode == playMode
            // 再点一次已选中的模式回到列表循环（随机/单曲/顺序都可以直接取消）
            return if (current && mode != PlayMode.LIST_LOOP) PlayMode.LIST_LOOP else mode
        }
        QueueModePill(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.Shuffle,
            label = "随机播放",
            selected = playMode == PlayMode.SHUFFLE,
            onClick = { onSelectMode(choose(PlayMode.SHUFFLE)) },
        )
        QueueModePill(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.Repeat,
            label = "列表循环",
            selected = playMode == PlayMode.LIST_LOOP,
            onClick = { onSelectMode(PlayMode.LIST_LOOP) },
        )
        QueueModePill(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.RepeatOne,
            label = "单曲循环",
            selected = playMode == PlayMode.SINGLE_LOOP,
            onClick = { onSelectMode(choose(PlayMode.SINGLE_LOOP)) },
        )
        QueueModePill(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.FormatListNumbered,
            label = "顺序播放",
            selected = playMode == PlayMode.SEQUENTIAL,
            onClick = { onSelectMode(choose(PlayMode.SEQUENTIAL)) },
        )
    }
}

@Composable
private fun QueueModePill(
    modifier: Modifier,
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    AmTapBox(
        onClick = onClick,
        haptic = true,
        modifier = modifier
            .height(36.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = if (selected) 0.44f else 0.10f))
            .semantics {
                contentDescription = label
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = if (selected) 1f else 0.82f),
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun QueueListHeading(
    upcomingCount: Int,
    currentNumber: Int,
    totalCount: Int,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PAGE_INSET)
            .padding(top = 18.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "继续播放",
                color = HeadingColor,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (upcomingCount > 0) "来自播放列表 · 接下来 $upcomingCount 首" else "来自播放列表",
                color = SubColor,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = "$currentNumber / $totalCount",
            color = SubColor,
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun QueueSongRow(
    song: Song,
    rowKey: String,
    index: Int,
    isDragging: Boolean,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
    dragState: DragReorderState,
    modifier: Modifier = Modifier,
) {
    val playHandler by rememberUpdatedState(onPlay)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .clip(RoundedCornerShape(6.dp))
            .background(if (isDragging) Color.White.copy(alpha = 0.14f) else Color.Transparent)
            .dragToReorder(dragState, rowKey, index)
            .pointerInput(rowKey) {
                detectTapGestures(onTap = { playHandler() })
            }
            .padding(horizontal = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AlbumArt(
            uri = song.artworkUri,
            size = COVER_SIZE,
            shape = RoundedCornerShape(5.dp),
            songKey = song.key,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = HeadingColor,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = song.artist,
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 13.sp,
                lineHeight = 17.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        MotionIconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "从队列移除",
                tint = Color.White.copy(alpha = 0.42f),
                modifier = Modifier.size(15.dp),
            )
        }
        Box(
            modifier = Modifier.size(28.dp, 46.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Icon(
                imageVector = Icons.Default.DragHandle,
                contentDescription = "拖动排序",
                tint = Color.White.copy(alpha = if (isDragging) 0.75f else 0.3f),
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** 列表上下淡出，对齐 AM++ 队列在标题栏与底部软化的处理。 */
private fun Modifier.queueViewportFade(): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                0.055f to Color.Black,
                0.94f to Color.Black,
                1f to Color.Transparent,
            ),
            blendMode = BlendMode.DstIn,
        )
    }

/** 队列页背景：Android 13+ 用当前曲目取色的流光色场，旧系统退回封面重虚化 + 暗角。 */
@Composable
private fun QueueBackdrop(song: Song?, isPlaying: Boolean) {
    val context = LocalContext.current
    val model = rememberUriModel(song?.artworkUri)
    val palette = rememberCoverFlowPalette(model)
    val blurSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val flowAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && palette != null
    val fallback = Brush.verticalGradient(listOf(Color(0xFF3A3B40), Color(0xFF1F2024)))
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF242529))) {
        if (flowAvailable) {
            Box(Modifier.fillMaxSize().background(fallback))
            AmCoverFlowBackdrop(
                palette = palette!!,
                isPlaying = isPlaying,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (model != null) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(model).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = ColorFilter.colorMatrix(
                    ColorMatrix().apply {
                        setToSaturation(1.3f)
                        timesAssign(ColorMatrix().apply { setToScale(0.72f, 0.72f, 0.72f, 1f) })
                    },
                ),
                modifier = if (blurSupported) {
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = 1.26f
                            scaleY = 1.26f
                        }
                        .blur(46.dp)
                } else {
                    Modifier.fillMaxSize()
                },
            )
        } else {
            Box(Modifier.fillMaxSize().background(fallback))
        }
        val scrim = if (flowAvailable) {
            listOf(
                0f to Color.Black.copy(alpha = 0.18f),
                0.30f to Color.Black.copy(alpha = 0.24f),
                0.72f to Color.Black.copy(alpha = 0.34f),
                1f to Color.Black.copy(alpha = 0.52f),
            )
        } else if (blurSupported) {
            listOf(
                0f to Color.Black.copy(alpha = 0.42f),
                0.30f to Color.Black.copy(alpha = 0.34f),
                0.72f to Color.Black.copy(alpha = 0.42f),
                1f to Color.Black.copy(alpha = 0.58f),
            )
        } else {
            listOf(
                0f to Color.Black.copy(alpha = 0.78f),
                0.30f to Color.Black.copy(alpha = 0.82f),
                1f to Color.Black.copy(alpha = 0.88f),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(colorStops = scrim.toTypedArray())),
        )
    }
}

/** 撤销删除需要记住「哪首、原来在第几」。对象身份变了 LaunchedEffect 会重新计时。 */
private class RemovedSong(
    val song: Song,
    val index: Int,
    val prevKey: String?,
)


