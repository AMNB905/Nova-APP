package com.am.music.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import java.io.File
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.am.music.data.model.Song
import com.am.music.data.settings.SettingsRepository
import com.am.music.ui.components.PlaybackPending
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/**
 * 播放内核：**虚拟队列 + 已解析窗口**。
 *
 * 以前的队列就是 Media3 手里那几张 mediaItem：在线曲要先签直链才能入队，
 * 于是队列里永远只有「当前 + 后面几首」，歌单第二首之后就切不动、往上更切不动，
 * 队列页也只显示这一小截。
 *
 * 现在拆成两层：
 * - [virtual]：用户心里的那条队列（整张歌单 / 搜索结果 / 榜单的全量），顺序、增删、拖动排序都作用在这一层；
 * - [win]：真正交到 Media3 手里、已经签好直链的那一段窗口（前后各留几首，够切几下手感是连续的）。
 *
 * 换歌时先看目标在不在窗口里：在就直接 seek（瞬时）；不在就先签直链、把它摆成新的窗口中心。
 * 窗口以外的曲目永远不需要提前签地址，直链也不会提前放到过期。
 */
@OptIn(UnstableApi::class)
class PlaybackManager(context: Context, private val settings: SettingsRepository) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val prefs = context.getSharedPreferences("playback_settings", Context.MODE_PRIVATE)
    private val appContext = context.applicationContext
    private var controller: MediaController? = null
    private var positionJob: Job? = null

    /** 窗口里的一项：拿 Media3 的下标去查虚拟队列的下标（两者不是一个坐标系）。 */
    private data class WinItem(val vIndex: Int, val song: Song)

    /** 缓存下来的可播曲目 + 落库时刻。 */
    private class CachedAudio(val song: Song, val at: Long)

    /** 用户意义上的整条队列。 */
    private var virtual: List<Song> = emptyList()

    /** 当前曲目在 [virtual] 里的位置。 */
    private var vIndex = -1

    /** 交给 Media3 的那一段（顺序必须与播放器里一致）。 */
    private var win: MutableList<WinItem> = mutableListOf()

    /** 打乱模式下保留一份原始顺序，关掉打乱要能还原。 */
    private var unshuffled: List<Song>? = null

    /** 当前播放模式（队列推进的规则就靠它）。 */
    private var mode: PlayMode = PlayMode.LIST_LOOP

    /** 当前倍速；建控制器时按这个值恢复，切歌 / 重连都保持。 */
    private var speed: Float = 1f

    /** 连续快速切歌时作废旧的那几次「先签直链再落地」，只有最后一次算数。 */
    private var jumpToken = 0

    /** 切歌代次：任何一次 playContext / jumpTo 都会自增，异步回调据此判断自己是否过期。 */
    val switchEpoch: Long get() = jumpToken.toLong()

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

    /** 落盘（「上次听到哪」）单独交给 [PlaybackSnapshotter]：节流、截队列都在那边。 */
    private val snapshotter = PlaybackSnapshotter(context)

    /** 正在跑的淡入淡出；连续点 pause/play 时取消上一条，避免两条曲线打架。 */
    private var fadeJob: Job? = null

    /** 上一次点击想要的播放状态：渐隐期间 isPlaying 是旧值，靠它判断这一下是「暂停」还是「继续」。 */
    private var wantPlaying: Boolean? = null

    /** 队列补料：同一时刻只跑一条，避免并发 append 把顺序打乱。 */
    private var fillJob: Job? = null

    /** 「下一首」补位（见 [ensureNextReady]）：拖动排序后单独一条，不和补料抢锁。 */
    private var nextReadyJob: Job? = null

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
     * 不是换音源（用户明确拒绝自动换源），所以不给用户任何选择弹窗，静默降档。
     */
    var fallbackResolver: (suspend (Song) -> String?)? = null

    /** 队列补料的解析出口：把一首「还没有地址」的候选曲解析成可入队的曲目。 */
    var queueResolver: (suspend (Song) -> Song?)? = null

    /**
     * 自定义封面改了（或恢复默认）：把**正在播**的那首重建一次 MediaItem。
     *
     * 通知栏 / 锁屏 / 车机读的是 MediaMetadata 里的 artworkUri，只改 UI 不会跟着变。
     * 媒体地址没变，重建只换元数据；位置用 seek 还原，听感上最多几十毫秒的换手。
     * 正在播别的歌时什么都不做——那一首下次重建自然会带上它自己的封面。
     */
    fun refreshArtwork(songKey: String) {
        val connected = controller ?: return
        val cIndex = controllerIndexOf(vIndex)
        if (cIndex < 0 || win.getOrNull(cIndex)?.song?.key != songKey) return
        val song = win[cIndex].song
        val position = connected.currentPosition.coerceAtLeast(0L)
        val wasPlaying = connected.isPlaying
        runCatching { connected.replaceMediaItem(cIndex, song.toMediaItem(settings.qualityValue)) }
        runCatching { connected.seekTo(cIndex, position) }
        if (wasPlaying) runCatching { connected.play() }
    }

    /** 缓冲看门狗：卡住不动也要说话，别等 Media3 自己超时。 */
    private var bufferJob: Job? = null

    /**
     * 播放修复（0.7.49 重构）：**每首歌一份预算，只往前走，不走回头路**。
     *
     * 旧版的问题：`recover()` 每次失败都会重新签地址、重新 prepare，
     * 而看门狗每秒都在看——于是一首放不出来的歌会被无限「重取 → 失败 → 再重取」，
     * 用户看到的就是这首歌（甚至整条队列）反复重来。
     *
     * 现在每首歌最多两步，而且串行、去重：
     * - 0 → 重取一次直链（同源），成功后进入观察期；
     * - 1 → 找别的音源的同款，提示一次；用户关掉就到此为止；
     * - 2 → 放弃，本次会话内不再自动折腾这首（用户重新点歌会重置）。
     */
    private var repairJob: Job? = null
    private var repairKey: String? = null
    private var repairStage = 0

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
    private var itemProgressed = false

    /**
     * 断网/重连失败后的自动重试：退避几次就收手，网络回来时自己接上，
     * 而不是让用户对着「连不上服务器」干等。
     */
    private var autoRetryJob: Job? = null
    private var autoRetryCount = 0

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val connected = controller ?: return
            val cIndex = connected.currentMediaItemIndex
            val item = win.getOrNull(cIndex) ?: return
            // 前后插曲目时 Media3 也会回调一次，目标没变就别打断当前状态
            if (item.vIndex != vIndex) {
                vIndex = item.vIndex
                bufferJob?.cancel()
                // 换歌了：上一首的修复预算、「没声音」判定都不带到这一首
                resetRepair(item.song.key)
                resetHealthTracking()
            }
            syncState()
            kickFill()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            wantPlaying = null
            syncState()
            watchBuffering(playbackState)
            // 窗口放完了：交给虚拟队列决定下一首（列表循环回到第一首、单曲循环原地重来）
            if (playbackState == Player.STATE_ENDED) onWindowEnded()
        }

        /**
         * 「卡在一半没人管」的正面修补点：缓存残片、直链过期、断网，表现都是同一个——
         * 进度条停在原地什么提示都没有。统一收口：先给一句话，再拿**新签的**直链从原位置重连。
         */
        override fun onPlayerError(error: PlaybackException) {
            val song = _state.value.currentSong ?: return
            // 把真实错误码/原因记下来：
            // 1) logcat 里能查（NovaPlay）；
            // 2) 放弃时那句话带上它，用户报问题时能直接看出是网络、还是解码、还是解封装。
            val detail = playbackErrorDetail(error)
            android.util.Log.w("NovaPlay", "player error song=${song.title} code=${error.errorCodeName} detail=$detail")
            lastErrorDetail = detail
            requestRepair(song, "播放中断")
        }

        override fun onRepeatModeChanged(repeatMode: Int) = syncState()
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = syncState()
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // 渐隐/渐入走完了：意图交还给播放器的真实状态，别让一次点击的旧意图一直挂着
            wantPlaying = null
            syncState()
            updatePositionPolling()
            updateSilentWatch()
        }
    }

    init {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val connected = future.get()
            controller = connected
            connected.addListener(listener)
            mode = savedPlayMode()
            applyMode(connected, mode)
            speed = prefs.getFloat(KEY_SPEED, 1f)
            connected.setPlaybackSpeed(speed)
            // 进程被杀后重新打开：把上次的歌和位置摆回来（不自动出声）
            restoreLastSession(connected)
            syncState()
            updatePositionPolling()
            updateSilentWatch()
        }, ContextCompat.getMainExecutor(context))
    }

    // ------------------------------------------------------------------ 起播

    /**
     * 从某个列表的第 [index] 首起播，整条列表都成为队列。
     *
     * [anchor] 是已经签好直链的那一首（调用方通常已经解析过，避免再等一次）。
     * 列表里的其它曲目可以没有地址，需要时再签——队列因此一开始就是完整的。
     */
    /**
     * 0.7.34 播放闸：返回非空字符串 = 拦截本次播放并 toast 提示（未登录禁止播放）。
     * 由 AppContainer 注入；null/返回 null 表示放行。
     */
    var playGate: (() -> String?)? = null

    fun playContext(songs: List<Song>, index: Int, anchor: Song? = null) {
        playGate?.invoke()?.let { PlaybackNotice.brief(it); return }
        if (songs.isEmpty()) return
        val safeIndex = index.coerceIn(0, songs.lastIndex)
        // 队列里同一首只能有一行：两条相同 key 会让队列列表炸 key 冲突，拖动也会指错行
        val deduped = songs.distinctBy { it.key }
        val base = deduped.indexOfFirst { it.key == songs[safeIndex].key }.coerceAtLeast(0)
        // 换队列时把已经知道的时长带过去：一起听房间的曲目元数据经常是 0，
        // 但本机播放器早就从码流里拿到了真实长度，不能被一份新队列又冲掉。
        val knownDurations = virtual.associate { it.key to it.durationMs }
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
        resetRepair(song.key, force = true)
        if (!isPlayable(song)) {
            // 连被点的那一首都还没有地址：先签它，签出来再走正常流程。
            // 期间用户又点了别的（jumpToken 变了）就作废，别把播放拽回旧选择
            val anchorIndex = base
            val token = ++jumpToken
            scope.launch {
                val resolved = resolveOne(song)
                if (token != jumpToken) return@launch
                if (resolved == null) {
                    PlaybackNotice.brief(
                        if (song.isOnline) "连不上服务器，检查下网络" else "没可播地址：离线只能放缓存/本地的歌"
                    )
                    return@launch
                }
                playContext(prepared, anchorIndex, resolved)
            }
            return
        }

        val connected = controller ?: return
        cancelAutoRetry()
        virtual = prepared
        vIndex = base
        unshuffled = null
        jumpToken++
        win.clear()
        win += WinItem(base, song)
        connected.setMediaItems(listOf(song.toMediaItem(settings.qualityValue)), 0, 0L)
        connected.prepare()
        connected.play()
        syncState()
        kickFill()
    }

    // ------------------------------------------------------------------ 窗口补料

    private fun isPlayable(song: Song): Boolean =
        song.downloadedQuality != null ||
            song.cachedQuality != null ||
            (song.uri != Uri.EMPTY && song.uri.toString().isNotBlank())

    /** 补料的结果：能播 / 签不出来 / 别人正在签（这一轮先跳过，不重复请求）。 */
    private sealed interface ResolveResult {
        data class Ready(val song: Song) : ResolveResult
        data object Failed : ResolveResult
        data object Busy : ResolveResult
    }

    private suspend fun resolveForQueue(song: Song): ResolveResult {
        if (isPlayable(song)) return ResolveResult.Ready(song)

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
    private suspend fun resolveOne(song: Song): Song? =
        (resolveForQueue(song) as? ResolveResult.Ready)?.song

    /**
     * 围绕当前曲目把窗口铺开：前面留 [BEHIND] 首（保证「上一首」一点就响），
     * 后面留 [AHEAD] 首（正常播放时下一首永远已经签好）。
     *
     * 补料只在「真的不够用」时才跑，而且每次只补一首——一首歌一次请求，
     * 切歌频率再高也不会排队打接口。
     */
    private fun kickFill() {
        if (fillJob?.isActive == true) return
        if (controller == null) return
        if (vIndex < 0 || virtual.isEmpty()) return
        fillJob = scope.launch {
            while (isActive) {
                val progressed = fillGap() or fillBehind() or fillAhead()
                if (!progressed) break
            }
        }
    }

    /**
     * 补齐窗口中间的空档。
     *
     * 窗口只缓存当前附近几首（[BEHIND]+[AHEAD]），重排之后可能有一首从窗口外被拖进这个范围：
     * 只往队尾补（[fillAhead]）会直接跳过它，听感就是「拖了这一首，播到它却不见了」。
     * 这里按 vIndex 找到当前范围内第一个缺位，签好后就地插到窗口对应位置。
     */
    private suspend fun fillGap(): Boolean {
        val connected = controller ?: return false
        if (controllerIndexOf(vIndex) < 0) return false
        val from = (vIndex - BEHIND).coerceAtLeast(0)
        val to = (vIndex + AHEAD).coerceAtMost(virtual.lastIndex)
        if (from > to) return false
        val present = win.map { it.vIndex }.toSet()
        // 缺位按「离当前这首多远」排：先把下一首补出来，再往前补。
        // 以前从最靠前的缺位开始补，排序后最要紧的「下一首」排在最后一个签，
        // 歌短一点就来不及，播完还是跳了别的歌。
        val missing = (from..to)
            .filter { it !in present }
            .minByOrNull { kotlin.math.abs(it - vIndex) * 2 + if (it < vIndex) 1 else 0 }
            ?: return false
        val candidate = virtual.getOrNull(missing) ?: return false
        val resolved = withContext(Dispatchers.IO) { resolveForQueue(candidate) }
        return when (resolved) {
            ResolveResult.Busy -> false
            ResolveResult.Failed -> {
                dropVirtual(missing)
                true
            }
            is ResolveResult.Ready -> {
                // 签的过程中队列可能又变了：按 key 重新定位，找不到就交给下一轮
                val at = virtual.indexOfFirst { it.key == candidate.key }
                if (at < 0) return true
                val insertAt = win.indexOfFirst { it.vIndex > at }.let { if (it < 0) win.size else it }
                win.add(insertAt, WinItem(at, resolved.song))
                runCatching {
                    connected.addMediaItems(insertAt, listOf(resolved.song.toMediaItem(settings.qualityValue)))
                }
                syncState()
                true
            }
        }
    }

    /** 前向补料：队尾离当前不足 AHEAD 首，就按虚拟顺序往下签。 */
    private suspend fun fillAhead(): Boolean {
        val connected = controller ?: return false
        val nearest = controllerIndexOf(vIndex)
        if (nearest < 0) return false
        val resolvedAhead = win.size - 1 - nearest
        if (resolvedAhead >= AHEAD) return false
        val end = win.maxOfOrNull { it.vIndex } ?: vIndex
        val next = end + 1
        if (next > virtual.lastIndex) return false

        val candidate = virtual[next]
        val resolved = withContext(Dispatchers.IO) { resolveForQueue(candidate) }
        when (resolved) {
            // 别人正在签它：这一轮先停，等下一次 kick
            ResolveResult.Busy -> return false
            ResolveResult.Failed -> {
                // 签不出来（版权/网络）就把这首摘掉，别在队列里摆一首永远放不了的歌
                dropVirtual(next)
                return true
            }
            is ResolveResult.Ready -> {
                win += WinItem(next, resolved.song)
                connected.addMediaItems(listOf(resolved.song.toMediaItem(settings.qualityValue)))
                syncState()
                return true
            }
        }
    }

    /** 后向补料：队头离当前不足 BEHIND 首，就往前签，让「上一首」也能一点就响。 */
    private suspend fun fillBehind(): Boolean {
        val connected = controller ?: return false
        val start = win.minOfOrNull { it.vIndex } ?: vIndex
        val resolvedBehind = controllerIndexOf(vIndex)
        if (resolvedBehind >= BEHIND) return false
        val prev = start - 1
        if (prev < 0) return false

        val candidate = virtual[prev]
        val resolved = withContext(Dispatchers.IO) { resolveForQueue(candidate) }
        when (resolved) {
            ResolveResult.Busy -> return false
            ResolveResult.Failed -> {
                dropVirtual(prev)
                return true
            }
            is ResolveResult.Ready -> {
                win.add(0, WinItem(prev, resolved.song))
                connected.addMediaItems(0, listOf(resolved.song.toMediaItem(settings.qualityValue)))
                syncState()
                return true
            }
        }
    }

    /** 从队列里摘掉一首（解析失败用）。窗口里若有它，一起摘；坐标靠 key 重算。 */
    private fun dropVirtual(index: Int) {
        if (index !in virtual.indices) return
        val connected = controller ?: return
        virtual = virtual.toMutableList().apply { removeAt(index) }

        val winPos = win.indexOfFirst { it.vIndex == index }
        if (winPos >= 0) {
            win.removeAt(winPos)
            runCatching { connected.removeMediaItem(winPos) }
        }
        if (vIndex >= virtual.size) vIndex = virtual.lastIndex
        if (index < vIndex) vIndex--
        reindexWindowByKey()
        if (virtual.isEmpty()) {
            clearQueue()
            return
        }
        if (win.isEmpty()) {
            // 窗口被摘空了：围着当前位置重建
            rebuildAt(vIndex)
        }
        syncState()
    }

    private fun controllerIndexOf(virtualIndex: Int): Int = win.indexOfFirst { it.vIndex == virtualIndex }

    /** 增删 / 排序之后，窗口里每一项的虚拟坐标都要按 key 重新对一遍。 */
    private fun reindexWindowByKey() {
        val positions = virtual.mapIndexed { i, s -> s.key to i }.toMap()
        val fixed = win.mapNotNull { item ->
            positions[item.song.key]?.let { WinItem(it, item.song) }
        }
        win.clear()
        win += fixed
    }

    // ------------------------------------------------------------------ 切歌

    fun next() {
        if (virtual.isEmpty()) return
        cancelAutoRetry()
        // 顺序播放：最后一首之后不再绕回队首
        if (mode == PlayMode.SEQUENTIAL && vIndex >= virtual.lastIndex) return
        jumpTo((vIndex + 1) % virtual.size)
    }

    fun previous() {
        cancelAutoRetry()
        val connected = controller ?: return
        // 放了一会儿再按上一首 = 重放这一首（各家播放器的老规矩）
        if (connected.currentPosition > 3_000L) {
            connected.seekTo(0L)
            syncState()
            return
        }
        if (virtual.isEmpty()) return
        jumpTo(if (vIndex > 0) vIndex - 1 else virtual.lastIndex)
    }

    fun playAt(index: Int) {
        if (index !in virtual.indices) return
        playGate?.invoke()?.let { PlaybackNotice.brief(it); return }
        if (index == vIndex) {
            controller?.seekTo(0L)
            controller?.play()
            syncState()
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
    private fun jumpTo(index: Int) {
        if (index !in virtual.indices) return
        val connected = controller ?: return
        val cIndex = controllerIndexOf(index)
        if (cIndex >= 0) {
            vIndex = index
            connected.seekTo(cIndex, 0L)
            connected.play()
            syncState()
            kickFill()
            return
        }
        // 目标还没签：先把它标成当前（UI 立刻高亮），再在后台签直链、重建窗口
        val prevIndex = vIndex
        val wasPlaying = connected.isPlaying
        vIndex = index
        syncState()
        val target = virtual[index]
        if (isPlayable(target)) {
            rebuildWindow(index, target, play = wasPlaying)
            return
        }
        val token = ++jumpToken
        // 签直链期间（汽水还要整首解密，可能好几秒）给一条「正在准备」，
        // 失败则把画面退回原本在放的那首：音频没切过去，界面也不能停在半路
        PlaybackPending.set(target)
        scope.launch {
            val resolved = resolveOne(target)
            // 期间用户又按了别的：这一次作废，别把画面拽回去
            if (token != jumpToken) {
                PlaybackPending.clearIf(target)
                return@launch
            }
            if (resolved == null) {
                vIndex = prevIndex
                syncState()
                PlaybackPending.clearIf(target)
                PlaybackNotice.brief(
                    if (target.isOnline) "这首暂时没播出来，已回到原歌" else "这首没有可播地址"
                )
                return@launch
            }
            rebuildWindow(index, resolved, play = true)
            PlaybackPending.clearIf(target)
        }
    }

    /**
     * 把窗口收成「只有这一首」，再从它往前 / 往后铺开。
     *
     * [positionMs] 用在「原地重排」这类不换歌的场合：接着当前位置继续放，
     * 不至于因为重排窗口就把一整首歌从头再来。
     */
    private fun rebuildWindow(index: Int, song: Song, play: Boolean, positionMs: Long = 0L) {
        val connected = controller ?: return
        if (index !in virtual.indices) return
        // 签出来的这一首写回虚拟队列：落盘、重连、UI 都拿到的是可播版本
        if (isPlayable(song) && virtual[index].key == song.key && virtual[index].uri != song.uri) {
            virtual = virtual.toMutableList().apply { set(index, song) }
        }
        vIndex = index
        win.clear()
        win += WinItem(index, song)
        connected.setMediaItems(listOf(song.toMediaItem(settings.qualityValue)), 0, positionMs)
        connected.prepare()
        if (play) connected.play()
        syncState()
        kickFill()
    }

    /** 用当前位置的曲目重建窗口（摘空、乱序之后用）。 */
    private fun rebuildAt(index: Int) {
        val song = virtual.getOrNull(index) ?: return
        rebuildWindow(index, song, play = false)
    }

    // ------------------------------------------------------------------ 播放中 / 暂停

    fun togglePlayPause() {
        val connected = controller ?: return
        // 渐隐要几百毫秒、缓冲要几秒，这段时间 isPlaying 还是 false：照它判会把「我要播」当成
        // 「再暂停一次」，也会把「缓冲中」当成「用户按了暂停」。
        // 所以按**意图**翻：手上有没有一次点击留下的意图 → 没有就看 playWhenReady；
        // 只有「放完了（ENDED）」才当停，这样队尾按播放是重播而不是接着往下翻。
        val intendsPlaying = wantPlaying
            ?: (connected.playWhenReady && connected.playbackState != Player.STATE_ENDED)
        if (intendsPlaying) {
            wantPlaying = false
            pauseWithFade(connected)
        } else {
            // 未登录禁止播放：暂停/停止随时可以，但继续播要过闸
            playGate?.invoke()?.let { PlaybackNotice.brief(it); return }
            wantPlaying = true
            // 顺序播放停在结尾时按播放 = 重放这一首，而不是「按了没反应」
            if (connected.playbackState == Player.STATE_ENDED) connected.seekTo(0L)
            playWithFadeIn(connected)
        }
    }

    /**
     * 定时关闭到点时的暂停出口。和用户手动暂停走同一条渐隐曲线，
     * 半夜被「咔」一下断掉是最难受的收尾。
     *
     * 这里一律投到主线程再读 controller：调用方可能是定时器协程（Default 线程）或
     * 系统广播（Binder 线程），而 Media3 的 MediaController 有线程断言，跨线程读
     * `isPlaying` 会直接抛异常——被 runCatching 吞掉后表现为「到点了没停」。
     */
    fun pauseForSleepTimer() {
        scope.launch {
            val connected = controller ?: return@launch
            if (connected.isPlaying) pauseWithFade(connected) else runCatching { connected.pause() }
        }
    }

    /** 0.7.34：登出即暂停（未登录不可播放，退出登录时不让声音继续）。 */
    fun pauseNow() {
        scope.launch {
            val connected = controller ?: return@launch
            wantPlaying = false
            if (connected.isPlaying) pauseWithFade(connected) else runCatching { connected.pause() }
        }
    }

    /** 播放器是否已经连上（定时关闭的广播/服务需要据此决定要不要重试）。 */
    val isConnected: Boolean get() = controller != null

    /**
     * 暂停不硬切：240ms 内把音量推到 0 再 pause；停完立刻复位音量到 1，
     * 否则某些设备会记住 0，下次播放一片死寂。
     */
    private fun pauseWithFade(connected: MediaController) {
        fadeJob?.cancel()
        fadeJob = scope.launch {
            val steps = PAUSE_FADE_STEPS
            for (i in 1..steps) {
                runCatching { connected.volume = 1f - i.toFloat() / steps }
                delay(PAUSE_FADE_STEP_MS)
            }
            runCatching { connected.pause() }
            runCatching { connected.volume = 1f }
        }
    }

    /** 恢复播放同样淡入：先把音量压到 0，出声后 240ms 内推回 1。 */
    /**
     * 起播不再从 0dB 往上爬：原来 240ms 全程静音，听感就是「按了没动静、然后再出声」。
     * 现在从 0.4 起、140ms 推到 1，照样没有爆音，但声音是跟着按键立刻出来的。
     */
    private fun playWithFadeIn(connected: MediaController) {
        fadeJob?.cancel()
        fadeJob = scope.launch {
            runCatching { connected.volume = PLAY_FADE_START }
            runCatching { connected.play() }
            val steps = PLAY_FADE_STEPS
            val span = 1f - PLAY_FADE_START
            for (i in 1..steps) {
                runCatching { connected.volume = PLAY_FADE_START + span * i / steps }
                delay(PLAY_FADE_STEP_MS)
            }
            runCatching { connected.volume = 1f }
        }
    }

    fun seekTo(positionMs: Long) {
        val total = _state.value.durationMs
        // 拖到最末尾时别把目标压在 duration 上：那等于「立刻播完」，
        // 会被当成一首歌结束直接切歌，表现就是「拖一下进度条就跳下一首」。
        val headroom = if (total > SEEK_TAIL_GUARD_MS * 2) total - SEEK_TAIL_GUARD_MS else total
        val target = positionMs.coerceIn(0L, headroom.coerceAtLeast(0L))
        // 先乐观写回位置：MediaController 的 seekTo 是异步的，等回调回来之前
        // 进度条会短暂回跳到旧值，看起来就是「拖完又弹回去」。
        _state.update { it.copy(positionMs = target) }
        controller?.seekTo(target)
        syncState()
    }

    // ------------------------------------------------------------------ 队列编辑

    fun removeFromQueue(index: Int) {
        if (index !in virtual.indices) return
        val connected = controller ?: return
        val wasCurrent = index == vIndex
        virtual = virtual.toMutableList().apply { removeAt(index) }
        // 窗口里对应的那一项先按「旧坐标」摘掉，再统一重算坐标；
        // 顺序反了的话 controllerIndexOf(vIndex) 会拿到 -1，删当前曲必然走重建窗口（断一下音）。
        val cIndex = win.indexOfFirst { it.vIndex == index }
        if (cIndex >= 0) {
            win.removeAt(cIndex)
            runCatching { connected.removeMediaItem(cIndex) }
        }
        if (wasCurrent) vIndex = index.coerceAtMost(virtual.lastIndex)
        else if (index < vIndex) vIndex--
        reindexWindowByKey()
        if (virtual.isEmpty()) {
            clearQueue()
            return
        }
        if (wasCurrent) {
            val nextSong = virtual.getOrNull(vIndex)
            if (nextSong != null) {
                val inWin = controllerIndexOf(vIndex)
                if (inWin >= 0) {
                    connected.seekTo(inWin, 0L)
                    connected.play()
                } else {
                    jumpTo(vIndex)
                }
            }
        }
        syncState()
        kickFill()
    }

    /** 撤销删除：按原位置塞回队列，不打断正在播的那首（窗口在下一次补料时自然对齐）。 */
    fun insertIntoQueue(song: Song, index: Int) {
        if (index !in 0..virtual.size) return
        virtual = virtual.toMutableList().apply { add(index, song) }
        if (index <= vIndex) vIndex++
        reindexWindowByKey()
        syncState()
        kickFill()
    }

    /**
     * 队列内拖动排序。
     *
     * 只动虚拟顺序；如果两端都在窗口里，顺便把播放器里的顺序也挪一下（不打断播放）。
     * 在窗口外的话，等它被铺进窗口时自然按新顺序进来。
     */
    /**
     * 拖动排序途中的每一步：只动虚拟队列和 UI，不碰播放器。
     *
     * 以前每越过半行就调一次 moveMediaItem + syncState：一次拖动要发十几轮 binder
     * （moveMediaItem、isPlaying、currentPosition、duration），主线程被这些同步调用
     * 卡住，卡片就跟不上手指——手感上就是「脱手」。排序真正落到播放器只在松手时做一次。
     */
    fun moveInQueueLocal(from: Int, to: Int) {
        if (from == to) return
        if (from !in virtual.indices || to !in 0..virtual.size) return
        val currentKey = virtual.getOrNull(vIndex)?.key
        virtual = virtual.toMutableList().apply {
            val song = removeAt(from)
            add(to.coerceIn(0, size), song)
        }
        vIndex = virtual.indexOfFirst { it.key == currentKey }.takeIf { it >= 0 } ?: vIndex
        publishQueueOnly()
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
        syncState()
        kickFill()
    }

    /**
     * 外部把整条队列换掉（一起听：别人加歌 / 删歌 / 排序之后服务端下来的新队列）。
     *
     * 和 [playContext] 的区别是**不打断当前这首**：只要它还在新队列里，就原地继续放，
     * 位置、播放态、已签好的地址全都不动，只把队列本身换掉并按 key 重新对齐窗口。
     * 之前一起听只切歌不换队列，播放器里始终只有进房那一首，唱完自然就「单曲循环」了。
     */
    fun syncQueue(songs: List<Song>, index: Int) {
        val connected = controller ?: return
        val deduped = songs.distinctBy { it.key }
        if (deduped.isEmpty()) return
        val current = _state.value.currentSong
        // 当前这首不在新队列里（例如被移除了）：没得救，按新队列重新起播
        val keepIndex = if (current == null) -1 else deduped.indexOfFirst { it.key == current.key }
        if (current == null || keepIndex < 0) {
            playContext(deduped, index)
            return
        }
        // 已经签好地址的曲目沿用下来，避免「加一首歌就把整队重新签一遍」；
        // 时长按「已知值优先」合并——一起听从服务端拿回来的队列经常带 0，不能盖掉本机实测值。
        val merged = deduped.map { fresh ->
            val playable = virtual.firstOrNull { it.key == fresh.key && isPlayable(it) }
            val known = virtual.firstOrNull { it.key == fresh.key }?.durationMs ?: 0L
            val base = playable ?: fresh
            if (known > base.durationMs) base.copy(durationMs = known) else base
        }
        val sameQueue = merged.size == virtual.size && merged.indices.all {
            merged[it].key == virtual[it].key && merged[it].durationMs == virtual[it].durationMs
        }
        if (sameQueue && vIndex == keepIndex) return

        virtual = merged
        vIndex = keepIndex
        // 新队列里已经没有的歌，从播放器窗口里一并摘掉（从后往前删，坐标不串）
        for (pos in win.indices.reversed()) {
            if (merged.none { it.key == win[pos].song.key }) {
                runCatching { connected.removeMediaItem(pos) }
                win.removeAt(pos)
            }
        }
        reindexWindowByKey()
        // 顺序也变了：把播放器窗口就地挪成新顺序（moveMediaItem，不重建、不打断当前这首）。
        // 以前这里只摘掉被删的歌、不重排窗口，队列看着变了，下一首仍按旧顺序走——
        // 一起听拖动排序「不生效」就是这么来的。
        realignWindowToQueue()
        if (controllerIndexOf(vIndex) < 0) {
            // 窗口被摘空了 / 当前这首丢了：围着它重建（会短暂重拉一次码流）
            rebuildAt(vIndex)
        } else {
            // 新顺序里的「下一首」可能刚才根本不在这段窗口里：先把它补进来
            ensureNextReady()
            syncState()
            kickFill()
        }
    }

    /**
     * 队列顺序变了之后，让播放器里那一小段窗口跟着排好——**不重建、不 prepare**。
     *
     * 以前顺序一变就 rebuildWindow(只放当前一首 + prepare)，在线曲目等于把码流扔掉重拉，
     * 听感就是「切一下模式，停半秒，再响」。moveMediaItem 是就地挪，正在播的那首不停。
     * 返回 false 表示窗口里根本没有当前这首（只能交给调用方重建）。
     */
    private fun realignWindowToQueue(): Boolean {
        val connected = controller ?: return false
        reindexWindowByKey()
        if (controllerIndexOf(vIndex) < 0) return false
        if (win.size > 1) {
            val target = win.sortedBy { it.vIndex }
            if (target.map { it.song.key } != win.map { it.song.key }) {
                // 选择排序：窗口只有十几项，最多几次 moveMediaItem
                for (i in target.indices) {
                    if (win[i].song.key == target[i].song.key) continue
                    val fromPos = win.indexOfFirst { it.song.key == target[i].song.key }
                    if (fromPos < 0) continue
                    runCatching { connected.moveMediaItem(fromPos, i) }
                    val item = win.removeAt(fromPos)
                    win.add(i, item)
                }
            }
        }
        return true
    }

    /**
     * 保证「播完当前这首之后该放的那首」真的躺在播放器里。
     *
     * ExoPlayer 只会顺着它自己的播放列表往下走，而播放列表（[win]）只缓存当前附近几首。
     * 拖动排序把一首窗外的歌拖成「下一首」时，[realignWindowToQueue] 只能在已有项里排序，
     * 播放器根本不知道这首的存在，播完仍旧跳回原来的顺序——用户看到队列 UI 变了、
     * 实际播放顺序没变，就是这么来的。
     *
     * 这里按虚拟顺序取 [vIndex] + 1：不在窗口里就签好它、插到当前项后面（不重建、不断播），
     * 插进去以后它就是播放器眼里的「下一首」。
     */
    private fun ensureNextReady() {
        val connected = controller ?: return
        if (vIndex < 0) return
        val next = virtual.getOrNull(vIndex + 1) ?: return
        // 已经在窗口里：排好序之后它本来就紧挨着当前这首，不用管
        if (win.any { it.song.key == next.key }) return
        if (controllerIndexOf(vIndex) < 0) return
        nextReadyJob?.cancel()
        nextReadyJob = scope.launch {
            val resolved = withContext(Dispatchers.IO) { resolveForQueue(next) }
            if (resolved !is ResolveResult.Ready) return@launch
            // 签的过程中队列可能又变了：重新按 key 定位，确认它还是「下一首」
            val at = virtual.indexOfFirst { it.key == next.key }
            if (at < 0 || at != vIndex + 1) return@launch
            if (win.any { it.song.key == next.key }) return@launch
            val current = controllerIndexOf(vIndex)
            if (current < 0) return@launch
            win.add(current + 1, WinItem(at, resolved.song))
            runCatching {
                connected.addMediaItems(current + 1, listOf(resolved.song.toMediaItem(settings.qualityValue)))
            }
            syncState()
            kickFill()
        }
    }

    fun moveInQueue(from: Int, to: Int) {
        if (from == to) return
        // to 允许等于 size：插到队尾（playNext 在「当前是最后一首」时会走到这个位置）
        if (from !in virtual.indices || to !in 0..virtual.size) return
        val currentKey = virtual.getOrNull(vIndex)?.key
        virtual = virtual.toMutableList().apply {
            val song = removeAt(from)
            add(to.coerceIn(0, size), song)
        }
        // 当前曲目在队列里的位置可能被拖动改掉，跟着它走
        vIndex = virtual.indexOfFirst { it.key == currentKey }.takeIf { it >= 0 } ?: vIndex

        val connected = controller ?: return
        val fromWin = win.indexOfFirst { it.vIndex == from }
        val toWin = win.indexOfFirst { it.vIndex == to }
        if (fromWin >= 0 && toWin >= 0) {
            runCatching { connected.moveMediaItem(fromWin, toWin) }
            val item = win.removeAt(fromWin)
            win.add(toWin, item)
        }
        reindexWindowByKey()
        syncState()
    }

    /** 插队播放：把这首塞到当前曲目后面，下一首就放它。 */
    fun playNext(song: Song) {
        if (vIndex < 0) {
            playContext(listOf(song), 0)
            return
        }
        scope.launch {
            val resolved = resolveOne(song)
            if (resolved == null) {
                PlaybackNotice.brief(if (song.isOnline) "连不上服务器，检查下网络" else "这首没有可播地址")
                return@launch
            }
            val insertAt = (vIndex + 1).coerceIn(0, virtual.size)
            // 这首已经在队列里了：挪过去，而不是再复制一行。
            // 队列里出现两行同 key 会同时毁两件事——列表 key 冲突（直接崩），拖动也会指错行
            val existing = virtual.indexOfFirst { it.key == resolved.key }
            if (existing >= 0) {
                if (existing == vIndex) {
                    PlaybackNotice.brief("正在放的就是这首")
                    return@launch
                }
                val currentAfterRemoval = if (existing < vIndex) vIndex - 1 else vIndex
                moveInQueue(existing, currentAfterRemoval + 1)
                PlaybackNotice.brief("已插到下一首：${resolved.title}")
                return@launch
            }
            virtual = virtual.toMutableList().apply { add(insertAt, resolved) }
            if (insertAt <= vIndex) vIndex++
            reindexWindowByKey()

            val connected = controller ?: return@launch
            val currentC = controllerIndexOf(vIndex)
            if (currentC >= 0) {
                // 直接插到播放器中当前项的后面：不重建、不断播，下一首立刻是它
                win.add(currentC + 1, WinItem(insertAt, resolved))
                runCatching { connected.addMediaItems(currentC + 1, listOf(resolved.toMediaItem(settings.qualityValue))) }
            }
            PlaybackNotice.brief("已插到下一首：${resolved.title}")
            syncState()
        }
    }

    /**
     * 批量续载：把新一批**接到队列末尾**（不是当前歌后面）。
     *
     * 汽水推荐流用这一条。以前实现是「插到当前曲目后面」（`insertV = vIndex + 1`），
     * 用户正在听第 3 首，新拉到的 6 首直接顶到第 4 首开始，把原本排好的歌全挤到后面——
     * 听感上就是「新歌乱插队」。现在只往后接，顺序永远是你看到的那个顺序。
     *
     * 只动虚拟队列，不当场逐首签直链：窗口补料（[kickFill]）会按需把队尾几首签好，
     * 既不浪费请求，也不会因为某首签不出来卡住整批。
     */
    fun appendToQueue(songs: List<Song>) {
        if (songs.isEmpty()) return
        if (vIndex < 0 || virtual.isEmpty()) {
            playContext(songs, 0)
            return
        }
        val known = virtual.mapTo(HashSet()) { it.key }
        val fresh = songs.filter { it.key !in known }
        if (fresh.isEmpty()) return
        virtual = virtual + fresh
        reindexWindowByKey()
        syncState()
        kickFill()
    }

    fun clearQueue() {
        val connected = controller ?: return
        virtual = emptyList()
        vIndex = -1
        win.clear()
        unshuffled = null
        fillJob?.cancel()
        connected.clearMediaItems()
        syncState()
    }

    // ------------------------------------------------------------------ 播放模式

    fun setPlayMode(mode: PlayMode) {
        val connected = controller ?: return
        this.mode = mode
        applyMode(connected, mode)
        prefs.edit().putString(KEY_PLAY_MODE, mode.name).apply()
        applyQueueOrderingForMode(mode)
        syncState()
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
        controller?.setPlaybackSpeed(speed)
        prefs.edit().putFloat(KEY_SPEED, speed).apply()
        syncState()
    }

    fun cyclePlayMode() {
        val next = when (mode) {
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

    /**
     * 打乱不再交给 Media3（那只会把窗口里那几首打乱，等于反复听同几首），
     * 而是把**虚拟队列里还没听的那一段**洗一遍：后面每一首都随机，且互不重复。
     */
    private fun applyQueueOrderingForMode(mode: PlayMode) {
        if (virtual.size < 2 || vIndex < 0) return
        when (mode) {
            PlayMode.SHUFFLE -> {
                val base = unshuffled ?: virtual
                unshuffled = base
                val curIndex = base.indexOfFirst { it.key == virtual.getOrNull(vIndex)?.key }
                    .takeIf { it >= 0 } ?: vIndex
                // 已经听过的这一段顺序不动，只把后面没听的洗一遍：
                // 当前这首保持原位，切过去之后每一首都是新的
                virtual = base.take(curIndex + 1) + base.drop(curIndex + 1).shuffled()
                vIndex = curIndex
            }
            PlayMode.LIST_LOOP, PlayMode.SEQUENTIAL -> {
                val base = unshuffled ?: return
                val currentKey = virtual.getOrNull(vIndex)?.key
                virtual = base
                vIndex = base.indexOfFirst { it.key == currentKey }.takeIf { it >= 0 } ?: 0
                unshuffled = null
            }
            PlayMode.SINGLE_LOOP -> return
        }
        // 顺序变了：窗口里的坐标跟着重算，但**只是把这几项挪个位置**。
        // 绝不在这里 setMediaItems + prepare——那会把码流丢掉重拉，切换模式就听见一下停顿。
        val connected = controller ?: return
        if (!realignWindowToQueue()) {
            // 极少数情况（当前曲不在窗口里，比如队列刚被外部改过）才退回重建
            val song = virtual.getOrNull(vIndex) ?: return
            val position = connected.currentPosition
            val wasPlaying = connected.isPlaying
            rebuildWindow(vIndex, song, play = wasPlaying, positionMs = position)
            return
        }
        // 洗牌之后窗口里那几首在新顺序里已经不相邻，留着只会让「下一首」落空、还得现签。
        // 这时候只留正在播的那一首（removeMediaItem 不会打断它），其余交给 kickFill 按新顺序补。
        val orders = win.map { it.vIndex }.sorted()
        val contiguous = orders.isNotEmpty() && orders.last() - orders.first() + 1 == orders.size
        if (!contiguous) {
            val cur = controllerIndexOf(vIndex)
            if (cur >= 0) {
                for (i in win.indices.reversed()) {
                    if (i == cur) continue
                    runCatching { connected.removeMediaItem(i) }
                    win.removeAt(i)
                }
            }
        }
        syncState()
        kickFill()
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

    /**
     * 窗口放到底了：按虚拟队列往下走。
     *
     * 重要前提（0.7.49）：**这首歌真的播出来过**。
     * 放不出来的曲目（0 秒、解不出帧）ExoPlayer 往往直接给一个 STATE_ENDED，
     * 旧逻辑在这里就无脑 next()，下一首也坏就再 next()——用户看到的就是队列被一首首跳过去。
     * 现在一次都没播出来就「结束」的，按坏曲子处理：原地抢救，绝不前进。
     */
    private fun onWindowEnded() {
        val song = _state.value.currentSong
        if (song != null && !itemProgressed) {
            requestRepair(song, "这首没播出来")
            return
        }
        // 音源被截断（服务端只给了前几秒）：别当这首正常播完。
        // 否则单曲循环会把 3 秒的流重来一遍（听感就是「第 3 秒跳回第 1 秒」），
        // 列表循环则会莫名其妙跳下一首。这种按坏流原地重连一条新直链。
        if (song != null) {
            val played = _state.value.durationMs
            val declared = song.durationMs
            if (declared >= EARLY_END_MIN_MS && played in 1..(declared * 60 / 100)) {
                requestRepair(song, "音源不完整")
                return
            }
        }
        when (mode) {
            PlayMode.SINGLE_LOOP -> {
                controller?.seekTo(0L)
                controller?.play()
            }
            // 顺序播放：播完最后一首就停在这里（按钮仍是播放态，用户自己按上一首）
            PlayMode.SEQUENTIAL -> {
                if (vIndex >= virtual.lastIndex) syncState() else next()
            }
            else -> next()
        }
    }

    /**
     * 下载文件被删（单档或全清）：正在播的就是这个文件时，当场改联网播，
     * 不要等 ExoPlayer 报「文件不存在」，再让用户猜是不是网络问题。
     */
    fun onDownloadFileRemoved(songKey: String?) {
        val song = _state.value.currentSong ?: return
        if (songKey != null && song.key != songKey) return
        val path = song.localPath ?: return
        if (File(path).exists()) return
        toast("下载文件已删除，改联网播放…")
        requestRepair(song, "下载已删除")
    }

    // ------------------------------------------------------------------ 自愈 / 提示

    private fun toast(text: String) = PlaybackNotice.brief(text)

    /**
     * 缓冲看门狗：Media3 默认会等很久才报错，等的过程在用户眼里就是「卡死」。
     * 6 秒还没出声音就先说话；再过 14 秒仍无起色，按错误处理（换直链重连）。
     */
    private fun watchBuffering(playbackState: Int) {
        bufferJob?.cancel()
        if (playbackState != Player.STATE_BUFFERING) return
        val song = _state.value.currentSong ?: return
        bufferJob = scope.launch {
            delay(6_000L)
            if (controller?.playbackState != Player.STATE_BUFFERING) return@launch
            toast(
                if (song.cachedQuality != null) "缓存不全，补数据中…"
                else "网络慢，缓冲中：${song.title}",
            )
            delay(14_000L)
            if (controller?.playbackState != Player.STATE_BUFFERING) return@launch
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
    private fun updateSilentWatch() {
        // 看门狗常驻：isPlaying=false 也可能是「0 秒 / 0 秒卡住」，靠 playing 判断会漏判
        if (silentJob?.isActive == true) return
        silentJob = scope.launch {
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
        val connected = controller ?: return
        val song = _state.value.currentSong ?: return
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
            if (now - idleSince >= STALL_TRIGGER_MS) onUnplayable(song, "播放器停住了", now)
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
            onUnplayable(song, "拿不到音频信息", now)
            return
        }

        // 3) 有缓冲、有位置，但 PCM 不出来：解不出帧
        //    探针没挂上时这条不成立（isProducing 恒 false），否则会把能放的全判死
        if (AudioOutputMonitor.attached && stuckMs >= STALL_TRIGGER_MS &&
            aheadMs >= SILENT_MIN_AHEAD_MS && !AudioOutputMonitor.isProducing()
        ) {
            onUnplayable(song, "进度卡住", now)
            return
        }

        // 4) 位置在走、PCM 也在流，但一直是静音
        if (!AudioOutputMonitor.attached) return
        if (pos < SILENT_MIN_POSITION_MS) return
        if (!AudioOutputMonitor.isProducing()) return
        if (aheadMs < SILENT_MIN_AHEAD_MS) return
        if (AudioOutputMonitor.silentForMs() < SILENT_TRIGGER_MS) return
        onUnplayable(song, "没有声音", now)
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
    private fun onUnplayable(song: Song, reason: String, now: Long) {
        android.util.Log.d(
            "NovaHealth",
            "unplayable reason=$reason song=${song.title} stage=$repairStage " +
                "pos=${lastHealthPos} kbps=${AudioOutputMonitor.networkKbps()}",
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
     * 不再去别的音源找同款、不再弹窗问要不要换——用户明确要求移除自动换源。
     */
    private fun requestRepair(song: Song, reason: String) {
        if (repairKey != song.key) resetRepair(song.key)
        if (repairStage >= STAGE_GIVE_UP) return
        if (repairJob?.isActive == true) return

        when (repairStage) {
            STAGE_NONE -> {
                repairStage = STAGE_RERESOLVED
                repairJob = scope.launch { repairOnce(song, reason) }
            }
            else -> {
                repairStage = STAGE_GIVE_UP
                toast(giveUpMessage(reason, lastErrorDetail))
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
    private fun resetRepair(songKey: String?, force: Boolean = false) {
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
     * 只做**一次**。失败不会自己再来一遍，下一步由 [requestRepair] 的预算决定。
     */
    private suspend fun repairOnce(song: Song, reason: String) {
        val connected = controller ?: return
        bufferJob?.cancel()
        // 修复本身要花时间：这段时间看门狗别再判死，否则就是自己打断自己
        healthMuteUntil = SystemClock.elapsedRealtime() + HEALTH_MUTE_AFTER_REPAIR_MS

        val position = connected.currentPosition.coerceAtLeast(0L)
        val wasPlaying = connected.playWhenReady
        // FLAC 直链换一档保底（同源、只降码率）：QQ 的 FLAC 体积大、个别机型解不出来，
        // 与其在同一个坏容器上再撞一次，不如直接要 320K mp3。没有保底出口时退回原来的解析器。
        val flacStream = song.streamUrl?.contains(".flac", ignoreCase = true) == true ||
            song.uri.toString().contains(".flac", ignoreCase = true)
        val resolver = if (flacStream) {
            fallbackResolver ?: networkResolver
        } else {
            networkResolver
        }

        if (resolver == null) {
            // 没有网络层可用（比如纯本地场景）：没得修，直接收手
            repairStage = STAGE_GIVE_UP
            toast(giveUpMessage(reason, lastErrorDetail))
            return
        }

        if (wasPlaying) {
            val detail = lastErrorDetail
            toast(
                when {
                    // 有真实原因就说真实原因：别把「解封装失败」也说成「网络不稳」
                    detail != null -> "播放出错（$detail），重连一次…"
                    reason in HEALTH_REASONS -> "$reason，重新取一次音频…"
                    song.cachedQuality != null -> "缓存不全，改联网播…"
                    else -> "网络不稳，重连中…"
                },
            )
        }

        val url = runCatching { resolver(song) }.getOrNull()
        if (url.isNullOrBlank()) {
            // 原音源签不出地址：到此为止，不再重试、不再找别的音源
            repairStage = STAGE_GIVE_UP
            toast(giveUpMessage(reason, lastErrorDetail))
            return
        }

        autoRetryCount = 0
        val fresh = song.copy(
            uri = Uri.parse(url),
            streamUrl = url,
            cachedQuality = null,
            localPath = null,
            downloadedQuality = null,
        )
        val cIndex = controllerIndexOf(vIndex)
        if (cIndex >= 0) {
            win[cIndex] = WinItem(vIndex, fresh)
            runCatching { connected.replaceMediaItem(cIndex, fresh.toMediaItem(settings.qualityValue)) }
            runCatching { connected.seekTo(cIndex, position) }
        }
        if (vIndex in virtual.indices) {
            virtual = virtual.toMutableList().apply { set(vIndex, fresh) }
        }
        // 重载之后重新计时，并给它一个观察期
        resetHealthTracking()
        healthMuteUntil = SystemClock.elapsedRealtime() + HEALTH_MUTE_AFTER_REPAIR_MS
        runCatching { connected.prepare() }
        if (wasPlaying) {
            runCatching { connected.play() }
            toast(if (song.cachedQuality != null) "已改联网播" else "已重连，继续播")
        }
        syncState()
    }

    private fun cancelAutoRetry() {
        autoRetryJob?.cancel()
        autoRetryJob = null
        autoRetryCount = 0
    }

    // ------------------------------------------------------------------ 状态同步

    /**
     * 只更新队列/下标，不去问播放器（isPlaying / currentPosition / duration 都是同步 binder 调用）。
     * 拖动排序每秒要重排十几次，用这个才不会把主线程拖住。
     */
    private fun publishQueueOnly() {
        val last = _state.value
        _state.value = last.copy(queue = virtual, currentIndex = vIndex)
    }

    private fun syncState() {
        val connected = controller ?: return
        val realDuration = connected.duration
            .takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L
        // 播放器真正解码出长度后回填到曲目：一起听房间、歌词对齐都靠 Song.durationMs，
        // 而在线搜索接口给的时长经常是 0（尤其是汽水/波点）。
        if (realDuration > 0L && connected.playbackState == Player.STATE_READY) {
            patchCurrentDuration(connected, realDuration)
        }
        val currentSong = if (vIndex in virtual.indices) virtual[vIndex] else win.getOrNull(connected.currentMediaItemIndex)?.song
        _state.value = PlaybackState(
            currentSong = currentSong,
            isPlaying = connected.isPlaying,
            playWhenReady = connected.playWhenReady,
            positionMs = connected.currentPosition.coerceAtLeast(0L),
            durationMs = realDuration,
            queue = virtual,
            currentIndex = vIndex,
            playMode = mode,
            speed = speed,
        )
        persistState()
    }

    /**
     * 把 ExoPlayer 实测时长补进当前曲目（只补元数据为 0 的）。
     *
     * 只在 STATE_READY 且「窗口里这一项就是虚拟队列当前项」时写，切歌瞬间不会把
     * 上一首的长度挂到新歌上；已经有非 0 时长的曲目保持原样。
     */
    private fun patchCurrentDuration(connected: MediaController, durationMs: Long) {
        if (vIndex !in virtual.indices) return
        val song = virtual[vIndex]
        if (song.durationMs > 0L) return
        val winIndex = win.indexOfFirst { it.vIndex == vIndex }
        if (winIndex < 0 || connected.currentMediaItemIndex != winIndex) return
        if (win[winIndex].song.key != song.key) return
        val fixed = song.copy(durationMs = durationMs)
        virtual = virtual.toMutableList().also { it[vIndex] = fixed }
        win[winIndex] = win[winIndex].copy(song = fixed)
    }

    private fun persistState() = snapshotter.save(_state.value)

    /** 只在播放器还是空的时候恢复，避免覆盖「服务还活着、正在播」的现状。 */
    private fun restoreLastSession(connected: MediaController) {
        snapshotter.enabled = true
        if (connected.mediaItemCount > 0) return
        val snapshot = snapshotter.load() ?: return
        if (snapshot.queue.isEmpty()) return

        // 老版本可能把同一首存了两行：恢复时按 key 去重，队列不变式从这里开始守住
        virtual = snapshot.queue.distinctBy { it.key }
        val anchor = snapshot.queue.getOrNull(snapshot.index) ?: snapshot.queue.first()
        vIndex = virtual.indexOfFirst { it.key == anchor.key }.coerceAtLeast(0)
        unshuffled = null
        win.clear()

        // 只摆当前这一首（其余等播放时再签）：旧直链可能早过期，提前塞进去只会一开机就报错
        val playable = anchor.downloadedQuality != null || anchor.cachedQuality != null ||
            anchor.uri.toString().isNotBlank()
        if (playable) {
            win += WinItem(vIndex, anchor)
            runCatching {
                connected.setMediaItems(listOf(anchor.toMediaItem(settings.qualityValue)), 0, snapshot.positionMs)
                connected.prepare()
            }
            syncState()
        } else {
            // 恢复要签直链，期间用户可能已经自己点了一首：那这次恢复就作废，别把旧锚点塞回去
            val token = jumpToken
            scope.launch {
                val resolved = resolveOne(anchor)
                if (token != jumpToken) return@launch
                if (resolved != null) {
                    if (vIndex in virtual.indices) {
                        virtual = virtual.toMutableList().apply { set(vIndex, resolved) }
                    }
                    rebuildWindow(vIndex, resolved, play = false, positionMs = snapshot.positionMs)
                } else {
                    PlaybackNotice.brief("上次这首歌没恢复出来，点一首重新开始")
                }
            }
        }
    }

    private fun updatePositionPolling() {
        positionJob?.cancel()
        val connected = controller ?: return
        if (!connected.isPlaying) return
        positionJob = scope.launch {
            while (isActive) {
                _state.update { it.copy(positionMs = connected.currentPosition.coerceAtLeast(0L)) }
                persistState()
                delay(500)
            }
        }
    }

    companion object {
        private const val KEY_PLAY_MODE = "play_mode"
        private const val KEY_SPEED = "speed"

        /** 拖进度条时离歌尾留的余量：压到 duration 上等于「立刻播完」，会被当成结束去切歌。 */
        private const val SEEK_TAIL_GUARD_MS = 800L

        /** 判定「音源被截断」的最短声明时长：太短的片段（铃声、试听）本来就这样，不修。 */
        private const val EARLY_END_MIN_MS = 30_000L

        /** 五档倍速，顺序就是循环顺序。 */
        private val SPEED_STEPS = floatArrayOf(0.75f, 1f, 1.25f, 1.5f, 2f)

        /** 淡入/淡出：12 步 × 20ms ≈ 240ms。 */
        /** 暂停：120ms 收干净，按下去就该停，别让人以为没点上。 */
        private const val PAUSE_FADE_STEPS = 6
        private const val PAUSE_FADE_STEP_MS = 20L

        /** 起播：从 0.4 起、140ms 推到 1。声音立刻出来，只是不「啪」一下。 */
        private const val PLAY_FADE_START = 0.4f
        private const val PLAY_FADE_STEPS = 7
        private const val PLAY_FADE_STEP_MS = 20L

        /**
         * 后面常备几首已签好的：正常播放永远不断档。
         * 3 首 ≈ 十几分钟，够用又不至于一次性打太多接口。
         */
        private const val AHEAD = 3

        /** 前面备 1 首：按「上一首」是一点就响；再往前就现签。 */
        private const val BEHIND = 1

        /** 直链缓存多少首（LRU）：来回切同几首不再重签。 */
        private const val RESOLVE_CACHE_SIZE = 24

        /** 直链缓存有效期：太早签的地址可能已经过期。 */
        private const val RESOLVE_TTL_MS = 10 * 60 * 1000L

        /** 签失败之后的冷却：这段时间不再试同一首。 */
        private const val FAIL_TTL_MS = 60 * 1000L

        /** 连续静音多久判定「这首放不出声」：6 秒。正常的静音前奏很少超过 3–4 秒。 */
        private const val SILENT_TRIGGER_MS = 6_000L

        /** 起播后多久才开始判：解码器刚起、样本不足时的静音不算。 */
        private const val SILENT_MIN_POSITION_MS = 2_000L

        /** 缓冲区至少还有这么多才判无声：不够就是网速问题，不赖音源。 */
        private const val SILENT_MIN_AHEAD_MS = 1_500L

        /**
         * 判定「进度不走 / 拿不到音频信息」的时间：8 秒。
         * 留够 prepare 和起播的时间，避免正常歌刚点开就被判死。
         */
        private const val STALL_TRIGGER_MS = 8_000L

        /** 刚重取 / 刚换源后的观察期：这段时间不做健康判定。 */
        private const val HEALTH_MUTE_AFTER_REPAIR_MS = 8_000L

        /** 修复预算的三级：没修过 → 重取过一次 → 给过换源提示（含用户拒绝），到此为止。 */
        private const val STAGE_NONE = 0
        private const val STAGE_RERESOLVED = 1
        private const val STAGE_GIVE_UP = 2

        /** 修复后真的播到这个位置，就当修好了，预算回满。 */
        private const val HEAL_PROGRESS_MS = 15_000L

        /** 健康看门狗给出的原因：这些都不是网络问题，提示文案要区别对待。 */
        private val HEALTH_REASONS = setOf("没有声音", "拿不到音频信息", "进度卡住", "播放器停住了")
    }
}
