package com.am.music.ui.player.lyricmv

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * 原版 Folia visualizer-web 的分包下载与本地缓存管理器。
 *
 * - 分包清单来自云端 `https://music.xiaorou.top/visualizer-web/nova/manifest.json`；
 * - 基础运行时（index.html / coomi-bridge / 共享 chunk）与每个模式分包分别校验 SHA-256 后
 *   解压到 `filesDir/lyric-mv-web/`，WebView 虚拟域 `/visualizer-web/{path}` 从该目录读取；
 * - 没有打进 APK 的任何页面或脚本；卸载模式时按文件引用计数清理，避免误删共享 chunk。
 */
internal class LyricMvPackManager(context: Context) {
    private val appContext = context.applicationContext
    private val rootDir = File(appContext.filesDir, "lyric-mv-web")
    private val coverDir = File(appContext.filesDir, "lyric-mv")
    private val previewDir = File(appContext.filesDir, "lyric-mv-previews")
    private val prefs = appContext.getSharedPreferences(MV_WEB_PREFS, Context.MODE_PRIVATE)
    private val lock = Any()

    data class ManifestLoad(
        val manifest: MvManifest,
        val raw: String,
        val fromCache: Boolean,
    )

    fun loadManifest(forceRefresh: Boolean = false): ManifestLoad? {
        val cached = prefs.getString(KEY_MANIFEST, null)
        val cachedAt = prefs.getLong(KEY_MANIFEST_AT, 0L)
        if (!forceRefresh && cached != null) {
            val fresh = cachedAt > 0L && System.currentTimeMillis() - cachedAt < MANIFEST_TTL_MS
            if (fresh) {
                parseMvManifest(cached)?.let { return ManifestLoad(it, cached, fromCache = false) }
            }
        }
        val fetched = runCatching { fetchManifestRaw() }.getOrNull()
        if (fetched != null) {
            val manifest = parseMvManifest(fetched)
            if (manifest != null) {
                prefs.edit()
                    .putString(KEY_MANIFEST, fetched)
                    .putLong(KEY_MANIFEST_AT, System.currentTimeMillis())
                    .apply()
                return ManifestLoad(manifest, fetched, fromCache = false)
            }
        }
        if (cached == null) return null
        val manifest = parseMvManifest(cached) ?: return null
        return ManifestLoad(manifest, cached, fromCache = true)
    }

    fun syncRevision(manifest: MvManifest) {
        synchronized(lock) {
            if (prefs.getString(KEY_REVISION, null) != manifest.revision) {
                rootDir.deleteRecursively()
                previewDir.deleteRecursively()
                prefs.edit()
                    .putString(KEY_REVISION, manifest.revision)
                    .remove(KEY_INSTALLED)
                    .commit()
            }
        }
    }

    fun installedState(manifest: MvManifest): Map<String, String> = synchronized(lock) {
        val saved = readInstalledRaw()
        val valid = LinkedHashMap<String, String>()
        if (saved["base"] == manifest.base.sha256 && filesPresent(manifest.base)) {
            valid["base"] = manifest.base.sha256
            for (mode in manifest.modes) {
                if (saved[mode.id] == mode.pack.sha256 && filesPresent(mode.pack)) {
                    valid[mode.id] = mode.pack.sha256
                }
            }
        }
        val changed = saved != valid
        if (changed) writeInstalledRaw(valid)
        valid
    }

    fun ensureBase(manifest: MvManifest, onProgress: (Float) -> Unit) {
        synchronized(lock) {
            val installed = readInstalledRaw()
            if (installed["base"] == manifest.base.sha256 && filesPresent(manifest.base)) {
                onProgress(1f)
                return
            }
            downloadAndInstall(manifest.base, onProgress)
            val next = readInstalledRaw()
            next["base"] = manifest.base.sha256
            writeInstalledRaw(next)
        }
    }

