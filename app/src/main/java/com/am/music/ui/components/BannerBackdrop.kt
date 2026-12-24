package com.am.music.ui.components

import android.graphics.Matrix
import android.net.Uri
import android.view.TextureView
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer

/** 判断封面地址是否为视频（后端按魔数存成 .mp4 / .mov / .webm）。 */
fun isVideoBannerUrl(url: String): Boolean {
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    return path.endsWith(".mp4") ||
        path.endsWith(".m4v") ||
        path.endsWith(".webm") ||
        path.endsWith(".mov")
}

/**
 * 主页封面背景：图片走 Coil，横屏视频走静音循环的 TextureView + ExoPlayer。
 * 视频按 center-crop 铺满，和图片封面一样裁切，不会被拉伸变形。
 *
 * [active] 由调用方控制播放时机（例如侧边栏收起时释放播放器，不后台空转）。
 */
@Composable
fun BannerBackdrop(
    model: String,
    modifier: Modifier = Modifier,
    active: Boolean = true,
) {
    if (isVideoBannerUrl(model)) {
        BannerVideo(
            url = model,
            modifier = modifier,
            active = active,
        )
    } else {
        FadingImage(
            model = model,
            modifier = modifier,
            contentScale = ContentScale.Crop,
        )
    }
}

@Composable
private fun BannerVideo(
    url: String,
    modifier: Modifier,
    active: Boolean,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember(lifecycleOwner) {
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
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val textureHolder = remember { arrayOfNulls<TextureView>(1) }
    // 记住最近一次视频的显示尺寸（已换算旋转与像素比）：控件尺寸变化时按同样比例重算裁切矩阵
    val videoSizeRef = remember { floatArrayOf(0f, 0f) }
    var player by remember(url) { mutableStateOf<ExoPlayer?>(null) }
    val bannerCache = remember(context) {
        (context.applicationContext as? com.am.music.AMMusicApp)?.container?.bannerMediaCache
    }

    DisposableEffect(url, active, bannerCache) {
        if (!active) return@DisposableEffect onDispose {}
        val exo = ExoPlayer.Builder(context).build().apply {
            val source = bannerCache?.let { runCatching { it.mediaSource(url) }.getOrNull() }
            if (source != null) {
                setMediaSource(source)
            } else {
                setMediaItem(MediaItem.fromUri(Uri.parse(url)))
            }
            repeatMode = Player.REPEAT_MODE_ONE
            volume = 0f
            playWhenReady = false
        }
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val (w, h) = displayVideoSize(videoSize)
                if (w > 0f && h > 0f) {
                    videoSizeRef[0] = w
                    videoSizeRef[1] = h
                    textureHolder[0]?.let { applyCenterCrop(it, w, h) }
                }
            }
        }
        exo.addListener(listener)
        textureHolder[0]?.let { tv ->
            runCatching { exo.setVideoTextureView(tv) }
            val (w, h) = displayVideoSize(exo.videoSize)
            if (w > 0f && h > 0f) {
                videoSizeRef[0] = w
                videoSizeRef[1] = h
            }
            applyCenterCrop(tv, videoSizeRef[0], videoSizeRef[1])
        }
        exo.prepare()
        player = exo
        onDispose {
            exo.removeListener(listener)
            if (player === exo) player = null
            runCatching { exo.release() }
        }
    }

    val shouldPlay by rememberUpdatedState(active && resumed)
    LaunchedEffect(player, shouldPlay) {
        player?.playWhenReady = shouldPlay
    }

    Box(modifier = modifier.clipToBounds().background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        if (active) {
            AndroidView(
                modifier = Modifier.matchParentSize(),
                factory = { ctx ->
                    TextureView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        addOnLayoutChangeListener { tv, _, _, _, _, _, _, _, _ ->
                            applyCenterCrop(tv as TextureView, videoSizeRef[0], videoSizeRef[1])
                        }
                    }
                },
                update = { tv ->
                    textureHolder[0] = tv
                    val exo = player
                    if (exo != null) {
                        runCatching { exo.setVideoTextureView(tv) }
                        val (w, h) = displayVideoSize(exo.videoSize)
                        if (w > 0f && h > 0f) {
                            videoSizeRef[0] = w
                            videoSizeRef[1] = h
                        }
                        applyCenterCrop(tv, videoSizeRef[0], videoSizeRef[1])
                    }
                },
            )
        }
    }
}

/** 视频实际显示尺寸：把旋转元数据和像素宽高比算进去，避免被拉伸。 */
private fun displayVideoSize(size: VideoSize): Pair<Float, Float> {
    var w = size.width.toFloat()
    var h = size.height.toFloat()
    if (w <= 0f || h <= 0f) return 0f to 0f
    val rotation = ((size.unappliedRotationDegrees % 360) + 360) % 360
    if (rotation == 90 || rotation == 270) {
        val t = w
        w = h
        h = t
    }
    val ratio = size.pixelWidthHeightRatio.takeIf { it > 0f } ?: 1f
    return w * ratio to h
}

/** TextureView 默认会把视频拉伸到控件大小；这里用矩阵按 center-crop 锁定比例铺满。 */
private fun applyCenterCrop(texture: TextureView, videoWidth: Float = 0f, videoHeight: Float = 0f) {
    val viewW = texture.width
    val viewH = texture.height
    if (viewW <= 0 || viewH <= 0) return
    val vw = if (videoWidth > 0f) videoWidth else viewW.toFloat()
    val vh = if (videoHeight > 0f) videoHeight else viewH.toFloat()
    if (vw <= 0f || vh <= 0f) return
    val scale = maxOf(viewW.toFloat() / vw, viewH.toFloat() / vh)
    val matrix = Matrix()
    matrix.setScale(
        vw * scale / viewW,
        vh * scale / viewH,
        viewW / 2f,
        viewH / 2f,
    )
    runCatching { texture.setTransform(matrix) }
}