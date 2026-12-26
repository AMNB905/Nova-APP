package com.am.music.ui.player

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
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
    onAlignLine: (Int) -> Unit,
    onBackToCover: () -> Unit,
    /** 下拉时整页跟手的位移（像素，向下为正）。 */
    onPull: (Float) -> Unit,
    /** 松手：true = 够远，回封面；false = 弹回原位。 */
    onPullRelease: (Boolean) -> Unit,
    pullThresholdPx: Float,
    modifier: Modifier = Modifier,
    /** 校准中要盯住的那一行；null 表示正常跟着播放走。 */
    alignTargetIndex: Int? = null,
    /** 独立歌词页自带整屏背景，不再叠这层暗角；单独使用（如旧清屏页）时保持默认开启。 */
    drawScrim: Boolean = true,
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

    val aligning = alignTargetIndex != null
    val targetIndex = alignTargetIndex ?: -1
    val targetTime = lines.getOrNull(targetIndex)?.timeMs

    val song = remember(lines, durationMs) { toLyricSong(lines, durationMs) }
    val prepared by produceState<NativeLyricsView.PreparedSong?>(initialValue = null, song) {
        value = withContext(Dispatchers.Default) { NativeLyricsView.prepareSong(song) }
    }

    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var host by remember { mutableStateOf<NovaLyricsHost?>(null) }
    var pendingSeek by remember { mutableStateOf<Long?>(null) }
    val latestPosition by rememberUpdatedState(positionMs)
    val latestPlaying by rememberUpdatedState(isPlaying)
    // 校准期间固定在待打点的那一句上，结束后再交还真实播放位置
    var wasAligning by remember { mutableStateOf(false) }

    // 引擎文字固定为白色：浅色主题下也要把底压暗，保证白字始终读得清
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val scrim = if (darkTheme) {
        listOf(
            0f to Color.Black.copy(alpha = 0.08f),
            0.5f to Color.Black.copy(alpha = 0.18f),
            1f to Color.Black.copy(alpha = 0.36f),
        )
    } else {
        listOf(
            0f to Color.Black.copy(alpha = 0.66f),
            0.5f to Color.Black.copy(alpha = 0.78f),
            1f to Color.Black.copy(alpha = 0.88f),
        )
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        if (drawScrim) {
            // 歌词直接浮在播放页已有的封面虚化底上，只压一层暗角保证白字可读
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(colorStops = scrim.toTypedArray())),
            )
        }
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
                view.acceptsInput = !aligning
                // 逐帧直接读实时播放位置（锚在采样时刻 + 按经过时间外推），
                // 不再让引擎用迟到的 500ms 状态样本慢慢追，避免歌词高亮慢半拍。
                view.playbackPositionReader = if (aligning || livePosition == null) {
                    null
                } else {
                    { livePosition().coerceAtLeast(0L) }
                }
                view.pullThresholdPx = pullThresholdPx
                view.onBlankTap = if (aligning) null else onBackToCover
                view.onPull = if (aligning) null else onPull
                view.onPullRelease = if (aligning) null else onPullRelease
                view.onSeek = if (aligning) {
                    null
                } else { target ->
                    pendingSeek = target
                    onSeek(target)
                }
                view.onLyricLongPress = if (aligning) {
                    null
                } else { target ->
                    val index = lines.nearestIndexAt(target)
                    if (index >= 0) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onAlignLine(index)
                        true
                    } else {
                        false
                    }
                }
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
    LaunchedEffect(host, prepared, positionMs, isPlaying, aligning, pendingSeek) {
        val view = host ?: return@LaunchedEffect
        val document = prepared ?: return@LaunchedEffect
        if (aligning || pendingSeek != null) return@LaunchedEffect
        if (view.installedPrepared !== document) return@LaunchedEffect
        view.syncPlayback(positionMs, isPlaying)
    }

    // 校准中：把待打点的那一句钉到焦点上；结束校准后按真实位置恢复
    LaunchedEffect(host, prepared, aligning, targetTime) {
        val view = host ?: return@LaunchedEffect
        if (prepared == null || view.installedPrepared !== prepared) return@LaunchedEffect
        if (aligning) {
            wasAligning = true
            if (targetTime != null) {
                pendingSeek = null
                view.previewSeek(targetTime)
            }
        } else if (wasAligning) {
            wasAligning = false
            view.confirmSeek(latestPosition, latestPlaying)
        }
    }

    // 点击某一句之后的预览确认：播放器位置回到目标附近就确认，等不到也按真实位置收尾
    LaunchedEffect(pendingSeek, host, prepared, aligning) {
        val target = pendingSeek ?: return@LaunchedEffect
        val view = host ?: return@LaunchedEffect
        val startedAt = SystemClock.uptimeMillis()
        while (pendingSeek == target && !aligning) {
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

private fun List<LyricLine>.nearestIndexAt(targetMs: Long): Int {
    if (isEmpty()) return -1
    val exact = indexOfFirst { it.timeMs == targetMs }
    if (exact >= 0) return exact
    var best = 0
    var bestDistance = Long.MAX_VALUE
    forEachIndexed { index, line ->
        val distance = abs(line.timeMs - targetMs)
        if (distance < bestDistance) {
            bestDistance = distance
            best = index
        }
    }
    return best
}

/**
 * 在引擎视图外包一层：保留 Nova 原有的「轻点空白 / 下滑回封面」手感。
 * 歌词行和间奏点仍然交给 RecyclerView 自己处理（点歌词跳转、拖动浏览、长按校准），
 * 只有落在空白区域的触摸由这里接管。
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
                // 落在空白上：由这里接管（轻点回封面 / 下滑回封面）
                trackingBlank = findChildViewUnder(event.x, event.y) == null
                if (trackingBlank) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                // 落在歌词行/间奏点上：先交给列表，后续再判断是否是「已在顶部继续下滑」
                trackingRow = true
            }

            MotionEvent.ACTION_MOVE -> {
                if (trackingBlank || pulling) {
                    updatePull(event)
                    return true
                }
                if (trackingRow && startPullIfAtTop(event)) return true
            }

            MotionEvent.ACTION_UP -> {
                if (trackingBlank || pulling) {
                    finishPull(event)
                    return true
                }
                resetGesture()
            }

            MotionEvent.ACTION_CANCEL -> {
                if (trackingBlank || pulling) {
                    if (pulling) onPullRelease?.invoke(false)
                    resetGesture()
                    return true
                }
                resetGesture()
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

    private fun updatePull(event: MotionEvent) {
        val dx = abs(event.x - downX)
        val dy = event.y - downY
        if (dx > touchSlop || abs(dy) > touchSlop) moved = true
        pullOffset = dy.coerceAtLeast(0f)
        if (dy > touchSlop) onPull?.invoke(pullOffset)
    }

    /**
     * 歌词已经在最顶（没法再往上翻）时，继续向下拖就从列表手里接管，变成整页下拉回封面。
     * 列表还能滚动时不动它，保住浏览长歌词的手感。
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
        trackingRow = false
        pulling = true
        moved = true
        pullOffset = dy
        parent?.requestDisallowInterceptTouchEvent(true)
        onPull?.invoke(pullOffset)
        return true
    }

    private fun finishPull(event: MotionEvent) {
        val wasBlankTap = trackingBlank
        val elapsed = event.eventTime - downTime
        val still = abs(event.x - downX) < touchSlop && abs(event.y - downY) < touchSlop
        val currentOffset = (event.y - downY).coerceAtLeast(0f)
        resetGesture()
        if (wasBlankTap && !moved && still && elapsed <= tapTimeout + 100L) {
            onPull?.invoke(0f)
            onBlankTap?.invoke()
        } else if (pullThresholdPx > 0f && currentOffset > pullThresholdPx) {
            onPullRelease?.invoke(true)
        } else {
            onPullRelease?.invoke(false)
        }
    }
}