package com.am.music.data.model

/**
 * 歌曲的一段高潮（副歌）。
 *
 * 服务端大多数音源都会返回完整区间；汽水只暴露起唱点时 [endMs] 为 0，
 * 此时 [tentative] 为 true：播放进度条会按 [START_ONLY_ESTIMATE_MS] 估一个
 * 柔和的区间来呈现，但跳转起点仍精确落在 [startMs]。
 */
data class ChorusSpan(
    val startMs: Long,
    val endMs: Long = 0L,
    val tentative: Boolean = false,
) {
    val hasRange: Boolean get() = endMs > startMs

    operator fun contains(positionMs: Long): Boolean =
        hasRange && positionMs in startMs until endMs

    companion object {
        /** 只有起点时用来画「高潮段」的保守长度。 */
        const val START_ONLY_ESTIMATE_MS = 20_000L
    }
}

/**
 * 一首歌的高潮信息：主高潮 + 其余较弱的副歌段（目前各音源接口只返回主段，
 * 结构对齐 NeriPlayer 的 TrackChorus，后续服务端返回多段时无需改 UI）。
 */
data class SongChorus(
    val main: ChorusSpan,
    val others: List<ChorusSpan> = emptyList(),
)
