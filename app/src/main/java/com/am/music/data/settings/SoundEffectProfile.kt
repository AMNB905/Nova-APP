package com.am.music.data.settings

import kotlin.math.log10

/**
 * 音效（均衡器）的**与设备无关**的描述。
 *
 * 手机上 `Equalizer` 的频段数量、中心频率、可调范围每家都不一样（5 段、10 段、双声道分开算……），
 * 如果界面直接画设备的频段，换台机器就变成另一套 UI，预设也没法复用。
 *
 * 所以这里统一用 10 个固定锚点（31Hz～16kHz）描述曲线：
 * - 界面永远画这 10 段；
 * - 引擎在挂载时按设备真实频段的中心频率做对数插值，再写进 `Equalizer`。
 *
 * 一条曲线 = 每个锚点上的增益（dB），取值 [-12, +12]。
 */
data class SoundEffectProfile(
    val enabled: Boolean = false,
    val preset: EqPreset = EqPreset.FLAT,
    val custom: List<Float> = zeroCurve(),
    /** 低音增强强度 0..1000（`BassBoost.setStrength` 的口径）。 */
    val bassBoost: Int = 0,
) {
    /** 真正写进硬件的那条曲线：自定义用用户手调的，其余用预设表。 */
    val curve: List<Float>
        get() = if (preset == EqPreset.CUSTOM) custom.normalized() else preset.curve

    /** 点「平直」时顺手把自定义也清干净，免得下次切回自定义还留着旧手指印。 */
    fun withPreset(next: EqPreset): SoundEffectProfile = when (next) {
        EqPreset.CUSTOM -> copy(enabled = true, preset = next)
        EqPreset.FLAT -> copy(enabled = true, preset = next, custom = zeroCurve())
        else -> copy(enabled = true, preset = next)
    }

    fun withBand(index: Int, gainDb: Float): SoundEffectProfile {
        val gains = curve.toMutableList()
        if (index !in gains.indices) return this
        gains[index] = gainDb.coerceIn(-EqAnchors.MAX_DB, EqAnchors.MAX_DB)
        return copy(
            enabled = true,
            preset = EqPreset.CUSTOM,
            custom = gains.map { it.round1() },
        )
    }

    companion object {
        fun zeroCurve(): List<Float> = List(EqAnchors.hz.size) { 0f }

        /** 从 SharedPreferences 的三段文本还原；任何残缺都退回默认值，不崩。 */
        fun restore(enabled: Boolean, presetName: String?, custom: String?, bass: Int): SoundEffectProfile {
            val gains = custom
                ?.split(',')
                ?.mapNotNull { it.trim().toFloatOrNull() }
                .orEmpty()
            return SoundEffectProfile(
                enabled = enabled,
                preset = EqPreset.fromName(presetName),
                custom = gains.normalized(),
                bassBoost = bass.coerceIn(0, 1000),
            )
        }
    }
}

/** 长度不齐的自定义曲线补齐/截断到 10 段。 */
private fun List<Float>.normalized(): List<Float> =
    if (size == EqAnchors.hz.size) this else List(EqAnchors.hz.size) { i ->
        getOrNull(i) ?: 0f
    }

private fun Float.round1(): Float = kotlin.math.round(this * 10f) / 10f

object EqAnchors {
    /** 锚点中心频率（Hz），必须是升序。 */
    val hz: List<Float> = listOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)

    /** 界面上的短标签。 */
    val labels: List<String> = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

    const val MAX_DB = 12f

    /**
     * 任意频率 → 曲线上的增益：在 log10(频率) 上线性插值。
     *
     * 设备频段多数落在锚点之间（如 60/230/910/3600/14000Hz），按线性 Hz 插值会把低频挤成一条直线，
     * 对数轴上插值才和人耳听到的「低中高」对得上。
     */
    fun gainAt(centerHz: Float, curve: List<Float>): Float {
        if (curve.isEmpty()) return 0f
        val f = centerHz.coerceAtLeast(1f)
        if (f <= hz.first()) return curve.first()
        if (f >= hz.last()) return curve.last()
        for (i in 0 until hz.size - 1) {
            val a = hz[i]
            val b = hz[i + 1]
            if (f >= a && f <= b) {
                val span = log10(b) - log10(a)
                if (span <= 0f) return curve[i]
                val t = ((log10(f) - log10(a)) / span).coerceIn(0f, 1f)
                return curve[i] + (curve[i + 1] - curve[i]) * t
            }
        }
        return 0f
    }
}

/**
 * 预设。首项 [FLAT] 是「什么都不动」的基准，真正关闭音效走 [SoundEffectProfile.enabled]。
 */
enum class EqPreset(val label: String, val curve: List<Float>, val note: String) {
    FLAT(
        "平直", listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
        "不染色",
    ),
    POP(
        "流行", listOf(-1f, 0f, 1.5f, 2.5f, 2f, 0.5f, -0.5f, -1f, 0f, 1f),
        "人声靠前",
    ),
    ROCK(
        "摇滚", listOf(3f, 2.5f, 2f, 0.5f, -1f, -1f, 0.5f, 2f, 3f, 2.5f),
        "两头抬",
    ),
    JAZZ(
        "爵士", listOf(2f, 1.5f, 0.5f, 1f, 1.5f, 2f, 2f, 1.5f, 1f, 0f),
        "中频厚",
    ),
    CLASSICAL(
        "古典", listOf(3f, 2f, 1f, 0f, 0f, 0f, -0.5f, 0f, 1.5f, 2.5f),
        "厅堂感",
    ),
    VOCAL(
        "人声", listOf(-2f, -1.5f, 0.5f, 2.5f, 3.5f, 3f, 2f, 0.5f, -1f, -2f),
        "只留唱",
    ),
    BASS(
        "低音", listOf(5f, 4f, 3f, 1f, 0f, 0f, 0f, 0f, 0f, 0f),
        "鼓点更沉",
    ),
    CUSTOM(
        "自定义", emptyList(),
        "自己调",
    ),
    ;

    companion object {
        fun fromName(name: String?): EqPreset =
            entries.firstOrNull { it.name == name } ?: FLAT
    }
}
