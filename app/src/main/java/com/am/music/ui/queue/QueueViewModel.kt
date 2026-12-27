package com.am.music.ui.queue

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.playback.PlayMode
import com.am.music.playback.PlaybackNotice
import com.am.music.playback.PlaybackState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class QueueViewModel(private val container: AppContainer) : ViewModel() {

    val playbackState: StateFlow<PlaybackState> = container.playbackManager.state

    fun playAt(index: Int) = container.playbackManager.playAt(index)
    fun removeAt(index: Int) = container.playbackManager.removeFromQueue(index)
    fun insert(index: Int, song: com.am.music.data.model.Song) =
        container.playbackManager.insertIntoQueue(song, index)
    /** 拖动排序：按绝对下标把第 from 首挪到第 to 位。拖动途中只改本地队列，松手再提交。 */
    fun move(from: Int, to: Int) =
        container.playbackManager.moveInQueueLocal(from, to)
    /** 播放模式：随机 / 列表循环 / 单曲循环 / 顺序播放。 */
    fun setPlayMode(mode: PlayMode) = container.playbackManager.setPlayMode(mode)
    /** 松手提交：本地播放器先对齐；在一起听里还要把新顺序推给房间，否则下一轮就被房间盖回去。 */
    fun commitOrder() {
        container.playbackManager.commitQueueOrder()
        val room = container.accountManager.listenRoom.value ?: return
        if (room.queue.isEmpty()) return
        val me = container.accountManager.session.value?.id.orEmpty()
        val host = room.hostUid.ifBlank { room.members.firstOrNull()?.id.orEmpty() }
        if (me.isBlank() || me != host) {
            // 一起听的队列以房间为准：成员这边拖完直接弹回房主的顺序，并说明原因
            container.playbackManager.syncQueue(room.queue, room.currentIndex.coerceIn(0, room.queue.lastIndex))
            PlaybackNotice.brief("一起听中，播放顺序由房主调整")
            return
        }
        val queue = container.playbackManager.state.value.queue
        if (queue.map { it.key } == room.queue.map { it.key }) return
        // 请求落地前按住本地顺序，别被轮询拿回来的旧队列盖回去
        container.listenSync.holdLocalQueue()
        viewModelScope.launch {
            runCatching {
                // 服务端 songKey 是「id|source」，不能用 Song.key（「source:id」）
                container.accountManager.listenReorder(
                    room.code,
                    queue.map { it.id + "|" + (it.platform?.key ?: "local") },
                )
            }
            container.listenSync.releaseLocalQueue()
        }
    }
    fun clear() = container.playbackManager.clearQueue()
}
