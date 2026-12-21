package com.am.music.ui.player.lyricmv

import com.am.music.data.model.LyricLine
import com.am.music.data.model.LyricWord
import com.am.music.data.model.Song
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * 歌词 MV 模式条目。
 *
 * 渲染内核是原版 Folia visualizer-web 产物：基础运行时和每个模式分包都存放在云端，
 * APK 不内置任何页面/脚本/资源；原生只保存清单、下载并缓存分包，然后交给本地
 * WebView 虚拟域加载。字段名沿用效果库 UI 的命名，便于复用卡片和筛选组件。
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
    val previewPath: String = "",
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

internal data class MvPackRef(
    val id: String,
    val url: String,
    val size: Long,
    val sha256: String,
    val files: List<String>,
)

internal data class MvModeSpec(
    val id: String,
    val labelZh: String,
    val label: String,
    val group: String,
    val groupZh: String,
    val description: String,
    val order: Int,
    val pack: MvPackRef,
    val previewUrl: String,
)

internal data class MvManifest(
    val name: String,
    val version: String,
    val revision: String,
    val base: MvPackRef,
    val modes: List<MvModeSpec>,
) {
    fun mode(id: String): MvModeSpec? = modes.firstOrNull { it.id == id }
}

internal data class MvRuntimeState(
    val status: String = "idle",
    val progress: Float? = null,
    val error: String? = null,
)

internal data class MvEffectBuild(
    val effects: List<MvEffectItem>,
    val cachedCount: Int,
    val cachedBytes: Long,
)

// 与参考项目 FoliaWebVisualizerHost 相同的保留虚拟域：只用于 WebView 本地拦截，不会真的联网。
internal const val LYRIC_MV_HOST = "appassets.androidplatform.net"
internal const val LYRIC_MV_MANIFEST_URL = "https://music.xiaorou.top/visualizer-web/nova/manifest.json"
internal const val LYRIC_MV_WEB_BASE_URL = "https://music.xiaorou.top/visualizer-web/"
internal const val LYRIC_MV_ASSET_PREFIX = "/visualizer-web/"
internal const val LYRIC_MV_LOCAL_URL = "https://$LYRIC_MV_HOST$LYRIC_MV_ASSET_PREFIX" + "index.html?obs=1"
internal const val LYRIC_MV_DEFAULT_MODE = "classic"

internal fun canonicalEffectId(raw: String?): String = when (val id = raw?.trim().orEmpty()) {
    "luminous" -> "classic"
    "cadenze" -> "cadenza"
    else -> id
}

internal fun parseMvManifest(raw: String): MvManifest? {
    val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    if (root.optString("name") != "folia-visualizer-web") return null
    val version = root.optString("version").trim()
    val revision = root.optString("revision").trim()
    if (version.isEmpty() || revision.isEmpty()) return null
    val base = parsePack(root.optJSONObject("base"), "base") ?: return null
    val modesJson = root.optJSONArray("modes") ?: return null
    val modes = ArrayList<MvModeSpec>(modesJson.length())
    for (i in 0 until modesJson.length()) {
        val o = modesJson.optJSONObject(i) ?: continue
        val id = o.optString("id").trim()
        if (id.isEmpty()) continue
        val pack = parsePack(o, "mode-$id") ?: continue
        val labelZh = o.optString("labelZh").ifBlank { o.optString("label").ifBlank { id } }
        modes += MvModeSpec(
            id = id,
            labelZh = labelZh,
            label = o.optString("label"),
            group = o.optString("group"),
            groupZh = o.optString("groupZh").ifBlank { o.optString("group") },
            description = o.optString("description"),
            order = o.optInt("order", 1000 + i),
            pack = pack,
            previewUrl = o.optString("preview"),
        )
    }
    if (modes.isEmpty()) return null
    modes.sortWith(compareBy<MvModeSpec> { it.order }.thenBy { it.id })
    return MvManifest(
        name = root.optString("name"),
        version = version,
        revision = revision,
        base = base,
        modes = modes,
    )
}

private fun parsePack(o: JSONObject?, fallbackId: String): MvPackRef? {
    if (o == null) return null
    val url = o.optString("url").trim()
    val sha = o.optString("sha256").trim().lowercase(Locale.US)
    val size = o.optLong("size", 0L)
    if (url.isEmpty() || !url.startsWith("https://") || sha.length != 64 || size <= 0L) return null
    val filesJson = o.optJSONArray("files") ?: return null
    val files = ArrayList<String>(filesJson.length())
    for (i in 0 until filesJson.length()) {
        val name = filesJson.optString(i).trim()
        if (name.isNotEmpty() && isSafeMvRelPath(name)) files += name
    }
    if (files.isEmpty()) return null
    return MvPackRef(
        id = o.optString("id").ifBlank { fallbackId },
        url = url,
        size = size,
        sha256 = sha,
        files = files.distinct(),
    )
}

