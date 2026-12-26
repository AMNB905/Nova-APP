package com.am.music.data.lyrics

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import com.am.music.data.model.LyricLine
import com.am.music.data.model.Song
import com.am.music.data.model.SongSource
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * 一条落盘的歌词缓存。
 *
 * [songKey] 为 null 表示这是 0.7.12 之前写下的老缓存——文件名只是哈希，歌名还原不出来了。
 */
data class CachedLyric(
    val fileName: String,
    val songKey: String?,
    val title: String,
    val artist: String,
    val bytes: Long,
    val savedAt: Long,
)

class LyricsRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("lyrics_mapping", Context.MODE_PRIVATE)

    init {
        // 缓存格式换了一版就整体作废：0.6.84 起拼句行会把每段的时间写回 LRC，
        // 旧缓存是「拼死的一整行」，读回来没有分段时间，扫光会退回整行亮。
        migrateCacheFormat()
        // 旧版播到 25 秒会自动跑一次人声能量对齐并写入校准偏移，误判时会把整份歌词
        // 往回拉两秒以上（英文歌尤其明显）。自动对齐已移除，这里一次性清掉它留下的偏移。
        migrateLegacyAutoCalibration()
    }

    private fun migrateLegacyAutoCalibration() {
        if (prefs.getBoolean(KEY_AUTO_CALIB_CLEAN, false)) return
        val edit = prefs.edit()
        prefs.all.forEach { (key, value) ->
            if (key.startsWith(KEY_CALIB) && value is Long && abs(value) >= AUTO_CALIB_MIN_ABS_MS) {
                edit.remove(key)
            }
        }
        edit.putBoolean(KEY_AUTO_CALIB_CLEAN, true).apply()
    }

    private fun migrateCacheFormat() {
        if (prefs.getInt(KEY_FORMAT, 0) == CACHE_FORMAT) return
        runCatching { cacheDir().listFiles()?.forEach { it.delete() } }
        val edit = prefs.edit()
        prefs.all.keys
            .filter { it.startsWith(KEY_ALIGNED) || it.startsWith(KEY_WORDS) || it.startsWith(KEY_ENTRY) }
            .forEach(edit::remove)
        edit.putInt(KEY_FORMAT, CACHE_FORMAT).apply()
    }

    suspend fun load(song: Song): List<LyricLine>? = withContext(Dispatchers.IO) {
        readImported(song.id)?.let { return@withContext it }
        if (song.source == SongSource.LOCAL) {
            readAdjacentLrc(song)?.let { return@withContext it }
        }
        null
    }

    fun saveImported(songId: String, uri: Uri) {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        prefs.edit().putString(songId, uri.toString()).apply()
    }

    /** 每首歌的歌词校准偏移（毫秒），长按歌词一键对齐时写入。 */
    suspend fun calibration(songId: String): Long = withContext(Dispatchers.IO) {
        prefs.getLong(KEY_CALIB + songId, 0L)
    }

    suspend fun setCalibration(songId: String, offsetMs: Long) {
        withContext(Dispatchers.IO) {
            prefs.edit().putLong(KEY_CALIB + songId, offsetMs).apply()
        }
    }

    fun hasCalibration(songId: String): Boolean = prefs.contains(KEY_CALIB + songId)

    fun clearCalibrations() {
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith(KEY_CALIB) }.forEach(edit::remove)
        edit.apply()
    }

    /**
     * 歌词落盘缓存：`filesDir/lyrics/<sha1(songKey)>.lrc`。
     *
     * 之前每次进歌词页都要「重新拉一遍 + 重新对齐」，慢的原因是这些结果只活在内存里。
     * 现在把**在线拿到的和对齐过的**歌词都写成 LRC，第二次打开是纯本地读取（零网络）。
     * 写盘走 `.tmp` 再 rename，避免退到后台/进程被杀时留半个文件。
     */
    suspend fun readCache(songKey: String): List<LyricLine>? = withContext(Dispatchers.IO) {
        val file = cacheFile(songKey)
        if (!file.exists()) return@withContext null
        runCatching {
            LrcParser.parse(String(file.readBytes(), Charsets.UTF_8)).takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    suspend fun writeCache(
        songKey: String,
        lines: List<LyricLine>,
        title: String? = null,
        artist: String? = null,
    ) = withContext(Dispatchers.IO) {
        if (lines.isEmpty()) return@withContext
        runCatching {
            val file = cacheFile(songKey)
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeBytes(LrcParser.serialize(lines).toByteArray(Charsets.UTF_8))
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                file.writeBytes(tmp.readBytes())
                tmp.delete()
            }
            // 顺手记下这首歌是谁：缓存文件名是 songKey 的哈希，不记就再也没法还原成歌名
            if (title != null) tagCache(songKey, title, artist.orEmpty())
        }
    }

    /**
     * 给已经落盘的缓存补一条身份记录（歌名 / 歌手）。
     *
     * 命中旧缓存时调用：老版本只存了哈希文件名，列表里只能显示「未知曲目」。
     */
    fun tagCache(songKey: String, title: String, artist: String) {
        prefs.edit()
            .putString(KEY_ENTRY + fileName(songKey), songKey + SEP + title + SEP + artist)
            .apply()
    }

    /**
     * 列出全部歌词缓存，按最近写入排在前面——清理页要按照「听得最多的那几首」来挑。
     */
    suspend fun cachedEntries(): List<CachedLyric> = withContext(Dispatchers.IO) {
        val files = runCatching {
            cacheDir().listFiles()?.filter { it.isFile && it.name.endsWith(".lrc") }
        }.getOrNull().orEmpty()
        files.map { file ->
            val parts = prefs.getString(KEY_ENTRY + file.name, null)?.split(SEP)
            if (parts != null && parts.size >= 3) {
                CachedLyric(
                    fileName = file.name,
                    songKey = parts[0],
                    title = parts[1],
                    artist = parts[2],
                    bytes = file.length(),
                    savedAt = file.lastModified(),
                )
            } else {
                // 0.7.12 之前的缓存：只留了哈希文件名，歌名已无从还原
                CachedLyric(
                    fileName = file.name,
                    songKey = null,
                    title = "",
                    artist = "",
                    bytes = file.length(),
                    savedAt = file.lastModified(),
                )
            }
        }.sortedByDescending { it.savedAt }
    }

    /** 删一首的歌词缓存：连「已对齐 / 已查过逐字」的标记一起清，下次是干净的一遍。 */
    suspend fun deleteCache(fileName: String) = withContext(Dispatchers.IO) {
        runCatching {
            File(cacheDir(), fileName).delete()
            prefs.edit()
                .remove(KEY_ENTRY + fileName)
                .remove(KEY_ALIGNED + fileName)
                .remove(KEY_WORDS + fileName)
                .apply()
        }
        Unit
    }

    /** 批量删：一次提交一次 prefs，删几十首也不会卡。 */
    suspend fun deleteCaches(fileNames: Collection<String>) = withContext(Dispatchers.IO) {
        runCatching {
            val dir = cacheDir()
            val edit = prefs.edit()
            fileNames.forEach { name ->
                File(dir, name).delete()
                edit.remove(KEY_ENTRY + name)
                edit.remove(KEY_ALIGNED + name)
                edit.remove(KEY_WORDS + name)
            }
            edit.apply()
        }
        Unit
    }

    /** 这份缓存是否已经做过本地对齐（对齐过就不用每次再跑一遍算法）。 */
    fun isAligned(songKey: String): Boolean = prefs.getBoolean(KEY_ALIGNED + fileName(songKey), false)

    fun markAligned(songKey: String) {
        prefs.edit().putBoolean(KEY_ALIGNED + fileName(songKey), true).apply()
    }

    /** 是否已经尝试过「跨音源补逐字」——没补到也记一笔，免得每次进歌词页都重搜一遍。 */
    fun isWordsChecked(songKey: String): Boolean =
        prefs.getBoolean(KEY_WORDS + fileName(songKey), false)

    fun markWordsChecked(songKey: String) {
        prefs.edit().putBoolean(KEY_WORDS + fileName(songKey), true).apply()
    }

    suspend fun cacheBytes(): Long = withContext(Dispatchers.IO) {
        val dir = cacheDir()
        if (!dir.exists()) return@withContext 0L
        runCatching { dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L }.getOrDefault(0L)
    }

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        runCatching {
            cacheDir().listFiles()?.forEach { it.delete() }
            val edit = prefs.edit()
            prefs.all.keys.filter { it.startsWith(KEY_ALIGNED) }.forEach(edit::remove)
            prefs.all.keys.filter { it.startsWith(KEY_WORDS) }.forEach(edit::remove)
            prefs.all.keys.filter { it.startsWith(KEY_ENTRY) }.forEach(edit::remove)
            edit.apply()
        }
        Unit
    }

    private fun cacheDir(): File = File(context.filesDir, "lyrics")

    private fun fileName(songKey: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(songKey.toByteArray(Charsets.UTF_8))
        val hex = buildString { digest.forEach { append(String.format("%02x", it.toInt() and 0xFF)) } }
        return hex + ".lrc"
    }

    private fun cacheFile(songKey: String): File {
        val dir = cacheDir()
        if (!dir.exists()) dir.mkdirs()
        return File(dir, fileName(songKey))
    }

    private fun readImported(songId: String): List<LyricLine>? {
        val uriString = prefs.getString(songId, null) ?: return null
        return runCatching {
            context.contentResolver.openInputStream(Uri.parse(uriString))?.use { parseStream(it) }
        }.getOrNull()
    }

    private fun readAdjacentLrc(song: Song): List<LyricLine>? {
        val path = song.localPath ?: return null
        val baseName = path.substringBeforeLast('.')
        val lrcName = baseName.substringAfterLast(File.separatorChar) + ".lrc"

        for (candidate in listOf("$baseName.lrc", "$baseName.LRC")) {
            val file = File(candidate)
            val parsed = runCatching {
                if (file.canRead()) file.inputStream().use { parseStream(it) } else null
            }.getOrNull()
            if (parsed != null) return parsed
        }

        return runCatching {
            context.contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                arrayOf(MediaStore.Files.FileColumns._ID),
                "${MediaStore.Files.FileColumns.DISPLAY_NAME} = ?",
                arrayOf(lrcName),
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val uri = ContentUris.withAppendedId(
                    MediaStore.Files.getContentUri("external"),
                    cursor.getLong(0),
                )
                context.contentResolver.openInputStream(uri)?.use { parseStream(it) }
            }
        }.getOrNull()
    }

    private fun parseStream(stream: InputStream): List<LyricLine>? {
        val bytes = stream.readBytes()
        val utf8 = String(bytes, Charsets.UTF_8)
        val content = if (utf8.contains('\uFFFD')) String(bytes, charset("GBK")) else utf8
        return LrcParser.parse(content).takeIf { it.isNotEmpty() }
    }

    private companion object {
        const val KEY_CALIB = "calib_"
        const val KEY_ALIGNED = "aligned_"
        const val KEY_WORDS = "words_"
        const val KEY_ENTRY = "entry_"
        const val KEY_FORMAT = "cache_format"
        const val KEY_AUTO_CALIB_CLEAN = "auto_calib_cleanup_v1"
        /** 旧自动对齐只会接受 2 秒以上的偏移；手动校准一般远小于这个值。 */
        const val AUTO_CALIB_MIN_ABS_MS = 2_000L

        /** 身份记录的字段分隔符：U+001F，歌名里不会出现。 */
        const val SEP = "\u001f"

        /** 2 = 拼句行带分段时间（0.6.84）。 */
        const val CACHE_FORMAT = 2
    }
}