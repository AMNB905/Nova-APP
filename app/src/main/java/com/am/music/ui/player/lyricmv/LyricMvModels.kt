package com.am.music.ui.player.lyricmv

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * 歌词 MV 效果条目（来自云端 manifest / `LyricMVHub.listEffects()`）。
 *
 * 效果脚本与预览图都不打进 APK：原生只持有元数据，脚本由本地壳页面按需从
 * `music.xiaorou.top` 下载并缓存在 WebView 的 IndexedDB 里。
 */
internal data class MvEffectItem(
    val id: String,
    val labelZh: String,
    val label: String = "",
    val group: String = "",
    val groupZh: String = "",
    val description: String = "",
    val size: Long = 0L,
    val sha256: String = "",
    val previewUrl: String = "",
    val cached: Boolean = false,
    val loaded: Boolean = false,
    val active: Boolean = false,
    val status: String = "idle",
    val progress: Float? = null,
    val error: String? = null,
    val outdated: Boolean = false,
) {
    val busy: Boolean get() = status == "downloading" || status == "loading"
}

internal data class LyricMvUiState(
    val ready: Boolean = false,
    val activeId: String = "classic",
    val manifestVersion: String = "",
    val effects: List<MvEffectItem> = emptyList(),
    val cachedCount: Int = 0,
    val cachedBytes: Long = 0L,
    val offlineMirror: Boolean = false,
    val persistent: Boolean = true,
) {
    val activeEffect: MvEffectItem?
        get() = effects.firstOrNull { it.id == activeId } ?: effects.firstOrNull { it.active }
}

// 与参考项目 WebViewAssetLoader 相同的保留虚拟域：只用于 WebView 本地拦截，不会真的联网。
internal const val LYRIC_MV_HOST = "appassets.androidplatform.net"
internal const val LYRIC_MV_MANIFEST_URL = "https://music.xiaorou.top/mv/manifest.json"
internal const val LYRIC_MV_ASSET_PREFIX = "/lyric-mv/"

internal fun canonicalEffectId(raw: String?): String = when (val id = raw?.trim().orEmpty()) {
    "luminous" -> "classic"
    "cadenze" -> "cadenza"
    else -> id
}

internal fun parseMvEffects(array: JSONArray?): List<MvEffectItem> {
    if (array == null) return emptyList()
    val out = ArrayList<MvEffectItem>(array.length())
    for (i in 0 until array.length()) {
        val o = array.optJSONObject(i) ?: continue
        val id = canonicalEffectId(o.optString("id"))
        if (id.isEmpty()) continue
        out += MvEffectItem(
            id = id,
            labelZh = o.optString("labelZh").ifBlank { o.optString("label").ifBlank { id } },
            label = o.optString("label"),
            group = o.optString("group"),
            groupZh = o.optString("groupZh").ifBlank { o.optString("group") },
            description = o.optString("description"),
            size = o.optLong("size", 0L),
            sha256 = o.optString("sha256"),
            previewUrl = o.optString("preview"),
            cached = o.optBoolean("cached", false),
            loaded = o.optBoolean("loaded", false),
            active = o.optBoolean("active", false),
            status = o.optString("status").ifBlank { "idle" },
        )
    }
    return out
}

/**
 * 页面事件 -> 原生 UI 状态的纯归约函数，便于单测覆盖缓存/进度/切换语义。
 * 备注：页面已经对别名做过归一化，这里再兜底一次。
 */