    fun ensureMode(manifest: MvManifest, mode: MvModeSpec, onProgress: (Float) -> Unit) {
        synchronized(lock) {
            val installed = readInstalledRaw()
            if (installed["base"] != manifest.base.sha256 || !filesPresent(manifest.base)) {
                throw IOException("基础运行时尚未安装")
            }
            if (installed[mode.id] == mode.pack.sha256 && filesPresent(mode.pack)) {
                onProgress(1f)
                return
            }
            downloadAndInstall(mode.pack, onProgress)
            val next = readInstalledRaw()
            next[mode.id] = mode.pack.sha256
            writeInstalledRaw(next)
        }
    }

    fun removeMode(manifest: MvManifest, modeId: String) {
        synchronized(lock) {
            val mode = manifest.mode(modeId) ?: return
            val installed = readInstalledRaw()
            if (installed[modeId] != mode.pack.sha256) return
            val keep = HashSet<String>()
            keep.addAll(manifest.base.files)
            for (other in manifest.modes) {
                if (other.id == modeId) continue
                if (installed[other.id] == other.pack.sha256) keep.addAll(other.pack.files)
            }
            for (rel in mode.pack.files) {
                if (rel in keep) continue
                val target = safeResolve(rel) ?: continue
                if (target.isFile) {
                    target.delete()
                    pruneEmptyParents(target.parentFile)
                }
            }
            installed.remove(modeId)
            writeInstalledRaw(installed)
        }
    }

    fun clearAll() {
        synchronized(lock) {
            rootDir.deleteRecursively()
            previewDir.deleteRecursively()
            prefs.edit().remove(KEY_INSTALLED).commit()
        }
    }

    fun resolveFile(rel: String): File? {
        val target = safeResolve(rel) ?: return null
        return target.takeIf { it.isFile }
    }

