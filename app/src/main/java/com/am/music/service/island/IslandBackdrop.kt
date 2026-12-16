package com.am.music.service.island

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 灵动岛的自定义背景（图片 / 视频）。
 *
 * 视频用独立 ExoPlayer 静音循环播放，生命周期跟着悬浮窗走：窗口重建前 [release]，
 * 几何兜底重挂后 [reattachVideo]。纯黑外观不会创建这个对象。
 */
internal class IslandBackdrop(
    private val context: Context,
    private val scope: CoroutineScope,
    private val layer: FrameLayout,
    private val scrim: View?,
) {

    private var image: ImageView? = null
    private var video: TextureView? = null
    private var player: ExoPlayer? = null

    /** 按用户选中的 URI 铺图片或视频；null 表示恢复纯黑（只把 scrim 藏掉）。 */
    fun apply(uriString: String?) {
        if (uriString == null) {
            scrim?.visibility = View.GONE
            return
        }
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return
        val type = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
        scrim?.visibility = View.VISIBLE
        if (type.startsWith("video/")) {
            startVideo(uri)
        } else {
            startImage(uri)
        }
    }

    private fun startImage(uri: Uri) {
        val imageView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        layer.addView(
            imageView,
            0,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        image = imageView
        scope.launch {
            val bitmap = withContext(Dispatchers.IO) { decodeFromUri(uri) }
            if (bitmap != null) imageView.setImageBitmap(bitmap)
        }
    }

    private fun startVideo(uri: Uri) {
        val texture = TextureView(context)
        layer.addView(
            texture,
            0,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        video = texture
        runCatching {
            val exo = ExoPlayer.Builder(context).build()
            exo.setMediaItem(MediaItem.fromUri(uri))
            exo.repeatMode = Player.REPEAT_MODE_ONE
            exo.volume = 0f
            exo.setVideoTextureView(texture)
            exo.prepare()
            exo.playWhenReady = true
            player = exo
        }
    }

    /** 只解一张「胶囊大小」的图：展开时最大 56dp，按 3 倍屏密度也算不出几百万像素。 */
    private fun decodeFromUri(uri: Uri): Bitmap? = runCatching {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        val sample = generateSample(options.outWidth, options.outHeight, 512)
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }.let { opts ->
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }
    }.getOrNull()

    private fun generateSample(width: Int, height: Int, target: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        while (width / (sample * 2) >= target && height / (sample * 2) >= target) sample *= 2
        return sample
    }

    /** 窗口被摘掉重挂后 SurfaceTexture 会重建，这里把视频重新绑一次。 */
    fun reattachVideo() {
        val texture = video ?: return
        val exo = player ?: return
        runCatching { exo.setVideoTextureView(texture) }
    }

    fun release() {
        runCatching { player?.release() }
        player = null
        video = null
        image = null
    }
}
