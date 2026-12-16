package com.am.music.playback

import android.content.SharedPreferences
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.am.music.data.model.Song

/** 播放模式/倍速需要向 [PlaybackManager] 借的播放器动作。 */
internal interface PlaybackModeHost {
    val modeController: MediaController?
    fun modeRebuildWindow(index: Int, song: Song, play: Boolean, positionMs: Long = 0L)
    fun modeSyncState()
    fun modeKickFill()
    fun modeControllerIndexOf(virtualIndex: Int): Int
}

/**
 * 播放模式与倍速。
 *
 * 从 [PlaybackManager] 拆出来：模式决定的是「队列怎么排序、播完往哪走」，
 * 倍速只是播放器的参数；两者都要落 prefs，但和起播/窗口补料不是一件事。
 *
 * 打乱不再交给 Media3（那只会把窗口里那几首打乱，等于反复听同几首），
 * 而是把**虚拟队列里还没听的那一段**洗一遍：后面每一首都随机，且互不重复。
 */
internal class PlaybackModes(
    private val queue: PlaybackQueue,
    private val prefs: SharedPreferences,
    private val queueEditor: PlaybackQueueEditor,
    private val host: PlaybackModeHost,
) {

    var playMode: PlayMode = PlayMode.LIST_LOOP
        private set

    var speed: Float = 1f
        private set

    /** 控制器连上时恢复上次的模式与倍速（顺序与原来一致：先模式，再倍速）。 */
    fun onConnected(connected: MediaController) {
        playMode = savedPlayMode()
        applyMode(connected, playMode)
        speed = prefs.getFloat(KEY_SPEED, 1f)
        connected.setPlaybackSpeed(speed)
    }

    fun setPlayMode(mode: PlayMode) {
        val connected = host.modeController ?: return
        playMode = mode
        applyMode(connected, mode)
        prefs.edit().putString(KEY_PLAY_MODE, mode.name).apply()
        applyQueueOrderingForMode(mode)
        host.modeSyncState()
    }

    /**
     * 倍速。0.75 / 1.0 / 1.25 / 1.5 / 2.0 五档，一次跳一档；到顶回到 0.75。
     *
     * 只改播放器不用重签：倍速是播放器自己的事，和直链、队列都无关。
     * 存进 prefs 是因为「听播客开 1.5×」是习惯，不该每次重开 App 又回到原速。
     */
    fun cycleSpeed() {
        val steps = SPEED_STEPS
        val nextIndex = (steps.indexOfFirst { it == speed } + 1) % steps.size
        setSpeed(steps[nextIndex])
    }

    fun setSpeed(value: Float) {
        speed = value.coerceIn(SPEED_STEPS.first(), SPEED_STEPS.last())
        host.modeController?.setPlaybackSpeed(speed)
        prefs.edit().putFloat(KEY_SPEED, speed).apply()
        host.modeSyncState()
    }

    fun cyclePlayMode() {
        val next = when (playMode) {
            PlayMode.LIST_LOOP -> PlayMode.SINGLE_LOOP
            PlayMode.SINGLE_LOOP -> PlayMode.SHUFFLE
            PlayMode.SHUFFLE -> PlayMode.SEQUENTIAL
            PlayMode.SEQUENTIAL -> PlayMode.LIST_LOOP
        }
        setPlayMode(next)
    }

    private fun savedPlayMode(): PlayMode {
        val name = prefs.getString(KEY_PLAY_MODE, null)
        return PlayMode.entries.firstOrNull { it.name == name } ?: PlayMode.LIST_LOOP
    }

    private fun applyQueueOrderingForMode(mode: PlayMode) {
        if (queue.virtual.size < 2 || queue.index < 0) return
        when (mode) {
            PlayMode.SHUFFLE -> {
                val base = queue.unshuffled ?: queue.virtual
                queue.unshuffled = base
                val curIndex = base.indexOfFirst { it.key == queue.virtual.getOrNull(queue.index)?.key }
                    .takeIf { it >= 0 } ?: queue.index
                // 已经听过的这一段顺序不动，只把后面没听的洗一遍：
                // 当前这首保持原位，切过去之后每一首都是新的
                queue.virtual = base.take(curIndex + 1) + base.drop(curIndex + 1).shuffled()
                queue.index = curIndex
            }
            PlayMode.LIST_LOOP, PlayMode.SEQUENTIAL -> {
                val base = queue.unshuffled ?: return
                val currentKey = queue.virtual.getOrNull(queue.index)?.key
                queue.virtual = base
                queue.index = base.indexOfFirst { it.key == currentKey }.takeIf { it >= 0 } ?: 0
                queue.unshuffled = null
            }
            PlayMode.SINGLE_LOOP -> return
        }
        // 顺序变了：窗口里的坐标跟着重算，但**只是把这几项挪个位置**。
        // 绝不在这里 setMediaItems + prepare——那会把码流丢掉重拉，切换模式就听见一下停顿。
        val connected = host.modeController ?: return
        if (!queueEditor.realignWindowToQueue()) {
            // 极少数情况（当前曲不在窗口里，比如队列刚被外部改过）才退回重建
            val song = queue.virtual.getOrNull(queue.index) ?: return
            val position = connected.currentPosition
            val wasPlaying = connected.isPlaying
            host.modeRebuildWindow(queue.index, song, play = wasPlaying, positionMs = position)
            return
        }
        // 洗牌之后窗口里那几首在新顺序里已经不相邻，留着只会让「下一首」落空、还得现签。
        // 这时候只留正在播的那一首（removeMediaItem 不会打断它），其余交给 kickFill 按新顺序补。
        val orders = queue.win.map { it.vIndex }.sorted()
        val contiguous = orders.isNotEmpty() && orders.last() - orders.first() + 1 == orders.size
        if (!contiguous) {
            val cur = host.modeControllerIndexOf(queue.index)
            if (cur >= 0) {
                for (i in queue.win.indices.reversed()) {
                    if (i == cur) continue
                    runCatching { connected.removeMediaItem(i) }
                    queue.win.removeAt(i)
                }
            }
        }
        host.modeSyncState()
        host.modeKickFill()
    }

    private fun applyMode(controller: MediaController, mode: PlayMode) {
        // 队列推进由我们自己按虚拟队列算，所以播放器只需要「到底了别自己循环」
        controller.shuffleModeEnabled = false
        controller.repeatMode = if (mode == PlayMode.SINGLE_LOOP) {
            Player.REPEAT_MODE_ONE
        } else {
            Player.REPEAT_MODE_OFF
        }
    }

    private companion object {
        const val KEY_PLAY_MODE = "play_mode"
        const val KEY_SPEED = "speed"

        /** 五档倍速，顺序就是循环顺序。 */
        val SPEED_STEPS = floatArrayOf(0.75f, 1f, 1.25f, 1.5f, 2f)
    }
}
