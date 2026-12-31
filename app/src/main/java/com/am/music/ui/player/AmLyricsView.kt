package com.am.music.ui.player

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.am.music.data.model.LyricLine
import io.github.zennmn.lyrickt.DefaultLyricInkTheme
import io.github.zennmn.lyrickt.LyricSong
import io.github.zennmn.lyrickt.LyricToken
import io.github.zennmn.lyrickt.LyricTypography
import io.github.zennmn.lyrickt.LyricVoice
import io.github.zennmn.lyrickt.NativeLyricsView
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Apple Music 风格的独立歌词视图（移植自 AM-plus-plus 的 LyricKt 引擎）：
 * 双向距离模糊、CJK 长尾辉光、逐字扫光、对唱/和声、间奏点等都由 [NativeLyricsView] 自己完成。
 *
 * 只摆在播放页的歌词页里；进入播放页时的大封面页不经过这里。
 */
private const val TOP_INSET_FRACTION = 0.10f

/** 点击歌词跳转后，等播放器回到目标附近再确认；最多等这么久就按真实位置收尾。 */
private const val SEEK_CONFIRM_TIMEOUT_MS = 1_200L
private const val SEEK_CONFIRM_TOLERANCE_MS = 400L

@Composable
internal fun AmLyricsView(
    lines: List<LyricLine>,
    positionMs: Long,
    isPlaying: Boolean,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    onBackToCover: () -> Unit,
    /** 下拉时整页跟手的位移（像素，向下为正）。 */
    onPull: (Float) -> Unit,
    /** 松手：true = 够远，回封面；false = 弹回原位。 */
    onPullRelease: (Boolean) -> Unit,
    pullThresholdPx: Float,
    modifier: Modifier = Modifier,
    /** 逐帧读取的实时播放位置；提供后歌词高亮直接跟音频时钟走，不再依赖 500ms 状态刷新。 */
    livePosition: (() -> Long)? = null,
) {
    if (lines.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                text = "暂无歌词",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    val song = remember(lines, durationMs) { toLyricSong(lines, durationMs) }
    val prepared by produceState<NativeLyricsView.PreparedSong?>(initialValue = null, song) {
        value = withContext(Dispatchers.Default) { NativeLyricsView.prepareSong(song) }
    }

    val context = LocalContext.current
    var host by remember { mutableStateOf<NovaLyricsHost?>(null) }
    var pendingSeek by remember { mutableStateOf<Long?>(null) }
    val latestPosition by rememberUpdatedState(positionMs)
    val latestPlaying by rememberUpdatedState(isPlaying)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val heightPx = constraints.maxHeight
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                NovaLyricsHost(ctx).also { host = it }
            },
            onRelease = { view ->
                if (host === view) host = null
                view.disposeHost()
            },
            update = { view ->
                // 逐帧直接读实时播放位置（锚在采样时刻 + 按经过时间外推），
                // 不再让引擎用迟到的 500ms 状态样本慢慢追，避免歌词高亮慢半拍。
                view.playbackPositionReader = livePosition?.let { reader ->
                    { reader().coerceAtLeast(0L) }
                }
                view.pullThresholdPx = pullThresholdPx
                view.onBlankTap = onBackToCover
                view.onPull = onPull
                view.onPullRelease = onPullRelease
                view.onSeek = { target ->
                    pendingSeek = target
                    onSeek(target)
                }
                // 长按歌词不再触发任何对齐/校准操作，保持歌词行只有轻点跳转与拖动浏览。
                view.onLyricLongPress = null
                view.lyricOffsetMs = 0L
                view.wordLeadMs = 50L
                view.setLightweightMode(false)
                view.setDistanceBlur(true, 0)
                view.showAnnotations(false, false)
                if (heightPx > 0) {
                    view.setViewport(null, LyricLayoutTypography, (heightPx * TOP_INSET_FRACTION).roundToInt())
                }
                val document = prepared
                if (document != null && view.installedPrepared !== document) {
                    view.installPrepared(document, latestPosition, latestPlaying)
                } else if (document == null && view.installedPrepared != null) {
                    view.clearPrepared()
                }
            },
        )
    }

    // 正常跟随播放：位置/播放态每变一次就喂给引擎（与播放页 500ms 的状态刷新同频）
    LaunchedEffect(host, prepared, positionMs, isPlaying, pendingSeek) {
        val view = host ?: return@LaunchedEffect
        val document = prepared ?: return@LaunchedEffect
        if (pendingSeek != null) return@LaunchedEffect
        if (view.installedPrepared !== document) return@LaunchedEffect
        view.syncPlayback(positionMs, isPlaying)
    }

    // 点击某一句之后的预览确认：播放器位置回到目标附近就确认，等不到也按真实位置收尾
    LaunchedEffect(pendingSeek, host, prepared) {
        val target = pendingSeek ?: return@LaunchedEffect
        val view = host ?: return@LaunchedEffect
        val startedAt = SystemClock.uptimeMillis()
        while (pendingSeek == target) {
            delay(60)
            val pos = latestPosition
            if (abs(pos - target) <= SEEK_CONFIRM_TOLERANCE_MS ||
                SystemClock.uptimeMillis() - startedAt >= SEEK_CONFIRM_TIMEOUT_MS
            ) {
                view.confirmSeek(pos, latestPlaying, target)
                pendingSeek = null
                break
            }
        }
    }
}

