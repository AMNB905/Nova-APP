package com.am.music.playback

import androidx.media3.session.MediaController
import com.am.music.data.model.Song
import com.am.music.ui.components.PlaybackPending
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 起播/切歌需要向 [PlaybackManager] 借的播放器与状态出口。 */
internal interface PlaybackStarterHost {
    val starterController: MediaController?
    val starterScope: CoroutineScope
    val starterPlayMode: PlayMode
    fun starterQualityValue(): String
    fun starterGate(): String?
    fun starterSyncState()
    fun starterKickFill()
    fun starterResetRepair(songKey: String)
}

/**
 * 起播与切歌：整队起播、按序号跳、上/下一首、重建窗口。
 *
 * 只动虚拟队列与窗口坐标，播放器调用（setMediaItems / prepare / play / seek）
 * 都收口在这里，保证「先摆坐标、再动播放器」的顺序与拆分前一致。
 */
internal class PlaybackStarter(
    private val queue: PlaybackQueue,
    private val resolver: PlaybackResolver,
    private val host: PlaybackStarterHost,
) {

    /** 连续快速切歌时作废旧的那几次「先签直链再落地」，只有最后一次算数。 */
    var jumpToken: Int = 0
        private set

    /** 切歌代次：任何一次 playContext / jumpTo 都会自增，异步回调据此判断自己是否过期。 */
    val switchEpoch: Long get() = jumpToken.toLong()

    /**
     * 从某个列表的第 [index] 首起播，整条列表都成为队列。
     *
     * [anchor] 是已经签好直链的那一首（调用方通常已经解析过，避免再等一次）。
     * 列表里的其它曲目可以没有地址，需要时再签——队列因此一开始就是完整的。
     */
    fun playContext(songs: List<Song>, index: Int, anchor: Song? = null) {
        // 用户主动起播 / 切队列：换源尝试记录清零
        resolver.clearSourceAttempts()
        startContext(songs, index, anchor)
    }

    private fun startContext(songs: List<Song>, index: Int, anchor: Song? = null) {
        host.starterGate()?.let { PlaybackNotice.brief(it); return }
        if (songs.isEmpty()) return
        val safeIndex = index.coerceIn(0, songs.lastIndex)
        // 队列里同一首只能有一行：两条相同 key 会让队列列表炸 key 冲突，拖动也会指错行
        val deduped = songs.distinctBy { it.key }
        val base = deduped.indexOfFirst { it.key == songs[safeIndex].key }.coerceAtLeast(0)
        // 换队列时把已经知道的时长带过去：一起听房间的曲目元数据经常是 0，
        // 但本机播放器早就从码流里拿到了真实长度，不能被一份新队列又冲掉。
        val knownDurations = queue.virtual.associate { it.key to it.durationMs }
        val prepared = deduped.map { s ->
            val known = knownDurations[s.key] ?: 0L
            if (known > s.durationMs) s.copy(durationMs = known) else s
        }.toMutableList().apply {
            anchor?.let { a ->
                val kept = this[base].durationMs
                this[base] = if (a.durationMs <= 0L && kept > 0L) a.copy(durationMs = kept) else a
            }
        }

        val song = prepared[base]
        // 用户重新点了这首：把它的修复预算清零，允许再抢救一次
        host.starterResetRepair(song.key)
        if (!song.isPlayable()) {
            // 连被点的那一首都还没有地址：先签它，签出来再走正常流程。
            // 期间用户又点了别的（jumpToken 变了）就作废，别把播放拽回旧选择
            val anchorIndex = base
            val token = ++jumpToken
            host.starterScope.launch {
                val resolved = resolver.resolveOne(song)
                if (token != jumpToken) return@launch
                if (resolved == null) {
                    // 原音源连地址都签不出来：同样算「原音源无法播放」，自动去别的音源找完全一致的同款
                    PlaybackNotice.brief("原音源放不出来，正在找其他音源…")
                    val alt = try {
                        resolver.findExactOtherSource(song)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    if (token != jumpToken) return@launch
                    if (alt != null && alt.isPlayable()) {
                        PlaybackNotice.brief("原音源放不出来，已自动换到${alt.platform?.label ?: "其他音源"}")
                        val switched = prepared.toMutableList().apply { set(anchorIndex, alt) }
                        startContext(switched, anchorIndex, alt)
                    } else {
                        PlaybackNotice.brief(
                            if (song.isOnline) "连不上服务器，检查下网络" else "没可播地址：离线只能放缓存/本地的歌"
                        )
                    }
                    return@launch
                }
                startContext(prepared, anchorIndex, resolved)
            }
            return
        }

        val connected = host.starterController ?: return
        queue.virtual = prepared
        queue.index = base
        queue.unshuffled = null
        jumpToken++
        queue.win.clear()
        queue.win += WinItem(base, song)
        connected.setMediaItems(listOf(song.toMediaItem(host.starterQualityValue())), 0, 0L)
        connected.prepare()
        connected.play()
        host.starterSyncState()
        host.starterKickFill()
    }

    fun next() {
        if (queue.virtual.isEmpty()) return
        // 顺序播放：最后一首之后不再绕回队首
        if (host.starterPlayMode == PlayMode.SEQUENTIAL && queue.index >= queue.virtual.lastIndex) return
        jumpTo((queue.index + 1) % queue.virtual.size)
    }

    fun previous() {
        val connected = host.starterController ?: return
        // 放了一会儿再按上一首 = 重放这一首（各家播放器的老规矩）
        if (connected.currentPosition > 3_000L) {
            connected.seekTo(0L)
            host.starterSyncState()
            return
        }
        if (queue.virtual.isEmpty()) return
        jumpTo(if (queue.index > 0) queue.index - 1 else queue.virtual.lastIndex)
    }

    fun playAt(index: Int) {
        if (index !in queue.virtual.indices) return
        host.starterGate()?.let { PlaybackNotice.brief(it); return }
        if (index == queue.index) {
            host.starterController?.seekTo(0L)
            host.starterController?.play()
            host.starterSyncState()
            return
        }
        jumpTo(index)
    }

    /**
     * 跳到虚拟队列的第 [index] 首。
     *
     * 目标在窗口里就直接 seek（不重新 prepare，切歌是瞬时的）；
     * 不在就先把它签出来、摆成新的窗口中心，再由补料把前后铺好。
     */
    fun jumpTo(index: Int) {
        if (index !in queue.virtual.indices) return
        val connected = host.starterController ?: return
        val cIndex = queue.controllerIndexOf(index)
        if (cIndex >= 0) {
            queue.index = index
            connected.seekTo(cIndex, 0L)
            connected.play()
            host.starterSyncState()
            host.starterKickFill()
            return
        }
        // 目标还没签：先把它标成当前（UI 立刻高亮），再在后台签直链、重建窗口
        val prevIndex = queue.index
        val wasPlaying = connected.isPlaying
        queue.index = index
        host.starterSyncState()
        val target = queue.virtual[index]
        if (target.isPlayable()) {
            rebuildWindow(index, target, play = wasPlaying)
            return
        }
        val token = ++jumpToken
        // 签直链期间（汽水还要整首解密，可能好几秒）给一条「正在准备」，
        // 失败则把画面退回原本在放的那首：音频没切过去，界面也不能停在半路
        PlaybackPending.set(target)
        host.starterScope.launch {
            val resolved = resolver.resolveOne(target)
            // 期间用户又按了别的：这一次作废，别把画面拽回去
            if (token != jumpToken || queue.index != index) {
                PlaybackPending.clearIf(target)
                return@launch
            }
            var chosen = resolved
            if (chosen == null) {
                // 原音源签不出地址 → 找其他音源上歌名、作者完全一致的同款
                PlaybackNotice.brief("原音源放不出来，正在找其他音源…")
                val alt = try {
                    resolver.findExactOtherSource(target)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                if (token != jumpToken || queue.index != index) {
                    PlaybackPending.clearIf(target)
                    return@launch
                }
                if (alt != null && alt.isPlayable()) {
                    chosen = alt
                    PlaybackNotice.brief("原音源放不出来，已自动换到${alt.platform?.label ?: "其他音源"}")
                }
            }
            if (chosen == null) {
                queue.index = prevIndex
                host.starterSyncState()
                PlaybackPending.clearIf(target)
                PlaybackNotice.brief(
                    if (target.isOnline) "这首暂时没播出来，已回到原歌" else "这首没有可播地址"
                )
                return@launch
            }
            if (chosen.key != target.key && index in queue.virtual.indices) {
                // 队列里这首换成可播的同款，后续队列、落盘和界面都按新音源走
                queue.virtual = queue.virtual.toMutableList().apply { set(index, chosen) }
            }
            rebuildWindow(index, chosen, play = true)
            PlaybackPending.clearIf(target)
        }
    }

    /**
     * 把窗口收成「只有这一首」，再从它往前 / 往后铺开。
     *
     * [positionMs] 用在「原地重排」这类不换歌的场合：接着当前位置继续放，
     * 不至于因为重排窗口就把一整首歌从头再来。
     */
    fun rebuildWindow(index: Int, song: Song, play: Boolean, positionMs: Long = 0L) {
        val connected = host.starterController ?: return
        if (index !in queue.virtual.indices) return
        // 签出来的这一首写回虚拟队列：落盘、重连、UI 都拿到的是可播版本
        if (song.isPlayable() && queue.virtual[index].key == song.key &&
            queue.virtual[index].uri != song.uri
        ) {
            queue.virtual = queue.virtual.toMutableList().apply { set(index, song) }
        }
        queue.index = index
        queue.win.clear()
        queue.win += WinItem(index, song)
        connected.setMediaItems(listOf(song.toMediaItem(host.starterQualityValue())), 0, positionMs)
        connected.prepare()
        if (play) connected.play()
        host.starterSyncState()
        host.starterKickFill()
    }

    /** 用当前位置的曲目重建窗口（摘空、乱序之后用）。 */
    fun rebuildAt(index: Int) {
        val song = queue.virtual.getOrNull(index) ?: return
        rebuildWindow(index, song, play = false)
    }

    /**
     * 自定义封面改了（或恢复默认）：把**正在播**的那首重建一次 MediaItem。
     *
     * 通知栏 / 锁屏 / 车机读的是 MediaMetadata 里的 artworkUri，只改 UI 不会跟着变。
     * 媒体地址没变，重建只换元数据；位置用 seek 还原，听感上最多几十毫秒的换手。
     * 正在播别的歌时什么都不做——那一首下次重建自然会带上它自己的封面。
     */
    fun refreshArtwork(songKey: String) {
        val connected = host.starterController ?: return
        val cIndex = queue.controllerIndexOf(queue.index)
        if (cIndex < 0 || queue.win.getOrNull(cIndex)?.song?.key != songKey) return
        val song = queue.win[cIndex].song
        val position = connected.currentPosition.coerceAtLeast(0L)
        val wasPlaying = connected.isPlaying
        runCatching { connected.replaceMediaItem(cIndex, song.toMediaItem(host.starterQualityValue())) }
        runCatching { connected.seekTo(cIndex, position) }
        if (wasPlaying) runCatching { connected.play() }
    }
}
