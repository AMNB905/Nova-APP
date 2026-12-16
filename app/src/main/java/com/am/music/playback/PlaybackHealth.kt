package com.am.music.playback

import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.am.music.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 健康看门狗与修复需要向 [PlaybackManager] 借的状态与动作。 */
internal interface PlaybackHealthHost {
    val healthScope: CoroutineScope
    val healthController: MediaController?
    val healthState: PlaybackState
    val healthIndex: Int
    fun healthSongAt(index: Int): Song?
    fun healthControllerIndexOf(virtualIndex: Int): Int
    fun healthQualityValue(): String
    fun healthReplaceWindowItem(windowIndex: Int, song: Song)
    fun healthReplaceVirtualItem(index: Int, song: Song)
    fun healthSyncState()
    fun healthToast(text: String)
}

/**
 * 播放自愈：缓冲看门狗 + 每秒健康判定 + 每首歌一份修复预算。
 *
 * 从 [PlaybackManager] 拆出来的原因：这里只有「播放器现在到底好不好」的判断与补救，
 * 不参与正常的切歌 / 队列编辑；放在单独文件里，健康阈值和修复预算的推进一眼能看全。
 *
 * 播放修复（0.8.32 恢复自动换源，但收紧触发）：只有当前音源确实放不出来时才换源。
 * 每首歌最多同源重取一次；仍不行（或原音源根本签不出地址）就去其他音源找
 * **歌名 + 作者完全一致**的同款原地续播。换源后新音源重新计算修复预算，
 * 已经失败过的音源由 [PlaybackResolver] 记住，绝不会来回换回坏源。
 */
