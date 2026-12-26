package com.am.music.playback

import android.content.ComponentName
import android.content.Context
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.am.music.data.model.Song
import com.am.music.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
 *
 * 具体协作类：起播/切歌 [PlaybackStarter]、补料 [QueueFiller]、队列编辑 [PlaybackQueueEditor]、
 * 模式/倍速 [PlaybackModes]、自愈 [PlaybackHealth]、状态快照与落盘 [PlaybackStateSync]、
 * 启动恢复 [PlaybackSessionRestore]、播完推进 [PlaybackContinuation]。本体只做装配与对外门面。
 */
@OptIn(UnstableApi::class)
class PlaybackManager(context: Context, private val settings: SettingsRepository) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val prefs = context.getSharedPreferences("playback_settings", Context.MODE_PRIVATE)
    private var controller: MediaController? = null

    /** 虚拟队列 + Media3 窗口的坐标系。 */
    private val queue = PlaybackQueue()

    /** 用户意义上的整条队列。 */
    private var virtual: List<Song>
        get() = queue.virtual
        set(value) { queue.virtual = value }

    /** 当前曲目在 [virtual] 里的位置。 */
    private var vIndex: Int
        get() = queue.index
        set(value) { queue.index = value }

    /** 交给 Media3 的那一段（顺序必须与播放器里一致）。 */
    private val win: MutableList<WinItem> get() = queue.win

    /** 打乱模式下保留一份原始顺序，关掉打乱要能还原。 */
    private var unshuffled: List<Song>?
        get() = queue.unshuffled
        set(value) { queue.unshuffled = value }

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    /** 低频 UI 只需知道当前曲目是否变化，避免被 500ms 进度快照反复唤醒。 */
    val currentSongKey: StateFlow<String?> = state
        .map { it.currentSong?.key }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, _state.value.currentSong?.key)

    /** 只跟着换歌走的当前曲目流：主页封面墙、私聊分享按钮这类不需要播放进度的页面收它。 */
    val currentSong: StateFlow<Song?> = state
        .map { it.currentSong }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, _state.value.currentSong)

    /** 落盘（「上次听到哪」）单独交给 [PlaybackSnapshotter]：节流、截队列都在那边。 */
    private val snapshotter = PlaybackSnapshotter(context)

    /** 状态快照、实测时长回填、位置轮询与落盘。 */
    private val stateSync = PlaybackStateSync(
        scope = scope,
        queue = queue,
        stateFlow = _state,
        snapshotter = snapshotter,
        controller = { controller },
        playMode = { modes.playMode },
        speed = { modes.speed },
    )

    /** 切歌代次：任何一次 playContext / jumpTo 都会自增，异步回调据此判断自己是否过期。 */
    val switchEpoch: Long get() = starter.switchEpoch

    /** 直链解析与缓存（LRU / 去重 / 失败冷却）都在这里。 */
    private val resolver = PlaybackResolver()

    /** 起播 / 切歌 / 重建窗口。 */
    private val starter: PlaybackStarter = PlaybackStarter(
        queue = queue,
        resolver = resolver,
        host = object : PlaybackStarterHost {
            override val starterController: MediaController? get() = controller
            override val starterScope: CoroutineScope get() = scope
            override val starterPlayMode: PlayMode get() = modes.playMode
            override fun starterQualityValue(): String = settings.qualityValue
            override fun starterGate(): String? = playGate?.invoke()
            override fun starterSyncState() = syncState()
            override fun starterKickFill() = kickFill()
            override fun starterResetRepair(songKey: String) =
                health.resetRepair(songKey, force = true)
        },
    )

    /** 正在跑的淡入淡出；连续点 pause/play 时取消上一条，避免两条曲线打架。 */
    private val fader = PlaybackFader(scope)

    /** 上一次点击想要的播放状态：渐隐期间 isPlaying 是旧值，靠它判断这一下是「暂停」还是「继续」。 */
    private var wantPlaying: Boolean? = null

    /** 队列补料：窗口铺开与「下一首」就绪都委托给它。 */
    private val filler: QueueFiller = QueueFiller(
        scope = scope,
        queue = queue,
        resolver = resolver,
        controller = { controller },
        qualityValue = { settings.qualityValue },
        onStateChanged = { syncState() },
        onWindowNeedsRebuild = { starter.rebuildAt(it) },
        onQueueCleared = { clearQueue() },
    )

    /** 队列编辑：删除 / 排序 / 外部整队 / 插队 / 续载都委托给它。 */
    private val queueEditor: PlaybackQueueEditor = PlaybackQueueEditor(
        queue = queue,
        resolver = resolver,
        host = object : QueueEditorHost {
            override val queueController: MediaController? get() = controller
            override val queueScope: CoroutineScope get() = scope
            override val queueCurrentSong: Song? get() = _state.value.currentSong
            override fun queueQualityValue(): String = settings.qualityValue
            override fun queueSyncState() = syncState()
            override fun queuePublishOnly() = stateSync.publishQueueOnly()
            override fun queueKickFill() = kickFill()
            override fun queueKickFillCancel() = filler.cancel()
            override fun queuePlayContext(songs: List<Song>, index: Int) =
                playContext(songs, index)
            override fun queueJumpTo(index: Int) = starter.jumpTo(index)
            override fun queueRebuildAt(index: Int) = starter.rebuildAt(index)
        },
    )

    /** 播放模式与倍速：排序规则、播放器 repeat/shuffle 参数都委托给它。 */
    private val modes: PlaybackModes = PlaybackModes(
        queue = queue,
        prefs = prefs,
        queueEditor = queueEditor,
        host = object : PlaybackModeHost {
            override val modeController: MediaController? get() = controller
            override fun modeRebuildWindow(index: Int, song: Song, play: Boolean, positionMs: Long) =
                starter.rebuildWindow(index, song, play, positionMs)
            override fun modeSyncState() = syncState()
            override fun modeKickFill() = kickFill()
            override fun modeControllerIndexOf(virtualIndex: Int): Int =
                controllerIndexOf(virtualIndex)
        },
    )

    /** 当前播放模式（队列推进的规则就靠它）。 */
    private val mode: PlayMode get() = modes.playMode

    /** 当前倍速；建控制器时按这个值恢复，切歌 / 重连都保持。 */
    private val speed: Float get() = modes.speed

    /** 播放自愈：缓冲看门狗、健康判定与修复预算都委托给它。 */
    private val health: PlaybackHealth = PlaybackHealth(
        host = object : PlaybackHealthHost {
            override val healthScope: CoroutineScope get() = scope
            override val healthController: MediaController? get() = controller
            override val healthState: PlaybackState get() = _state.value
            override val healthIndex: Int get() = vIndex
            override fun healthSongAt(index: Int): Song? = virtual.getOrNull(index)
            override fun healthControllerIndexOf(virtualIndex: Int): Int = controllerIndexOf(virtualIndex)
            override fun healthQualityValue(): String = settings.qualityValue
            override fun healthReplaceWindowItem(windowIndex: Int, song: Song) {
                win[windowIndex] = WinItem(vIndex, song)
            }
            override fun healthReplaceVirtualItem(index: Int, song: Song) {
                virtual = virtual.toMutableList().apply { set(index, song) }
            }
            override fun healthSyncState() = syncState()
            override fun healthToast(text: String) = toast(text)
        },
        resolver = resolver,
    )

    /** 启动时把上次的歌、队列与位置摆回来（不自动出声）。 */
    private val restore = PlaybackSessionRestore(
        queue = queue,
        snapshotter = snapshotter,
        resolver = resolver,
        host = object : PlaybackRestoreHost {
            override val restoreScope: CoroutineScope get() = scope
            override fun restoreQualityValue(): String = settings.qualityValue
            override fun restoreSyncState() = syncState()
            override fun restoreJumpToken(): Int = starter.jumpToken
            override fun restoreRebuildWindow(index: Int, song: Song, play: Boolean, positionMs: Long) =
                starter.rebuildWindow(index, song, play, positionMs)
            override fun restoreNotice(text: String) = toast(text)
        },
    )

    /** 队列推进的边界规则：播完往哪走、下载文件被删了怎么改道。 */
    private val continuation = PlaybackContinuation(
        queue = queue,
        host = object : PlaybackContinuationHost {
            override val continueController: MediaController? get() = controller
            override val continueCurrentSong: Song? get() = _state.value.currentSong
            override val continueDurationMs: Long get() = _state.value.durationMs
            override val continuePlayMode: PlayMode get() = mode
            override val continueIndex: Int get() = vIndex
            override val continueQueueSize: Int get() = virtual.size
            override val continueItemProgressed: Boolean get() = health.itemProgressed
            override fun continueRequestRepair(song: Song, reason: String) = health.requestRepair(song, reason)
            override fun continueNext() = next()
            override fun continueSyncState() = syncState()
            override fun continueToast(text: String) = toast(text)
        },
    )

    /**
     * 重新解析直链的出口，由 AppContainer 在仓库建好后注入（播放器不认识网络层）。
     * 传 null 表示这一轮没法自救，只能如实告诉用户失败了。
     */
    var networkResolver: (suspend (Song) -> String?)?
        get() = resolver.networkResolver
        set(value) { resolver.networkResolver = value }

    /**
     * 「保底一档」的解析出口（0.7.51）：同一个音源、只降码率（QQ 要 320K mp3）。
     *
     * 只在「当前是 FLAC 直链、又放不出来」时用。QQ 的 FLAC 地址体积大（一首 30MB 起）、
     * 个别机器的解码/解封装对它不友好，这时候换成同源的 mp3 比继续在坏容器上重试有用得多。
     */
    var fallbackResolver: (suspend (Song) -> String?)?
        get() = resolver.fallbackResolver
        set(value) { resolver.fallbackResolver = value }

    /**
     * 自动换源的同款查找出口（0.8.32）：原音源确实放不出来时，去其他音源找
     * 歌名 + 作者完全一致的同款。正常播放不会调用。
     */
    var sourceFinder: (suspend (Song, Set<com.am.music.data.model.OnlinePlatform>) -> Song?)?
        get() = resolver.sourceFinder
        set(value) { resolver.sourceFinder = value }

    /** 是否允许自动换源（一起听普通成员等跟随场景由上层关掉）。 */
    var allowSourceSwitch: () -> Boolean
        get() = resolver.allowSourceSwitch
        set(value) { resolver.allowSourceSwitch = value }

    /** 队列补料的解析出口：把一首「还没有地址」的候选曲解析成可入队的曲目。 */
    var queueResolver: (suspend (Song) -> Song?)?
        get() = resolver.queueResolver
        set(value) { resolver.queueResolver = value }

    /** 自定义封面改了（或恢复默认）：把正在播的那首重建一次 MediaItem。 */
    fun refreshArtwork(songKey: String) = starter.refreshArtwork(songKey)

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val connected = controller ?: return
            val cIndex = connected.currentMediaItemIndex
            val item = win.getOrNull(cIndex) ?: return
            // 前后插曲目时 Media3 也会回调一次，目标没变就别打断当前状态
            if (item.vIndex != vIndex) {
                vIndex = item.vIndex
                // 换歌了：上一首的缓冲提示、修复预算、「没声音」判定都不带到这一首
                health.resetForNewSong(item.song.key)
            }
            syncState()
            kickFill()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            wantPlaying = null
            syncState()
            health.watchBuffering(playbackState)
            // 窗口放完了：交给虚拟队列决定下一首（列表循环回到第一首、单曲循环原地重来）
            if (playbackState == Player.STATE_ENDED) continuation.onWindowEnded()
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
            health.onPlayerError(song, detail)
        }

        override fun onRepeatModeChanged(repeatMode: Int) = syncState()
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = syncState()
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // 渐隐/渐入走完了：意图交还给播放器的真实状态，别让一次点击的旧意图一直挂着
            wantPlaying = null
            syncState()
            updatePositionPolling()
            health.updateSilentWatch()
        }
    }

    init {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val connected = future.get()
            controller = connected
            connected.addListener(listener)
            modes.onConnected(connected)
            // 进程被杀后重新打开：把上次的歌和位置摆回来（不自动出声）
            restore.restore(connected)
            syncState()
            updatePositionPolling()
            health.updateSilentWatch()
        }, ContextCompat.getMainExecutor(context))
    }

    // ------------------------------------------------------------------ 起播

    /**
     * 0.7.34 播放闸：返回非空字符串 = 拦截本次播放并 toast 提示（未登录禁止播放）。
     * 由 AppContainer 注入；null/返回 null 表示放行。
     */
    var playGate: (() -> String?)? = null

    fun playContext(songs: List<Song>, index: Int, anchor: Song? = null) =
        starter.playContext(songs, index, anchor)

    // ------------------------------------------------------------------ 窗口补料

    /** 围绕当前曲目把窗口铺开（细节在 [QueueFiller]）。 */
    private fun kickFill() = filler.kick()

    private fun controllerIndexOf(virtualIndex: Int): Int = queue.controllerIndexOf(virtualIndex)

    // ------------------------------------------------------------------ 切歌

    fun next() = starter.next()

    fun previous() = starter.previous()

    fun playAt(index: Int) = starter.playAt(index)

    private fun rebuildWindow(index: Int, song: Song, play: Boolean, positionMs: Long = 0L) =
        starter.rebuildWindow(index, song, play, positionMs)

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
    private fun pauseWithFade(connected: MediaController) = fader.pauseWithFade(connected)

    /**
     * 恢复播放同样淡入：先把音量压到 0，出声后 240ms 内推回 1。
     *
     * 起播不再从 0dB 往上爬：原来 240ms 全程静音，听感就是「按了没动静、然后再出声」。
     * 现在从 0.4 起、140ms 推到 1，照样没有爆音，但声音是跟着按键立刻出来的。
     */
    private fun playWithFadeIn(connected: MediaController) = fader.playWithFadeIn(connected)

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
        stateSync.recordSeek(target)
    }

    // ------------------------------------------------------------------ 队列编辑

    fun removeFromQueue(index: Int) = queueEditor.removeFromQueue(index)

    fun insertIntoQueue(song: Song, index: Int) = queueEditor.insertIntoQueue(song, index)

    fun moveInQueueLocal(from: Int, to: Int) = queueEditor.moveInQueueLocal(from, to)

    fun commitQueueOrder() = queueEditor.commitQueueOrder()

    fun syncQueue(songs: List<Song>, index: Int) = queueEditor.syncQueue(songs, index)

    fun moveInQueue(from: Int, to: Int) = queueEditor.moveInQueue(from, to)

    fun playNext(song: Song) = queueEditor.playNext(song)

    fun clearQueue() = queueEditor.clearQueue()

    // ------------------------------------------------------------------ 播放模式

    fun setPlayMode(mode: PlayMode) = modes.setPlayMode(mode)

    fun cycleSpeed() = modes.cycleSpeed()

    fun setSpeed(value: Float) = modes.setSpeed(value)

    fun cyclePlayMode() = modes.cyclePlayMode()

    // ------------------------------------------------------------------ 边界规则 / 提示

    /** 下载文件被删（单档或全清）：正在播的就是这个文件时，当场改联网播。 */
    fun onDownloadFileRemoved(songKey: String?) = continuation.onDownloadFileRemoved(songKey)

    private fun toast(text: String) = PlaybackNotice.brief(text)

    // ------------------------------------------------------------------ 状态同步

    /** 逐帧读取的实时播放位置（采样时刻 + 经过时间外推），供歌词高亮与音频严格对齐。 */
    fun livePositionMs(): Long = stateSync.livePositionMs()

    private fun syncState() = stateSync.sync()

    private fun updatePositionPolling() = stateSync.updatePositionPolling()

    companion object {
        /** 拖进度条时离歌尾留的余量：压到 duration 上等于「立刻播完」，会被当成结束去切歌。 */
        private const val SEEK_TAIL_GUARD_MS = 800L
    }
}
