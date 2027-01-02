package com.am.music.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.am.music.AMMusicApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private companion object {
        /** 通知点击的 PendingIntent 请求码，固定值保证重复 getActivity 复用同一个。 */
        const val REQ_OPEN_PLAYER = 7101
    }

    /** 定时关闭看门狗与渐隐用的主线程调度器（服务主线程 = 播放器所属线程）。 */
    private val mainHandler = Handler(Looper.getMainLooper())
    private var sleepFading = false

    /**
     * 定时关闭看门狗（0.7.38）。
     *
     * 为什么放在服务里：定时关闭以前只有 Application 层一条协程在数，App 一进后台被冻结，
     * 到点就没人叫停。播放服务是跟着「正在播放」活的（还有 WAKE_MODE_LOCAL 的 CPU 锁），
     * 每秒查一次截止时刻，比 UI 协程可靠得多；哪怕系统闹钟被厂商拦住，只要歌还在放，
     * 这里也能准点停。
     */
    private val sleepWatchdog = object : Runnable {
        override fun run() {
            runCatching { enforceSleepDeadline() }
            mainHandler.postDelayed(this, 1_000L)
        }
    }

    private fun enforceSleepDeadline() {
        val player = session?.player ?: return
        if (!hasSleepDeadline()) return
        if (!sleepDeadlineOverdue()) return
        clearSleepDeadline()
        // 没在播就不用渐隐了，直接把状态复位
        if (player.isPlaying) fadeOutAndPause(player)
    }

    /** 到点不硬切：240ms 内把音量推到 0 再暂停，停完复位音量（否则下次播放一片死寂）。 */
    private fun fadeOutAndPause(player: Player) {
        if (sleepFading) return
        sleepFading = true
        val steps = 6
        var i = 0
        val step = object : Runnable {
            override fun run() {
                i++
                if (i >= steps) {
                    runCatching { player.pause() }
                    runCatching { player.volume = 1f }
                    sleepFading = false
                    return
                }
                runCatching { player.volume = 1f - i.toFloat() / steps }
                mainHandler.postDelayed(this, 40L)
            }
        }
        step.run()
    }

    /** 音乐类音频属性；是否独占焦点由设置决定，见下方 [applyMixMode]。 */
    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    override fun onCreate() {
        super.onCreate()
        // 通知形态跟着「系统媒体岛」开关走：关闭时换成不带 MediaStyle 的普通通知，
        // 系统/ROM 就不会再顶出媒体岛（自己实现岛的前提）。必须在建 session 之前装上。
        val settings = (application as AMMusicApp).container.settingsRepository
        setMediaNotificationProvider(
            SwitchableMediaNotificationProvider(this) { settings.hideSystemMediaIsland.value }
        )

        // 音频链路：内存缓存 → SimpleCache 磁盘缓存 → 网络。
        // FLAG_IGNORE_CACHE_ON_ERROR 保证缓存文件损坏时不会一首歌彻底播不了，退化为直接回源。
        // 汽水流是加密 CDN 直链：命中 QishuiStreamRegistry 时换解密数据源（边读边解），
        // 缓存层位于其外侧，落盘的已是解密后的明文。其他音源走默认链路。
        val defaultUpstream: DataSource.Factory = DefaultDataSource.Factory(this)
        val upstream: DataSource.Factory = DataSource.Factory {
            object : DataSource {
                val delegate = defaultUpstream.createDataSource()
                var decrypting: QishuiDecryptingDataSource? = null
                var listener: TransferListener? = null

                override fun addTransferListener(l: TransferListener) {
                    listener = l
                    delegate.addTransferListener(l)
                }

                override fun open(dataSpec: DataSpec): Long {
                    val u = dataSpec.uri.toString()
                    return if (QishuiStreams.isEncrypted(u)) {
                        QishuiDecryptingDataSource(defaultUpstream).also {
                            decrypting = it
                            listener?.let { l -> it.addTransferListener(l) }
                        }.open(dataSpec)
                    } else {
                        delegate.open(dataSpec)
                    }
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    (decrypting ?: delegate).read(buffer, offset, length)

                override fun getUri(): Uri? = (decrypting ?: delegate).uri

                override fun close() {
                    runCatching { decrypting?.close() }
                    runCatching { delegate.close() }
                }
            }
        }
        val cacheFactory = CacheDataSource.Factory()
            .setCache(MediaCache.get(this))
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        // 带宽估算器自己留一份引用：出声看门狗要靠它区分「网慢」和「没声音」（0.7.47）
        val bandwidthMeter = DefaultBandwidthMeter.Builder(this).build()
        AudioOutputMonitor.bandwidthMeter = bandwidthMeter

        val player = ExoPlayer.Builder(this, AudioProbeRenderersFactory(this))
            .setBandwidthMeter(bandwidthMeter)
            .setMediaSourceFactory(DefaultMediaSourceFactory(cacheFactory))
            .setAudioAttributes(audioAttributes, handleAudioFocus(this))
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        // 系统/耳机按键的「上一首/下一首」必须走 App 自己的队列逻辑：
        // 裸 player 只会按窗口切，窗口尾部没有下一首时毫无反应，也绕过了 App 自己的队列切歌逻辑。
        val managerProvider: () -> PlaybackManager = {
            (application as AMMusicApp).container.playbackManager
        }
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openPlayerIntent())
            .setCallback(object : MediaSession.Callback {
                override fun onPlayerCommandRequest(
                    session: MediaSession,
                    controllerInfo: MediaSession.ControllerInfo,
                    playerCommand: Int,
                ): Int {
                    // 只接外部（蓝牙/耳机/系统媒体面板）：它们发来的 NEXT/PREV 由我们按虚拟队列推进。
                    // 自己的 App 内控制器一律走默认：返回 SUCCESS 时 MediaSession 还会替我们再执行一遍
                    // （MediaSessionStub: 0 表示放行给 player），自己再调一次 next() 就会一次跳两首。
                    if (controllerInfo.packageName == packageName) {
                        return super.onPlayerCommandRequest(session, controllerInfo, playerCommand)
                    }
                    return when (playerCommand) {
                        Player.COMMAND_SEEK_TO_NEXT,
                        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> {
                            managerProvider().next()
                            // 已经替它切完了；返回非 0 才会拦住会话再执行一次
                            androidx.media3.session.SessionResult.RESULT_ERROR_NOT_SUPPORTED
                        }
                        Player.COMMAND_SEEK_TO_PREVIOUS,
                        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> {
                            managerProvider().previous()
                            androidx.media3.session.SessionResult.RESULT_ERROR_NOT_SUPPORTED
                        }
                        else -> super.onPlayerCommandRequest(session, controllerInfo, playerCommand)
                    }
                }
            })
            .build()

        // 设置里改「与其他应用同时播放」时，播放器已经在跑了，必须就地改焦点策略，
        // 不然要重启播放才生效（用户会以为开关坏了）。setAudioAttributes 只能在主线程调。
        scope.launch {
            (application as AMMusicApp).container.settingsRepository.mixWithOthers.collect { mix ->
                runCatching { player.setAudioAttributes(audioAttributes, !mix) }
            }
        }

        // 音效（均衡器 / 低音增强）：挂在这条输出会话上，对任何音源都生效。
        // 会话 id 在首帧出声后才有，之后声道重建/切蓝牙还可能变，所以两个入口都接。
        val soundStore = (application as AMMusicApp).container.settingsRepository
        SoundEffects.updateProfile(soundStore.soundEffectValue)
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                SoundEffects.attachSession(audioSessionId)
            }
        })
        runCatching { SoundEffects.attachSession(player.audioSessionId) }
        scope.launch {
            soundStore.soundEffect.collect { SoundEffects.updateProfile(it) }
        }

        // 开关一改，立即按新形态重画一次通知（否则要等下一次播放/暂停才生效）
        scope.launch {
            settings.hideSystemMediaIsland.drop(1).collect {
                session?.let { s -> runCatching { onUpdateNotification(s) } }
            }
        }

        // 定时关闭看门狗：跟着服务起落，不依赖 UI 或 Application 协程是否被冻结
        mainHandler.postDelayed(sleepWatchdog, 1_000L)
    }

    /** 独占焦点 = 别人一出声本 App 让路；允许同时播放 = 不请求焦点，两路声音并存。 */
    private fun handleAudioFocus(context: android.content.Context): Boolean = runCatching {
        !(context.applicationContext as AMMusicApp).container.settingsRepository.mixWithOthersValue
    }.getOrDefault(true)

    /**
     * 点系统媒体通知 / 灵动岛 / 锁屏封面时打开什么（0.7.46）。
     *
     * 带 [com.am.music.MainActivity.EXTRA_OPEN_PLAYER]，Activity 收到就直接落到播放页。
     * CLEAR_TOP + SINGLE_TOP 保证 App 已在前台时只回调 onNewIntent，不再叠一个 Activity。
     */
    private fun openPlayerIntent(): PendingIntent {
        val intent = Intent(this, com.am.music.MainActivity::class.java)
            .putExtra(com.am.music.MainActivity.EXTRA_OPEN_PLAYER, true)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        return PendingIntent.getActivity(
            this,
            REQ_OPEN_PLAYER,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        // 播放器要没了，音频效果必须跟着放开，不然会一直挂着一个没人管的 EQ
        SoundEffects.release()
        mainHandler.removeCallbacksAndMessages(null)
        // 服务是跟着「正在播放」走的：停在这里说明播放已经结束，
        // 还没到点的定时关闭就不再对下一次播放生效（否则今晚设的定时会在明天一开播就误停）。
        runCatching {
            if (session?.player?.isPlaying != true) clearSleepDeadline()
        }
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
