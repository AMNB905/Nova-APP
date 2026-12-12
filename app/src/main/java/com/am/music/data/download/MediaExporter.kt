package com.am.music.data.download

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.am.music.data.local.AudioTagWriter
import com.am.music.data.model.Song
import com.am.music.playback.PlaybackNotice
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * 把歌「存到手机」：落到公共音乐目录（默认 `Music/Nova`，可自定义），
 * 顺手把标题 / 歌手 / 专辑 / 封面写进文件本身——这样用系统音乐、车机、其他播放器打开也有歌名和封面。
 *
 * 和 [DownloadsRepository] 的分工：那边是 App 私有目录里的离线缓存（卸载即没、.nomedia 挡住系统扫描），
 * 这边是用户自己的文件，进系统媒体库、能被别的 App 看到。同一首歌可以两边都有。
 *
 * 文件来源：已下载过就直接用那份；没下载过就先走一遍下载（断点续传、解密、校验全都复用），
 * 所以这里是「下载 → 写标签 → 入库 → 删临时」一条链。
 */
class MediaExporter(
    context: Context,
    private val downloads: DownloadsRepository,
) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    data class ExportState(
        val key: String,
        val title: String,
        val sent: Long = 0L,
        val total: Long = 0L,
        val status: Status = Status.RUNNING,
        val message: String? = null,
    ) {
        enum class Status { RUNNING, DONE, FAILED }

        val fraction: Float
            get() = when {
                status == Status.DONE -> 1f
                total > 0 -> (sent.toFloat() / total).coerceIn(0f, 1f)
                else -> 0f
            }
    }

    private val _states = MutableStateFlow<Map<String, ExportState>>(emptyMap())
    val states: StateFlow<Map<String, ExportState>> = _states.asStateFlow()

    /** 同时只写一份：写标签要整文件复制，并发只是互相抢 IO。 */
    private val gate = Semaphore(1)

    /**
     * 批量保存。逐首排进队列，全部结束后只弹一条汇总，避免一屏十几条 toast。
     *
     * @param quality 优先用的档位；这首歌没有这档时会自动降档（再不行用已有文件）。
     */
    fun exportAll(songs: List<Song>, quality: String, folder: String) {
        if (songs.isEmpty()) return
        scope.launch {
            var ok = 0
            var fail = 0
            songs.forEach { song ->
                // 已经在跑（用户连点两次）就跳过
                if (_states.value[song.key]?.status == ExportState.Status.RUNNING) return@forEach
                gate.withPermit {
                    val result = runCatching { exportOne(song, quality, folder) }
                    if (result.isSuccess) ok++ else fail++
                }
            }
            PlaybackNotice.brief(
                when {
                    fail == 0 -> "已保存 $ok 首到 Music/${folderLabel(folder)}"
                    ok == 0 -> "保存失败 $fail 首，检查网络或存储权限"
                    else -> "已保存 $ok 首，$fail 首失败"
                },
            )
        }
    }

    /** 单首保存，失败抛异常（批量那边会汇总成一句人话）。 */
    suspend fun exportOne(song: Song, quality: String, folder: String): String = withContext(Dispatchers.IO) {
        set(ExportState(song.key, song.title))
        try {
            val existing = downloads.recordsOf(song.key).firstOrNull()
            val source = downloads.ensureLocalFile(song, existing?.quality ?: quality)
                ?: throw IllegalStateException("下载失败，检查网络或音质")

            val cover = fetchCover(song) ?: existing?.coverUrl?.let { fetchCoverUrl(it) }
            set(ExportState(song.key, song.title, source.length(), source.length()))

            val tagged = File(appContext.cacheDir, "export-${song.key.hashCode()}.tmp")
            val tags = AudioTagWriter.Tags(
                title = song.title,
                artist = song.artist,
                album = song.album,
                cover = cover,
            )
            val deliverable = if (AudioTagWriter.write(source, tagged, tags)) tagged else source

            val ext = source.extension.lowercase().ifBlank { "mp3" }
            val fileName = buildFileName(song.artist, song.title, ext)
            val where = placeInto(fileName, ext, folder, deliverable) { sent, total ->
                set(ExportState(song.key, song.title, sent, total))
            }
            if (deliverable === tagged) runCatching { tagged.delete() }

            set(
                ExportState(
                    song.key, song.title,
                    sent = deliverable.length(), total = deliverable.length(),
                    status = ExportState.Status.DONE,
                ),
            )
            where
        } catch (e: Exception) {
            set(
                ExportState(
                    song.key, song.title,
                    status = ExportState.Status.FAILED,
                    message = e.message ?: e.javaClass.simpleName,
                ),
            )
            throw e
        }
    }

    /**
     * 落到系统音乐库。
     *
     * Android 10 起走 MediaStore 的 `RELATIVE_PATH`（不需要存储权限，也不用手动建目录）；
     * 更老的系统只能直接写公共目录 + 通知扫描器，这需要 WRITE_EXTERNAL_STORAGE。
     * 两套路子都先把 `IS_PENDING` 立起来（旧系统没有这一列）：
     * 一边写一边被系统扫描到「半截文件」，媒体库里就会多出一首 0 秒的歌。
     */
    private suspend fun placeInto(
        fileName: String,
        ext: String,
        folder: String,
        source: File,
        onProgress: (Long, Long) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val folderPath = folderLabel(folder).trim('/')
        val relative = if (folderPath.isEmpty()) "" else "$folderPath/"
        val total = source.length()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeOf(ext))
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/" + relative)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("系统不允许写入音乐目录")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    source.inputStream().use { input ->
                        val buffer = ByteArray(128 * 1024)
                        var sent = 0L
                        var last = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            sent += read
                            if (sent - last > 512 * 1024) {
                                last = sent
                                onProgress(sent, total)
                            }
                        }
                    }
                } ?: throw IllegalStateException("写入失败：拿不到输出流")
                // 落盘完成才让系统收录，否则媒体库会多出一首 0 秒的歌；
                // 元数据已在上面写进文件（MP3/FLAC 内嵌，M4A 交给扫描器读容器里的名字）
                val done = ContentValues().apply {
                    put(MediaStore.Audio.Media.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            "Music/$relative$fileName"
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), folderLabel(folder))
            if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("建不了目录：${dir.absolutePath}")
            val target = uniqueTarget(dir, fileName)
            try {
                FileOutputStream(target).use { out ->
                    source.inputStream().use { input ->
                        val buffer = ByteArray(128 * 1024)
                        var sent = 0L
                        var last = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            sent += read
                            if (sent - last > 512 * 1024) {
                                last = sent
                                onProgress(sent, total)
                            }
                        }
                    }
                }
            } catch (e: SecurityException) {
                throw IllegalStateException("没有存储权限，无法写入 Music 目录")
            }
            MediaScannerConnection.scanFile(
                appContext,
                arrayOf(target.absolutePath),
                arrayOf(mimeOf(ext)),
                null,
            )
            val rel = target.absolutePath.substringAfter("/Music/", target.absolutePath)
            "Music/$rel"
        }
    }

    /** 同名文件存在时加 (2)(3)…，不覆盖用户的旧文件。 */
    private fun uniqueTarget(dir: File, fileName: String): File {
        val base = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "")
        var candidate = File(dir, fileName)
        var index = 2
        while (candidate.exists() && index < 1000) {
            candidate = File(dir, if (ext.isEmpty()) "$base ($index)" else "$base ($index).$ext")
            index++
        }
        return candidate
    }

    // ------------------------------------------------------------------ 封面

    private suspend fun fetchCover(song: Song): ByteArray? {
        val url = song.coverUrl ?: song.artworkUri?.toString()
        return fetchCoverUrl(url)
    }

    /** 抓封面失败不影响导出：没封面的歌照样能听，只是丑一点。 */
    private suspend fun fetchCoverUrl(url: String?): ByteArray? = withContext(Dispatchers.IO) {
        if (url.isNullOrBlank() || !url.startsWith("http")) return@withContext null
        runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", DownloadsRepository.USER_AGENT)
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val bytes = conn.inputStream.use { it.readBytes() }
                bytes.takeIf { it.size in 1024..(3 * 1024 * 1024) }
            } finally {
                runCatching { conn.disconnect() }
            }
        }.getOrNull()
    }

    // ------------------------------------------------------------------ 工具

    private fun set(state: ExportState) {
        _states.value = _states.value + (state.key to state)
    }

    private fun buildFileName(artist: String, title: String, ext: String): String {
        val base = listOf(artist, title)
            .filter { it.isNotBlank() }
            .joinToString(" - ")
            .ifBlank { title.ifBlank { "未命名" } }
        return sanitize(base).take(90) + "." + ext
    }

    /** 文件名里不能出现的字符统一换成空格：宁可歌名丑一点，也不要写盘失败。 */
    private fun sanitize(raw: String): String = raw
        .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .trimEnd('.')
        .ifBlank { "未命名" }

    private fun mimeOf(ext: String): String = when (ext) {
        "flac" -> "audio/flac"
        "m4a", "mp4" -> "audio/mp4"
        "ogg" -> "audio/ogg"
        "wav" -> "audio/x-wav"
        else -> "audio/mpeg"
    }

    companion object {
        /** 用户可输入的目录名同样要清一遍：这条路径会被拼进系统目录。 */
        fun folderLabel(raw: String?): String {
            val cleaned = (raw ?: "")
                .replace('\\', '/')
                .split('/')
                .map { it.replace(Regex("[\\\\:*?\"<>|\\u0000-\\u001F]"), "").trim().trim('.') }
                .filter { it.isNotEmpty() }
                .joinToString("/")
                .trim('/')
            return cleaned.ifBlank { DEFAULT_FOLDER }
        }

        const val DEFAULT_FOLDER = "Nova"
    }
}