    /** 把当前歌曲封面写到本地私有目录，返回虚拟域地址供 Folia 配置的 coverUrl 使用。 */
    fun cacheCover(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        val ext = when (sniffImageMime(bytes)) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "jpg"
        }
        return synchronized(lock) {
            runCatching {
                coverDir.mkdirs()
                val target = File(coverDir, "cover.$ext")
                val part = File(coverDir, "cover.$ext.part")
                FileOutputStream(part).use { it.write(bytes) }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                "https://$LYRIC_MV_HOST${LYRIC_MV_ASSET_PREFIX}__nova_cover__.$ext?v=${System.currentTimeMillis()}"
            }.getOrNull()
        }
    }

    fun resolveCover(rel: String): File? {
        if (!rel.startsWith("__nova_cover__.")) return null
        val ext = rel.removePrefix("__nova_cover__.").substringBefore('?')
        if (ext !in setOf("jpg", "png", "webp", "gif")) return null
        return File(coverDir, "cover.$ext").takeIf { it.isFile }
    }

    /**
     * 效果库预览图持久缓存：首次拉取后落到 filesDir，之后每次进入歌词 MV 直接读本地文件，
     * 不再依赖 Coil 的临时缓存或重新走网络（也不会因为交互动画出现“重新加载”的闪烁）。
     */
    fun previewFile(modeId: String): File =
        File(previewDir, mvPreviewFileName(modeId))

    fun existingPreviewPaths(manifest: MvManifest): Map<String, String> = synchronized(lock) {
        val out = LinkedHashMap<String, String>()
        for (mode in manifest.modes) {
            val file = previewFile(mode.id)
            if (file.isFile && file.length() > 0L) out[mode.id] = file.absolutePath
        }
        out
    }

    fun ensurePreview(mode: MvModeSpec): File? {
        if (mode.previewUrl.isBlank()) return null
        val target = previewFile(mode.id)
        synchronized(lock) {
            if (target.isFile && target.length() > 0L) return target
            val data = runCatching { httpGetBytes(mode.previewUrl, MAX_PREVIEW_BYTES) }.getOrNull()
                ?: return null
            if (data.isEmpty()) return null
            return runCatching {
                previewDir.mkdirs()
                val part = File(previewDir, target.name + ".part")
                FileOutputStream(part).use { it.write(data) }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    target.writeBytes(data)
                    part.delete()
                }
                target.takeIf { it.isFile && it.length() > 0L }
            }.getOrNull()
        }
    }

    /**
     * 兜底：页面运行过程中若请求了分包清单未覆盖的懒加载资源（例如后续交互才加载的贴图），
     * 从云端同路径拉取并写入缓存，保证原版效果不被 404 打断。正常加载不会走到这里。
     */
    fun fetchMissing(rel: String): File? {
        if (!isSafeMvRelPath(rel) || rel.startsWith("nova/") || rel.startsWith("__nova_cover__")) return null
        synchronized(lock) {
            resolveFile(rel)?.let { return it }
            val data = runCatching { httpGetBytes(LYRIC_MV_WEB_BASE_URL + rel, MAX_FALLBACK_BYTES) }.getOrNull()
                ?: return null
            val target = safeResolve(rel) ?: return null
            return runCatching {
                target.parentFile?.mkdirs()
                val part = File(target.parentFile, target.name + ".part")
                FileOutputStream(part).use { it.write(data) }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    FileOutputStream(target).use { it.write(data) }
                    part.delete()
                }
                target.takeIf { it.isFile }
            }.getOrNull()
        }
    }

    private fun downloadAndInstall(pack: MvPackRef, onProgress: (Float) -> Unit) {
        val tmpZip = File(appContext.cacheDir, "mv-${pack.id}-${System.nanoTime()}.zip")
        try {
            downloadVerified(pack, tmpZip, onProgress)
            extractVerified(tmpZip, pack)
            onProgress(1f)
        } finally {
            runCatching { tmpZip.delete() }
        }
    }

    private fun downloadVerified(pack: MvPackRef, target: File, onProgress: (Float) -> Unit) {
        val conn = openConnection(pack.url, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
        try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw IOException("下载失败：HTTP $code")
            }
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: pack.size
            var received = 0L
            var lastPct = -1
            val digest = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        received += n
                        if (received > MAX_PACK_BYTES) throw IOException("分包体积异常")
                        val pct = ((received * 100L) / total.coerceAtLeast(1L)).toInt().coerceIn(0, 99)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct / 100f)
                        }
                    }
                    output.fd.sync()
                }
            }
            val actualSha = digest.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
            if (received != pack.size || actualSha != pack.sha256) {
                throw IOException("分包校验失败")
            }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun extractVerified(zipFile: File, pack: MvPackRef) {
        val allowed = pack.files.toHashSet()
        val extracted = HashSet<String>()
        var totalBytes = 0L
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name
                if (!isSafeMvRelPath(name) || name !in allowed) {
                    throw IOException("分包包含未知文件")
                }
                if (extracted.contains(name)) throw IOException("分包包含重复文件")
                val target = safeResolve(name) ?: throw IOException("分包路径非法")
                target.parentFile?.mkdirs()
                val part = File(target.parentFile, target.name + ".part")
                var entryBytes = 0L
                FileOutputStream(part).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val n = zip.read(buffer)
                        if (n < 0) break
                        entryBytes += n
                        totalBytes += n
                        if (entryBytes > MAX_SINGLE_FILE_BYTES || totalBytes > MAX_EXTRACTED_BYTES) {
                            throw IOException("分包解压体积异常")
                        }
                        output.write(buffer, 0, n)
                    }
                }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                extracted += name
            }
        }
        if (extracted.size != allowed.size || !allowed.all { extracted.contains(it) }) {
            throw IOException("分包文件不完整")
        }
    }

    private fun filesPresent(pack: MvPackRef): Boolean {
        for (rel in pack.files) {
            val file = safeResolve(rel) ?: return false
            if (!file.isFile || file.length() <= 0L) return false
        }
        return true
    }

    private fun safeResolve(rel: String): File? {
        if (!isSafeMvRelPath(rel)) return null
        return runCatching {
            if (!rootDir.exists()) rootDir.mkdirs()
            val rootPath = rootDir.canonicalFile
            val target = File(rootPath, rel).canonicalFile
            val rootPrefix = rootPath.path + File.separator
            if (target.path != rootPath.path && !target.path.startsWith(rootPrefix)) null else target
        }.getOrNull()
    }

    private fun pruneEmptyParents(start: File?) {
        var dir = start
        val rootPath = runCatching { rootDir.canonicalPath }.getOrNull() ?: return
        while (dir != null && runCatching { dir.canonicalPath }.getOrNull() != rootPath) {
            val children = dir.listFiles()
            if (children != null && children.isEmpty()) {
                val parent = dir.parentFile
                dir.delete()
                dir = parent
            } else {
                break
            }
        }
    }

    private fun fetchManifestRaw(): String {
        val bytes = httpGetBytes(LYRIC_MV_MANIFEST_URL, MAX_MANIFEST_BYTES, CONNECT_TIMEOUT_SHORT_MS, READ_TIMEOUT_SHORT_MS)
        return bytes.toString(Charsets.UTF_8)
    }

    private fun httpGetBytes(
        url: String,
        maxBytes: Int,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_SHORT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_SHORT_MS,
    ): ByteArray {
        val conn = openConnection(url, connectTimeoutMs, readTimeoutMs)
        try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            conn.inputStream.use { input -> return readLimited(input, maxBytes) }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun readLimited(input: InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > maxBytes) throw IOException("响应过大")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun openConnection(url: String, connectTimeoutMs: Int, readTimeoutMs: Int): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.instanceFollowRedirects = true
        conn.useCaches = false
        conn.setRequestProperty("Accept", "*/*")
        conn.setRequestProperty("User-Agent", WEB_USER_AGENT)
        return conn
    }

    private fun readInstalledRaw(): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        val raw = prefs.getString(KEY_INSTALLED, null) ?: return out
        val obj = runCatching { org.json.JSONObject(raw) }.getOrNull() ?: return out
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.optString(key)
            if (key.isNotBlank() && value.isNotBlank()) out[key] = value
        }
        return out
    }

    private fun writeInstalledRaw(map: Map<String, String>) {
        val obj = org.json.JSONObject()
        for ((k, v) in map) obj.put(k, v)
        prefs.edit().putString(KEY_INSTALLED, obj.toString()).commit()
    }

    companion object {
        private const val KEY_MANIFEST = "manifest_json"
        private const val KEY_MANIFEST_AT = "manifest_fetched_at"
        private const val KEY_REVISION = "revision"
        private const val KEY_INSTALLED = "installed_json"
        /** 清单缓存 24 小时：期间进入歌词 MV 直接用本地清单与已下载分包，不再每次联网检查。 */
        private const val MANIFEST_TTL_MS = 24L * 60L * 60L * 1000L
        private const val MAX_PACK_BYTES = 40L * 1024 * 1024
        private const val MAX_FALLBACK_BYTES = 24 * 1024 * 1024
        private const val MAX_PREVIEW_BYTES = 4 * 1024 * 1024
        private const val MAX_SINGLE_FILE_BYTES = 48L * 1024 * 1024
        private const val MAX_EXTRACTED_BYTES = 160L * 1024 * 1024
        private const val MAX_MANIFEST_BYTES = 1024 * 1024
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val CONNECT_TIMEOUT_SHORT_MS = 6_000
        private const val READ_TIMEOUT_SHORT_MS = 10_000
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36 Nova/0.8.50"

        /** 歌词 MV 资源占用：运行时 / 效果分包 + 封面 + 预览图。 */
        fun resourceBytes(context: Context): Long {
            val app = context.applicationContext
            return listOf("lyric-mv-web", "lyric-mv", "lyric-mv-previews")
                .sumOf { dirSize(File(app.filesDir, it)) }
        }

        /** 设置页「资源缓存 → 清理」：删掉已下载的运行时、效果分包、封面和预览图，保留清单。 */
        fun clearResourceCache(context: Context) {
            val app = context.applicationContext
            for (name in listOf("lyric-mv-web", "lyric-mv", "lyric-mv-previews")) {
                runCatching { File(app.filesDir, name).deleteRecursively() }
            }
            app.getSharedPreferences(MV_WEB_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_INSTALLED)
                .commit()
        }

        private fun dirSize(dir: File): Long {
            if (!dir.exists()) return 0L
            var total = 0L
            dir.walkTopDown().forEach { file ->
                if (file.isFile) total += file.length()
            }
            return total
        }
    }
}