/** 统一使用引擎默认字号/行距/边距，与 AM++ 手机端一致。 */
private val LyricLayoutTypography = LyricTypography()

/** 把 Nova 的 LRC 行（整句 / 逐字 / 合并分段）转换成引擎时间轴文档。 */
internal fun toLyricSong(lines: List<LyricLine>, durationMs: Long): LyricSong {
    val sorted = lines.filter { it.text.isNotBlank() || it.timeline.isNotEmpty() }.sortedBy { it.timeMs }
    if (sorted.isEmpty()) return LyricSong()
    var hasWordTiming = false
    val converted = sorted.mapIndexed { index, line ->
        val begin = line.timeMs.coerceAtLeast(0L)
        val nextBegin = sorted.getOrNull(index + 1)?.timeMs
        val end = when {
            nextBegin != null && nextBegin > begin -> nextBegin
            else -> {
                val lastEnd = durationMs.coerceAtLeast(begin + 1L)
                maxOf(begin + 1L, lastEnd)
            }
        }
        val timeline = line.timeline
        val tokens = if (timeline.isNotEmpty()) {
            hasWordTiming = true
            val built = ArrayList<LyricToken>(timeline.size)
            timeline.forEachIndexed { i, word ->
                val tokenBegin = word.timeMs.coerceIn(begin, end)
                val nextTime = timeline.getOrNull(i + 1)?.timeMs ?: end
                val tokenEnd = nextTime.coerceIn(tokenBegin, maxOf(begin, end))
                val raw = word.text
                val text = raw.trimEnd()
                val hadSpace = raw.isNotEmpty() && raw.last().isWhitespace()
                if (text.isEmpty()) {
                    // 纯空白词元折成前一个词的尾随空格，避免出现空词
                    if (built.isNotEmpty() && hadSpace) {
                        val last = built[built.lastIndex]
                        built[built.lastIndex] = last.copy(spaceAfter = true)
                    }
                    return@forEachIndexed
                }
                built.add(
                    LyricToken(
                        begin = tokenBegin,
                        end = tokenEnd,
                        text = text,
                        spaceAfter = hadSpace,
                    )
                )
            }
            built
        } else {
            emptyList()
        }
        io.github.zennmn.lyrickt.LyricLine(
            begin = begin,
            end = end,
            main = LyricVoice(text = line.text, tokens = tokens),
        )
    }
    val lastEnd = converted.lastOrNull()?.end ?: 0L
    return LyricSong(
        timing = if (hasWordTiming) "Word" else "Line",
        duration = maxOf(durationMs, lastEnd),
        lines = converted,
    )
}

/**
 * 在引擎视图外包一层：保留 Nova 原有的「轻点空白 / 下滑回封面」手感。
 * 歌词行、间奏点以及空白区域的拖动都交给 RecyclerView 自己滚动；只有轻点空白，
 * 或列表已在最顶时继续向下拖，才由这里接管去回封面。
 */
