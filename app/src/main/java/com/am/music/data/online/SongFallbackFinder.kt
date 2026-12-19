package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.data.model.SongExactMatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs

/**
 * 「原音源放不出来时，别的音源有没有同一首」的兜底探测。
 *
 * 触发时机只有一个：当前这首歌在原音源上确实无法播放（起播时解析不出地址，
 * 或播放失败后同源重取仍未救回来）。正常切歌 / 预加载绝不会走到这里。
 *
 * 匹配口径（0.8.32 收紧）：**歌名和作者都要完全一致**（见 [SongExactMatch]），
 * 不接受「同名不同歌手」「去掉版本后缀后相同」「歌手包含就算」这类近似匹配。
 * 宁可找不到，也不替用户换成另一个版本。
 *
 * 几个刻意的取舍：
 * - 只搜其余音源、每个平台只看前 [MAX_CANDIDATES_PER_PLATFORM] 条，控制等待时间；
 * - 调用方可以传 [exclude]（已经试过并失败的平台），避免在原音源之间来回换；
 * - 结果按 songKey 缓存 [CACHE_TTL_MS]：同一首连着失败两次不必重新搜一遍。
 */
class SongFallbackFinder(
    private val search: suspend (keyword: String, platform: OnlinePlatform) -> List<Song>,
    private val resolve: suspend (Song) -> Song?,
) {

    constructor(repository: OnlineMusicRepository) : this(repository::search, repository::resolve)

    private companion object {
        const val CACHE_TTL_MS = 10 * 60 * 1000L
        const val MAX_CANDIDATES_PER_PLATFORM = 10
    }

    private data class Hit(val candidate: Song?, val at: Long)

    private val cache = HashMap<String, Hit>()

    /**
     * 在其余音源里找歌名、作者完全一致且能解析出播放地址的同款；找不到返回 null。
     * [exclude] 里的音源（通常包含原音源和本次播放已经失败过的音源）不会再被搜到。
     */
    suspend fun find(song: Song, exclude: Set<OnlinePlatform> = emptySet()): Song? {
        val origin = song.platform ?: return null
        if (song.title.isBlank() || song.artist.isBlank()) return null
        // 酷狗标准版/概念版已合并为一个入口，换源时按统一后的平台判断是否已经试过
        val excludedUnified = (exclude + origin).map { it.unified() }.toSet()
        val now = System.currentTimeMillis()

        synchronized(cache) {
            cache[song.key]?.let { hit ->
                if (now - hit.at < CACHE_TTL_MS) {
                    val cached = hit.candidate
                    if (cached == null) return null
                    if (cached.platform?.unified() !in excludedUnified) return cached
                }
            }
        }

        val keyword = "${song.title} ${song.artist}".trim()
        if (keyword.isBlank()) return null
        val platforms = OnlinePlatform.primaryEntries
            .filter { it.unified() !in excludedUnified }
            .sortedBy { order(it) }

        val found = coroutineScope {
            val jobs = platforms.map { platform ->
                async { searchPlatform(song, platform) }
            }
            try {
                var result: Song? = null
                // 按固定偏好顺序取结果：并行发起省时间，但优先级高的平台先落地就用它
                for (job in jobs) {
                    val hit = job.await()
                    if (hit != null) {
                        result = hit
                        break
                    }
                }
                result
            } finally {
                jobs.forEach { it.cancel() }
            }
        }
        synchronized(cache) { cache[song.key] = Hit(found, System.currentTimeMillis()) }
        return found
    }

    /** 优先顺序：网易 → QQ → 汽水 → 波点 → 酷狗（标准版/概念版已合并）。 */
    private fun order(platform: OnlinePlatform): Int = when (platform) {
        OnlinePlatform.NETEASE -> 0
        OnlinePlatform.QQ -> 1
        OnlinePlatform.QISHUI -> 2
        OnlinePlatform.BODIAN -> 3
        OnlinePlatform.KUGOU -> 4
        OnlinePlatform.KUGOU_CONCEPT -> 4
    }

    private suspend fun searchPlatform(song: Song, platform: OnlinePlatform): Song? {
        val candidates = try {
            search("${song.title} ${song.artist}".trim(), platform)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
        val exact = candidates.asSequence()
            .take(MAX_CANDIDATES_PER_PLATFORM)
            .filter { it.platform?.unified() == platform.unified() && SongExactMatch.sameSong(song, it) }
            .sortedBy { durationDistance(song, it) }
            .toList()
        for (candidate in exact) {
            val resolved = try {
                resolve(candidate)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (resolved != null) return resolved
        }
        return null
    }

    /** 同歌名同作者偶尔有多个条目（不同专辑），时长相符的那条更可信。 */
    private fun durationDistance(song: Song, candidate: Song): Long =
        if (song.durationMs > 0L && candidate.durationMs > 0L) {
            abs(song.durationMs - candidate.durationMs)
        } else {
            Long.MAX_VALUE / 2
        }
}