package com.am.music.ui.player

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import android.util.LruCache
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.core.graphics.drawable.toBitmap
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * 歌词页的「流光封面背景」：借鉴 NeriPlayer 的动态取色思路，
 * 从当前封面里提炼一组颜色，再用 AGSL 画成缓慢起伏的柔光色场。
 * 纯色场由本地算法实现，不依赖任何外部资源；Android 13 以下退回原来的封面虚化底。
 */
internal data class CoverFlowPalette(val colors: List<Int>)

private object CoverFlowPaletteCache {
    private val cache = object : LruCache<String, CoverFlowPalette>(16) {}
    fun get(key: String): CoverFlowPalette? = cache.get(key)
    fun put(key: String, value: CoverFlowPalette) {
        cache.put(key, value)
    }
}

/** 入口：封面模型 → 5 色调色板（异步解码、进程内缓存）。 */
@Composable
internal fun rememberCoverFlowPalette(model: Any?): CoverFlowPalette? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    val context = LocalContext.current.applicationContext
    val key = model?.toString()
    // 记住上一张封面的调色板：切歌时先沿用旧色，等新封面取色完成再缓慢过渡，不闪回占位底
    var palette by remember { mutableStateOf(key?.let { CoverFlowPaletteCache.get(it) }) }
    LaunchedEffect(key, model) {
        if (key == null) {
            palette = null
            return@LaunchedEffect
        }
        CoverFlowPaletteCache.get(key)?.let {
            palette = it
            return@LaunchedEffect
        }
        val data = model ?: return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val request = ImageRequest.Builder(context)
                    .data(data)
                    .size(96, 96)
                    .allowHardware(false)
                    .build()
                val result = Coil.imageLoader(context).execute(request)
                val bitmap = (result as? SuccessResult)?.drawable?.toBitmap()
                    ?: return@runCatching null
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                CoverFlowPalette(extractCoverFlowPalette(pixels))
            }.getOrNull()
        }
        if (loaded != null) {
            CoverFlowPaletteCache.put(key, loaded)
            palette = loaded
        }
    }
    return palette
}

/**
 * 从封面像素里提炼 5 个角色色：主色 / 亮色 / 高光 / 暗部 / 过渡色。
 * 全部用纯整数 + 浮点运算，方便单元测试，也避免额外依赖调色板库。
 */
