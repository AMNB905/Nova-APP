package com.am.music.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/** 行高的默认值：拖动排序靠它换算「挪了几格」。 */
val DRAG_ROW_HEIGHT = 68.dp

/** 手指进到这个距离以内，就开始自动滚屏。 */
private val DRAG_EDGE = 96.dp

/** 自动滚屏每帧走多远：约 4 行/秒，快但不飘。 */
private val AUTO_SCROLL_STEP = 11.dp

/**
 * 长按拎起一行的拖拽排序现场。
 *
 * 播放队列和歌单详情本来各写一套：队列是长按整行拎起来、跟着手指走、
 * 越半行换一格、到边缘自己滚，歌单那边是拖右边的小把手、换格还是库里的默认动画。
 * 同一个动作两种手感，用户一眼就看出来。这里把「拎起来」的那套收成一份，
 * 两处共用：以后调手感只改这里，不会再跑偏。
 *
 * **拖动期间列表顺序一点不动**。早期做法是「越半行就真换一格」，于是那一格要跟着
 * 列表重排走一遍动画，动画还没落位时被拎的行就已经跳到新格子，看上去就是「卡片被
 * 交换动画拽走、不跟手」。现在的做法是：
 *
 * - 被拎那行原地不动，位移就是手指走的那一段（[offsetFor]），不掺任何列表动画；
 * - 起点到落点之间的行整体让开一行（[shiftFor]），瞬间让位，不做交换动画；
 * - 松手才把「从第几格挪到第几格」一次性交给 [onMove]，再由 [onFinished] 落库。
 *
 * 副作用是列表在拖动期间根本不需要重组顺序，也就不存在「一格位置追着动画跑」。
 */
