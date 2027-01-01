package com.am.music.data.cache

import android.content.Context
import coil.ImageLoader
import com.am.music.data.cover.CoverCache
import com.am.music.data.lyrics.LyricsRepository
import com.am.music.data.mc.McApi
import com.am.music.data.mc.McPredownloadManager
import com.am.music.data.mc.McPredownloadStore
import com.am.music.playback.MediaCache
import com.am.music.ui.player.lyricmv.LyricMvPackManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 一处缓存当前的占用量。 */
data class CacheSnapshot(
    val audioBytes: Long,
    val imageBytes: Long,
    val lyricsBytes: Long,
    val resourceBytes: Long = 0L,
    val readingBytes: Long = 0L,
    val predownloadBytes: Long = 0L,
    val mangaImageBytes: Long = 0L,
) {
    val totalBytes: Long
        get() = audioBytes + imageBytes + lyricsBytes + resourceBytes +
            readingBytes + predownloadBytes + mangaImageBytes
}

/**
 * 缓存总账：把本地缓存（音频 / 封面 / 歌词 / 资源 / 阅读 / 漫画图片）的占用统计与清理收在一处，
 * 设置页只跟它打交道。清理都是删文件，属于同步 IO，统一放到 IO 线程做。
 *
 * 「资源缓存」包括主页封面视频缓存，以及歌词 MV 的运行时 / 效果分包 / 预览图。
 * 「小说预下载」是用户主动离线内容，一键清缓存不动它，只能在存储分组里单独清。
 */
@OptIn(coil.annotation.ExperimentalCoilApi::class)
class AppCacheRepository(
    context: Context,
    private val lyricsRepository: LyricsRepository,
    private val imageLoader: ImageLoader,
    /** 首页型数据（榜单 / 每日推荐 / 推荐歌单）快照，清缓存时一并清掉。 */
    private val feedCache: FeedCache? = null,
    /** 封面落盘（filesDir/covers），和 Coil 自己的 image_cache 是两套，要分别统计与清理。 */
    private val coverCache: CoverCache? = null,
    /** 主页封面视频缓存（filesDir/banner_media_cache）。 */
    private val bannerMediaCache: BannerMediaCache? = null,
    /** 小说 / 漫画阅读缓存（目录、章节、搜索）与小说预下载。 */
    private val mcApi: McApi? = null,
    private val predownloadStore: McPredownloadStore? = null,
    private val predownloadManager: McPredownloadManager? = null,
    /** 漫画专用图片加载器：和音乐封面分开落盘，设置页才能单独清理漫画图片缓存。 */
    private val mangaImageLoader: ImageLoader? = null,
) {
    private val appContext = context.applicationContext

    suspend fun snapshot(): CacheSnapshot = withContext(Dispatchers.IO) {
        CacheSnapshot(
            audioBytes = MediaCache.size(),
            // 两处封面都算进来：Coil 的临时缓存 + 我们自己落盘的封面
            imageBytes = (imageLoader.diskCache?.size ?: 0L) + (coverCache?.bytes() ?: 0L),
            lyricsBytes = lyricsRepository.cacheBytes(),
            resourceBytes = (bannerMediaCache?.bytes() ?: 0L) +
                LyricMvPackManager.resourceBytes(appContext),
            readingBytes = mcApi?.cacheBytes() ?: 0L,
            predownloadBytes = predownloadStore?.bytes() ?: 0L,
            mangaImageBytes = mangaImageLoader?.diskCache?.size ?: 0L,
        )
    }

    suspend fun clearAudio() = withContext(Dispatchers.IO) { MediaCache.clear() }

    suspend fun clearImages() = withContext(Dispatchers.IO) {
        imageLoader.memoryCache?.clear()
        imageLoader.diskCache?.clear()
        runCatching { coverCache?.clear() }
    }

    suspend fun clearLyrics() = withContext(Dispatchers.IO) { lyricsRepository.clearCache() }

    suspend fun clearResources() = withContext(Dispatchers.IO) {
        runCatching { bannerMediaCache?.clear() }
        runCatching { LyricMvPackManager.clearResourceCache(appContext) }
    }

    suspend fun clearReadingCache() = withContext(Dispatchers.IO) {
        runCatching { mcApi?.clearCache() }
    }

    suspend fun clearPredownload() = withContext(Dispatchers.IO) {
        runCatching {
            if (predownloadManager != null) {
                predownloadManager.clearAll()
            } else {
                predownloadStore?.clear()
            }
        }
    }

    suspend fun clearMangaImages() = withContext(Dispatchers.IO) {
        runCatching {
            mangaImageLoader?.memoryCache?.clear()
            mangaImageLoader?.diskCache?.clear()
        }
    }

    suspend fun clearAll() {
        clearAudio()
        clearImages()
        clearLyrics()
        clearResources()
        clearReadingCache()
        clearMangaImages()
        withContext(Dispatchers.IO) { feedCache?.clear() }
    }
}
