package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import java.util.Locale

/**
 * 酷狗曲目身份：播放/歌词都要 hash，但高音质直链还依赖 album_audio_id 与 album_id。
 *
 * 三者压进 [com.am.music.data.model.Song.id]，收藏 / 歌单 / 最近播放 / 云库重启后仍能
 * 原样还原，不必扩展数据库列。分隔符用 `-`：hash 是 32 位十六进制、后两项是数字，
 * 不会与分隔符冲突，也不会污染导出文件名或一起听的 `id|source` 键。
 */
internal data class KugouTrackRef(
    val hash: String,
    val albumAudioId: String,
    val albumId: String,
)

internal object KugouTrackCodec {
    fun encode(hash: String, albumAudioId: String, albumId: String): String =
        listOf(hash.trim(), albumAudioId.trim(), albumId.trim()).joinToString("-")

    fun decode(songId: String): KugouTrackRef? {
        val parts = songId.split('-')
        val hash = parts.getOrNull(0)?.trim().orEmpty()
        if (hash.isBlank()) return null
        return KugouTrackRef(
            hash = hash,
            albumAudioId = parts.getOrNull(1)?.trim().orEmpty(),
            albumId = parts.getOrNull(2)?.trim().orEmpty(),
        )
    }
}

internal val OnlinePlatform.isKugou: Boolean
    get() = this == OnlinePlatform.KUGOU || this == OnlinePlatform.KUGOU_CONCEPT

/** 酷狗后端按版本各五个端点，路径表里连续编号 p50–p59。 */
internal enum class KugouEndpoint {
    SEARCH,
    LINK,
    LYRICS,
    HEALTH,
    DAILY,
}

internal fun kugouPath(platform: OnlinePlatform, endpoint: KugouEndpoint): String {
    val base = if (platform == OnlinePlatform.KUGOU_CONCEPT) 55 else 50
    return apiPath(String.format(Locale.US, "p%02d", base + endpoint.ordinal))
}

/** App 四档音质 → 酷狗接口认可的参数；自动档取最高并让服务端逐级降档。 */
internal fun kugouQualityParam(quality: String): String =
    when (quality.trim().lowercase(Locale.US)) {
        "flac", "lossless", "sq" -> "flac"
        "320", "320k", "high", "hq" -> "320"
        "128", "128k", "standard" -> "128"
        else -> "highest"
    }

/**
 * 酷狗播放直链原样保留 http/https。
 *
 * 概念版 CDN（`fs.youthandroid2.kugou.com`）不支持 HTTPS：证书域名不匹配，强行抬成
 * https 会握手失败放不出声；普通歌曲的 http 直链同样能正常返回音频。
 * 明文权限只对 `kugou.com` 域名放开，见 `res/xml/network_security_config.xml`。
 */
internal fun kugouStreamUrl(raw: String): String? {
    val value = raw.trim()
    return value.takeIf { it.startsWith("http://") || it.startsWith("https://") }
}