internal fun extractCoverFlowPalette(pixels: IntArray): List<Int> {
    val samples = ArrayList<Int>(1024)
    val stride = max(1, pixels.size / 1024)
    var index = 0
    while (index < pixels.size) {
        val color = pixels[index]
        if (((color ushr 24) and 0xFF) >= 128) {
            samples.add(color and 0x00FFFFFF)
        }
        index += stride
    }
    if (samples.isEmpty()) return fallbackPalette()

    val k = 5
    val mean = FloatArray(3)
    for (color in samples) {
        mean[0] += ((color ushr 16) and 0xFF) / 255f
        mean[1] += ((color ushr 8) and 0xFF) / 255f
        mean[2] += (color and 0xFF) / 255f
    }
    mean[0] /= samples.size
    mean[1] /= samples.size
    mean[2] /= samples.size

    val cr = FloatArray(k)
    val cg = FloatArray(k)
    val cb = FloatArray(k)
    cr[0] = mean[0]
    cg[0] = mean[1]
    cb[0] = mean[2]

    // 确定性最远点初始化：每次对同一张封面都得到同一组颜色
    for (slot in 1 until k) {
        var bestIndex = 0
        var bestDistance = -1f
        for (i in samples.indices) {
            val r = ((samples[i] ushr 16) and 0xFF) / 255f
            val g = ((samples[i] ushr 8) and 0xFF) / 255f
            val b = (samples[i] and 0xFF) / 255f
            var nearest = Float.MAX_VALUE
            for (q in 0 until slot) {
                val d = sq(r - cr[q]) + sq(g - cg[q]) + sq(b - cb[q])
                if (d < nearest) nearest = d
            }
            if (nearest > bestDistance) {
                bestDistance = nearest
                bestIndex = i
            }
        }
        val picked = samples[bestIndex]
        cr[slot] = ((picked ushr 16) and 0xFF) / 255f
        cg[slot] = ((picked ushr 8) and 0xFF) / 255f
        cb[slot] = (picked and 0xFF) / 255f
    }

    val sumR = FloatArray(k)
    val sumG = FloatArray(k)
    val sumB = FloatArray(k)
    val counts = IntArray(k)
    repeat(8) {
        sumR.fill(0f)
        sumG.fill(0f)
        sumB.fill(0f)
        counts.fill(0)
        for (color in samples) {
            val r = ((color ushr 16) and 0xFF) / 255f
            val g = ((color ushr 8) and 0xFF) / 255f
            val b = (color and 0xFF) / 255f
            var nearest = 0
            var nearestDistance = Float.MAX_VALUE
            for (j in 0 until k) {
                val d = sq(r - cr[j]) + sq(g - cg[j]) + sq(b - cb[j])
                if (d < nearestDistance) {
                    nearestDistance = d
                    nearest = j
                }
            }
            counts[nearest]++
            sumR[nearest] += r
            sumG[nearest] += g
            sumB[nearest] += b
        }
        for (j in 0 until k) {
            if (counts[j] > 0) {
                cr[j] = sumR[j] / counts[j]
                cg[j] = sumG[j] / counts[j]
                cb[j] = sumB[j] / counts[j]
            }
        }
    }

    val used = (0 until k).filter { counts[it] > 0 }.ifEmpty { listOf(0) }
    val raw = IntArray(k) { j ->
        if (counts[j] > 0) {
            argbOf(cr[j], cg[j], cb[j])
        } else {
            0xFF808080.toInt()
        }
    }
    val baseIndex = used.maxByOrNull { counts[it] } ?: 0
    val baseRaw = raw[baseIndex]
    val accentRaw = used.maxByOrNull { colorfulnessScore(raw[it]) }?.let { raw[it] } ?: baseRaw
    val lightRaw = used.maxByOrNull { lumaOf(raw[it]) }?.let { raw[it] } ?: baseRaw
    val darkRaw = used.minByOrNull { lumaOf(raw[it]) }?.let { raw[it] } ?: baseRaw

    val base = tuneRoleColor(baseRaw, baseRaw, ROLE_BASE)
    val accent = tuneRoleColor(accentRaw, base, ROLE_ACCENT)
    val light = tuneRoleColor(lightRaw, base, ROLE_LIGHT)
    val dark = tuneRoleColor(darkRaw, base, ROLE_DARK)
    val bridgeRaw = blendCoverColors(
        blendCoverColors(accent, light, 0.50f),
        base,
        0.24f,
    )
    val bridge = tuneRoleColor(bridgeRaw, base, ROLE_BRIDGE)
    return listOf(base, accent, light, dark, bridge)
}

private fun fallbackPalette(): List<Int> {
    val rawBase = 0xFF59616D.toInt()
    val rawAccent = 0xFF8B6BA8.toInt()
    val rawLight = 0xFFC4C7DC.toInt()
    val rawDark = 0xFF1C202C.toInt()
    val base = tuneRoleColor(rawBase, rawBase, ROLE_BASE)
    val accent = tuneRoleColor(rawAccent, base, ROLE_ACCENT)
    val light = tuneRoleColor(rawLight, base, ROLE_LIGHT)
    val dark = tuneRoleColor(rawDark, base, ROLE_DARK)
    val bridge = tuneRoleColor(
        blendCoverColors(blendCoverColors(accent, light, 0.50f), base, 0.24f),
        base,
        ROLE_BRIDGE,
    )
    return listOf(base, accent, light, dark, bridge)
}