class DragReorderState internal constructor(
    private val listState: LazyListState,
    rowHeightPx: Float,
    private val edgePx: Float,
    private val scrollStepPx: Float,
    private val haptics: HapticFeedback,
    private val itemCount: () -> Int,
    private val onMove: (from: Int, to: Int) -> Unit,
    private val onFinished: () -> Unit,
    private val itemIndexOffset: () -> Int = { 0 },
    private val isRowKey: (String) -> Boolean = { true },
) {
    /**
     * 一行的实际高度。默认值只是个起点，真值由行自己量出来
     * （[updateRowHeight]）：差 2dp 看着无所谓，连挪十行就会让卡片和手指错开半格。
     */
    private var rowHeightPx by mutableFloatStateOf(rowHeightPx)

    /** 行量到自己的高度后回填，让「挪一格」= 一行，不多不少。 */
    internal fun updateRowHeight(px: Float) {
        if (px > 0f && px != rowHeightPx) rowHeightPx = px
    }
    /** 正在被拎着的那一行的 key（同一个列表里同曲重复时带后缀，别用 song.key）。 */
    var draggingKey by mutableStateOf<String?>(null)
        private set

    /** 拎起来时它在第几格；拖动期间这个下标不变。 */
    private var startIndex by mutableIntStateOf(-1)

    /** 手指相对按下点走过的像素（不含自动滚屏）。空中的卡片只听这一段。 */
    private var dragOffset by mutableFloatStateOf(0f)

    /**
     * 拖动期间列表被自动滚屏推走的总距离（px，向列表末尾为正）。
     *
     * 卡片是画在列表外面的，列表怎么滚它都不动——但「手指压在内容上的第几行」
     * 会跟着滚动往下走，落点必须把这一段算进去，否则拖到边缘只会一直原地换格。
     */
    private var scrolledPx by mutableFloatStateOf(0f)

    /** 松手会落在第几格。 */
    private var targetIndex by mutableIntStateOf(-1)

    /** 拖到列表上下边缘时自动滚屏的方向：-1 往上、1 往下、0 不滚。 */
    var autoScrollDir by mutableIntStateOf(0)
        private set

    val isDragging: Boolean get() = draggingKey != null

    fun dragging(key: String): Boolean = draggingKey == key

    /** 被拎那行要叠的位移：纯手指位移，别的行是 0。 */
    fun offsetFor(key: String): Float = if (draggingKey == key) dragOffset else 0f

    /** 拎起来那一刻它在视口里的顶部（px），用来把空中的卡片接到手指上。 */
    private var startTopPx = 0f

    /**
     * 被拎那行此刻应该出现在视口里的顶部。
     *
     * 拖动层直接按这个值画卡片，不经过 LazyColumn 排版：列表怎么滚、别的行怎么让位，
     * 都动不到它——上一版就是因为卡片还挂在列表格子里，格子的位置一变（哪怕没有动画）
     * 看起来就是「卡片上下跳一下」。
     */
    val overlayTopPx: Float get() = startTopPx + dragOffset

    /**
     * 其它行给被拎那行让出的空位：起点到落点之间的整段各让一行，
     * 其余的 0。瞬间生效，不做插值动画。
     */
    fun shiftFor(index: Int): Float {
        if (draggingKey == null || index == startIndex) return 0f
        return when {
            targetIndex > startIndex && index in (startIndex + 1)..targetIndex -> -rowHeightPx
            targetIndex < startIndex && index in targetIndex until startIndex -> rowHeightPx
            else -> 0f
        }
    }

    internal fun start(key: String, index: Int) {
        draggingKey = key
        startIndex = index
        targetIndex = index
        dragOffset = 0f
        scrolledPx = 0f
        autoScrollDir = 0
        // 记下它此刻在视口里的真实顶部：空中的卡片从这里起步，之后只听手指的
        startTopPx = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.key == key }?.offset?.toFloat() ?: 0f
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    /**
     * 容器级手势用：按住的位置落在哪一行，就从哪一行拎起来。
     *
     * 手势节点挂在 LazyColumn 自己身上（不会因为某一行被滚出视口而销毁），
     * 所以按下点要自己换算成行——按可见行的 [offset, offset+size) 命中，
     * 落在列表内边距/空白处就什么都不做。
     */
    internal fun startAt(yPx: Float): Boolean {
        val item = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { yPx >= it.offset && yPx < it.offset + it.size }
            ?: return false
        val key = item.key as? String ?: return false
        if (!isRowKey(key)) return false
        val rowIndex = item.index - itemIndexOffset()
        if (rowIndex !in 0 until itemCount()) return false
        start(key, rowIndex)
        return true
    }

    internal fun drag(deltaY: Float) {
        if (startIndex < 0) return
        dragOffset += deltaY
        clampOffset()
        retarget()
        updateAutoScroll()
    }

    internal fun stop() {
        if (draggingKey == null) return
        val from = startIndex
        val to = targetIndex
        // 先把拖动现场收掉：位移归零和顺序变更在同一次重组里生效，落位才不会闪一下
        draggingKey = null
        startIndex = -1
        targetIndex = -1
        dragOffset = 0f
        scrolledPx = 0f
        autoScrollDir = 0
        if (from >= 0 && to >= 0 && from != to) onMove(from, to)
        // 松手才落库：一次提交，而不是每挪一格提交一次
        onFinished()
    }

    /** 不让卡片被拎出列表首尾之外（按「手指已跨过的内容距离」算）。 */
    private fun clampOffset() {
        val count = itemCount()
        if (startIndex < 0 || count <= 0) return
        val min = -startIndex.toFloat() * rowHeightPx
        val max = (count - 1 - startIndex).toFloat() * rowHeightPx
        val total = (dragOffset + scrolledPx).coerceIn(min, max)
        dragOffset = total - scrolledPx
    }

    /** 按「手指跨过的内容距离」换算落点：过一行就换一格，全程不改列表顺序。 */
    private fun retarget() {
        val count = itemCount()
        if (startIndex < 0 || count <= 0) return
        val steps = ((dragOffset + scrolledPx) / rowHeightPx).roundToInt()
        val next = (startIndex + steps).coerceIn(0, count - 1)
        if (next != targetIndex) {
            targetIndex = next
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    /**
     * 按空中卡片此刻在屏幕上的位置决定要不要滚屏。
     *
     * 这里刻意不看「被拎那行在不在可见区间」：自动滚屏把它推出视口之后，
     * 列表里已经找不到这一项了，旧写法会因此卡住方向或直接失效。
     */
    private fun updateAutoScroll() {
        if (draggingKey == null) {
            autoScrollDir = 0
            return
        }
        val viewportH = listState.layoutInfo.viewportSize.height
        if (viewportH <= 0) return
        val top = startTopPx + dragOffset
        val bottom = top + rowHeightPx
        autoScrollDir = when {
            top < edgePx -> -1
            bottom > viewportH - edgePx -> 1
            else -> 0
        }
    }

    /** 滚屏一帧：列表滚走的距离记到「内容位移」上，卡片仍钉在手指下。 */
    internal suspend fun scrollOneFrame() {
        if (autoScrollDir == 0) return
        val consumed = listState.scrollBy(scrollStepPx * autoScrollDir)
        if (consumed == 0f) {
            // 已经滚到头了，别再空转
            autoScrollDir = 0
            return
        }
        scrolledPx += consumed
        clampOffset()
        retarget()
    }
}

/**
 * 建一份拖拽排序现场。[itemCount] 是「当前列表长度」的实时读取。
 * [onMove] 松手时调一次，用 from/to 两个绝对下标表达「这一行挪到那一格」。
 */
@Composable
fun rememberDragReorderState(
    listState: LazyListState,
    itemCount: () -> Int,
    onMove: (from: Int, to: Int) -> Unit,
    onFinished: () -> Unit,
    rowHeight: Dp = DRAG_ROW_HEIGHT,
    itemIndexOffset: () -> Int = { 0 },
    isRowKey: (String) -> Boolean = { true },
): DragReorderState {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    // 排序一变，回调就是新的一份：手势节点不重启，但要一直拿到最新的那几个 lambda
    val countState = rememberUpdatedState(itemCount)
    val moveState = rememberUpdatedState(onMove)
    val finishState = rememberUpdatedState(onFinished)
    val indexOffsetState = rememberUpdatedState(itemIndexOffset)
    val rowKeyState = rememberUpdatedState(isRowKey)

    val state = remember(listState, rowHeight, density, haptics) {
        DragReorderState(
            listState = listState,
            rowHeightPx = with(density) { rowHeight.toPx() },
            edgePx = with(density) { DRAG_EDGE.toPx() },
            scrollStepPx = with(density) { AUTO_SCROLL_STEP.toPx() },
            haptics = haptics,
            itemCount = { countState.value() },
            onMove = { from, to -> moveState.value(from, to) },
            onFinished = { finishState.value() },
            itemIndexOffset = { indexOffsetState.value() },
            isRowKey = { key -> rowKeyState.value(key) },
        )
    }

    // 滚屏循环：手指停在边缘就不动，列表自己走
    LaunchedEffect(state.autoScrollDir, state.draggingKey) {
        if (state.draggingKey == null || state.autoScrollDir == 0) return@LaunchedEffect
        while (state.draggingKey != null) {
            if (state.autoScrollDir == 0) break
            state.scrollOneFrame()
            withFrameNanos { }
        }
    }

    return state
}

/**
 * 长按整行拎起来拖动。[index] 跟着行一起更新，手势节点不重启也能拿到新下标。
 *
 * 注意：手势挂在**行**上时，自动滚屏把这一行推出视口，LazyColumn 会回收它的组合，
 * pointerInput 节点跟着销毁 → 系统直接发 onDragCancel，表现就是「滚到边缘自动脱手」。
 * 会滚到边缘的列表请改用 [dragReorderContainer]。
 */
@Composable
fun Modifier.dragToReorder(
    state: DragReorderState,
    key: String,
    index: Int,
    enabled: Boolean = true,
): Modifier {
    val indexState = rememberUpdatedState(index)
    return if (!enabled) {
        this
    } else {
        this
            // 行高以量出来的为准：写死的 68dp 与真实行差 2dp，连拖十来行卡片就会和手指错开
            .onSizeChanged { state.updateRowHeight(it.height.toFloat()) }
            .pointerInput(key) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { state.start(key, indexState.value) },
                    onDrag = { change, amount ->
                        change.consume()
                        state.drag(amount.y)
                    },
                    onDragEnd = { state.stop() },
                    onDragCancel = { state.stop() },
                )
            }
    }
}