internal fun LyricMvUiState.applyEvent(event: JSONObject): LyricMvUiState {
    return when (event.optString("type")) {
        "ready" -> {
            val state = event.optJSONObject("state")
            val list = parseMvEffects(event.optJSONArray("effects"))
            val active = canonicalEffectId(event.optString("effect")).ifBlank {
                list.firstOrNull { it.active }?.id ?: activeId
            }
            copy(
                ready = true,
                activeId = active,
                manifestVersion = event.optString("manifestVersion")
                    .ifBlank { state?.optString("manifestVersion").orEmpty() },
                effects = list,
                cachedCount = state?.optInt("cachedCount", list.count { it.cached && !it.outdated })
                    ?: list.count { it.cached && !it.outdated },
                offlineMirror = state?.optBoolean("offlineMirror", false) ?: false,
                persistent = state?.optBoolean("persistent", true) ?: true,
            )
        }

        "state" -> {
            val effect = canonicalEffectId(event.optString("effect")).ifBlank { activeId }
            val loadedFlag = event.has("loaded") && event.optBoolean("loaded")
            val needsFlagUpdate = loadedFlag && effects.any { item ->
                if (item.id == effect) !item.active || !item.cached || !item.loaded else item.active
            }
            val effects = if (needsFlagUpdate) {
                effects.map { if (it.id == effect) it.copy(active = true, cached = true, loaded = true) else it.copy(active = false) }
            } else {
                effects
            }
            copy(
                activeId = effect,
                manifestVersion = event.optString("manifestVersion").ifBlank { manifestVersion },
                effects = effects,
                cachedCount = event.optInt("cachedCount", cachedCount),
                offlineMirror = event.optBoolean("offlineMirror", offlineMirror),
                persistent = event.optBoolean("persistent", persistent),
            )
        }

        "nova-snapshot" -> mergeSnapshot(event)

        "effect-status" -> {
            val id = canonicalEffectId(event.optString("effect"))
            if (id.isEmpty()) return this
            val status = event.optString("status").ifBlank { "idle" }
            val progress = if (!event.isNull("progress") && event.has("progress")) {
                event.optDouble("progress").toFloat().takeIf { it.isFinite() }
            } else {
                null
            }
            val error = event.optString("error").takeIf { it.isNotBlank() }
            val next = effects.map { item ->
                if (item.id != id) return@map item
                val nowCached = item.cached || status == "cached" || status == "loading" || status == "loaded"
                item.copy(
                    cached = nowCached,
                    loaded = when (status) {
                        "loaded" -> true
                        "error", "idle" -> false
                        else -> item.loaded
                    },
                    status = status,
                    progress = progress.takeIf { status == "downloading" },
                    error = error.takeIf { status == "error" },
                )
            }
            val cachedCount = next.count { it.cached && !it.outdated }
            copy(effects = next, cachedCount = cachedCount)
        }

        "effect-loaded" -> {
            val id = canonicalEffectId(event.optString("effect"))
            if (id.isEmpty()) return this
            val next = effects.map { item ->
                if (item.id == id) {
                    item.copy(active = true, cached = true, loaded = true, status = "loaded", progress = null, error = null)
                } else {
                    item.copy(active = false)
                }
            }
            copy(
                activeId = id,
                effects = next,
                cachedCount = next.count { it.cached && !it.outdated },
                cachedBytes = maxOf(cachedBytes, next.filter { it.cached && !it.outdated }.sumOf { it.size }),
            )
        }

        "effect-downloaded" -> {
            val id = canonicalEffectId(event.optString("effect"))
            if (id.isEmpty()) return this
            val next = effects.map { item ->
                if (item.id != id) return@map item
                item.copy(
                    cached = true,
                    status = if (item.loaded) "loaded" else "cached",
                    progress = null,
                    error = null,
                )
            }
            copy(
                effects = next,
                cachedCount = next.count { it.cached && !it.outdated },
                cachedBytes = maxOf(cachedBytes, next.filter { it.cached && !it.outdated }.sumOf { it.size }),
            )
        }

        "effect-removed" -> {
            val id = canonicalEffectId(event.optString("effect"))
            if (id.isEmpty()) return this
            var removedBytes = 0L
            val next = effects.map { item ->
                if (item.id != id) return@map item
                if (item.cached) removedBytes = item.size
                item.copy(cached = false, loaded = false, active = false, status = "idle", progress = null, error = null, outdated = false)
            }
            copy(
                effects = next,
                cachedCount = next.count { it.cached && !it.outdated },
                cachedBytes = (cachedBytes - removedBytes).coerceAtLeast(0L),
            )
        }

        "cache-cleared" -> {
            val next = effects.map { item ->
                item.copy(
                    cached = false,
                    loaded = false,
                    outdated = false,
                    status = if (item.active || item.id == activeId) "loading" else "idle",
                    progress = null,
                    error = null,
                )
            }
            copy(effects = next, cachedCount = 0, cachedBytes = 0L)
        }

        "manifest-loaded" -> copy(manifestVersion = event.optString("version").ifBlank { manifestVersion })

        else -> this
    }
}