private const val ROLE_BASE = 0
private const val ROLE_ACCENT = 1
private const val ROLE_LIGHT = 2
private const val ROLE_DARK = 3
private const val ROLE_BRIDGE = 4

/** 把单个封面颜色收拾成适合深色流光背景的角色色（压暗、保色、留一点层次）。 */
private fun tuneRoleColor(raw: Int, anchor: Int, role: Int): Int {
    val hsl = rgbToHsl(
        ((raw ushr 16) and 0xFF) / 255f,
        ((raw ushr 8) and 0xFF) / 255f,
        (raw and 0xFF) / 255f,
    )
    val anchorHsl = rgbToHsl(
        ((anchor ushr 16) and 0xFF) / 255f,
        ((anchor ushr 8) and 0xFF) / 255f,
        (anchor and 0xFF) / 255f,
    )
    val hueConflict = hueDistance(hsl[0], anchorHsl[0]) > 100f &&
        hsl[1] > 0.25f && anchorHsl[1] > 0.18f
    var hue = hsl[0]
    if (hueConflict && role != ROLE_BASE) {
        val blend = if (role == ROLE_LIGHT || role == ROLE_DARK) 0.30f else 0.16f
        hue = lerpAngle(hue, anchorHsl[0], blend)
    }

    val targetL: Float
    val lShift: Float
    val satScale: Float
    val satMax: Float
    val satFloor: Float
    when (role) {
        ROLE_BASE -> {
            targetL = 0.34f; lShift = 0.18f; satScale = 0.94f; satMax = 0.64f; satFloor = 0.14f
        }
        ROLE_ACCENT -> {
            targetL = 0.48f; lShift = 0.18f; satScale = 1.14f; satMax = 0.70f; satFloor = 0.30f
        }
        ROLE_LIGHT -> {
            targetL = 0.62f; lShift = 0.24f; satScale = 1.02f; satMax = 0.64f; satFloor = 0.14f
        }
        ROLE_DARK -> {
            targetL = 0.18f; lShift = 0.34f; satScale = 0.76f; satMax = 0.64f; satFloor = 0.10f
        }
        else -> {
            targetL = 0.46f; lShift = 0.20f; satScale = 0.96f; satMax = 0.64f; satFloor = 0.14f
        }
    }
    val lightness = (targetL + (hsl[2] - 0.5f) * lShift).coerceIn(0.12f, 0.66f)
    val span = (1f - abs(2f * lightness - 1f)).coerceAtLeast(0.05f)
    val sourceChroma = hsl[1] * (1f - abs(2f * hsl[2] - 1f))
    var saturation = if (hsl[1] < 0.05f) 0f else (sourceChroma / span * satScale)
    if (role == ROLE_ACCENT && saturation < 0.22f && anchorHsl[1] > 0.20f) {
        // 封面主色有彩度而亮色簇接近灰时，借主色色相撑一下强调色
        hue = anchorHsl[0]
        saturation = 0.32f
    }
    saturation = if (hsl[1] < 0.05f && saturation < 0.05f) {
        0f
    } else {
        saturation.coerceIn(satFloor, satMax)
    }
    return hslToArgb(hue, saturation, lightness)
}

/** 把两个 ARGB 颜色按比例混合（用于流光底色切换时的平滑过渡）。 */
internal fun blendCoverColors(from: Int, to: Int, fraction: Float): Int {
    val f = fraction.coerceIn(0f, 1f)
    val a = lerpInt((from ushr 24) and 0xFF, (to ushr 24) and 0xFF, f)
    val r = lerpInt((from ushr 16) and 0xFF, (to ushr 16) and 0xFF, f)
    val g = lerpInt((from ushr 8) and 0xFF, (to ushr 8) and 0xFF, f)
    val b = lerpInt(from and 0xFF, to and 0xFF, f)
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}

private fun lumaOf(color: Int): Float {
    val r = ((color ushr 16) and 0xFF) / 255f
    val g = ((color ushr 8) and 0xFF) / 255f
    val b = (color and 0xFF) / 255f
    return 0.2126f * r + 0.7152f * g + 0.0722f * b
}

