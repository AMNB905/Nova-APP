package com.am.music.playback

import androidx.media3.session.MediaController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 播放音量的淡入淡出。
 *
 * 从 [PlaybackManager] 拆出来：这只是「别把声音咔一下切断/撞开」的两条小曲线，
 * 和播放状态机无关。两次操作共用一条协程，新的动作会作废上一次没走完的曲线。
 */
internal class PlaybackFader(private val scope: CoroutineScope) {

    private var fadeJob: Job? = null

    /**
     * 暂停不硬切：240ms 内把音量推到 0 再 pause；停完立刻复位音量到 1，
     * 否则某些设备会记住 0，下次播放一片死寂。
     */
    fun pauseWithFade(connected: MediaController) {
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

    /**
     * 恢复播放同样淡入：先把音量压到 0，出声后 240ms 内推回 1。
     *
     * 起播不再从 0dB 往上爬：原来 240ms 全程静音，听感就是「按了没动静、然后再出声」。
     * 现在从 0.4 起、140ms 推到 1，照样没有爆音，但声音是跟着按键立刻出来的。
     */
    fun playWithFadeIn(connected: MediaController) {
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

    private companion object {
        /** 暂停：120ms 收干净，按下去就该停，别让人以为没点上。 */
        const val PAUSE_FADE_STEPS = 6
        const val PAUSE_FADE_STEP_MS = 20L

        /** 起播：从 0.4 起、140ms 推到 1。声音立刻出来，只是不「啪」一下。 */
        const val PLAY_FADE_START = 0.4f
        const val PLAY_FADE_STEPS = 7
        const val PLAY_FADE_STEP_MS = 20L
    }
}
