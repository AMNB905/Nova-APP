package com.am.music.ui.player.glow

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.util.Base64
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.imageLoader
import coil.request.ImageRequest
import com.am.music.data.model.LyricLine
import com.am.music.data.model.Song
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 把 GlowMusic 的歌词舞台挂进 Nova 的歌词页（整页大小，铺在顶栏 / 歌名 / 播放条下面）。
 *
 * 数据流和 GlowMusic iOS 端一致：
 * - 歌词：Nova 的 [LyricLine] → [GlowStageLrc] 增强 LRC → `loadTrack`；
 * - 封面：当前封面（自定义封面优先）→ 480px JPEG dataURL → `loadTrack.coverDataUrl`，
 *   舞台拿它提取配色、生成全屏流体底；
 * - 时钟：播放状态每 0.5 秒变一次，这里原样 `syncClock` 校准；暂停/继续、拖动、
 *   切歌、从后台回来时标 `discontinuity=true` 让舞台硬对齐；
 * - 舞台回传的 `seek`（点歌词跳转）交给调用方 seekTo，下一帧权威时钟会自然跟上。
 */
@Composable
internal fun GlowLyricsStage(
    controller: GlowStageController,
    song: Song,
    lines: List<LyricLine>,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    /** 播放倍速（0.75x–2x），舞台时钟按它推进。 */
    playbackSpeed: Float,
    coverModel: Any?,
    insets: GlowStageInsets,
    /** 外部要求暂停绘制（例如进入清屏模式时舞台被盖住）。 */
    paused: Boolean,
    onSeek: (Long) -> Unit,
    onBrowsingChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnBrowsing by rememberUpdatedState(onBrowsingChanged)

    DisposableEffect(controller) {
        controller.events = object : GlowStageEvents {
            override fun onSeek(positionSec: Double, trackKey: String) {
                currentOnSeek((positionSec * 1000.0).roundToLong().coerceAtLeast(0L))
            }

            override fun onBrowsingChanged(isBrowsing: Boolean) {
                currentOnBrowsing(isBrowsing)
            }

            override fun onPalette(highlightHex: String, colors: List<String>) = Unit
            override fun onFailure(reason: String) = Unit
        }
        onDispose { controller.events = null }
    }

    // ---- 封面 → dataURL（自定义封面优先，取不到就退回当前封面）----
    var coverDataUrl by remember(song.key) { mutableStateOf<String?>(null) }
    LaunchedEffect(song.key, coverModel) {
        coverDataUrl = loadGlowCoverDataUrl(context, coverModel)
    }

    // ---- 歌词：整句 / 增强 LRC ----
    val lyricContent = remember(lines) { GlowStageLrc.serialize(lines) }
    val durationSec = (if (durationMs > 0L) durationMs else song.durationMs).coerceAtLeast(0L) / 1000.0

    LaunchedEffect(controller, song.key, lyricContent, coverDataUrl, durationSec) {
        controller.loadTrack(
            id = song.key,
            title = song.title,
            artist = song.artist,
            album = song.album,
            durationSec = durationSec,
            lyricContent = lyricContent,
            coverDataUrl = coverDataUrl,
        )
    }

    // ---- 布局 insets：歌词只画在顶栏以下、歌名以上 ----
    LaunchedEffect(controller, insets) {
        controller.updateOptions(
            JSONObject()
                .put("topInsetPx", insets.topPx)
                .put("bottomInsetPx", insets.bottomPx)
                .put("leftInsetPx", insets.leftPx)
                .put("rightInsetPx", insets.rightPx)
        )
    }

    // ---- 前台状态：进后台 / 页面不可见时暂停绘制，回来先校准时钟再解除暂停 ----
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> resumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            // 离开歌词页：停止绘制（WebView 留着，下次进来直接挂回去，不重新加载）
            controller.setPaused(true)
        }
    }
    val active = !paused && resumed
    val rate = playbackSpeed.takeIf { it.isFinite() && it > 0f }?.toDouble() ?: 1.0
    val sample = rememberUpdatedState(GlowClockSample(positionMs.coerceAtLeast(0L), isPlaying, durationSec, rate))
    val activeHolder = rememberUpdatedState(active)

    LaunchedEffect(controller, song.key, active) {
        if (active) {
            val now = sample.value
            // 恢复前台 / 重新显示：先下权威时钟（不连续），再解除暂停
            controller.syncClock(
                trackKey = song.key,
                positionSec = now.positionMs / 1000.0,
                durationSec = now.durationSec,
                isPlaying = now.isPlaying,
                discontinuity = true,
                playbackRate = now.playbackRate,
            )
            controller.setPaused(false)
        } else {
            controller.setPaused(true)
        }
    }

    LaunchedEffect(controller, song.key) {
        var lastSentAt = 0L
        var lastPositionMs = 0L
        var lastPlaying = false
        var lastRate = 1.0
        snapshotFlow { sample.value }.collect { now ->
            if (!activeHolder.value) return@collect
            val uptime = SystemClock.uptimeMillis()
            val expected = when {
                lastSentAt == 0L -> Long.MIN_VALUE
                // 播放中的预期位置要按上次采样的倍速外推，否则变速播放会被误判成「跳变」
                lastPlaying -> lastPositionMs + ((uptime - lastSentAt) * lastRate).toLong()
                else -> lastPositionMs
            }
            val discontinuity = lastSentAt == 0L ||
                now.isPlaying != lastPlaying ||
                abs(now.positionMs - expected) > 700L
            controller.syncClock(
                trackKey = song.key,
                positionSec = now.positionMs / 1000.0,
                durationSec = now.durationSec,
                isPlaying = now.isPlaying,
                discontinuity = discontinuity,
                playbackRate = now.playbackRate,
            )
            lastSentAt = uptime
            lastPositionMs = now.positionMs
            lastPlaying = now.isPlaying
            lastRate = now.playbackRate
        }
    }

    AndroidView(
        factory = { controller.view() },
        modifier = modifier.fillMaxSize(),
    )
}

private data class GlowClockSample(
    val positionMs: Long,
    val isPlaying: Boolean,
    val durationSec: Double,
    val playbackRate: Double,
)

private const val COVER_MAX_PX = 480

/**
 * 封面 → JPEG dataURL。走 App 自己配置的 Coil（沿用它的 OkHttp 头、内存/磁盘缓存），
 * 线上封面拿不到就返回 null，舞台会用深色兜底底图，不影响歌词。
 */
private suspend fun loadGlowCoverDataUrl(context: Context, model: Any?): String? {
    if (model == null) return null
    return try {
        val request = ImageRequest.Builder(context)
            .data(model)
            .size(COVER_MAX_PX)
            .allowHardware(false)
            .build()
        val result = context.imageLoader.execute(request)
        val drawable = result.drawable ?: return null
        val bitmap = (drawable as? BitmapDrawable)?.bitmap ?: drawable.toBitmap()
        withContext(Dispatchers.Default) {
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 84, out)) return@withContext null
            "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
    } catch (_: Throwable) {
        null
    }
}