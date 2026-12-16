package com.am.music.playback

import android.net.Uri
import android.os.SystemClock
import com.am.music.data.model.Song

/** 这首歌现在就能播吗：有缓存/下载文件，或者已经带着可用地址。 */
internal fun Song.isPlayable(): Boolean =
    downloadedQuality != null ||
        cachedQuality != null ||
        (uri != Uri.EMPTY && uri.toString().isNotBlank())

/** 补料的结果：能播 / 签不出来 / 别人正在签（这一轮先跳过，不重复请求）。 */
internal sealed interface ResolveResult {
    data class Ready(val song: Song) : ResolveResult
    data object Failed : ResolveResult
    data object Busy : ResolveResult
}

/**
 * 直链解析与进程内缓存。
 *
 * 从 [PlaybackManager] 拆出来的原因：解析只关心「怎么把一首 Song 变成能播的 Song」，
 * 和队列坐标、播放器回调是两件事。这里同时负责：
 * - LRU 缓存签出来的直链（带 TTL，过期重签）；
 * - 同一首正在签时去重（[ResolveResult.Busy]）；
 * - 失败冷却（断网时不重复打同一个接口）。
 *
 * 解析出口由 AppContainer 注入：优先 [queueResolver]（补料专用，返回完整 Song），
 * 否则用 [networkResolver] 签地址再包成 Song。[fallbackResolver] 只在修复 FLAC 时用。
 */
internal class PlaybackResolver {

    /** 缓存下来的可播曲目 + 落库时刻。 */
    private class CachedAudio(val song: Song, val at: Long)

    /** 队列补料的解析出口：把一首「还没有地址」的候选曲解析成可入队的曲目。 */
    var queueResolver: (suspend (Song) -> Song?)? = null

    /**
     * 重新解析直链的出口，由 AppContainer 在仓库建好后注入（播放器不认识网络层）。
     * 传 null 表示这一轮没法自救，只能如实告诉用户失败了。
     */
    var networkResolver: (suspend (Song) -> String?)? = null

    /**
     * 「保底一档」的解析出口（0.7.51）：同一个音源、只降码率（QQ 要 320K mp3）。
     *
     * 只在「当前是 FLAC 直链、又放不出来」时用。QQ 的 FLAC 地址体积大（一首 30MB 起）、
     * 个别机器的解码/解封装对它不友好，这时候换成同源的 mp3 比继续在坏容器上重试有用得多。
     */
    var fallbackResolver: (suspend (Song) -> String?)? = null

    /**
     * 签出来的直链按曲目缓存一小段时间：来回切、拖动排序、跳回去听同一首都不再重签。
     * 直链本身有有效期，所以带 TTL，过期就重新签。
     */
    private val resolvedCache = object : LinkedHashMap<String, CachedAudio>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedAudio>) =
            size > RESOLVE_CACHE_SIZE
    }

    /** 同一首正在签的时刻标记：并发补料不会为同一首歌发两次请求。 */
    private val resolving = mutableSetOf<String>()

    /** 签失败的时刻：短时间内不重复试同一首（断网时尤其重要）。 */
    private val failedAt = HashMap<String, Long>()

    suspend fun resolveForQueue(song: Song): ResolveResult {
        if (song.isPlayable()) return ResolveResult.Ready(song)

        val now = SystemClock.elapsedRealtime()
        // 1) 命中缓存：来回切、拖动排序、跳回去听同一首都不再重签
        resolvedCache[song.key]?.takeIf { now - it.at < RESOLVE_TTL_MS }
            ?.let { return ResolveResult.Ready(it.song) }
        // 2) 刚失败过：短时间内不重复打同一个接口（断网时尤其重要）
        failedAt[song.key]?.let { if (now - it < FAIL_TTL_MS) return ResolveResult.Failed }
        // 3) 同一首已经有人在签：这一轮直接跳过
        if (!resolving.add(song.key)) return ResolveResult.Busy

        try {
            val resolved = queueResolver?.let { resolver ->
                runCatching { resolver(song) }.getOrNull()
            } ?: networkResolver?.let { resolver ->
                runCatching { resolver(song) }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?.let { song.copy(uri = Uri.parse(it), streamUrl = it, cachedQuality = null) }
            }
            return if (resolved != null) {
                resolvedCache[song.key] = CachedAudio(resolved, SystemClock.elapsedRealtime())
                failedAt.remove(song.key)
                ResolveResult.Ready(resolved)
            } else {
                failedAt[song.key] = SystemClock.elapsedRealtime()
                ResolveResult.Failed
            }
        } finally {
            resolving.remove(song.key)
        }
    }

    /** 「我要这一首，现在就播」：只取能播的结果，其它情况交给调用方给提示。 */
    suspend fun resolveOne(song: Song): Song? =
        (resolveForQueue(song) as? ResolveResult.Ready)?.song

    private companion object {
        /** 直链缓存多少首（LRU）：来回切同几首不再重签。 */
        const val RESOLVE_CACHE_SIZE = 24

        /** 直链缓存有效期：太早签的地址可能已经过期。 */
        const val RESOLVE_TTL_MS = 10 * 60 * 1000L

        /** 签失败之后的冷却：这段时间不再试同一首。 */
        const val FAIL_TTL_MS = 60 * 1000L
    }
}
