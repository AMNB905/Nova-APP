package com.am.music.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import com.am.music.data.settings.EqAnchors
import com.am.music.data.settings.SoundEffectProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 音效引擎：把 [SoundEffectProfile] 落到系统音频效果上。
 *
 * 为什么走 `android.media.audiofx` 而不是改 ExoPlayer 的音频处理器链：
 * 播放链路里已经有汽水解密、探针 sink 这些自定义环节，再往里塞一层重采样/滤波风险大；
 * 而 AudioEffect 挂在**输出会话**上，对「谁在放」无感——QQ、网易云、汽水、波点、
 * 本地文件、缓存播放全部吃同一套效果，这正是「对所有音源生效」的实现方式。
 *
 * 生命周期：播放服务拿到 audioSessionId 就调 [attachSession]；换会话（声道重建、切到蓝牙）
 * 会重新挂一次。没有会话时只记配置，等下一次 attach 再补。
 */
object SoundEffects {

    /** 这台设备能不能用：界面据此决定是否提示「不支持」。 */
    data class Support(
        val equalizer: Boolean = false,
        val bassBoost: Boolean = false,
        /** 是否已经真的尝试挂过效果：没挂过时 [any] 为 false 不代表不支持。 */
        val probed: Boolean = false,
    ) {
        val any: Boolean get() = equalizer || bassBoost
    }

    private val _support = MutableStateFlow(Support())
    val support: StateFlow<Support> = _support.asStateFlow()

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var sessionId: Int = 0
    private var profile: SoundEffectProfile = SoundEffectProfile()

    /** 播放服务启动时先喂一次配置：此时通常还没有会话，只存着。 */
    fun updateProfile(next: SoundEffectProfile) {
        if (next == profile && equalizer != null) return
        profile = next
        apply()
    }

    fun attachSession(id: Int) {
        // AudioManager.ERROR / 0 表示这一轮没有可用会话，等下一次回调
        if (id <= 0) return
        if (id == sessionId && equalizer != null) {
            apply()
            return
        }
        sessionId = id
        releaseEffects()
        createEffects()
        apply()
    }

    fun release() {
        releaseEffects()
        sessionId = 0
    }

    // ---------------------------------------------------------------- 内部

    private fun createEffects() {
        if (sessionId <= 0) return
        val eq = runCatching { Equalizer(0, sessionId) }.getOrNull()
        equalizer = if (eq != null && runCatching { eq.hasControl() }.getOrDefault(false)) {
            eq
        } else {
            runCatching { eq?.release() }
            null
        }

        val bass = runCatching { BassBoost(0, sessionId) }.getOrNull()
        bassBoost = if (bass != null && runCatching { bass.hasControl() }.getOrDefault(false)) {
            bass
        } else {
            runCatching { bass?.release() }
            null
        }

        _support.value = Support(equalizer != null, bassBoost != null, probed = true)
    }

    private fun apply() {
        val eq = equalizer
        if (eq != null) {
            runCatching {
                if (!profile.enabled) {
                    eq.setEnabled(false)
                } else {
                    // 每条频段按设备真实中心频率取曲线值；先写电平再启用，
                    // 避免启用瞬间用上一次残留的电平闪一下
                    val levels = runCatching { eq.bandLevelRange }.getOrNull()
                    val minDb = (levels?.getOrNull(0) ?: -1500) / 100f
                    val maxDb = (levels?.getOrNull(1) ?: 1500) / 100f
                    val curve = profile.curve
                    val bands = eq.numberOfBands.toInt()
                    for (band in 0 until bands) {
                        val centerHz = runCatching { eq.getCenterFreq(band.toShort()) }.getOrDefault(1000000) / 1000f
                        val gainDb = EqAnchors.gainAt(centerHz, curve).coerceIn(minDb, maxDb)
                        eq.setBandLevel(band.toShort(), (gainDb * 100f).toInt().toShort())
                    }
                    eq.setEnabled(true)
                }
            }
        }
        val bass = bassBoost
        if (bass != null) {
            runCatching {
                val strength = if (profile.enabled) profile.bassBoost else 0
                bass.setEnabled(profile.enabled && strength > 0)
                if (strength > 0) bass.setStrength(strength.toShort())
            }
        }
    }

    private fun releaseEffects() {
        runCatching { equalizer?.setEnabled(false) }
        runCatching { equalizer?.release() }
        equalizer = null
        runCatching { bassBoost?.setEnabled(false) }
        runCatching { bassBoost?.release() }
        bassBoost = null
        // release 后重新挂之前，能力未知，别让界面闪「不支持」提示
        _support.value = Support(probed = false)
    }
}