internal fun isSafeMvRelPath(rel: String): Boolean {
    if (rel.isBlank() || rel.length > 512) return false
    if (rel.startsWith("/") || rel.endsWith("/") || rel.contains('\\') || rel.contains('\u0000')) return false
    val segments = rel.split('/')
    if (segments.any { it.isEmpty() || it == "." || it == ".." || it.startsWith(".") }) return false
    return true
}

internal fun MvManifest.isBaseInstalled(installed: Map<String, String>): Boolean =
    installed["base"] == base.sha256

internal fun MvManifest.isModeInstalled(modeId: String, installed: Map<String, String>): Boolean {
    val spec = mode(modeId) ?: return false
    return isBaseInstalled(installed) && installed[modeId] == spec.pack.sha256
}

/**
 * 纯函数：把云端清单 + 本地已安装包哈希 + 下载/加载状态合成为效果库 UI 状态。
 */
internal fun buildMvEffectBuild(
    manifest: MvManifest?,
    installed: Map<String, String>,
    activeId: String,
    activePageReady: Boolean,
    runtime: Map<String, MvRuntimeState>,
    previewPaths: Map<String, String> = emptyMap(),
): MvEffectBuild {
    if (manifest == null) return MvEffectBuild(emptyList(), 0, 0L)
    val baseInstalled = manifest.isBaseInstalled(installed)
    var cachedBytes = if (baseInstalled) manifest.base.size else 0L
    var cachedCount = 0
    val effects = manifest.modes.map { spec ->
        val cached = baseInstalled && installed[spec.id] == spec.pack.sha256
        if (cached) {
            cachedCount += 1
            cachedBytes += spec.pack.size
        }
        val isActive = spec.id == activeId
        val rt = runtime[spec.id]
        val status = rt?.status?.takeIf { it.isNotBlank() && it != "idle" }
            ?: when {
                isActive && cached && activePageReady -> "loaded"
                isActive && cached -> "loading"
                cached -> "cached"
                else -> "idle"
            }
        val effectiveStatus = when {
            status == "error" -> "error"
            status == "downloading" -> "downloading"
            status == "loading" && cached && activePageReady -> "loaded"
            else -> status
        }
        MvEffectItem(
            id = spec.id,
            labelZh = spec.labelZh,
            label = spec.label,
            group = spec.group,
            groupZh = spec.groupZh,
            description = spec.description,
            size = spec.pack.size,
            sha256 = spec.pack.sha256,
            previewUrl = spec.previewUrl,
            previewPath = previewPaths[spec.id].orEmpty(),
            cached = cached,
            loaded = isActive && cached && activePageReady,
            active = isActive,
            status = effectiveStatus,
            progress = if (effectiveStatus == "downloading") rt?.progress else null,
            error = rt?.error?.takeIf { effectiveStatus == "error" },
        )
    }
    return MvEffectBuild(effects = effects, cachedCount = cachedCount, cachedBytes = cachedBytes)
}

/** 把当前歌曲与歌词组装成 Folia OBS 浏览器源配置（coomi-bridge 的 config 事件）。 */
internal fun buildFoliaConfigJson(
    song: Song,
    lines: List<LyricLine>,
    durationMs: Long,
    coverDataUrl: String?,
    modeId: String,
): String = buildFoliaConfigJson(
    songId = song.id,
    title = song.title,
    artist = song.artist,
    album = song.album,
    lines = lines,
    durationMs = durationMs,
    coverUrl = coverDataUrl,
    modeId = modeId,
    songKey = song.key,
)

