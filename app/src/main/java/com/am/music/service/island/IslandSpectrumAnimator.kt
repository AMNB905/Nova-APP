package com.am.music.service.island

import android.animation.ValueAnimator
import android.os.SystemClock
import com.am.music.ui.island.SpectrumBarView
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * 收起态那 12 根模拟频谱的驱动。
 *
 * 只在视图存在且正在播放时跑；停的时候把柱高清零，避免下次起播先闪一下旧数据。
 */
internal class IslandSpectrumAnimator(
    private val viewProvider: () -> SpectrumBarView?,
) {

    private val simData = FloatArray(12)
    private var simPhase = 0f
    private var animator: ValueAnimator? = null
    private var lastFrame = 0L

    fun start() {
        if (animator?.isRunning == true) return
        val sv = viewProvider() ?: return
        lastFrame = 0L
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = FRAME_MS
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                val now = SystemClock.elapsedRealtime()
                val dt = if (lastFrame == 0L) 0.016f
                else ((now - lastFrame) / 1000f).coerceIn(0.001f, 0.1f)
                lastFrame = now
                simPhase += dt
                val k = 1f - 0.75f.pow(dt * 60f)
                for (i in 0 until 12) {
                    val wave = (sin(simPhase * (1.2f + i * 0.22f)) + 1f) / 2f
                    val target = (wave * 0.55f + Random.nextFloat() * 0.45f).coerceIn(0.12f, 1f)
                    simData[i] += (target - simData[i]) * k
                }
                sv.bars = simData.copyOf()
                sv.invalidate()
            }
        }
        anim.start()
        animator = anim
    }

    fun stop() {
        animator?.cancel()
        animator = null
        lastFrame = 0L
        val sv = viewProvider() ?: return
        sv.bars.fill(0f)
        sv.invalidate()
    }

    private companion object {
        /** 一个周期 1 秒，视觉上连续跳动。 */
        const val FRAME_MS = 1000L
    }
}
