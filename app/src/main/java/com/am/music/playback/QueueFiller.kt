package com.am.music.playback

import androidx.media3.session.MediaController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 窗口补料：围绕当前曲目把 Media3 手里的那一段铺开。
 *
 * 前面留 [BEHIND] 首（保证「上一首」一点就响），后面留 [AHEAD] 首
 * （正常播放时下一首永远已经签好）。补料只在「真的不够用」时才跑，
 * 而且每次只补一首——一首歌一次请求，切歌频率再高也不会排队打接口。
 */
internal class QueueFiller(
    private val scope: CoroutineScope,
    private val queue: PlaybackQueue,
    private val resolver: PlaybackResolver,
    private val controller: () -> MediaController?,
    private val qualityValue: () -> String,
    private val onStateChanged: () -> Unit,
    private val onWindowNeedsRebuild: (Int) -> Unit,
    private val onQueueCleared: () -> Unit,
) {

    /** 同一时刻只跑一条补料，避免并发 append 把顺序打乱。 */
    private var fillJob: Job? = null

    fun kick() {
        if (fillJob?.isActive == true) return
        if (controller() == null) return
        if (queue.index < 0 || queue.virtual.isEmpty()) return
        fillJob = scope.launch {
            while (isActive) {
                val progressed = fillGap() or fillBehind() or fillAhead()
                if (!progressed) break
            }
        }
    }

    fun cancel() {
        fillJob?.cancel()
    }

    /**
     * 补齐窗口中间的空档。
     *
     * 窗口只缓存当前附近几首（[BEHIND]+[AHEAD]），重排之后可能有一首从窗口外被拖进这个范围：
     * 只往队尾补（[fillAhead]）会直接跳过它，听感就是「拖了这一首，播到它却不见了」。
     * 这里按 vIndex 找到当前范围内第一个缺位，签好后就地插到窗口对应位置。
     */
    private suspend fun fillGap(): Boolean {
        val connected = controller() ?: return false
        val vIndex = queue.index
        if (queue.controllerIndexOf(vIndex) < 0) return false
        val from = (vIndex - BEHIND).coerceAtLeast(0)
        val to = (vIndex + AHEAD).coerceAtMost(queue.virtual.lastIndex)
        if (from > to) return false
        val present = queue.win.map { it.vIndex }.toSet()
        // 缺位按「离当前这首多远」排：先把下一首补出来，再往前补。
        // 以前从最靠前的缺位开始补，排序后最要紧的「下一首」排在最后一个签，
        // 歌短一点就来不及，播完还是跳了别的歌。
        val missing = (from..to)
            .filter { it !in present }
            .minByOrNull { kotlin.math.abs(it - vIndex) * 2 + if (it < vIndex) 1 else 0 }
            ?: return false
        val candidate = queue.virtual.getOrNull(missing) ?: return false
        val resolved = withContext(Dispatchers.IO) { resolver.resolveForQueue(candidate) }
        return when (resolved) {
            ResolveResult.Busy -> false
            ResolveResult.Failed -> {
                dropVirtual(missing)
                true
            }
            is ResolveResult.Ready -> {
                // 签的过程中队列可能又变了：按 key 重新定位，找不到就交给下一轮
                val at = queue.virtual.indexOfFirst { it.key == candidate.key }
                if (at < 0) return true
                val insertAt = queue.win.indexOfFirst { it.vIndex > at }.let { if (it < 0) queue.win.size else it }
                queue.win.add(insertAt, WinItem(at, resolved.song))
                runCatching {
                    connected.addMediaItems(insertAt, listOf(resolved.song.toMediaItem(qualityValue())))
                }
                onStateChanged()
                true
            }
        }
    }

    /** 前向补料：队尾离当前不足 AHEAD 首，就按虚拟顺序往下签。 */
    private suspend fun fillAhead(): Boolean {
        val connected = controller() ?: return false
        val nearest = queue.controllerIndexOf(queue.index)
        if (nearest < 0) return false
        val resolvedAhead = queue.win.size - 1 - nearest
        if (resolvedAhead >= AHEAD) return false
        val end = queue.win.maxOfOrNull { it.vIndex } ?: queue.index
        val next = end + 1
        if (next > queue.virtual.lastIndex) return false

        val candidate = queue.virtual[next]
        val resolved = withContext(Dispatchers.IO) { resolver.resolveForQueue(candidate) }
        when (resolved) {
            // 别人正在签它：这一轮先停，等下一次 kick
            ResolveResult.Busy -> return false
            ResolveResult.Failed -> {
                // 签不出来（版权/网络）就把这首摘掉，别在队列里摆一首永远放不了的歌
                dropVirtual(next)
                return true
            }
            is ResolveResult.Ready -> {
                queue.win += WinItem(next, resolved.song)
                connected.addMediaItems(listOf(resolved.song.toMediaItem(qualityValue())))
                onStateChanged()
                return true
            }
        }
    }

    /** 后向补料：队头离当前不足 BEHIND 首，就往前签，让「上一首」也能一点就响。 */
    private suspend fun fillBehind(): Boolean {
        val connected = controller() ?: return false
        val start = queue.win.minOfOrNull { it.vIndex } ?: queue.index
        val resolvedBehind = queue.controllerIndexOf(queue.index)
        if (resolvedBehind >= BEHIND) return false
        val prev = start - 1
        if (prev < 0) return false

        val candidate = queue.virtual[prev]
        val resolved = withContext(Dispatchers.IO) { resolver.resolveForQueue(candidate) }
        when (resolved) {
            ResolveResult.Busy -> return false
            ResolveResult.Failed -> {
                dropVirtual(prev)
                return true
            }
            is ResolveResult.Ready -> {
                queue.win.add(0, WinItem(prev, resolved.song))
                connected.addMediaItems(0, listOf(resolved.song.toMediaItem(qualityValue())))
                onStateChanged()
                return true
            }
        }
    }

    /** 从队列里摘掉一首（解析失败用）。窗口里若有它，一起摘；坐标靠 key 重算。 */
    private fun dropVirtual(index: Int) {
        if (index !in queue.virtual.indices) return
        val connected = controller() ?: return
        queue.virtual = queue.virtual.toMutableList().apply { removeAt(index) }

        val winPos = queue.win.indexOfFirst { it.vIndex == index }
        if (winPos >= 0) {
            queue.win.removeAt(winPos)
            runCatching { connected.removeMediaItem(winPos) }
        }
        if (queue.index >= queue.virtual.size) queue.index = queue.virtual.lastIndex
        if (index < queue.index) queue.index--
        queue.reindexWindowByKey()
        if (queue.virtual.isEmpty()) {
            onQueueCleared()
            return
        }
        if (queue.win.isEmpty()) {
            // 窗口被摘空了：围着当前位置重建
            onWindowNeedsRebuild(queue.index)
        }
        onStateChanged()
    }

    private companion object {
        /**
         * 后面常备几首已签好的：正常播放永远不断档。
         * 3 首 ≈ 十几分钟，够用又不至于一次性打太多接口。
         */
        const val AHEAD = 3

        /** 前面备 1 首：按「上一首」是一点就响；再往前就现签。 */
        const val BEHIND = 1
    }
}