internal fun buildFoliaConfigJson(
    songId: String,
    title: String,
    artist: String,
    album: String,
    lines: List<LyricLine>,
    durationMs: Long,
    coverUrl: String?,
    modeId: String,
    songKey: String = songId,
): String {
    val lyricLines = buildFoliaLyricLines(lines)
    val lastEnd = lyricLines.optJSONObject(lyricLines.length() - 1)?.optDouble("endTime", 0.0) ?: 0.0
    val durationSec = when {
        durationMs > 0L -> durationMs / 1000.0
        lastEnd > 0.0 -> lastEnd + 2.0
        else -> 0.0
    }
    val theme = JSONObject().apply {
        put("name", "Nova")
        put("backgroundColor", "rgba(7,9,12,1)")
        put("primaryColor", "rgba(243,245,248,1)")
        put("accentColor", "rgba(96,165,250,1)")
        put("secondaryColor", "rgba(243,245,248,0.72)")
        put("animationIntensity", "normal")
        put("fontStyle", "sans")
        put("fontWeight", 700)
        put("lyricsIcons", JSONArray())
        put("wordColors", JSONArray())
    }
    val mode = canonicalEffectId(modeId).ifBlank { LYRIC_MV_DEFAULT_MODE }
    return JSONObject().apply {
        put("activePlaybackContext", "main")
        put("stageSource", JSONObject.NULL)
        put("hasTrack", true)
        put("song", JSONObject().apply {
            put("id", songId.ifBlank { "nova-${songKey.hashCode()}" })
            put("name", title.ifBlank { "未知歌曲" })
        })
        put("songArtist", artist.ifBlank { "未知歌手" })
        put("songAlbum", album)
        put("coverUrl", coverUrl?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
        put("lyrics", JSONObject().apply { put("lines", lyricLines) })
        put("theme", theme)
        put("subtitleTheme", theme)
        put("isDaylight", false)
        put("visualizerMode", mode)
        put("staticMode", false)
        put("paused", false)
        put("showText", true)
        put("seed", "default")
        put("duration", durationSec)
        put("lyricsFontScale", 1.0)
        put("subtitleFontScale", 1.0)
        put("visualizerOpacity", 1.0)
        put("subtitleOverlayOpacity", 0.6)
        put("subtitleOverlayBackground", true)
        put("subtitleUpcomingLyricsBlur", true)
        put("hideTranslationSubtitle", false)
        put("showSubtitleTranslation", false)
        put("isPlayerChromeHidden", true)
        put("isPreviewMode", false)
        put("alwaysShowBackButton", false)
    }.toString()
}

internal fun buildFoliaLyricLines(lines: List<LyricLine>): JSONArray {
    val visible = lines.filter { it.text.isNotBlank() }
    val out = JSONArray()
    for (index in visible.indices) {
        val line = visible[index]
        val start = (line.timeMs.coerceAtLeast(0L) / 1000.0)
        val nextStart = visible.getOrNull(index + 1)?.timeMs?.div(1000.0)
        val baseEnd = when {
            nextStart != null && nextStart > start + 0.25 -> nextStart
            else -> start + fallbackLineSeconds(line.text)
        }
        val end = max(baseEnd, start + 0.4)
        val words = buildFoliaWords(line, start, end)
        out.put(JSONObject().apply {
            put("startTime", round3(start))
            put("endTime", round3(end))
            put("fullText", line.text)
            put("words", words)
            put("translation", JSONObject.NULL)
        })
    }
    return out
}

private fun buildFoliaWords(line: LyricLine, lineStart: Double, lineEnd: Double): JSONArray {
    val out = JSONArray()
    val timeline = line.timeline
    if (timeline.size >= 2) {
        for (i in timeline.indices) {
            val word: LyricWord = timeline[i]
            val text = word.text
            if (text.isBlank()) continue
            val start = (word.timeMs.coerceAtLeast(0L) / 1000.0).coerceIn(lineStart, lineEnd)
            val next = timeline.getOrNull(i + 1)?.timeMs?.div(1000.0)
            val end = when {
                next != null && next > start + 0.01 -> next.coerceAtMost(lineEnd)
                else -> lineEnd
            }.coerceAtLeast(start + 0.04)
            out.put(wordJson(text, start, end.coerceAtMost(lineEnd).coerceAtLeast(start + 0.04)))
        }
        if (out.length() > 0) return out
    }
    val tokens = tokenizeLine(line.text)
    if (tokens.isEmpty()) {
        out.put(wordJson(line.text, lineStart, lineEnd))
        return out
    }
    val weights = tokens.map { max(1, it.codePointCount(0, it.length)) }
    val total = weights.sum().toDouble().coerceAtLeast(1.0)
    var cursor = lineStart
    for (i in tokens.indices) {
        val span = (lineEnd - lineStart) * (weights[i] / total)
        val end = if (i == tokens.lastIndex) lineEnd else (cursor + span).coerceAtMost(lineEnd)
        out.put(wordJson(tokens[i], cursor, max(end, cursor + 0.02).coerceAtMost(lineEnd.coerceAtLeast(cursor + 0.02))))
        cursor = end
    }
    return out
}

private fun wordJson(text: String, start: Double, end: Double): JSONObject = JSONObject().apply {
    put("text", text)
    put("startTime", round3(start))
    put("endTime", round3(end))
}

private fun fallbackLineSeconds(text: String): Double {
    val count = text.codePointCount(0, text.length).coerceAtLeast(1)
    return (1.6 + count * 0.24).coerceIn(2.0, 10.0)
}

internal fun tokenizeLine(text: String): List<String> {
    val out = ArrayList<String>()
    val current = StringBuilder()
    fun flush() {
        if (current.isNotEmpty()) {
            out += current.toString()
            current.setLength(0)
        }
    }
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val ch = String(Character.toChars(cp))
        i += Character.charCount(cp)
        when {
            ch.isBlank() -> flush()
            cp < 128 && (ch[0].isLetterOrDigit() || ch[0] == '\'') -> current.append(ch)
            cp < 128 -> {
                flush()
                out += ch
            }
            else -> {
                flush()
                out += ch
            }
        }
    }
    flush()
    return out
}

private fun round3(value: Double): Double = Math.round(value * 1000.0) / 1000.0