package com.am.music.service.island

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.View
import android.widget.SeekBar
import com.am.music.playback.PlaybackState
import com.am.music.ui.island.IslandDebug
import com.am.music.util.formatDurationClock
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 把播放状态刷到岛上的视图。
 *
 * 服务每 200ms 催一次 [update]；换歌、进度、播放键、频谱这些纯展示逻辑都在这里，
 * 服务不再直接碰标题/封面/SeekBar。
 */
internal class IslandStatusRenderer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val overlay: IslandOverlay,
    private val playbackState: () -> PlaybackState,
    private val isExpanded: () -> Boolean,
    private val accentColor: () -> Int,
    private val loadCoverFile: suspend (String) -> File?,
    private val startSpectrum: () -> Unit,
    private val stopSpectrum: () -> Unit,
    private val seekTo: (Long) -> Unit,
    private val scheduleAutoCollapse: () -> Unit,
) {

    private var seekDragging = false
    private var currentSongKey: String? = null
    private var coverJob: Job? = null

    fun bindSeekBar() {
        overlay.progressBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val duration = playbackState().durationMs
                    overlay.currentTime.text = formatDurationClock((progress / 1000f * duration).toLong())
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                seekDragging = true
                scheduleAutoCollapse()
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                seekDragging = false
                scheduleAutoCollapse()
                val duration = playbackState().durationMs
                if (duration > 0) {
                    seekTo(((sb?.progress ?: 0) / 1000f * duration).toLong())
                }
            }
        })
    }

    fun update() {
        // 横屏隐藏：竖屏专属悬浮，200ms 轮询自动跟随旋转
        if (context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            setShown(false, "landscape")
            return
        }
        val state = playbackState()
        val song = state.currentSong
        if (song == null) {
            setShown(false, "no-song")
            return
        }
        setShown(true, "song=${song.title}")

        val songKey = song.key
        if (songKey != currentSongKey) {
            currentSongKey = songKey
            loadCover(song.artworkUri?.toString(), songKey)
            overlay.title.text = song.title
            overlay.artist.text = song.artist
            animateSongSwap()
        }

        val duration = state.durationMs
        val position = state.positionMs
        overlay.collapsedProgress.fraction =
            if (duration > 0) position.toFloat() / duration.toFloat() else 0f
        if (!seekDragging) {
            overlay.progressBar.progress = if (duration > 0) {
                ((position.toFloat() / duration) * IslandMetrics.PROGRESS_MAX).toInt()
                    .coerceIn(0, IslandMetrics.PROGRESS_MAX)
            } else {
                0
            }
            overlay.currentTime.text = formatDurationClock(position)
            overlay.totalTime.text = formatDurationClock(duration)
        }

        val play = overlay.playButton
        val res = if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        if (play.tag != res) {
            play.setImageResource(res)
            play.setColorFilter(accentColor(), android.graphics.PorterDuff.Mode.SRC_IN)
            play.tag = res
        }

        if (state.isPlaying && !isExpanded()) startSpectrum() else stopSpectrum()
    }

    fun release() {
        coverJob?.cancel()
        coverJob = null
    }

    private fun setShown(shown: Boolean, why: String) {
        val want = if (shown) View.VISIBLE else View.GONE
        if (overlay.root.visibility == want) return
        overlay.root.visibility = want
        if (!shown) stopSpectrum()
        IslandDebug.log("island ${if (shown) "SHOW" else "HIDE"} ($why)")
    }

    /**
     * 换歌时的过渡：封面从 35% 淡进来，歌名/歌手从下方 5dp 弹回原位。
     *
     * 岛是常驻悬浮窗，200ms 轮询一次；不做这一步的话，换歌在屏幕上就是
     * 「一行字突然变成另一行字」，完全没有「换了一首」的感觉。
     */
    private fun animateSongSwap() {
        val d = context.resources.displayMetrics.density
        for (v in listOf(overlay.title, overlay.artist)) {
            v.animate().cancel()
            v.alpha = 0f
            v.translationY = 5f * d
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(280)
                .setStartDelay(40)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.5f))
                .start()
        }
        overlay.cover.animate().cancel()
        overlay.cover.alpha = 0.35f
        overlay.cover.animate()
            .alpha(1f)
            .setDuration(340)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()
    }

    private fun loadCover(url: String?, songKey: String) {
        coverJob?.cancel()
        if (url == null) return
        coverJob = scope.launch {
            val file = runCatching { loadCoverFile(url) }.getOrNull()
            val bitmap = withContext(Dispatchers.IO) { file?.let { decodeSampled(it.absolutePath) } }
            if (bitmap != null && currentSongKey == songKey) {
                overlay.cover.setImageBitmap(bitmap)
            }
        }
    }

    private fun decodeSampled(path: String): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 256 && bounds.outHeight / (sample * 2) >= 256) sample *= 2
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }.let { BitmapFactory.decodeFile(path, it) }
    }.getOrNull()
}