internal class NovaLyricsHost(context: Context) :
    NativeLyricsView(context, DefaultLyricInkTheme) {

    var acceptsInput: Boolean = true
    var installedPrepared: PreparedSong? = null
        private set
    var onBlankTap: (() -> Unit)? = null
    var onPull: ((Float) -> Unit)? = null
    var onPullRelease: ((Boolean) -> Unit)? = null
    var pullThresholdPx: Float = 0f

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val tapTimeout = ViewConfiguration.getTapTimeout().toLong()
    private var trackingBlank = false
    private var trackingRow = false
    private var pulling = false
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var moved = false
    private var pullOffset = 0f

    fun installPrepared(prepared: PreparedSong, positionMs: Long, playing: Boolean) {
        installedPrepared = prepared
        setPreparedSong(prepared, positionMs, playing)
    }

    fun clearPrepared() {
        installedPrepared = null
        setSong(null)
    }

    fun disposeHost() {
        acceptsInput = false
        resetGesture()
        onBlankTap = null
        onPull = null
        onPullRelease = null
        onSeek = null
        onLyricLongPress = null
        onUserScroll = null
        playbackPositionReader = null
        clearPrepared()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!acceptsInput) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetGesture()
                recordDown(event)
                trackingBlank = findChildViewUnder(event.x, event.y) == null
                trackingRow = !trackingBlank
                // 空白区域也先交给 RecyclerView：这样从空白处起手同样能拖动歌词列表。
                // 列表在顶部继续下拉 / 轻点空白则由后面的手势判断接管。
                super.dispatchTouchEvent(event)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (trackingBlank || trackingRow) {
                    val dx = abs(event.x - downX)
                    val dy = event.y - downY
                    if (dx > touchSlop || abs(dy) > touchSlop) moved = true
                    if (startPullIfAtTop(event)) return true
                }
                if (pulling) {
                    updatePull(event)
                    return true
                }
                return super.dispatchTouchEvent(event)
            }

            MotionEvent.ACTION_UP -> {
                if (pulling) {
                    finishPull(event)
                    return true
                }
                val blankTap = trackingBlank && isTap(event)
                val handled = super.dispatchTouchEvent(event)
                val tracked = trackingBlank || trackingRow
                resetGesture()
                if (blankTap) {
                    onPull?.invoke(0f)
                    onBlankTap?.invoke()
                    return true
                }
                return handled || tracked
            }

            MotionEvent.ACTION_CANCEL -> {
                if (pulling) onPullRelease?.invoke(false)
                resetGesture()
                return super.dispatchTouchEvent(event)
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun recordDown(event: MotionEvent) {
        downX = event.x
        downY = event.y
        downTime = event.eventTime
        moved = false
        pullOffset = 0f
    }

    private fun resetGesture() {
        trackingBlank = false
        trackingRow = false
        pulling = false
    }

    private fun isTap(event: MotionEvent): Boolean {
        val elapsed = event.eventTime - downTime
        val still = abs(event.x - downX) < touchSlop && abs(event.y - downY) < touchSlop
        return !moved && still && elapsed <= tapTimeout + 100L
    }

    private fun updatePull(event: MotionEvent) {
        pullOffset = (event.y - downY).coerceAtLeast(0f)
        onPull?.invoke(pullOffset)
    }

    /**
     * 歌词已经在最顶（没法再往上翻）时，继续向下拖就从列表手里接管，变成整页下拉回封面。
     * 列表还能滚动时不动它，保住浏览长歌词的手感（从歌词行或空白处起手都一样）。
     */
    private fun startPullIfAtTop(event: MotionEvent): Boolean {
        val dy = event.y - downY
        val dx = abs(event.x - downX)
        if (dy <= touchSlop || dy <= dx || canScrollVertically(-1)) return false
        // 告诉列表这根手指取消了：结束行按压/惯性，后面全由下拉手势接管
        val cancel = MotionEvent.obtain(event.downTime, event.eventTime, MotionEvent.ACTION_CANCEL, downX, downY, 0)
        try {
            super.dispatchTouchEvent(cancel)
        } finally {
            cancel.recycle()
        }
        trackingBlank = false
        trackingRow = false
        pulling = true
        moved = true
        pullOffset = dy
        parent?.requestDisallowInterceptTouchEvent(true)
        onPull?.invoke(pullOffset)
        return true
    }

    private fun finishPull(event: MotionEvent) {
        val currentOffset = (event.y - downY).coerceAtLeast(0f)
        resetGesture()
        if (pullThresholdPx > 0f && currentOffset > pullThresholdPx) {
            onPullRelease?.invoke(true)
        } else {
            onPullRelease?.invoke(false)
        }
    }
}