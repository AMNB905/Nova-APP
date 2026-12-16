package com.am.music.playback

import androidx.media3.session.MediaController
import com.am.music.data.model.Song
import java.io.File

/** 队列推进边界规则需要向 [PlaybackManager] 借的状态与出口。 */
internal interface PlaybackContinuationHost {
    val continueController: MediaController?
    val continueCurrentSong: Song?
    val continueDurationMs: Long
    val continuePlayMode: PlayMode
    val continueIndex: Int
    val continueQueueSize: Int
    val continueItemProgressed: Boolean
    fun continueRequestRepair(song: Song, reason: String)
    fun continueNext()
    fun continueSyncState()
    fun continueToast(text: String)
}

/**
 * 队列推进的边界规则：窗口放到底了往哪走、下载文件被删了怎么改道。
 *
 * 从 [PlaybackManager] 拆出来：这里只有「一首歌结束后 / 文件消失后怎么办」的判定，
 * 不参与正常起播与队列编辑；两条规则都带各自的保护阈值，单独一处好核对。
 */
internal class PlaybackContinuation(
    private val queue: PlaybackQueue,
    private val host: PlaybackContinuationHost,
) {

    /**
     * 窗口放到底了：按虚拟队列往下走。
     *
     * 重要前提（0.7.49）：**这首歌真的播出来过**。
     * 放不出来的曲目（0 秒、解不出帧）ExoPlayer 往往直接给一个 STATE_ENDED，
     * 旧逻辑在这里就无脑 next()，下一首也坏就再 next()——用户看到的就是队列被一首首跳过去。
     * 现在一次都没播出来就「结束」的，按坏曲子处理：原地抢救，绝不前进。
     */
    fun onWindowEnded() {
        val song = host.continueCurrentSong
        if (song != null && !host.continueItemProgressed) {
            host.continueRequestRepair(song, "这首没播出来")
            return
        }
        // 音源被截断（服务端只给了前几秒）：别当这首正常播完。
        // 否则单曲循环会把 3 秒的流重来一遍（听感就是「第 3 秒跳回第 1 秒」），
        // 列表循环则会莫名其妙跳下一首。这种按坏流原地重连一条新直链。
        if (song != null) {
            val played = host.continueDurationMs
            val declared = song.durationMs
            if (declared >= EARLY_END_MIN_MS && played in 1..(declared * 60 / 100)) {
                host.continueRequestRepair(song, "音源不完整")
                return
            }
        }
        when (host.continuePlayMode) {
            PlayMode.SINGLE_LOOP -> {
                host.continueController?.seekTo(0L)
                host.continueController?.play()
            }
            // 顺序播放：播完最后一首就停在这里（按钮仍是播放态，用户自己按上一首）
            PlayMode.SEQUENTIAL -> {
                if (host.continueIndex >= host.continueQueueSize - 1) host.continueSyncState() else host.continueNext()
            }
            else -> host.continueNext()
        }
    }

    /**
     * 下载文件被删（单档或全清）：正在播的就是这个文件时，当场改联网播，
     * 不要等 ExoPlayer 报「文件不存在」，再让用户猜是不是网络问题。
     */
    fun onDownloadFileRemoved(songKey: String?) {
        val song = host.continueCurrentSong ?: return
        if (songKey != null && song.key != songKey) return
        val path = song.localPath ?: return
        if (File(path).exists()) return
        host.continueToast("下载文件已删除，改联网播放…")
        host.continueRequestRepair(song, "下载已删除")
    }

    private companion object {
        /** 判定「音源被截断」的最短声明时长：太短的片段（铃声、试听）本来就这样，不修。 */
        const val EARLY_END_MIN_MS = 30_000L
    }
}