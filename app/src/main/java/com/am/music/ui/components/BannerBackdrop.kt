package com.am.music.ui.components

import android.graphics.Matrix
import android.net.Uri
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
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
import com.am.music.data.cache.BannerPosterCache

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
 * 视频加载顺序：先铺同一段视频的第一帧封面（[BannerPosterCache]，同样 center-crop），
 * 等 TextureView 真正渲染出第一帧且裁切矩阵已经生效后才显示；因此不会出现
 * 浅色底闪白，也不会先看到一帧被拉伸/压扁的画面。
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

    // 第一帧占位：从磁盘/网络取同一段视频的首帧，未就绪前用深色底，绝不露浅色页面底。
    var poster by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        poster = BannerPosterCache.load(context, url)
    }

    // 每次重新激活（例如抽屉再次拉开）都是一次全新的播放会话：
    // TextureView 初始保持透明，等新会话渲染出第一帧并套好裁切矩阵后再直接显示。
    val textureHolder = remember(url, active) { arrayOfNulls<TextureView>(1) }
    val boundTexture = remember(url, active) { arrayOfNulls<TextureView>(1) }
    val videoSizeRef = remember(url, active) { floatArrayOf(0f, 0f) }
    val firstFrameRef = remember(url, active) { booleanArrayOf(false) }
    var player by remember(url) { mutableStateOf<ExoPlayer?>(null) }
    val bannerCache = remember(context) {
        (context.applicationContext as? com.am.music.AMMusicApp)?.container?.bannerMediaCache
    }

    val revealIfReady: () -> Unit = {
        val tv = textureHolder[0]
        val vw = videoSizeRef[0]
        val vh = videoSizeRef[1]
        if (firstFrameRef[0] && tv != null && tv.isAvailable && vw > 0f && vh > 0f) {
            // 先在隐藏状态下套好裁切矩阵，下一帧绘制时再显示，避免首帧按默认拉伸矩阵露出来。
            applyCenterCrop(tv, vw, vh)
            tv.postOnAnimation {
                if (textureHolder[0] === tv) {
                    val w = videoSizeRef[0]
                    val h = videoSizeRef[1]
                    if (w > 0f && h > 0f) {
                        applyCenterCrop(tv, w, h)
                        if (tv.alpha != 1f) tv.alpha = 1f
                    }
                }
            }
        }
    }

    DisposableEffect(url, active, bannerCache) {
        if (!active) return@DisposableEffect onDispose {}
        boundTexture[0] = null
        textureHolder[0] = null
        videoSizeRef[0] = 0f
        videoSizeRef[1] = 0f
        firstFrameRef[0] = false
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
                    revealIfReady()
                }
            }

            override fun onRenderedFirstFrame() {
                firstFrameRef[0] = true
                val tv = textureHolder[0]
                if (tv != null) {
                    val (w, h) = displayVideoSize(exo.videoSize)
                    if (w > 0f && h > 0f) {
                        videoSizeRef[0] = w
                        videoSizeRef[1] = h
                        applyCenterCrop(tv, w, h)
                    }
                }
                revealIfReady()
            }
        }
        exo.addListener(listener)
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

    Box(
        modifier = modifier
            .clipToBounds()
            .background(Color(0xFF17181C)),
    ) {
        poster?.let { bitmap ->
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
        if (active) {
            AndroidView(
                modifier = Modifier.matchParentSize(),
                factory = { ctx ->
                    TextureView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        // 首帧在隐藏状态下渲染并套好裁切矩阵，之后才直接显形，不做透明度/比例过渡。
                        alpha = 0f
                        addOnLayoutChangeListener { tv, _, _, _, _, _, _, _, _ ->
                            applyCenterCrop(tv as TextureView, videoSizeRef[0], videoSizeRef[1])
                        }
                    }
                },
                update = { tv ->
                    textureHolder[0] = tv
                    val exo = player
                    if (exo != null) {
                        val (w, h) = displayVideoSize(exo.videoSize)
                        if (w > 0f && h > 0f) {
                            videoSizeRef[0] = w
                            videoSizeRef[1] = h
                            // 绑定播放器前先设好矩阵，保证第一帧解码出来就是裁切后的画面。
                            applyCenterCrop(tv, w, h)
                        }
                        if (boundTexture[0] !== tv) {
                            boundTexture[0] = tv
                            tv.alpha = 0f
                            runCatching { exo.setVideoTextureView(tv) }
                        }
                        revealIfReady()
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
    val vw = videoWidth.takeIf { it > 0f } ?: return
    val vh = videoHeight.takeIf { it > 0f } ?: return
    val scale = maxOf(viewW.toFloat() / vw, viewH.toFloat() / vh)
    val matrix = Matrix()
    matrix.setScale(
        vw * scale / viewW,
        vh * scale / viewH,
        viewW / 2f,
        viewH / 2f,
    )
    runCatching { texture.setTransform(matrix) }
    runCatching { texture.invalidate() }
}