private fun colorfulnessScore(color: Int): Float {
    val hsl = rgbToHsl(
        ((color ushr 16) and 0xFF) / 255f,
        ((color ushr 8) and 0xFF) / 255f,
        (color and 0xFF) / 255f,
    )
    return hsl[1] * (0.45f + abs(hsl[2] - 0.5f).coerceAtMost(0.5f))
}

private fun rgbToHsl(r: Float, g: Float, b: Float): FloatArray {
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val l = (maxC + minC) / 2f
    val delta = maxC - minC
    if (delta < 1e-5f) return floatArrayOf(0f, 0f, l)
    val s = delta / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-5f)
    val h = when (maxC) {
        r -> 60f * (((g - b) / delta) % 6f)
        g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    return floatArrayOf((h + 360f) % 360f, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
}

private fun hslToArgb(h: Float, s: Float, l: Float): Int {
    val hue = ((h % 360f) + 360f) % 360f
    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs((hue / 60f) % 2f - 1f))
    val m = l - c / 2f
    val (r, g, b) = when {
        hue < 60f -> Triple(c, x, 0f)
        hue < 120f -> Triple(x, c, 0f)
        hue < 180f -> Triple(0f, c, x)
        hue < 240f -> Triple(0f, x, c)
        hue < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return argbOf(r + m, g + m, b + m)
}

private fun argbOf(r: Float, g: Float, b: Float): Int {
    val ri = (r.coerceIn(0f, 1f) * 255f).roundToInt()
    val gi = (g.coerceIn(0f, 1f) * 255f).roundToInt()
    val bi = (b.coerceIn(0f, 1f) * 255f).roundToInt()
    return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
}

private fun hueDistance(a: Float, b: Float): Float {
    val diff = abs(a - b) % 360f
    return min(diff, 360f - diff)
}

private fun lerpAngle(from: Float, to: Float, fraction: Float): Float {
    var diff = (to - from) % 360f
    if (diff > 180f) diff -= 360f
    if (diff < -180f) diff += 360f
    return (((from + diff * fraction) % 360f) + 360f) % 360f
}

private fun lerpInt(from: Int, to: Int, fraction: Float): Int {
    return (from + (to - from) * fraction).roundToInt().coerceIn(0, 255)
}

private fun sq(v: Float): Float = v * v

@Composable
internal fun AmCoverFlowBackdrop(
    palette: CoverFlowPalette,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    CoverFlowBackdropApi33(palette, isPlaying, modifier)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun CoverFlowBackdropApi33(
    palette: CoverFlowPalette,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val renderer = remember { runCatching { CoverFlowRenderer() }.getOrNull() } ?: return
    var fromColors by remember { mutableStateOf(palette.colors) }
    var toColors by remember { mutableStateOf(palette.colors) }
    val blend = remember { Animatable(1f) }
    LaunchedEffect(palette) {
        if (palette.colors != toColors) {
            val current = smoothBlend01(blend.value)
            fromColors = List(5) { i ->
                blendCoverColors(
                    fromColors.getOrElse(i) { toColors.getOrElse(i) { 0xFF303030.toInt() } },
                    toColors.getOrElse(i) { 0xFF303030.toInt() },
                    current,
                )
            }
            toColors = palette.colors
            blend.snapTo(0f)
            blend.animateTo(1f, tween(520, easing = LinearEasing))
        }
    }

    val latestPlaying by rememberUpdatedState(isPlaying)
    val motion by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(700, easing = LinearEasing),
        label = "amCoverFlowMotion",
    )
    val density = LocalDensity.current.density
    var timeSeconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(renderer) {
        var lastFrame = 0L
        var lastEmit = 0L
        var pending = 0f
        while (isActive) {
            withFrameNanos { frame ->
                if (lastFrame != 0L) {
                    val dt = ((frame - lastFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val speed = if (latestPlaying) 1f else 0.55f
                    pending += dt * speed
                }
                lastFrame = frame
                // 色场变化很慢，30fps 足够顺滑，也能省下一半的整屏着色开销
                if (lastEmit == 0L || frame - lastEmit >= 32_000_000L) {
                    // 6283.185 ≈ 1000 × 2π：回绕时 sin/cos 相位仍然连续
                    timeSeconds = (timeSeconds + pending) % 6283.185f
                    pending = 0f
                    lastEmit = frame
                }
            }
        }
    }

    Box(modifier = modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            val t = smoothBlend01(blend.value)
            val colors = List(5) { i ->
                blendCoverColors(
                    fromColors.getOrElse(i) { 0xFF303030.toInt() },
                    toColors.getOrElse(i) { 0xFF303030.toInt() },
                    t,
                )
            }
            // 色场集中在屏幕上方约 540dp 的“画布”里，下方向外自然延伸（与 NeriPlayer 动效观感一致）
            val chartFraction = (540.8f * density / h).coerceAtLeast(0.35f)
            val baseLuma = lumaOf(colors[0])
            val lightOffset = (-0.06f + 0.12f * (baseLuma - 0.5f)).coerceIn(-0.12f, 0.12f)
            drawIntoCanvas { canvas ->
                val shader = renderer.shader
                shader.setFloatUniform("uResolution", w, h)
                shader.setFloatUniform("uTime", timeSeconds)
                shader.setFloatUniform("uMotion", motion)
                shader.setFloatUniform("uChartFrac", chartFraction)
                shader.setFloatUniform("uLightOffset", lightOffset)
                shader.setFloatUniform("uSatOffset", 0.24f)
                shader.setArgbUniform("uC0", colors[0])
                shader.setArgbUniform("uC1", colors[1])
                shader.setArgbUniform("uC2", colors[2])
                shader.setArgbUniform("uC3", colors[3])
                shader.setArgbUniform("uC4", colors[4])
                renderer.paint.setShader(shader)
                canvas.nativeCanvas.drawRect(0f, 0f, w, h, renderer.paint)
            }
        }
        // 轻压上下两端，白字歌词在任何封面上都能读清；中段保留流光的通透感
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.24f),
                        0.26f to Color.Black.copy(alpha = 0.06f),
                        0.72f to Color.Black.copy(alpha = 0.08f),
                        1f to Color.Black.copy(alpha = 0.38f),
                    )
                ),
        )
    }
}

