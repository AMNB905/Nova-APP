package com.am.music.data.cache

import com.am.music.util.toHex

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 主页 / 侧边栏封面视频的「第一帧封面」缓存。
 *
 * 视频还没解码出第一帧以前，先由这张按正确比例裁切好的首帧占位；
 * 真正出帧后再无缝切到 TextureView，避免浅色底闪白和第一帧被拉伸。
 *
 * 首帧第一次提取后写进 cacheDir/banner_posters，下次打开直接命中磁盘；
 * 内存里再用 LruCache 记最近几张，切换页面不用重新读盘。
 */
object BannerPosterCache {
    private const val DIR_NAME = "banner_posters"
    private const val MAX_POSTER_SIDE = 1280
    private const val JPEG_QUALITY = 88

    private val memory = object : LruCache<String, ImageBitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            value.width * value.height * 4
    }
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<ImageBitmap?>>()

    suspend fun load(context: Context, url: String): ImageBitmap? {
        if (url.isBlank()) return null
        memory.get(url)?.let { return it }
        val appContext = context.applicationContext
        return withContext(Dispatchers.IO) {
            memory.get(url)?.let { return@withContext it }
            val file = posterFile(appContext, url)
            decodeFile(file)?.let { bitmap ->
                memory.put(url, bitmap)
                return@withContext bitmap
            }
            val running = inFlight[url]
            if (running != null) return@withContext running.await()

            val deferred = CompletableDeferred<ImageBitmap?>()
            val existing = inFlight.putIfAbsent(url, deferred)
            if (existing != null) return@withContext existing.await()
            try {
                val frame = extractFirstFrame(url)
                val scaled = frame?.let { scaleDown(it) }
                if (scaled == null) {
                    deferred.complete(null)
                    null
                } else {
                    savePoster(file, scaled)
                    val image = scaled.asImageBitmap()
                    memory.put(url, image)
                    deferred.complete(image)
                    image
                }
            } catch (_: Throwable) {
                deferred.complete(null)
                null
            } finally {
                inFlight.remove(url, deferred)
            }
        }
    }

    /** 只保留当前封面的首帧文件；更换封面的旧图一起清掉。 */
    fun keepOnly(context: Context, url: String) {
        runCatching {
            val dir = File(context.applicationContext.cacheDir, DIR_NAME)
            val keepName = posterName(url)
            dir.listFiles()?.forEach { file ->
                if (file.name != keepName && file.name != "$keepName.tmp") {
                    runCatching { file.delete() }
                }
            }
        }
    }

    /** 清空全部首帧缓存（设置里的资源缓存清理也会走到这里）。 */
    fun clear(context: Context) {
        runCatching {
            memory.evictAll()
            val dir = File(context.applicationContext.cacheDir, DIR_NAME)
            dir.listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    private fun posterFile(context: Context, url: String): File =
        File(File(context.cacheDir, DIR_NAME), posterName(url))

    private fun posterName(url: String): String {
        val digest = runCatching {
            MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        }.getOrNull() ?: return "${url.hashCode()}.jpg"
        return digest.toHex().take(24) + ".jpg"
    }

    private fun decodeFile(file: File): ImageBitmap? {
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching {
            BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
        }.getOrNull()
    }

    private fun extractFirstFrame(url: String): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(url, emptyMap())
            retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(-1L)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun scaleDown(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source
        val longSide = max(w, h)
        if (longSide <= MAX_POSTER_SIDE) return source
        val ratio = MAX_POSTER_SIDE.toFloat() / longSide.toFloat()
        val targetW = (w * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (h * ratio).roundToInt().coerceAtLeast(1)
        val scaled = runCatching {
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        }.getOrNull() ?: return source
        if (scaled !== source) runCatching { source.recycle() }
        return scaled
    }

    private fun savePoster(file: File, bitmap: Bitmap) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            FileOutputStream(tmp).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }
}
