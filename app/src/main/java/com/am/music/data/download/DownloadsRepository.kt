package com.am.music.data.download

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.StatFs
import com.am.music.data.db.DownloadEntity
import com.am.music.data.db.DownloadsDao
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.online.QualityReport
import com.am.music.data.online.QualityTier
import com.am.music.data.model.Song
import com.am.music.data.model.SongSource
import com.am.music.playback.PlaybackNotice
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** 下载槽位：一档音质一个文件、一条记录，互不覆盖。 */
enum class DownloadStatus { RUNNING, DONE, FAILED }

data class DownloadTask(
    val songKey: String,
    val quality: String,
    val received: Long = 0L,
    val total: Long = 0L,
    val status: DownloadStatus = DownloadStatus.RUNNING,
    val error: String? = null,
) {
    val id: String get() = "$songKey@$quality"
    val fraction: Float
        get() = when {
            status == DownloadStatus.DONE -> 1f
            total > 0 -> (received.toFloat() / total).coerceIn(0f, 1f)
            else -> 0f
        }
}

/**
 * 用户主动的「下载」：把一整首歌真正落到 filesDir/downloads 下，和播放缓存（cacheDir + LRU）分开。
 *
 * 与播放缓存的关系（优先级从高到低）：
 * 1. **已下载文件**（这里）—— 离线首选，直链失效也照样能播；
 * 2. 完整播放缓存（[com.am.music.playback.MediaCache]）—— 边播边存，会被 1GB LRU 淘汰；
 * 3. 网络直链。
 *
 * 离线时要兜住的几件事：
 * - 下载中断：`.part` 文件留着，下次点同一档位**断点续传**（Range 从已有长度接着要）；
 * - 下完校验：比对总长度，短一截就当失败，绝不让半截文件冒充「已下载」；
 * - 空间不足：开始前先看可用空间，不够就直接说，不写到一半把手机撑爆；
 * - 文件被外因删掉：启动时 prune 掉指向不存在文件的记录，本地页不会出现「点了没反应」的幽灵行；
 * - 重复点：同档位正在下就忽略，已下完就直接提示，不重复写盘。
 */
