package com.am.music.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import com.am.music.data.cover.CoverOverrideStore
import com.am.music.data.model.Song

/**
 * 曲目 → MediaItem。
 *
 * `cacheKey` 必须带上音质：直链是「一次一签」的地址，URL 本身每次都不同，
 * 不带音质区分会让不同码流挤在同一个缓存 key 上。
 *
 * 带 [Song.cachedQuality] 的曲目表示「整首已落在本地」：这时用占位 uri + 与缓存
 * 档位一致的 cacheKey，播放器直接读磁盘，既不解析直链也不回源（离线也能放）。
 *
 * 封面优先取用户自定义的那张（0.7.46）：通知栏、锁屏、车机都用同一张图。
 */
@OptIn(UnstableApi::class)
internal fun Song.toMediaItem(quality: String?): MediaItem {
    val artwork = CoverOverrideStore.artworkFor(key) ?: artworkUri
    // 已下载：uri 就是本地文件，既不读缓存占位地址，也别再往播放缓存里抄一份
    if (downloadedQuality != null && localPath != null) {
        return MediaItem.Builder()
            .setMediaId(key)
            .setUri(Uri.fromFile(java.io.File(localPath)))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .setArtworkUri(artwork)
                    .build()
            )
            .build()
    }
    val effectiveQuality = cachedQuality ?: quality
    val itemUri = if (cachedQuality != null) {
        MediaCache.placeholderUri(key, cachedQuality)
    } else {
        uri
    }
    return MediaItem.Builder()
        .setMediaId(key)
        .setUri(itemUri)
        .setCustomCacheKey(
            if (effectiveQuality.isNullOrEmpty()) key else MediaCache.cacheKey(key, effectiveQuality)
        )
        // 直链自己声明容器：别信 CDN 的 Content-Type（见 [mimeForStream]）
        .apply { if (cachedQuality == null) mimeForStream(uri)?.let { setMimeType(it) } }
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setArtworkUri(artwork)
                .build()
        )
        .build()
}

/**
 * 直链的 MIME 由**扩展名**决定，不看响应头。
 *
 * 0.7.51 实测：QQ 的 FLAC 直链 `ws.stream.qqmusic.qq.com/F000....flac` 返回
 * `Content-Type: audio/x-ogg`（文件头其实是 fLaC）。ExoPlayer 拿这个类型去选解封装器，
 * OggExtractor 在 FLAC 上必然 SniffFailure —— 整首播不出来、时长也拿不到，
 * 界面上就是「0:00 / 0:00」一直不动。这正是《Take Me Hand》放不出来的原因，
 * 而同一首的 320K mp3 直链（audio/mpeg）是正常的。
 *
 * 所以这里按扩展名显式给类型；认不出来的返回 null，交回播放器自己嗅探。
 */
private fun mimeForStream(uri: Uri): String? {
    val last = uri.lastPathSegment?.lowercase()?.substringAfterLast('/') ?: return null
    return when {
        last.endsWith(".flac") -> "audio/flac"
        last.endsWith(".mp3") -> "audio/mpeg"
        last.endsWith(".m4a") || last.endsWith(".mp4") || last.endsWith(".aac") -> "audio/mp4"
        last.endsWith(".ogg") || last.endsWith(".oga") -> "audio/ogg"
        last.endsWith(".wav") -> "audio/wav"
        else -> null
    }
}
