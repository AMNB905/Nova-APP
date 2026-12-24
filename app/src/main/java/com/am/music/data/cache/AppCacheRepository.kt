package com.am.music.data.cache

import android.content.Context
import coil.ImageLoader
import com.am.music.data.cover.CoverCache
import com.am.music.data.lyrics.LyricsRepository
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
) {
    val totalBytes: Long get() = audioBytes + imageBytes + lyricsBytes + resourceBytes
}

/**
 * 缓存总账：把本地缓存（音频 / 封面 / 歌词 / 资源）的占用统计与清理收在一处，
 * 设置页只跟它打交道。清理都是删文件，属于同步 IO，统一放到 IO 线程做。
 *
 * 「资源缓存」包括主页封面视频缓存，以及歌词 MV 的运行时 / 效果分包 / 预览图。
 */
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

    suspend fun clearAll() {
        clearAudio()
        clearImages()
        clearLyrics()
        clearResources()
        withContext(Dispatchers.IO) { feedCache?.clear() }
    }
}