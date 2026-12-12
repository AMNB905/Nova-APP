package com.am.music.data.online

/**
 * `/api/quality/probe` 的单档结果。
 *
 * 服务端是「逐档去要播放地址 + Range 量真实文件大小」得出的，所以这里的 [bitrate]
 * 和 [size] 是实测值，不是上游标的「320K/无损」。为什么重要：平台把无损降成 320、
 * 把 320 降成 128 是常态，只有体积 ÷ 时长不会骗人。
 */
data class QualityTier(
    /** 归一化档位：hires / flac / 320 / 128 / aac / spatial / auto。 */
    val quality: String,
    val label: String,
    /** 实际容器：flac / mp3 / m4a / auto。 */
    val ext: String,
    /** 完整音轨真实可播——选档以它为准。 */
    val available: Boolean,
    /** 能取到音频，但可能是试听片段或降码率。 */
    val playable: Boolean,
    /** 明确只有试听片段。 */
    val trial: Boolean,
    /** 实测码率（bps）。 */
    val bitrate: Int,
    /** 实测文件字节。 */
    val size: Long,
    /** 上游原始档位/前缀，排障用（QQ 的 M800、网易的 exhigh 等）。 */
    val native: String?,
    val note: String?,
)

/** 一首歌的整份探测结论。 */
data class QualityReport(
    val tiers: List<QualityTier>,
    /** 真实可用的最高档，全不可用时为空。 */
    val best: String = "",
    val playable: Boolean = true,
    val note: String? = null,
) {
    fun tier(quality: String): QualityTier? = tiers.firstOrNull { it.quality == quality }

    /** 下载/保存要用的档位：把 hires 折成 flac、aac 折成 128，其余原样。 */
    fun downloadQuality(fallback: String): String = when (best) {
        "hires", "flac" -> "flac"
        "320" -> "320"
        "128", "aac" -> "128"
        else -> fallback
    }

    /** 展示用：无损那两档合并成一行（有超清就显示超清）。 */
    fun losslessTier(): QualityTier? =
        tier("hires")?.takeIf { it.available } ?: tier("flac")
}
