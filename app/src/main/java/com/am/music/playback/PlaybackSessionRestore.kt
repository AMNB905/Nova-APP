package com.am.music.playback

import androidx.media3.session.MediaController
import com.am.music.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 恢复「上次听到哪」需要向 [PlaybackManager] 借的出口。 */
internal interface PlaybackRestoreHost {
    val restoreScope: CoroutineScope
    fun restoreQualityValue(): String
    fun restoreSyncState()
    fun restoreJumpToken(): Int
    fun restoreRebuildWindow(index: Int, song: Song, play: Boolean, positionMs: Long)
    fun restoreNotice(text: String)
}

/**
 * 启动恢复：把上次的歌、队列和位置摆回去（不自动出声）。
 *
 * 只在播放器还是空的时候恢复，避免覆盖「服务还活着、正在播」的现状；
 * 旧直链可能早过期，所以只摆当前这一首，其余等播放时再签。
 */
internal class PlaybackSessionRestore(
    private val queue: PlaybackQueue,
    private val snapshotter: PlaybackSnapshotter,
    private val resolver: PlaybackResolver,
    private val host: PlaybackRestoreHost,
) {

    fun restore(connected: MediaController) {
        snapshotter.enabled = true
        if (connected.mediaItemCount > 0) return
        val snapshot = snapshotter.load() ?: return
        if (snapshot.queue.isEmpty()) return

        // 老版本可能把同一首存了两行：恢复时按 key 去重，队列不变式从这里开始守住
        queue.virtual = snapshot.queue.distinctBy { it.key }
        val anchor = snapshot.queue.getOrNull(snapshot.index) ?: snapshot.queue.first()
        queue.index = queue.virtual.indexOfFirst { it.key == anchor.key }.coerceAtLeast(0)
        queue.unshuffled = null
        queue.win.clear()

        // 只摆当前这一首（其余等播放时再签）：旧直链可能早过期，提前塞进去只会一开机就报错
        val playable = anchor.downloadedQuality != null || anchor.cachedQuality != null ||
            anchor.uri.toString().isNotBlank()
        if (playable) {
            queue.win += WinItem(queue.index, anchor)
            runCatching {
                connected.setMediaItems(
                    listOf(anchor.toMediaItem(host.restoreQualityValue())),
                    0,
                    snapshot.positionMs,
                )
                connected.prepare()
            }
            host.restoreSyncState()
        } else {
            // 恢复要签直链，期间用户可能已经自己点了一首：那这次恢复就作废，别把旧锚点塞回去
            val token = host.restoreJumpToken()
            host.restoreScope.launch {
                val resolved = resolver.resolveOne(anchor)
                if (token != host.restoreJumpToken()) return@launch
                if (resolved != null) {
                    val index = queue.index
                    if (index in queue.virtual.indices) {
                        queue.virtual = queue.virtual.toMutableList().apply { set(index, resolved) }
                    }
                    host.restoreRebuildWindow(index, resolved, play = false, positionMs = snapshot.positionMs)
                } else {
                    host.restoreNotice("上次这首歌没恢复出来，点一首重新开始")
                }
            }
        }
    }
}