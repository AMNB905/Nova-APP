package com.am.music.data.cache

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import java.io.File

/**
 * 主页封面视频的磁盘缓存（filesDir/banner_media_cache，不随系统清缓存消失）。
 *
 * 视频第一次播放时边下边存，之后再打开主页 / 侧边栏 / 主页设置直接读本地缓存，
 * 不再每次重新下载；新封面会用新的 URL 键，旧缓存按 LRU（512MB）淘汰，
 * 也可以在设置「存储与缓存 → 资源缓存」里一键清理。
 */
class BannerMediaCache(context: Context) {
    private val appContext = context.applicationContext
    private val dir = File(appContext.filesDir, DIR_NAME)
    private val databaseProvider = StandaloneDatabaseProvider(appContext)

    private val cache: SimpleCache by lazy {
        SimpleCache(
            dir,
            LeastRecentlyUsedCacheEvictor(MAX_BYTES),
            databaseProvider,
        )
    }

    private val dataSourceFactory: CacheDataSource.Factory by lazy {
        CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(appContext))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /** 给 ExoPlayer 用的媒体源：命中缓存直接读本地，没命中边播边缓存。 */
    fun mediaSource(url: String): MediaSource =
        ProgressiveMediaSource.Factory(dataSourceFactory)
            .createMediaSource(MediaItem.fromUri(url))

    /** 当前缓存占用（字节）。 */
    fun bytes(): Long = runCatching { cache.cacheSpace }.getOrDefault(0L)

    /** 只保留当前封面，上传/更换封面后把旧视频缓存清掉。 */
    fun keepOnly(url: String) {
        runCatching {
            val keep = url.trim()
            val keys = cache.keys.toList()
            for (key in keys) {
                if (key != keep) runCatching { cache.removeResource(key) }
            }
        }
        BannerPosterCache.keepOnly(appContext, url.trim())
    }

    /** 清空全部封面视频缓存。 */
    fun clear() {
        runCatching {
            val keys = cache.keys.toList()
            for (key in keys) runCatching { cache.removeResource(key) }
        }
        BannerPosterCache.clear(appContext)
    }

    companion object {
        private const val DIR_NAME = "banner_media_cache"
        private const val MAX_BYTES = 512L * 1024 * 1024
    }
}