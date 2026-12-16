package com.am.music.playback

import androidx.media3.session.MediaController
import com.am.music.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 队列编辑需要向 [PlaybackManager] 借的播放器与状态出口。 */
internal interface QueueEditorHost {
    val queueController: MediaController?
    val queueScope: CoroutineScope
    val queueCurrentSong: Song?
    fun queueQualityValue(): String
    fun queueSyncState()
    fun queuePublishOnly()
    fun queueKickFill()
    fun queueKickFillCancel()
    fun queuePlayContext(songs: List<Song>, index: Int)
    fun queueJumpTo(index: Int)
    fun queueRebuildAt(index: Int)
}

/**
 * 队列编辑：删除 / 撤销删除 / 拖动排序 / 外部整队替换 / 插队 / 批量续载。
 *
 * 只动虚拟队列和窗口坐标；播放器调用（moveMediaItem / addMediaItems / seek）
 * 都收口在这里，避免每个入口各自拼一套坐标换算。
 */
internal class PlaybackQueueEditor(
    private val queue: PlaybackQueue,
    private val resolver: PlaybackResolver,
    private val host: QueueEditorHost,
) {

    /** 「下一首」补位：拖动排序后单独一条，不和补料抢锁。 */
    private var nextReadyJob: Job? = null

    fun removeFromQueue(index: Int) {
        if (index !in queue.virtual.indices) return
        val connected = host.queueController ?: return
        val wasCurrent = index == queue.index
        queue.virtual = queue.virtual.toMutableList().apply { removeAt(index) }
        // 窗口里对应的那一项先按「旧坐标」摘掉，再统一重算坐标；
        // 顺序反了的话 controllerIndexOf(vIndex) 会拿到 -1，删当前曲必然走重建窗口（断一下音）。
        val cIndex = queue.win.indexOfFirst { it.vIndex == index }
        if (cIndex >= 0) {
            queue.win.removeAt(cIndex)
            runCatching { connected.removeMediaItem(cIndex) }
        }
        if (wasCurrent) queue.index = index.coerceAtMost(queue.virtual.lastIndex)
        else if (index < queue.index) queue.index--
        queue.reindexWindowByKey()
        if (queue.virtual.isEmpty()) {
            clearQueue()
            return
        }
        if (wasCurrent) {
            val nextSong = queue.virtual.getOrNull(queue.index)
            if (nextSong != null) {
                val inWin = queue.controllerIndexOf(queue.index)
                if (inWin >= 0) {
                    connected.seekTo(inWin, 0L)
                    connected.play()
                } else {
                    host.queueJumpTo(queue.index)
                }
            }
        }
        host.queueSyncState()
        host.queueKickFill()
    }

    /** 撤销删除：按原位置塞回队列，不打断正在播的那首（窗口在下一次补料时自然对齐）。 */
    fun insertIntoQueue(song: Song, index: Int) {
        if (index !in 0..queue.virtual.size) return
        queue.virtual = queue.virtual.toMutableList().apply { add(index, song) }
        if (index <= queue.index) queue.index++
        queue.reindexWindowByKey()
        host.queueSyncState()
        host.queueKickFill()
    }

    /**
     * 拖动排序途中的每一步：只动虚拟队列和 UI，不碰播放器。
     *
     * 以前每越过半行就调一次 moveMediaItem + syncState：一次拖动要发十几轮 binder
     * （moveMediaItem、isPlaying、currentPosition、duration），主线程被这些同步调用
     * 卡住，卡片就跟不上手指——手感上就是「脱手」。排序真正落到播放器只在松手时做一次。
     */
    fun moveInQueueLocal(from: Int, to: Int) {
        if (from == to) return
        if (from !in queue.virtual.indices || to !in 0..queue.virtual.size) return
        val currentKey = queue.virtual.getOrNull(queue.index)?.key
        queue.virtual = queue.virtual.toMutableList().apply {
            val song = removeAt(from)
            add(to.coerceIn(0, size), song)
        }
        queue.index = queue.virtual.indexOfFirst { it.key == currentKey }
            .takeIf { it >= 0 } ?: queue.index
        host.queuePublishOnly()
    }

    /**
     * 松手时收尾：把播放器窗口的顺序对齐到新队列。
     *
     * 只「重排窗口里已有的几首」是不够的：窗口只缓存当前上下几首，把窗外的歌拖到
     * 下一首时它根本没在播放器里，播完照样跳原来的下一首（听感就是「排序没生效」）。
     * 所以这里先补「下一首」，再让补料把窗口铺满。
     */
    fun commitQueueOrder() {
        realignWindowToQueue()
        ensureNextReady()
        host.queueSyncState()
        host.queueKickFill()
    }

    /**
     * 外部把整条队列换掉（一起听：别人加歌 / 删歌 / 排序之后服务端下来的新队列）。
     *
     * 和 [PlaybackManager.playContext] 的区别是**不打断当前这首**：只要它还在新队列里，
     * 就原地继续放，位置、播放态、已签好的地址全都不动，只把队列本身换掉并按 key 重新对齐窗口。
     * 之前一起听只切歌不换队列，播放器里始终只有进房那一首，唱完自然就「单曲循环」了。
     */
    fun syncQueue(songs: List<Song>, index: Int) {
        val connected = host.queueController ?: return
        val deduped = songs.distinctBy { it.key }
        if (deduped.isEmpty()) return
        val current = host.queueCurrentSong
        // 当前这首不在新队列里（例如被移除了）：没得救，按新队列重新起播
        val keepIndex = if (current == null) -1 else deduped.indexOfFirst { it.key == current.key }
        if (current == null || keepIndex < 0) {
            host.queuePlayContext(deduped, index)
            return
        }
        // 已经签好地址的曲目沿用下来，避免「加一首歌就把整队重新签一遍」；
        // 时长按「已知值优先」合并——一起听从服务端拿回来的队列经常带 0，不能盖掉本机实测值。
        val merged = deduped.map { fresh ->
            val playable = queue.virtual.firstOrNull { it.key == fresh.key && it.isPlayable() }
            val known = queue.virtual.firstOrNull { it.key == fresh.key }?.durationMs ?: 0L
            val base = playable ?: fresh
            if (known > base.durationMs) base.copy(durationMs = known) else base
        }
        val sameQueue = merged.size == queue.virtual.size && merged.indices.all {
            merged[it].key == queue.virtual[it].key && merged[it].durationMs == queue.virtual[it].durationMs
        }
        if (sameQueue && queue.index == keepIndex) return

        queue.virtual = merged
        queue.index = keepIndex
        // 新队列里已经没有的歌，从播放器窗口里一并摘掉（从后往前删，坐标不串）
        for (pos in queue.win.indices.reversed()) {
            if (merged.none { it.key == queue.win[pos].song.key }) {
                runCatching { connected.removeMediaItem(pos) }
                queue.win.removeAt(pos)
            }
        }
        queue.reindexWindowByKey()
        // 顺序也变了：把播放器窗口就地挪成新顺序（moveMediaItem，不重建、不打断当前这首）。
        // 以前这里只摘掉被删的歌、不重排窗口，队列看着变了，下一首仍按旧顺序走——
        // 一起听拖动排序「不生效」就是这么来的。
        realignWindowToQueue()
        if (queue.controllerIndexOf(queue.index) < 0) {
            // 窗口被摘空了 / 当前这首丢了：围着它重建（会短暂重拉一次码流）
            host.queueRebuildAt(queue.index)
        } else {
            // 新顺序里的「下一首」可能刚才根本不在这段窗口里：先把它补进来
            ensureNextReady()
            host.queueSyncState()
            host.queueKickFill()
        }
    }

    /**
     * 队列顺序变了之后，让播放器里那一小段窗口跟着排好——**不重建、不 prepare**。
     *
     * 以前顺序一变就 rebuildWindow(只放当前一首 + prepare)，在线曲目等于把码流扔掉重拉，
     * 听感就是「切一下模式，停半秒，再响」。moveMediaItem 是就地挪，正在播的那首不停。
     * 返回 false 表示窗口里根本没有当前这首（只能交给调用方重建）。
     */
    fun realignWindowToQueue(): Boolean {
        val connected = host.queueController ?: return false
        queue.reindexWindowByKey()
        if (queue.controllerIndexOf(queue.index) < 0) return false
        if (queue.win.size > 1) {
            val target = queue.win.sortedBy { it.vIndex }
            if (target.map { it.song.key } != queue.win.map { it.song.key }) {
                // 选择排序：窗口只有十几项，最多几次 moveMediaItem
                for (i in target.indices) {
                    if (queue.win[i].song.key == target[i].song.key) continue
                    val fromPos = queue.win.indexOfFirst { it.song.key == target[i].song.key }
                    if (fromPos < 0) continue
                    runCatching { connected.moveMediaItem(fromPos, i) }
                    val item = queue.win.removeAt(fromPos)
                    queue.win.add(i, item)
                }
            }
        }
        return true
    }

    /**
     * 保证「播完当前这首之后该放的那首」真的躺在播放器里。
     *
     * ExoPlayer 只会顺着它自己的播放列表往下走，而播放列表（[PlaybackQueue.win]）只缓存当前附近几首。
     * 拖动排序把一首窗外的歌拖成「下一首」时，[realignWindowToQueue] 只能在已有项里排序，
     * 播放器根本不知道这首的存在，播完仍旧跳回原来的顺序——用户看到队列 UI 变了、
     * 实际播放顺序没变，就是这么来的。
     *
     * 这里按虚拟顺序取当前 + 1：不在窗口里就签好它、插到当前项后面（不重建、不断播），
     * 插进去以后它就是播放器眼里的「下一首」。
     */
    private fun ensureNextReady() {
        val connected = host.queueController ?: return
        if (queue.index < 0) return
        val next = queue.virtual.getOrNull(queue.index + 1) ?: return
        // 已经在窗口里：排好序之后它本来就紧挨着当前这首，不用管
        if (queue.win.any { it.song.key == next.key }) return
        if (queue.controllerIndexOf(queue.index) < 0) return
        nextReadyJob?.cancel()
        nextReadyJob = host.queueScope.launch {
            val resolved = withContext(Dispatchers.IO) { resolver.resolveForQueue(next) }
            if (resolved !is ResolveResult.Ready) return@launch
            // 签的过程中队列可能又变了：重新按 key 定位，确认它还是「下一首」
            val at = queue.virtual.indexOfFirst { it.key == next.key }
            if (at < 0 || at != queue.index + 1) return@launch
            if (queue.win.any { it.song.key == next.key }) return@launch
            val current = queue.controllerIndexOf(queue.index)
            if (current < 0) return@launch
            queue.win.add(current + 1, WinItem(at, resolved.song))
            runCatching {
                connected.addMediaItems(current + 1, listOf(resolved.song.toMediaItem(host.queueQualityValue())))
            }
            host.queueSyncState()
            host.queueKickFill()
        }
    }

    fun moveInQueue(from: Int, to: Int) {
        if (from == to) return
        // to 允许等于 size：插到队尾（playNext 在「当前是最后一首」时会走到这个位置）
        if (from !in queue.virtual.indices || to !in 0..queue.virtual.size) return
        val currentKey = queue.virtual.getOrNull(queue.index)?.key
        queue.virtual = queue.virtual.toMutableList().apply {
            val song = removeAt(from)
            add(to.coerceIn(0, size), song)
        }
        // 当前曲目在队列里的位置可能被拖动改掉，跟着它走
        queue.index = queue.virtual.indexOfFirst { it.key == currentKey }
            .takeIf { it >= 0 } ?: queue.index

        val connected = host.queueController ?: return
        val fromWin = queue.win.indexOfFirst { it.vIndex == from }
        val toWin = queue.win.indexOfFirst { it.vIndex == to }
        if (fromWin >= 0 && toWin >= 0) {
            runCatching { connected.moveMediaItem(fromWin, toWin) }
            val item = queue.win.removeAt(fromWin)
            queue.win.add(toWin, item)
        }
        queue.reindexWindowByKey()
        host.queueSyncState()
    }

    /** 插队播放：把这首塞到当前曲目后面，下一首就放它。 */
    fun playNext(song: Song) {
        if (queue.index < 0) {
            host.queuePlayContext(listOf(song), 0)
            return
        }
        host.queueScope.launch {
            val resolved = resolver.resolveOne(song)
            if (resolved == null) {
                PlaybackNotice.brief(if (song.isOnline) "连不上服务器，检查下网络" else "这首没有可播地址")
                return@launch
            }
            val insertAt = (queue.index + 1).coerceIn(0, queue.virtual.size)
            // 这首已经在队列里了：挪过去，而不是再复制一行。
            // 队列里出现两行同 key 会同时毁两件事——列表 key 冲突（直接崩），拖动也会指错行
            val existing = queue.virtual.indexOfFirst { it.key == resolved.key }
            if (existing >= 0) {
                if (existing == queue.index) {
                    PlaybackNotice.brief("正在放的就是这首")
                    return@launch
                }
                val currentAfterRemoval = if (existing < queue.index) queue.index - 1 else queue.index
                moveInQueue(existing, currentAfterRemoval + 1)
                PlaybackNotice.brief("已插到下一首：${resolved.title}")
                return@launch
            }
            queue.virtual = queue.virtual.toMutableList().apply { add(insertAt, resolved) }
            if (insertAt <= queue.index) queue.index++
            queue.reindexWindowByKey()

            val connected = host.queueController ?: return@launch
            val currentC = queue.controllerIndexOf(queue.index)
            if (currentC >= 0) {
                // 直接插到播放器中当前项的后面：不重建、不断播，下一首立刻是它
                queue.win.add(currentC + 1, WinItem(insertAt, resolved))
                runCatching {
                    connected.addMediaItems(
                        currentC + 1,
                        listOf(resolved.toMediaItem(host.queueQualityValue())),
                    )
                }
            }
            PlaybackNotice.brief("已插到下一首：${resolved.title}")
            host.queueSyncState()
        }
    }

    /**
     * 批量续载：把新一批**接到队列末尾**（不是当前歌后面）。
     *
     * 汽水推荐流用这一条。以前实现是「插到当前曲目后面」（`insertV = vIndex + 1`），
     * 用户正在听第 3 首，新拉到的 6 首直接顶到第 4 首开始，把原本排好的歌全挤到后面——
     * 听感上就是「新歌乱插队」。现在只往后接，顺序永远是你看到的那个顺序。
     *
     * 只动虚拟队列，不当场逐首签直链：窗口补料会按需把队尾几首签好，
     * 既不浪费请求，也不会因为某首签不出来卡住整批。
     */
    fun appendToQueue(songs: List<Song>) {
        if (songs.isEmpty()) return
        if (queue.index < 0 || queue.virtual.isEmpty()) {
            host.queuePlayContext(songs, 0)
            return
        }
        val known = queue.virtual.mapTo(HashSet()) { it.key }
        val fresh = songs.filter { it.key !in known }
        if (fresh.isEmpty()) return
        queue.virtual = queue.virtual + fresh
        queue.reindexWindowByKey()
        host.queueSyncState()
        host.queueKickFill()
    }

    fun clearQueue() {
        val connected = host.queueController ?: return
        queue.virtual = emptyList()
        queue.index = -1
        queue.win.clear()
        queue.unshuffled = null
        host.queueKickFillCancel()
        connected.clearMediaItems()
        host.queueSyncState()
    }
}