private fun LyricMvUiState.mergeSnapshot(event: JSONObject): LyricMvUiState {
    val state = event.optJSONObject("state")
    val cached = event.optJSONObject("cached")
    val outdatedMap = HashMap<String, Boolean>()
    var bytes = 0L
    cached?.optJSONArray("items")?.let { items ->
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val id = canonicalEffectId(item.optString("id"))
            if (id.isEmpty()) continue
            outdatedMap[id] = item.optBoolean("outdated", false)
            bytes += item.optLong("size", 0L)
        }
    }
    val base = parseMvEffects(event.optJSONArray("effects"))
    val next = if (base.isEmpty()) {
        effects
    } else {
        base.map { item -> item.copy(outdated = outdatedMap[item.id] ?: false) }
    }
    val nextActive = canonicalEffectId(state?.optString("effect"))
        .ifBlank { next.firstOrNull { it.active }?.id ?: activeId }
    return copy(
        activeId = nextActive,
        manifestVersion = state?.optString("manifestVersion").orEmpty().ifBlank { manifestVersion },
        effects = next,
        cachedCount = next.count { it.cached && !it.outdated },
        cachedBytes = if (cached != null) bytes else cachedBytes,
        offlineMirror = state?.optBoolean("offlineMirror", offlineMirror) ?: offlineMirror,
        persistent = cached?.optBoolean("persistent", persistent)
            ?: state?.optBoolean("persistent", persistent)
            ?: persistent,
    )
}

/** 把当前歌曲与歌词组装成 `LyricMVHub.configure(options)` 的 JSON。 */
internal fun buildLyricMvConfigJson(
    title: String,
    artist: String,
    album: String,
    lyrics: String,
    durationMs: Long,
    coverDataUrl: String?,
): String = JSONObject().apply {
    put("title", title.ifBlank { "未知歌曲" })
    put("artist", artist.ifBlank { "未知歌手" })
    put("album", album)
    put("filename", "nova.lrc")
    put("lyrics", lyrics)
    if (durationMs > 0L) {
        put("duration", durationMs / 1000.0)
    } else {
        put("duration", JSONObject.NULL)
    }
    if (!coverDataUrl.isNullOrBlank()) {
        put("cover", coverDataUrl)
    } else {
        put("cover", JSONObject.NULL)
    }
    put("showMeta", false)
    put("showTranslation", false)
    put("showProgress", false)
    put("transparent", false)
    put("fps", 30)
}.toString()

/** 本地壳页面地址：壳从 APK assets 加载，清单与效果脚本全部走云端。 */
internal fun buildLyricMvStartUrl(effectId: String, width: Int, height: Int): String {
    val id = canonicalEffectId(effectId).ifBlank { "classic" }
    val manifest = java.net.URLEncoder.encode(LYRIC_MV_MANIFEST_URL, "UTF-8")
    return "https://$LYRIC_MV_HOST$LYRIC_MV_ASSET_PREFIX" +
        "player.html?effect=$id&manifest=$manifest&width=$width&height=$height" +
        "&theme=aurora&meta=0&translation=0&time=0"
}

/** 渲染分辨率：长边压到 1440 以内，兼顾清晰度与 Canvas 性能；宽高保持偶数。 */
internal fun fitLyricMvRenderSize(screenWidth: Int, screenHeight: Int): Pair<Int, Int> {
    val w = screenWidth.coerceAtLeast(320).toFloat()
    val h = screenHeight.coerceAtLeast(320).toFloat()
    val longSide = maxOf(w, h)
    val scale = if (longSide > 1440f) 1440f / longSide else 1f
    fun even(value: Float): Int {
        val v = value.roundToInt().coerceIn(320, 3840)
        return (v / 2 * 2).coerceIn(320, 3840)
    }
    return even(w * scale) to even(h * scale)
}