/**
 * 容器级拖拽排序手势：挂在承载列表的 LazyColumn（或它的外层 Box）上。
 *
 * 为什么不再挂在行上：自动滚屏会把被拎的那一行推出视口，LazyColumn 随即回收它的
 * 组合，挂在行上的 pointerInput 节点被销毁，系统按「手势被抢走」处理直接回调
 * onDragCancel —— 用户看到的就是「拖到上下边缘一滚就自动脱手」。挂在列表容器上，
 * 行怎么进怎么出都不影响这个节点，拖动只会在真正抬手时结束。
 *
 * 长按判定自己在 Initial 阶段做：长按之前一个事件都不消费（列表照常滚），
 * 超过长按时长且没滑动才接管，接管后所有位移都消费掉。
 */
@Composable
fun Modifier.dragReorderContainer(
    state: DragReorderState,
    enabled: Boolean = true,
): Modifier {
    val viewConfig = LocalViewConfiguration.current
    return if (!enabled) {
        this
    } else {
        this.pointerInput(state) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // null = 长按时间到；非 null = 提前抬手或滑动超出阈值（交给列表滚动）
                val aborted = withTimeoutOrNull(viewConfig.longPressTimeoutMillis) {
                    var result: Boolean? = null
                    while (result == null) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id }
                        result = when {
                            change == null -> true
                            !change.pressed -> true
                            (change.position - down.position).getDistance() > viewConfig.touchSlop -> true
                            else -> null
                        }
                    }
                    result
                }
                if (aborted != null) return@awaitEachGesture
                if (!state.startAt(down.position.y)) return@awaitEachGesture

                var lastY = down.position.y
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    val y = change.position.y
                    change.consume()
                    if (!change.pressed) break
                    if (y != lastY) {
                        state.drag(y - lastY)
                        lastY = y
                    }
                }
                state.stop()
            }
        }
    }
}