private fun smoothBlend01(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class CoverFlowRenderer {
    val shader: RuntimeShader = RuntimeShader(COVER_FLOW_SHADER)
    val paint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun RuntimeShader.setArgbUniform(name: String, argb: Int) {
    setFloatUniform(
        name,
        ((argb ushr 16) and 0xFF) / 255f,
        ((argb ushr 8) and 0xFF) / 255f,
        (argb and 0xFF) / 255f,
        1f,
    )
}

/** 独立实现的 AGSL 动态色场：五团大范围柔光缓慢游走，融合出随封面变化的多彩流动渐变。 */
private val COVER_FLOW_SHADER = """
uniform float2 uResolution;
uniform float uTime;
uniform float uMotion;
uniform float uChartFrac;
uniform float uLightOffset;
uniform float uSatOffset;
uniform float4 uC0;
uniform float4 uC1;
uniform float4 uC2;
uniform float4 uC3;
uniform float4 uC4;

float3 rgbToHsv(float3 c) {
    float mx = max(c.r, max(c.g, c.b));
    float mn = min(c.r, min(c.g, c.b));
    float d = mx - mn;
    float h = 0.0;
    if (d > 0.00001) {
        if (mx == c.r) {
            h = mod((c.g - c.b) / d, 6.0);
        } else if (mx == c.g) {
            h = (c.b - c.r) / d + 2.0;
        } else {
            h = (c.r - c.g) / d + 4.0;
        }
        h /= 6.0;
        if (h < 0.0) h += 1.0;
    }
    float s = mx > 0.00001 ? d / mx : 0.0;
    return float3(h, s, mx);
}

float3 hsvToRgb(float3 hsv) {
    float h = fract(hsv.x) * 6.0;
    float s = hsv.y;
    float v = hsv.z;
    float chroma = v * s;
    float second = chroma * (1.0 - abs(mod(h, 2.0) - 1.0));
    float floorValue = v - chroma;
    float3 rgb = float3(0.0);
    if (h < 1.0) {
        rgb = float3(chroma, second, 0.0);
    } else if (h < 2.0) {
        rgb = float3(second, chroma, 0.0);
    } else if (h < 3.0) {
        rgb = float3(0.0, chroma, second);
    } else if (h < 4.0) {
        rgb = float3(0.0, second, chroma);
    } else if (h < 5.0) {
        rgb = float3(second, 0.0, chroma);
    } else {
        rgb = float3(chroma, 0.0, second);
    }
    return rgb + floorValue;
}

float fieldWeight(float2 p, float2 center, float radius) {
    float2 delta = p - center;
    float ratio = dot(delta, delta) / max(radius * radius, 0.0001);
    float falloff = 1.0 + ratio * 9.3;
    return 1.0 / (falloff * falloff);
}

float2 driftingCenter(float2 base, float t, float amount) {
    return base + amount * float2(sin(t + base.y), cos(t + base.x));
}

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0, 1.0));
    float2 uv = fragCoord / res;
    uv.y = 1.0 - uv.y;
    float chart = max(uChartFrac, 0.35);
    uv.y = (uv.y - (1.0 - chart)) / chart;

    float play = uMotion;
    float zoom = 1.0 + 0.024 * play;
    uv = (uv - 0.5) / zoom + 0.5;

    float t = uTime;
    float drift = 0.095 + 0.016 * play;
    float grow = 1.0 + 0.045 * play;
    float w0 = fieldWeight(uv, driftingCenter(float2(0.52, 0.47), t, drift), 0.92 * grow);
    float w1 = fieldWeight(uv, driftingCenter(float2(0.15, 0.33), t, drift), 0.74 * grow);
    float w2 = fieldWeight(uv, driftingCenter(float2(0.91, 0.30), t, drift), 0.76 * grow);
    float w3 = fieldWeight(uv, driftingCenter(float2(0.25, 0.87), t, drift), 0.80 * grow);
    float w4 = fieldWeight(uv, driftingCenter(float2(0.85, 0.85), t, drift), 0.84 * grow);
    float total = max(w0 + w1 + w2 + w3 + w4, 0.00001);
    float3 col = (uC0.rgb * w0 + uC1.rgb * w1 + uC2.rgb * w2 + uC3.rgb * w3 + uC4.rgb * w4) / total;
    col = clamp(col, 0.0, 1.0);

    float3 hsv = rgbToHsv(col);
    float satCap = mix(0.66, 0.82, smoothstep(0.34, 0.74, hsv.z));
    float sat = hsv.y * (1.16 + 0.05 * play) + 0.03 * play * uSatOffset;
    hsv.y = clamp(min(sat, satCap), 0.0, 1.0);
    hsv.z = clamp((hsv.z - 0.5) * (1.26 + 0.05 * play) + 0.5 + 0.018 * play, 0.0, 1.0);
    col = hsvToRgb(hsv) + 0.010 * play * uLightOffset;

    float topness = 1.0 - fragCoord.y / res.y;
    col *= mix(0.68, 1.10, smoothstep(0.10, 0.92, topness));
    col = clamp(col, 0.0, 1.0);

    float noise = fract(52.9829189 * fract(dot(fragCoord, float2(0.06711056, 0.00583715))));
    col = clamp(col + (noise - 0.5) * (4.0 / 255.0), 0.0, 1.0);
    return half4(
        half(col.r),
        half(col.g),
        half(col.b),
        half(1.0)
    );
}
""".trimIndent()