internal class PlaybackHealth(
    private val host: PlaybackHealthHost,
    private val resolver: PlaybackResolver,
) {

    /** 缓冲看门狗：卡住不动也要说话，别等 Media3 自己超时。 */
    private var bufferJob: Job? = null

    private var repairJob: Job? = null
    private var repairKey: String? = null
    private var repairStage = STAGE_NONE

    /** 最近一次播放器报错的简短原因（给用户看的一行，不给开发者术语）。 */
    private var lastErrorDetail: String? = null

    /** 常驻的健康看门狗协程。 */
    private var silentJob: Job? = null

    /** 观察期：刚重取/刚换源后的一段时间内不再做健康判定，避免「还没起播就判死」。 */
    private var healthMuteUntil = 0L

    /** 上一次看到的播放位置与它变化的时刻：用来判「进度不走」。 */
    private var lastHealthPos = -1L
    private var lastHealthMoveAt = 0L

    /** 播放器停在 IDLE 的起始时刻。 */
    private var idleSince = 0L

    /**
     * 当前这首有没有真的播出来过（位置走到过 1.2 秒）。
     * 用来识别「坏曲子被播放器当成瞬间播完」——那种情况绝不能 next()。
     */
    var itemProgressed = false
        private set

    /**
     * 播放器报错：记下真实原因（logcat 里能查，放弃时也带给用户），
     * 然后走修复预算。
     */
    fun onPlayerError(song: Song, detail: String) {
        lastErrorDetail = detail
        requestRepair(song, "播放中断")
    }

    /** 换歌：上一首的缓冲提示、修复预算、「没声音」判定都不带到这一首。 */
    fun resetForNewSong(songKey: String?) {
        bufferJob?.cancel()
        resetRepair(songKey)
        resetHealthTracking()
        // 真正换歌 / 重新点歌了：上一首的换源尝试记录不再适用
        resolver.clearSourceAttempts()
    }

    /**
     * 缓冲看门狗：Media3 默认会等很久才报错，等的过程在用户眼里就是「卡死」。
     * 6 秒还没出声音就先说话；再过 14 秒仍无起色，按错误处理（换直链重连）。
     */
    fun watchBuffering(playbackState: Int) {
        bufferJob?.cancel()
        if (playbackState != Player.STATE_BUFFERING) return
        val song = host.healthState.currentSong ?: return
        bufferJob = host.healthScope.launch {
            delay(6_000L)
            if (host.healthController?.playbackState != Player.STATE_BUFFERING) return@launch
            host.healthToast(
                if (song.cachedQuality != null) "缓存不全，补数据中…"
                else "网络慢，缓冲中：${song.title}",
            )
            delay(14_000L)
            if (host.healthController?.playbackState != Player.STATE_BUFFERING) return@launch
            requestRepair(song, "缓冲超时")
        }
    }

    /**
     * 播放健康看门狗（0.7.47 / 0.7.48）：每秒看一眼「这首到底放出来没有」。
     *
     * 播放失败不止一种样子，这里按三条独立线索各判各的：
     * - **拿不到音频信息**：进度条已播放/总时长都是 0（duration 取不到），播放器却自认为在播。
     *   典型是解密后的流缺 sample table / 头信息坏了——不报错，但永远出不了声。
     * - **进度卡住**：时长有、缓冲也够，位置却几秒不动，说明数据进来了但解不出帧。
     * - **没有声音**：位置在走、PCM 也在流，但连续 5 秒全是数字静音（0）。
     *
     * 三条都需要「不是网速问题」这个前提：缓冲区还有 ≥1.5 秒余量。网慢会先表现为缓冲不足，
     * 那时候静音/卡顿只是结果，不赖音源（缓冲本身交给 [watchBuffering]）。
     *
     * 命中后分两步：先重签直链重连（可能只是这条地址坏了）；还不行就直接探同款音源。
     */
    fun updateSilentWatch() {
        // 看门狗常驻：isPlaying=false 也可能是「0 秒 / 0 秒卡住」，靠 playing 判断会漏判
        if (silentJob?.isActive == true) return
        silentJob = host.healthScope.launch {
            while (isActive) {
                delay(1_000L)
                runCatching { checkPlaybackHealth() }
            }
        }
    }

    private fun resetHealthTracking() {
        lastHealthPos = -1L
        lastHealthMoveAt = 0L
        idleSince = 0L
        itemProgressed = false
    }

    private fun checkPlaybackHealth() {
        val connected = host.healthController ?: return
        val song = host.healthState.currentSong ?: return
        val now = SystemClock.elapsedRealtime()

        // 用户已经按了暂停 / 播放结束：不判
        if (!connected.playWhenReady) {
            resetHealthTracking()
            return
        }

        // 观察期：刚重取 / 刚换源 / 刚换歌，先让它自己起播，别一上来就判死
        if (now < healthMuteUntil) {
            trackPosition(connected, now)
            return
        }

        // 已经放弃（本次会话不再自动动这首）：停止一切自动判定，等用户操作
        if (repairStage >= STAGE_GIVE_UP) return

        // 1) 播放器停在 IDLE：prepare 没走完或者索引坏了
        if (connected.playbackState == Player.STATE_IDLE) {
            if (idleSince == 0L) idleSince = now
            if (now - idleSince >= STALL_TRIGGER_MS) onUnplayable(song, "播放器停住了")
            return
        }
        idleSince = 0L

        // 缓冲中交给 watchBuffering（它会在 20 秒后重连），这里只跟踪位置
        if (connected.playbackState == Player.STATE_BUFFERING) {
            trackPosition(connected, now)
            return
        }
        if (connected.playbackState != Player.STATE_READY) return

        val pos = trackPosition(connected, now)
        val duration = connected.duration.let { if (it == C.TIME_UNSET) -1L else it }
        val aheadMs = connected.bufferedPosition - pos
        val stuckMs = now - lastHealthMoveAt

        // 2) 时长 0 + 进度不走：音频信息根本没解析出来（进度条全 0），最该抓的一种。
        //    pos 必须还在 0：播放中 duration 偶尔会短暂回到 UNKNOWN，这时候重连
        //    会把位置拽回开头，用户看到的就是「放到第 3 秒又回到第 1 秒」。
        if (duration <= 0L && pos == 0L && stuckMs >= STALL_TRIGGER_MS) {
            onUnplayable(song, "拿不到音频信息")
            return
        }

        // 3) 有缓冲、有位置，但 PCM 不出来：解不出帧
        //    探针没挂上时这条不成立（isProducing 恒 false），否则会把能放的全判死
        if (AudioOutputMonitor.attached && stuckMs >= STALL_TRIGGER_MS &&
            aheadMs >= SILENT_MIN_AHEAD_MS && !AudioOutputMonitor.isProducing()
        ) {
            onUnplayable(song, "进度卡住")
            return
        }

        // 4) 位置在走、PCM 也在流，但一直是静音
        if (!AudioOutputMonitor.attached) return
        if (pos < SILENT_MIN_POSITION_MS) return
        if (!AudioOutputMonitor.isProducing()) return
        if (aheadMs < SILENT_MIN_AHEAD_MS) return
        if (AudioOutputMonitor.silentForMs() < SILENT_TRIGGER_MS) return
        onUnplayable(song, "没有声音")
    }

    /** 记位置；返回当前位置。位置不动超过阈值时 [lastHealthMoveAt] 会一直停在原地。 */
    private fun trackPosition(connected: MediaController, now: Long): Long {
        val pos = connected.currentPosition.coerceAtLeast(0L)
        if (pos >= 1_200L) itemProgressed = true
        // 修好之后真的放了一段：预算回满。这样同一首歌播到一半再断，还能再救一次，
        // 而不是直接跳到「换源」；同时又要求真的播了十几秒，坏流不会被无限重取。
        if (pos >= HEAL_PROGRESS_MS && repairStage == STAGE_RERESOLVED) repairStage = STAGE_NONE
        if (pos != lastHealthPos) {
            lastHealthPos = pos
            lastHealthMoveAt = now
        } else if (lastHealthMoveAt == 0L) {
            lastHealthMoveAt = now
        }
        return pos
    }

    /**
     * 判定一首歌放不出来 → 交给修复预算（[requestRepair]）。
     * [reason] 同时用于给用户的提示，所以要用「人话」。
     */
    private fun onUnplayable(song: Song, reason: String) {
        android.util.Log.d(
            "NovaHealth",
            "unplayable reason=$reason song=${song.title} stage=$repairStage " +
                "pos=$lastHealthPos kbps=${AudioOutputMonitor.networkKbps()}",
        )
        requestRepair(song, reason)
    }

    /**
     * 修复预算的唯一入口（0.7.49，0.7.50 去掉自动换源）。
     *
     * 两条规则保证「不反复折腾」：
     * 1. 同一时刻只跑一个修复任务；正在修就直接忽略后续触发（看门狗每秒都会来）；
     * 2. 每首歌最多同源重取一次；再不行就 GIVE_UP，本次会话再也不自动动它，只提示一句。
     *
     * 一首放不出来的歌，最多被抢救一次，然后一定停下来。
     */
    fun requestRepair(song: Song, reason: String) {
        if (repairKey != song.key) resetRepair(song.key)
        if (repairStage >= STAGE_GIVE_UP) return
        if (repairJob?.isActive == true) return

        when (repairStage) {
            STAGE_NONE -> {
                repairStage = STAGE_RERESOLVED
                repairJob = host.healthScope.launch { repairOnce(song, reason) }
            }
            STAGE_RERESOLVED -> {
                // 同源重取已经没救回来：到这一步才去别的音源找歌名 + 作者完全一致的同款
                repairJob = host.healthScope.launch { switchSource(song, reason) }
            }
            else -> {
                repairStage = STAGE_GIVE_UP
                host.healthToast(giveUpMessage(reason, lastErrorDetail))
            }
        }
    }

    /**
     * 重置修复预算（换歌、重新点歌、换源成功后调用）。
     *
     * [force] = false 时有个保护：同一首正在重取时，`replaceMediaItem` 会回调一次
     * onMediaItemTransition，如果这里直接把 repairJob 掐掉，修复就停在了「已替换未 prepare」，
     * 歌彻底不动了。所以同一首 + 正在修 → 只续观察期，不打断。
     */
    fun resetRepair(songKey: String?, force: Boolean = false) {
        if (!force && songKey != null && songKey == repairKey &&
            repairStage == STAGE_RERESOLVED && repairJob?.isActive == true
        ) {
            healthMuteUntil = SystemClock.elapsedRealtime() + HEALTH_MUTE_AFTER_REPAIR_MS
            return
        }
        repairJob?.cancel()
        repairJob = null
        repairKey = songKey
        repairStage = STAGE_NONE
        healthMuteUntil = 0L
        lastErrorDetail = null
    }

    /**
     * 同源重取：用新签的直链替换当前曲目，回到原来的位置。
     *
     * 只做**一次**。原音源签不出地址，或重取之后仍然播不出来，才进入 [switchSource]。
     */
    private suspend fun repairOnce(song: Song, reason: String) {
        val connected = host.healthController ?: return
        bufferJob?.cancel()
        // 修复本身要花时间：这段时间看门狗别再判死，否则就是自己打断自己
        healthMuteUntil = SystemClock.elapsedRealtime() + HEALTH_MUTE_AFTER_REPAIR_MS
        val vIndex = host.healthIndex

        val position = connected.currentPosition.coerceAtLeast(0L)
        val wasPlaying = connected.playWhenReady
        // FLAC 直链换一档保底（同源、只降码率）：QQ 的 FLAC 体积大、个别机型解不出来，
        // 与其在同一个坏容器上再撞一次，不如直接要 320K mp3。没有保底出口时退回原来的解析器。
        val flacStream = song.streamUrl?.contains(".flac", ignoreCase = true) == true ||
            song.uri.toString().contains(".flac", ignoreCase = true)
        val repairResolver = if (flacStream) {
            resolver.fallbackResolver ?: resolver.networkResolver
        } else {
            resolver.networkResolver
        }

        if (repairResolver == null) {
            switchSource(song, reason)
            return
        }

        if (wasPlaying) {
            val detail = lastErrorDetail
            host.healthToast(
                when {
                    // 有真实原因就说真实原因：别把「解封装失败」也说成「网络不稳」
                    detail != null -> "播放出错（$detail），重连一次…"
                    reason in HEALTH_REASONS -> "$reason，重新取一次音频…"
                    song.cachedQuality != null -> "缓存不全，改联网播…"
                    else -> "网络不稳，重连中…"
                },
            )
        }

        val url = try {
            repairResolver(song)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        // 等网络期间用户可能已经切歌：这首不再是当前曲目，这次修复直接作废
        if (host.healthState.currentSong?.key != song.key || host.healthIndex != vIndex) return
        if (url.isNullOrBlank()) {
            // 原音源签不出地址：原音源确实放不出来，尝试去别的音源找完全一致的同款
            switchSource(song, reason)
            return
        }

        val fresh = song.copy(
            uri = Uri.parse(url),
            streamUrl = url,
            cachedQuality = null,
            localPath = null,
            downloadedQuality = null,
        )
        val cIndex = host.healthControllerIndexOf(vIndex)
        if (cIndex >= 0) {
            host.healthReplaceWindowItem(cIndex, fresh)
            runCatching { connected.replaceMediaItem(cIndex, fresh.toMediaItem(host.healthQualityValue())) }
            runCatching { connected.seekTo(cIndex, position) }
        }
        if (host.healthSongAt(vIndex) != null) {
            host.healthReplaceVirtualItem(vIndex, fresh)
        }
        // 重载之后重新计时，并给它一个观察期
        resetHealthTracking()
        healthMuteUntil = SystemClock.elapsedRealtime() + HEALTH_MUTE_AFTER_REPAIR_MS
        runCatching { connected.prepare() }
        if (wasPlaying) {
            runCatching { connected.play() }
            host.healthToast(if (song.cachedQuality != null) "已改联网播" else "已重连，继续播")
        }
        host.healthSyncState()
    }

    /**
     * 自动换源：**只在原音源确实无法播放时**调用。
     *
     * 去其他音源找歌名、作者完全一致的同款（由注入的查找器保证），找到后把当前曲目
     * 原地换成新音源、从当前位置续播；找不到就照旧提示放弃。
     * 等待搜索期间用户可能已经切歌或暂停，落地前会再确认一次当前曲目。
     */
    private suspend fun switchSource(song: Song, reason: String) {
        if (song.platform == null || resolver.sourceFinder == null || !resolver.allowSourceSwitch()) {
            repairStage = STAGE_GIVE_UP
            host.healthToast(giveUpMessage(reason, lastErrorDetail))
            return
        }
        val vIndex = host.healthIndex
        host.healthToast("原音源放不出来，正在找其他音源…")
        val candidate = try {
            resolver.findExactOtherSource(song)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        // 搜索期间用户可能切了歌：当前已经不是这首就作废，别把新歌替换掉
        if (host.healthState.currentSong?.key != song.key || host.healthIndex != vIndex) return
        val connected = host.healthController ?: return
        if (candidate == null || !candidate.isPlayable()) {
            repairStage = STAGE_GIVE_UP
            host.healthToast(giveUpMessage(reason, lastErrorDetail))
            return
        }

        val position = connected.currentPosition.coerceAtLeast(0L)
        val wasPlaying = connected.playWhenReady
        val cIndex = host.healthControllerIndexOf(vIndex)
        if (cIndex < 0) {
            repairStage = STAGE_GIVE_UP
            host.healthToast(giveUpMessage(reason, lastErrorDetail))
            return
        }
        host.healthReplaceWindowItem(cIndex, candidate)
        runCatching { connected.replaceMediaItem(cIndex, candidate.toMediaItem(host.healthQualityValue())) }
        runCatching { connected.seekTo(cIndex, position) }
        if (host.healthSongAt(vIndex) != null) {
            host.healthReplaceVirtualItem(vIndex, candidate)
        }

        // 新音源是一份刚签好的地址：预算从「已重取」开始，再失败就直接换下一个未试过的音源；
        // 已失败的音源记在 resolver 里，不会换回原音源。播满 15 秒后预算照旧回满。
        repairJob = null
        repairKey = candidate.key
        repairStage = STAGE_RERESOLVED
        lastErrorDetail = null
        resetHealthTracking()
        healthMuteUntil = SystemClock.elapsedRealtime() + HEALTH_MUTE_AFTER_REPAIR_MS
        runCatching { connected.prepare() }
        if (wasPlaying) runCatching { connected.play() }
        host.healthToast("原音源放不出来，已自动换到${candidate.platform?.label ?: "其他音源"}")
        host.healthSyncState()
    }

    private companion object {
        /** 连续静音多久判定「这首放不出声」：6 秒。正常的静音前奏很少超过 3–4 秒。 */
        const val SILENT_TRIGGER_MS = 6_000L

        /** 起播后多久才开始判：解码器刚起、样本不足时的静音不算。 */
        const val SILENT_MIN_POSITION_MS = 2_000L

        /** 缓冲区至少还有这么多才判无声：不够就是网速问题，不赖音源。 */
        const val SILENT_MIN_AHEAD_MS = 1_500L

        /**
         * 判定「进度不走 / 拿不到音频信息」的时间：8 秒。
         * 留够 prepare 和起播的时间，避免正常歌刚点开就被判死。
         */
        const val STALL_TRIGGER_MS = 8_000L

        /** 刚重取 / 刚换源后的观察期：这段时间不做健康判定。 */
        const val HEALTH_MUTE_AFTER_REPAIR_MS = 8_000L

        /** 修复预算的三级：没修过 → 重取过一次（下一步换源）→ 已放弃，到此为止。 */
        const val STAGE_NONE = 0
        const val STAGE_RERESOLVED = 1
        const val STAGE_GIVE_UP = 2

        /** 修复后真的播到这个位置，就当修好了，预算回满。 */
        const val HEAL_PROGRESS_MS = 15_000L

        /** 健康看门狗给出的原因：这些都不是网络问题，提示文案要区别对待。 */
        val HEALTH_REASONS = setOf("没有声音", "拿不到音频信息", "进度卡住", "播放器停住了")
    }
}
