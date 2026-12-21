package com.am.music.ui.player.lyricmv

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.util.Base64
import androidx.compose.ui.graphics.Color
import com.am.music.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.Locale

internal val MvCanvas = Color(0xFF07090C)
internal val MvPanel = Color(0xFF0D1117)
internal val MvCard = Color(0xFF141A23)
internal val MvThumb = Color(0xFF171E29)
internal val MvInk = Color(0xFFF3F5F8)
internal val MvMuted = Color(0xFF9AA4B4)
internal val MvLine = Color(0xFF222B38)
internal val MvDanger = Color(0xFFE98A92)

internal const val MV_PREFS = "nova_lyric_mv"
internal const val MV_PREF_EFFECT = "last_effect"
internal const val MV_WEB_PREFS = "nova_lyric_mv_web"
private const val MAX_COVER_BYTES = 900_000

internal data class MvFilter(val key: String, val label: String)

/** 从任意 Context 向上查找 Activity（处理 ContextWrapper 包装链），供歌词 MV 强制横屏使用。 */
internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal fun effectLabelFallback(id: String): String = when (id) {
    "tune" -> "调谐"
    "sonnet" -> "商籁"
    "tempera" -> "凝彩"
    "lumiere" -> "绘光"
    "hanabi" -> "花火"
    "machi" -> "町景"
    "nebbia" -> "雾笺"
    "metaphor" -> "隐喻"
    "classic" -> "Luminous"
    "cadenza" -> "思维景观"
    "partita" -> "云阶"
    "fume" -> "烟雾"
    "tilt" -> "倾斜"
    "claddagh" -> "环形"
    "monet" -> "画派"
    "pendolo" -> "钟摆"
    "cappella" -> "群唱"
    "diorama" -> "镜台"
    "still" -> "静止"
    else -> "歌词 MV"
}

internal fun formatBytes(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
}

internal fun formatMvSize(bytes: Long): String =
    if (bytes <= 0L) "按需下载" else formatBytes(bytes)

/** 预览图缓存文件名只保留安全字符，避免清单里的模式 id 影响本地路径。 */
internal fun mvPreviewFileName(modeId: String): String {
    val safe = modeId.trim().map { ch ->
        if (ch.isLetterOrDigit() || ch == '_' || ch == '-') ch else '_'
    }.joinToString("")
    return safe.ifBlank { "preview" } + ".jpg"
}

/** 读取当前歌曲封面字节；超限或读取失败返回 null。由 [LyricMvPackManager] 写入本地虚拟域供 Web 视觉器加载。 */
internal suspend fun loadCoverBytes(
    context: Context,
    container: AppContainer,
    uri: Uri?,
    customPath: String?,
): ByteArray? {
    val bytes: ByteArray? = when {
        !customPath.isNullOrBlank() -> withContext(Dispatchers.IO) {
            runCatching {
                val file = File(customPath)
                if (file.isFile && file.length() in 1..MAX_COVER_BYTES) file.readBytes() else null
            }.getOrNull()
        }

        uri == null -> null

        uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true) -> {
            val url = uri.toString()
            val file = container.coverCache.peek(url)
                ?: runCatching { container.coverCache.ensure(url) }.getOrNull()
            withContext(Dispatchers.IO) {
                runCatching {
                    if (file != null && file.isFile && file.length() in 1..MAX_COVER_BYTES) file.readBytes() else null
                }.getOrNull()
            }
        }

        uri.scheme.equals("file", ignoreCase = true) -> withContext(Dispatchers.IO) {
            runCatching {
                val file = uri.path?.let(::File)
                if (file != null && file.isFile && file.length() in 1..MAX_COVER_BYTES) file.readBytes() else null
            }.getOrNull()
        }

        uri.scheme.equals("content", ignoreCase = true) -> withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { readLimited(it, MAX_COVER_BYTES) }
            }.getOrNull()
        }

        else -> null
    }
    return bytes?.takeIf { it.isNotEmpty() && it.size <= MAX_COVER_BYTES }
}

private fun readLimited(input: InputStream, max: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        total += n
        if (total > max) return null
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

internal fun sniffImageMime(bytes: ByteArray): String = when {
    bytes.size >= 3 &&
        bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "image/jpeg"

    bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() -> "image/png"

    bytes.size >= 12 &&
        bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
        bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
        bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
        bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte() -> "image/webp"

    bytes.size >= 4 &&
        bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() &&
        bytes[2] == 0x46.toByte() -> "image/gif"

    else -> "image/jpeg"
}
