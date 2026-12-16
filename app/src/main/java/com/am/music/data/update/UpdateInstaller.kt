package com.am.music.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.am.music.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * 应用内更新：**自己下载 APK，再交给系统安装器**，全程不出 App、不跳浏览器。
 *
 * 下载地址只有一种形态：官方更新清单里的直链（自家服务器，必要时由服务器 302 到 CDN）。
 *
 * 下完不直接装，先验三件事：包名、版本比当前大、**签名指纹等于官方那份**。
 * 前两条防下错包，第三条防投毒——更新链路是唯一能把任意代码落到用户机器上的入口，
 * 光靠 HTTPS 不够。
 */
object UpdateInstaller {

    private const val DIR = "update"
    private const val FILE = "AMMusic-update.apk"
    /** 记下「缓存里这份包是哪个版本下好的」，换版本要重下，同版本不必重下。 */
    private const val MARKER = "ready.code"
    private const val PREFS = "am_update"
    private const val UA = "AMMusic/0.6.61 (Android)"
    private const val MIN_APK_BYTES = 1_000_000L

    sealed interface Download {
        data class Done(val file: File) : Download

        /**
         * [retryable] = true 表示换个地址或再试一次有可能成功（断流、字节数不对、校验不过）；
         * 签名不对、包名不对这种就没必要重试了。
         */
        data class Failed(val message: String, val retryable: Boolean = false) : Download
    }

    sealed interface Install {
        /** 已拉起系统安装器。 */
        data object Launched : Install

        /** 系统里没开「允许安装未知应用」。 */
        data object NeedPermission : Install

        data class Failed(val message: String) : Install
    }

    /** 每个地址最多试这么多次；断流是最常见的失败，重来一遍往往就过了。 */
    private const val ATTEMPTS_PER_SOURCE = 2

    /**
     * 下载并写出进度；[onProgress] 的 percent 在长度未知时为 -1。
     *
     * 只有官方直链，失败就再试一次；断流是最常见的失败，重来一遍往往就过了。
     */
    suspend fun download(
        context: Context,
        info: UpdateInfo,
        onProgress: (percent: Int, downloaded: Long, total: Long) -> Unit,
    ): Download = withContext(Dispatchers.IO) {
        // 上一轮已经下好、还完整的那份直接复用：用户去系统安装器里转了一圈再回来，
        // 不该看到进度条从 0 重新爬一遍（那份文件本来就在 cacheDir 里躺着）
        cachedReady(context, info)?.let { ready ->
            val size = ready.length()
            onProgress(100, size, size)
            return@withContext Download.Done(ready)
        }
        val dir = File(context.cacheDir, DIR).apply { if (!exists()) mkdirs() }
        val target = File(dir, FILE)

        val urls = listOfNotNull(info.url.takeIf { it.isNotBlank() })
        if (urls.isEmpty()) return@withContext Download.Failed("更新地址是空的，稍后再试")

        var lastMessage = ""
        var lastRetryable = false
        for (url in urls) {
            var attempt = 0
            while (attempt < ATTEMPTS_PER_SOURCE) {
                attempt++
                runCatching { if (target.exists()) target.delete() }
                when (val result = downloadOnce(context, info, url, target, onProgress)) {
                    is Download.Done -> {
                        // 记一笔「这份包是这一版的」，返回前台时就能直接复用
                        runCatching { File(dir, MARKER).writeText(info.latestCode.toString()) }
                        return@withContext result
                    }
                    is Download.Failed -> {
                        lastMessage = result.message
                        lastRetryable = result.retryable
                        // 用户关掉弹窗：协程已经取消，别再重试
                        if (result.message == "已取消下载") return@withContext result
                        // 签名 / 包名 / 版本不对：再试也没意义
                        if (!result.retryable) return@withContext result
                    }
                }
            }
        }
        runCatching { if (target.exists()) target.delete() }
        runCatching { File(dir, MARKER).delete() }
        Download.Failed(
            lastMessage.ifBlank { "下载失败，检查网络后再试" },
            retryable = lastRetryable,
        )
    }

    /**
     * 缓存里有没有「这一版」已经下好、且仍然完整的包。
     *
     * 三个条件全过才算数：标记版本对得上、大小/校验值对得上、包本身能被 verify 认下来。
     * 版本已经升上去之后 verify 会失败，旧的包顺手删掉，不占用户的缓存空间。
     */
    fun cachedReady(context: Context, info: UpdateInfo): File? {
        val dir = File(context.cacheDir, DIR)
        val apk = File(dir, FILE)
        if (!apk.exists()) return null
        val marked = runCatching { File(dir, MARKER).readText().trim().toInt() }.getOrNull()
        if (marked != info.latestCode) {
            runCatching { apk.delete() }
            runCatching { File(dir, MARKER).delete() }
            return null
        }
        if (info.assetSize > 0 && apk.length() != info.assetSize) return null
        if (info.sha256.isNotBlank() && !sha256Of(apk).equals(info.sha256, ignoreCase = true)) return null
        if (verify(context, apk, info) != null) return null
        return apk
    }