class DownloadsRepository(
    context: Context,
    private val dao: DownloadsDao,
) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 直链出口，由 AppContainer 注入（下载器不该认识网络层细节）。 */
    var urlProvider: (suspend (Song, String) -> String?)? = null

    /**
     * 兜底直链出口：按播放链路那条已经验证过的 `resolve()` 走一遍。
     *
     * 为什么需要两条：`urlProvider` 直接问「这一档」要地址，音质不存在、或签名刚被服务端
     * 拒掉时它只会回 null；而 `resolve()` 内部有「缓存命中 → 重新激活重签 → 降档」的全套
     * 逻辑，是播放能出声的那条路。下载拿不到地址时退到这条，才有机会救回来。
     */
    var resolver: (suspend (Song) -> Song?)? = null

    /** 服务端真实音质探测出口，由 AppContainer 注入。 */
    var qualityProbe: (suspend (Song) -> QualityReport?)? = null

    /**
     * 封面预热出口，由 AppContainer 注入。
     * 下完一首就把封面存进 filesDir，之后离线打开本地页也有图，不用等联网。
     */
    var coverPrefetch: (suspend (String?) -> Unit)? = null

    /**
     * 最近一次失败的现场。下载失败在手机上只闪一条提示，用户回头说不清「卡在哪一步」，
     * 所以把阶段、HTTP 码、异常名都记下来，设置页可以直接看。
     */
    private val ledger = appContext.getSharedPreferences("am_download", Context.MODE_PRIVATE)

    private val _tasks = MutableStateFlow<Map<String, DownloadTask>>(emptyMap())
    val tasks: StateFlow<Map<String, DownloadTask>> = _tasks.asStateFlow()

    private val jobs = ConcurrentHashMap<String, Job>()

    /** 同时下两首就够了；再多只是互相抢带宽，进度条反而都不动。 */
    private val gate = Semaphore(2)

    fun observeAll() = dao.observeAll()

    private fun dir(): File = File(appContext.filesDir, "downloads").apply {
        mkdirs()
        // 别让系统音乐库再把我们下的文件扫一遍，否则本地页会出现两份
        val noMedia = File(this, ".nomedia")
        if (!noMedia.exists()) runCatching { noMedia.createNewFile() }
    }

    private fun slug(songKey: String, quality: String): String =
        "${songKey.replace(':', '_').replace('/', '_')}@$quality"

    private fun pathOf(fileName: String): String = File(dir(), fileName).absolutePath

    /** 该曲目已落地的档位（按音质从高到低）。 */
    suspend fun recordsOf(songKey: String): List<DownloadEntity> = withContext(Dispatchers.IO) {
        runCatching { dao.bySong(songKey) }
            .getOrDefault(emptyList())
            .filter { File(pathOf(it.fileName)).exists() }
            .sortedByDescending { rank(it.quality) }
    }

    /** 记录 → 可直接入队播放的 Song（本地页、队列都用它）。 */
    fun songOf(row: DownloadEntity): Song = Song(
        id = row.songId,
        title = row.title,
        artist = row.artist,
        album = row.album,
        durationMs = row.durationMs,
        uri = Uri.fromFile(File(pathOf(row.fileName))),
        // 以前这里是 null：本地页 / 离线队列的封面就一直是空的。
        // 封面地址在下载时就记下来了，这里补回去，剩下的交给本地封面缓存（CoverCache）。
        albumArtUri = row.coverUrl?.let { runCatching { Uri.parse(it) }.getOrNull() },
        source = if (row.platform.isNullOrBlank()) SongSource.LOCAL else SongSource.ONLINE,
        localPath = pathOf(row.fileName),
        platform = OnlinePlatform.fromKey(row.platform),
        coverUrl = row.coverUrl,
        downloadedQuality = row.quality,
    )

    /**
     * 已下载版本的 Song：uri 指向本地文件，不带任何网络痕迹。
     * 给「优先走本地缓存」这条链路用——下载过的歌，离线也一定放得出来。
     */
    suspend fun offlineCopy(song: Song): Song? {
        val best = recordsOf(song.key).firstOrNull() ?: return null
        return song.copy(
            uri = Uri.fromFile(File(pathOf(best.fileName))),
            localPath = pathOf(best.fileName),
            streamUrl = null,
            cachedQuality = null,
            downloadedQuality = best.quality,
        )
    }

    fun download(song: Song, quality: String) {
        val id = "${song.key}@$quality"
        if (jobs[id]?.isActive == true) {
            PlaybackNotice.brief("「${song.title}」这一档正在下载中")
            return
        }
        val provider = urlProvider
        if (provider == null && resolver == null) {
            // 以前这里是静默 return——用户点了下载什么都没发生，等于「不能用」。
            fail(song, quality, "下载没准备好，重启 App 再试")
            return
        }

        // 先占坑再启动：两次快速点击若都在「jobs 还是空」时通过检查，
        // 会并写同一个 .part，残片互相覆盖。LAZY 让协程在登记之后才跑。
        lateinit var job: Job
        job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val existing = runCatching { dao.find(song.key, quality) }.getOrNull()
            if (existing != null && File(pathOf(existing.fileName)).exists()) {
                PlaybackNotice.brief("「${song.title}」这一档已经在本地了")
                setTask(DownloadTask(song.key, quality, status = DownloadStatus.DONE))
                return@launch
            }
            setTask(DownloadTask(song.key, quality))
            gate.withPermit { runDownload(song, quality, provider ?: { _, _ -> null }) }
        }
        jobs[id] = job
        job.start()
        // 只摘自己：取消后立刻重下时，map 里已是新 job，不能被旧 job 的收尾删掉
        job.invokeOnCompletion { jobs.remove(id, job) }
    }

    fun cancel(songKey: String, quality: String) {
        val id = "$songKey@$quality"
        jobs[id]?.cancel()
        jobs.remove(id)
        _tasks.value = _tasks.value - id
        PlaybackNotice.brief("已取消，已下的留着，下次接着下")
    }

    private suspend fun runDownload(
        song: Song,
        quality: String,
        provider: suspend (Song, String) -> String?,
    ) {
        val url = resolveStreamUrl(song, quality, provider)
        if (url.isNullOrBlank()) {
            fail(song, quality, "拿不到地址：这档可能没这音质，或登录过期")
            return
        }

        val slug = slug(song.key, quality)
        val part = File(dir(), "$slug.part")
        var conn: HttpURLConnection? = null
        try {
            var offset = if (part.exists()) part.length() else 0L
            conn = openFollowingRedirects(url, offset)
            // 这里**不能**再设任何请求头：openFollowingRedirects 为了跟 302 已经读过
            // responseCode，请求早就发出去了。再 setRequestProperty 会抛
            // "Cannot set request property after connection is made"——0.6.15「无损必失败」就是这个。
            // 头与超时一律在 openFollowingRedirects 里设完，这里只读响应。
            var code = conn.responseCode
            // 残片比服务端认可区间还长（直链换了、文件变小）会回 416：别卡在这里，清掉重来
            if (code == 416 && offset > 0L) {
                runCatching { conn.disconnect() }
                part.delete()
                offset = 0L
                conn = openFollowingRedirects(url, 0L)
                code = conn.responseCode
            }
            if (code !in 200..299) {
                fail(song, quality, explainHttpError(code))
                return
            }
            // 不支持断点续传（回 200 而不是 206）就从 0 重来，别把新数据接在旧残片上
            if (offset > 0 && code == HttpURLConnection.HTTP_OK) {
                part.delete()
                offset = 0L
            }

            val contentLength = conn.contentLengthLong.takeIf { it > 0 } ?: 0L
            val total = if (code == HttpURLConnection.HTTP_PARTIAL) contentLength + offset else contentLength
            if (total > 0) {
                val free = runCatching {
                    StatFs(appContext.filesDir.absolutePath).availableBytes
                }.getOrDefault(Long.MAX_VALUE)
                val need = (total - offset) + 2L * 1024 * 1024
                if (free < need) {
                    fail(song, quality, "空间不够，还差 ${need / 1024 / 1024} MB")
                    return
                }
            }

            val selfJob = currentCoroutineContext()[Job]
            RandomAccessFile(part, "rw").use { raf ->
                raf.seek(offset)
                conn.inputStream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var received = offset
                    var lastPush = 0L
                    while (selfJob?.isActive ?: true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        raf.write(buffer, 0, read)
                        received += read
                        if (received - lastPush > 256 * 1024) {
                            lastPush = received
                            setTask(
                                DownloadTask(
                                    song.key, quality,
                                    received = received, total = total,
                                ),
                            )
                        }
                    }
                    setTask(
                        DownloadTask(song.key, quality, received = received, total = total),
                    )
                }
            }

            // 用户点过取消：别再收尾落盘（否则「取消了」还会弹一条「已下载」）
            if (selfJob?.isActive != true) {
                // 取消后用户马上又点了下载：这时 .part 归新协程，旧协程不能再删
                if (jobs["${song.key}@$quality"]?.let { it !== selfJob } != true) {
                    runCatching { part.delete() }
                }
                return
            }

            val length = part.length()
            if (total > 0 && length != total) {
                fail(song, quality, "没下完（$length/$total），临时文件留着，可续传")
                return
            }
            // 服务器没给 Content-Length（chunked）：长度校验整体失效，
            // 提前断流也会走到这里。用媒体元数据兜底，读不出时长就当失败。
            if (total <= 0L) {
                val usable = usableAudio(part)
                if (!usable) {
                    fail(song, quality, "文件不完整（服务器没给长度，疑似提前断流），请重试")
                    runCatching { part.delete() }
                    return
                }
            }

            // 汽水直链下到的是 CENC 密文：落盘前整体解密成明文 M4A（字节长度不变，失败保留 .part）
            if (com.am.music.playback.QishuiStreams.isEncrypted(url)) {
                runCatching {
                    com.am.music.playback.decryptQishuiAudioFile(
                        part,
                        com.am.music.playback.QishuiStreams.keyHex(url)!!,
                    )
                }.onFailure {
                    fail(song, quality, "解密失败：${it.message ?: "文件不完整"}，可重试")
                    return
                }
            }

            val ext = extensionOf(conn.contentType, url)
            val fileName = "$slug.$ext"
            val target = File(dir(), fileName)
            // 同一档位换了扩展名时先清旧的，避免两个文件各占一份空间
            dir().listFiles { f ->
                f.name.startsWith("$slug.") && f.name != fileName && !f.name.endsWith(".part")
            }?.forEach { it.delete() }
            if (!part.renameTo(target)) {
                target.delete()
                if (!part.renameTo(target)) {
                    fail(song, quality, "文件落盘失败，请检查存储空间")
                    return
                }
            }

            val bytes = target.length()
            val kbps = if (song.durationMs > 0) {
                ((bytes * 8.0) / (song.durationMs / 1000.0) / 1000.0).toInt()
            } else {
                0
            }
            dao.upsert(
                DownloadEntity(
                    songKey = song.key,
                    quality = quality,
                    songId = song.id,
                    platform = song.platform?.key,
                    sourceId = song.sourceId,
                    title = song.title,
                    artist = song.artist,
                    album = song.album,
                    durationMs = song.durationMs,
                    coverUrl = song.artworkUri?.toString()?.takeIf { it.startsWith("http") },
                    fileName = fileName,
                    bytes = bytes,
                    kbps = kbps,
                    createdAt = System.currentTimeMillis(),
                ),
            )
            setTask(
                DownloadTask(
                    song.key, quality,
                    received = bytes, total = bytes, status = DownloadStatus.DONE,
                ),
            )
            // 封面顺手落本地：离线时本地页、队列、播放页都能直接出图
            runCatching { coverPrefetch?.invoke(song.artworkUri?.toString()) }
            PlaybackNotice.brief("已下载「${song.title}」· ${qualityLabel(quality)}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            fail(song, quality, "下载中断：${e.message ?: "网络异常"}，可重试续传")
        } catch (e: Exception) {
            fail(song, quality, "下载失败：${e.message ?: e.javaClass.simpleName}")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /**
     * 顺着 302 一路走到真正的文件地址，**所有请求头在这里设完**。
     *
     * 两条铁律，都是踩过的坑：
     * 1. `rangeOffset` 必须在 `responseCode` **之前**写进请求头——`responseCode` 一读，
     *    请求就已经发出去了，之后再 `setRequestProperty("Range", …)` 只会被忽略，
     *    续传就变成「又从 0 下一遍」；
     * 2. 返回出去的连接**已经连上了**，调用方不许再改任何请求属性（会抛
     *    `Cannot set request property after connection is made`），只能读响应。
     */
    private fun openFollowingRedirects(url: String, rangeOffset: Long = 0L): HttpURLConnection {
        var current = url
        var hops = 0
        while (hops <= MAX_REDIRECTS) {
            hops++
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("User-Agent", USER_AGENT)
                if (rangeOffset > 0) setRequestProperty("Range", "bytes=$rangeOffset-")
            }
            val code = conn.responseCode
            val location = conn.getHeaderField("Location")
            if (code in 300..399 && !location.isNullOrBlank()) {
                conn.disconnect()
                current = if (location.startsWith("http")) location
                else URL(URL(current), location).toString()
                continue
            }
            return conn
        }
        throw IOException("跳转太多次（> $MAX_REDIRECTS），链接可能失效")
    }

    /** HTTP 状态码翻译成人话：下载失败时用户至少知道该重试还是该换档。 */
    private fun explainHttpError(code: Int): String = when {
        code == 401 || code == 403 -> "链接过期了（HTTP $code），再点一次会重取"
        code == 404 -> "服务器没这文件（404），这档可能下架了"
        code == 429 -> "太频繁（429），等会儿再试"
        code in 500..599 -> "服务器挂了（$code），稍后再试"
        else -> "服务器拒绝下载（HTTP $code）"
    }

    /** 扩展名按响应类型/地址推断；后端会按可用性自动降档，所以同时用码率反算给界面显示。 */
    private fun extensionOf(contentType: String?, url: String): String {
        val byType = when (contentType?.substringBefore(';')?.trim()?.lowercase()) {
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/flac", "audio/x-flac" -> "flac"
            "audio/mp4", "audio/x-m4a", "audio/aac" -> "m4a"
            "audio/ogg", "application/ogg" -> "ogg"
            else -> null
        }
        if (byType != null) return byType
        val path = url.substringBefore('?').lowercase()
        return when {
            path.endsWith(".flac") -> "flac"
            path.endsWith(".m4a") -> "m4a"
            path.endsWith(".ogg") -> "ogg"
            else -> "mp3"
        }
    }

    private fun setTask(task: DownloadTask) {
        _tasks.value = _tasks.value + (task.id to task)
    }

    private fun fail(song: Song, quality: String, message: String) {
        setTask(
            DownloadTask(song.key, quality, status = DownloadStatus.FAILED, error = message),
        )
        ledger.edit()
            .putString(KEY_LAST_FAIL, message)
            .putString(KEY_LAST_SONG, "${song.title} · ${qualityLabel(quality)}")
            .putLong(KEY_LAST_AT, System.currentTimeMillis())
            .apply()
        PlaybackNotice.brief(message)
    }

    /**
     * 下载文件被删（单档删除或「清理已下载」）时通知播放链路：
     * 正在播的恰好是这个文件，就得当场降级联网，而不是等 ExoPlayer 报错。
     * 参数是 songKey；null 表示「全清了」，由播放器自己看当前文件还在不在。
     */
    var onStoredFilesChanged: (suspend (String?) -> Unit)? = null

    /** 最近一次下载失败（设置页直接展示，用户能照着说清楚卡在哪一步）。 */
    fun lastFailure(): Pair<String, Long>? {
        val text = ledger.getString(KEY_LAST_FAIL, null) ?: return null
        return text to ledger.getLong(KEY_LAST_AT, 0L)
    }

    fun clearLastFailure() = ledger.edit().remove(KEY_LAST_FAIL).remove(KEY_LAST_SONG).remove(KEY_LAST_AT).apply()

    /**
     * 拿一条能下载的直链：先问「这一档」，不行再用播放链路兜底。
     * 两处都失败就返回 null，由调用方给出可读原因。
     */
    private suspend fun resolveStreamUrl(
        song: Song,
        quality: String,
        provider: suspend (Song, String) -> String?,
    ): String? {
        val direct = runCatching { provider(song, quality) }.getOrNull()
            ?.takeIf { it.startsWith("http") }
        if (direct != null) return direct

        val resolved = resolver?.let { runCatching { it(song) }.getOrNull() }
        return resolved?.streamUrl?.takeIf { it.startsWith("http") }
    }

    /** 能否被系统解码器读出时长：chunked 下载没法比长度，用它判断「是不是整首」。 */
    private fun usableAudio(file: File): Boolean {
        if (!file.exists() || file.length() < 50L * 1024L) return false
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            duration > 0L
        } catch (e: Exception) {
            false
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * 拿一份「已经躺在本地」的文件，没有就现下并等它落盘。
     *
     * 给「保存到手机」用：导出不该有三条下载实现，所以这里直接复用上面那套
     * （断点续传、汽水解密、长度校验都在里面），只是在旁边等结果。
     */
    suspend fun ensureLocalFile(song: Song, quality: String): File? = withContext(Dispatchers.IO) {
        recordsOf(song.key).firstOrNull()?.let { row ->
            File(pathOf(row.fileName)).takeIf { it.exists() }?.let { return@withContext it }
        }
        if (urlProvider == null && resolver == null) return@withContext null
        download(song, quality)
        val id = "${song.key}@$quality"
        val deadline = System.currentTimeMillis() + 180_000L
        while (System.currentTimeMillis() < deadline) {
            // 任何一档下完都算数（用户可能先前点过别的档，正好命中）
            recordsOf(song.key).firstOrNull()?.let { row ->
                File(pathOf(row.fileName)).takeIf { it.exists() }?.let { return@withContext it }
            }
            if (_tasks.value[id]?.status == DownloadStatus.FAILED) return@withContext null
            kotlinx.coroutines.delay(350)
        }
        null
    }

    /** 这首歌的全部档位一起删（批量删除走这里，省得按档位一个个点）。 */
    suspend fun deleteSong(songKey: String) {
        val rows = withContext(Dispatchers.IO) {
            runCatching { dao.bySong(songKey) }.getOrDefault(emptyList())
        }
        rows.forEach { delete(songKey, it.quality) }
    }

    /**
     * 改已下载曲目的显示名。
     *
     * 只改记录里的标题，不动磁盘文件名：文件名是「songKey@音质」的 slug，
     * 一旦改了，[offlineCopy] 之类按记录找文件的路径全要跟着变；用户看到的名字来自记录。
     */
    suspend fun renameDownload(row: DownloadEntity, newTitle: String) = withContext(Dispatchers.IO) {
        val title = newTitle.trim()
        if (title.isEmpty()) return@withContext
        runCatching { dao.upsert(row.copy(title = title)) }
        Unit
    }

    suspend fun delete(songKey: String, quality: String) = withContext(Dispatchers.IO) {
        val row = runCatching { dao.find(songKey, quality) }.getOrNull()
        if (row != null) runCatching { File(pathOf(row.fileName)).delete() }
        runCatching { File(dir(), "${slug(songKey, quality)}.part").delete() }
        runCatching { dao.deleteOne(songKey, quality) }
        _tasks.value = _tasks.value - "$songKey@$quality"
        if (row != null) onStoredFilesChanged?.invoke(songKey)
        Unit
    }

    private val probeCache = ConcurrentHashMap<String, QualityReport>()

    /** 兜底探测的中间结果（只有三档、只有体积和格式）。 */
    private data class QualityProbe(
        val quality: String,
        val available: Boolean,
        val format: String = "",
        val kbps: Int = 0,
        val bytes: Long = 0L,
        val note: String? = null,
    )

    /** 已经探测过的结果，打开面板就能直接显示，不用重探一遍。 */
    fun cachedProbe(songKey: String): QualityReport? = probeCache[songKey]

    /**
     * 真实音质探测。
     *
     * 优先问服务端 `/api/quality/probe`：它按音源把候选档位全取一遍地址、再逐档 Range
     * 量体积，还能识别「只有 30 秒试听」和「上游降级」，比客户端自己探三档准得多。
     * 服务端不可用（没登录、断网、老服务端）时才退回本地三档估算。
     *
     * 探测只发 Range 请求，不会真的把歌下下来。
     */
    suspend fun probeQualities(song: Song): QualityReport = withContext(Dispatchers.IO) {
        val remote = qualityProbe?.let { runCatching { it(song) }.getOrNull() }
        val report = remote?.takeIf { it.tiers.isNotEmpty() } ?: localReport(song)
        probeCache[song.key] = report
        report
    }

    /** 服务端探测不可用时的兜底：三档、能拿到地址就算「有」，体积靠 Range 量。 */
    private suspend fun localReport(song: Song): QualityReport {
        val provider = urlProvider
        val tiers = QUALITIES.map { quality ->
            val probe = probeOne(song, quality, provider)
            QualityTier(
                quality = probe.quality,
                label = qualityLabel(quality),
                ext = probe.format.lowercase(),
                available = probe.available,
                playable = probe.available,
                trial = false,
                bitrate = probe.kbps * 1000,
                size = probe.bytes,
                native = null,
                note = probe.note,
            )
        }
        val best = tiers.filter { it.available }.maxByOrNull { rank(it.quality) }?.quality.orEmpty()
        return QualityReport(
            tiers = tiers,
            best = best,
            note = if (tiers.none { it.available }) "本地也没探到可用地址，可能是没登录或音源异常" else "本地估算（服务端探测没连上）",
        )
    }

    private suspend fun probeOne(
        song: Song,
        quality: String,
        provider: (suspend (Song, String) -> String?)?,
    ): QualityProbe {
        val url = runCatching {
            resolveStreamUrl(song, quality, provider ?: { _, _ -> null })
        }.getOrNull() ?: return QualityProbe(quality, false, note = "这个音源没有这一档")

        var length = 0L
        var mime: String? = null
        runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Range", "bytes=0-1")
                connectTimeout = 8000
                readTimeout = 8000
            }
            try {
                if (conn.responseCode in 200..299) {
                    mime = conn.contentType
                    length = conn.getHeaderField("Content-Range")
                        ?.substringAfterLast('/')
                        ?.toLongOrNull()
                        ?: -1L
                    if (length <= 0) length = conn.contentLengthLong
                }
            } finally {
                conn.disconnect()
            }
        }

        val seconds = song.durationMs / 1000.0
        val kbps = if (length > 0 && seconds > 1) {
            ((length * 8.0) / seconds / 1000.0).toInt()
        } else {
            0
        }
        return QualityProbe(
            quality = quality,
            available = true,
            format = formatOf(url, mime),
            kbps = kbps,
            bytes = maxOf(length, 0L),
        )
    }

    private fun formatOf(url: String, mime: String?): String {
        val ext = url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return when (ext) {
            "flac" -> "FLAC"
            "mp3" -> "MP3"
            "m4a", "mp4" -> "M4A"
            "aac" -> "AAC"
            "ogg", "opus" -> "OGG"
            else -> when {
                mime == null -> "未知"
                "flac" in mime -> "FLAC"
                "mpeg" in mime -> "MP3"
                "mp4" in mime || "aac" in mime -> "M4A"
                else -> mime.substringAfter('/').uppercase()
            }
        }
    }

    /** 启动清理：记录还在、文件没了（系统清理、用户手动删、存储迁移）→ 记录一并丢掉。 */
    suspend fun prune() = withContext(Dispatchers.IO) {
        runCatching {
            dao.all().forEach { row ->
                val file = File(pathOf(row.fileName))
                if (!file.exists() || file.length() <= 0) {
                    dao.deleteOne(row.songKey, row.quality)
                    runCatching { File(dir(), "${slug(row.songKey, row.quality)}.part").delete() }
                }
            }
        }
        Unit
    }

    suspend fun totalBytes(): Long = withContext(Dispatchers.IO) {
        // 按真实文件长度算：文件被系统清理/手动删掉后，DB 里的 bytes 会虚高
        runCatching {
            dao.all().sumOf { row ->
                File(pathOf(row.fileName)).takeIf { it.exists() }?.length() ?: 0L
            }
        }.getOrDefault(0L)
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        runCatching { dao.clear() }
        runCatching { dir().listFiles()?.forEach { it.delete() } }
        _tasks.value = emptyMap()
        onStoredFilesChanged?.invoke(null)
        Unit
    }

    companion object {
        /** 音质优先级，越大越好；已下载的曲目优先播最好的那一档。 */
        fun rank(quality: String): Int = when (quality) {
            "flac" -> 3
            "320" -> 2
            "128" -> 1
            else -> 0
        }

        fun qualityLabel(quality: String): String = when (quality) {
            "flac" -> "无损"
            "320" -> "320K"
            "128" -> "128K"
            "aac" -> "AAC"
            else -> quality
        }

        /** 下载可选的三档（auto 落什么文件不确定，故不进下载入口）。 */
        val QUALITIES = listOf("flac", "320", "128")

        const val USER_AGENT = "AMMusic/0.6.41 (Android)"

        /** 302 链最多跟几跳（QQ/网易直链一般 1–2 跳，留足余量但不无限跟）。 */
        private const val MAX_REDIRECTS = 6

        private const val KEY_LAST_FAIL = "last_fail"
        private const val KEY_LAST_SONG = "last_fail_song"
        private const val KEY_LAST_AT = "last_fail_at"
    }
}