    /** 已经把这版交给系统安装器了吗：再回前台时不该又自动弹一次安装。 */
    fun wasHandedOff(context: Context, code: Int): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean("handed_off_$code", false)

    fun markHandedOff(context: Context, code: Int) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean("handed_off_$code", true).apply()
    }

    private suspend fun downloadOnce(
        context: Context,
        info: UpdateInfo,
        url: String,
        target: File,
        onProgress: (percent: Int, downloaded: Long, total: Long) -> Unit,
    ): Download {
        var connection: HttpURLConnection? = null
        return try {
            connection = direct(url)
            if (connection.responseCode !in 200..299) {
                return Download.Failed("更新源返回 ${connection.responseCode}，稍后再试", retryable = true)
            }
            var total = connection.contentLengthLong
            if (total <= 0) total = info.assetSize
            var received = 0L
            var lastPercent = -2
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        received += read
                        val percent = if (total > 0) ((received * 100) / total).toInt() else -1
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent, received, total)
                        }
                    }
                }
            }
            if (total > 0 && received != total) {
                runCatching { target.delete() }
                return Download.Failed("下载不完整（${received}/${total} 字节）", retryable = true)
            }
            if (info.assetSize > 0 && target.length() != info.assetSize) {
                runCatching { target.delete() }
                return Download.Failed(
                    "安装包大小不对（${target.length()}/${info.assetSize} 字节）",
                    retryable = true,
                )
            }
            if (target.length() < MIN_APK_BYTES) {
                runCatching { target.delete() }
                return Download.Failed("下载到的不是完整安装包", retryable = true)
            }
            // 官方给了整包校验值就按它比一遍：这一步能兜住「长度对、内容坏」的破包
            if (info.sha256.isNotBlank() && !sha256Of(target).equals(info.sha256, ignoreCase = true)) {
                runCatching { target.delete() }
                return Download.Failed("安装包校验没通过，正在重试", retryable = true)
            }
            val problem = verify(context, target, info)
            if (problem != null) {
                runCatching { target.delete() }
                return Download.Failed(problem)
            }
            Download.Done(target)
        } catch (e: Exception) {
            runCatching { target.delete() }
            // 协程被取消时异常就是 CancellationException，这里统一给一句人话
            val alive = currentCoroutineContext().isActive
            val message = if (!alive) {
                "已取消下载"
            } else {
                e.message?.takeIf { it.isNotBlank() } ?: "下载失败，检查网络后再试"
            }
            Download.Failed(message, retryable = alive)
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun direct(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "application/vnd.android.package-archive,*/*")
            setRequestProperty("Cache-Control", "no-store")
        }

    /**
     * 落装前的最后一道闸：包名、版本、签名指纹三项全对才返回 null。
     * 任何一项不对都把文件删掉，宁可不更新，也不让来路不明的包进安装器。
     */
    private fun verify(context: Context, file: File, info: UpdateInfo): String? {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags)
            ?: return "下载到的不是可安装的包"
        if (archive.packageName != context.packageName) {
            return "包名对不上（${archive.packageName}）"
        }
        // longVersionCode 是 Android 9 才有的字段，8.0/8.1 上走旧的 versionCode，别让老机器在装更新前崩掉
        val archiveCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archive.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            archive.versionCode.toLong()
        }
        if (archiveCode <= BuildConfig.VERSION_CODE.toLong()) {
            return "下载到的不是更新版本（$archiveCode）"
        }
        val certs: List<ByteArray> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archive.signingInfo?.apkContentsSigners?.map { it.toByteArray() } ?: emptyList()
        } else {
            @Suppress("DEPRECATION")
            archive.signatures?.map { it.toByteArray() } ?: emptyList()
        }
        if (certs.isEmpty()) return "安装包没有签名"
        val digest = MessageDigest.getInstance("SHA-256").digest(certs[0])
        val hex = digest.joinToString("") { "%02x".format(it) }
        if (!hex.equals(BuildConfig.UPDATE_SIGN_SHA256, ignoreCase = true)) {
            return "签名不是官方那份，已拦下"
        }
        return null
    }

    /** 拉起系统安装器；没授权时返回 [Install.NeedPermission]，不抛异常。 */
    fun install(context: Context, file: File): Install {
        if (!file.exists() || file.length() < MIN_APK_BYTES) {
            return Install.Failed("安装包不在了，请重新下载")
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            return Install.NeedPermission
        }
        return try {
            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            Install.Launched
        } catch (e: Exception) {
            Install.Failed("打不开系统安装器：${e.message ?: "未知原因"}")
        }
    }

    /** 跳到「允许安装未知应用」开关页。 */
    fun openInstallPermission(context: Context) {
        runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + context.packageName),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /** 兜底：系统安装器实在打不开时，才让用户去浏览器用官方直链下。 */
    fun openInBrowser(context: Context, info: UpdateInfo) {
        val link = info.url
        if (link.isBlank()) return
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(link))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
