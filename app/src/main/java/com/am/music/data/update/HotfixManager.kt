package com.am.music.data.update

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.util.Log
import com.am.music.BuildConfig
import com.am.music.data.online.MusicApi
import com.tencent.tinker.lib.tinker.Tinker
import com.tencent.tinker.lib.tinker.TinkerInstaller
import com.tencent.tinker.loader.shareutil.ShareConstants
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 服务端 `patch.json` 里的一条补丁。
 *
 * 补丁只对**一个基线版本**有效（dex diff 是相对那份 APK 算的），所以 `baseCode`
 * 必须等于当前安装的 versionCode；`patchId` 单调递增，用来去重与记「已应用」。
 */
data class HotfixInfo(
    val baseCode: Int,
    val patchId: Int,
    val name: String,
    val url: String,
    val size: Long,
    val sha256: String,
    val notes: String,
)

/** 上一轮补丁在本次启动时得到的结论。 */
sealed interface HotfixStartupReport {
    data class Applied(val name: String) : HotfixStartupReport

    data class Failed(val patchId: Int) : HotfixStartupReport
}

/**
 * 热修复的全流程：查清单 → 下载 → 校验 → 交给 Tinker → 重启后核对结果。
 *
 * 校验是三层：清单限制在官方域名、整包 SHA-256（清单给了就比）、
 * APK 签名指纹必须等于官方证书。Tinker 自己应用补丁前还会再验一次签名，
 * 这里多验一遍是为了「有问题的包根本不交给它」。
 *
 * 补丁在 :patch 进程里落盘，**下次启动**才生效；[startupReport] 用
 * [Tinker] 实际加载的版本号核对，失败会记一次并允许重试（最多 3 次）。
 */
class HotfixManager(context: Context, private val baseUrl: String = MusicApi.BASE_URL) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("am_hotfix", Context.MODE_PRIVATE)

    companion object {
        private const val TAG = "Hotfix"
        private const val MAX_ATTEMPTS = 3
        private const val KEY_APPLIED_ID = "applied_id"
        private const val KEY_PENDING_ID = "pending_id"
        private const val KEY_PENDING_VERSION = "pending_version"
        private const val KEY_PENDING_NAME = "pending_name"
    }

    // ------------------------------------------------------------- 启动核对

    /**
     * 上次交出去的补丁这次真的加载了吗？
     *
     * Tinker 用补丁 APK 的 MD5 当版本号，成功加载后 [TinkerLoadResult.currentVersion]
     * 就等于那个 MD5；与 pending 记录对上才算成功，对不上就记一次失败并允许重试。
     */
    fun startupReport(): HotfixStartupReport? {
        val pendingId = prefs.getInt(KEY_PENDING_ID, 0)
        if (pendingId <= 0) return null
        val pendingVersion = prefs.getString(KEY_PENDING_VERSION, null).orEmpty()
        val pendingName = prefs.getString(KEY_PENDING_NAME, null).orEmpty()

        val result = runCatching {
            Tinker.with(appContext).tinkerLoadResultIfPresent
        }.getOrNull()
        // 只看 currentVersion 不够：加载失败时它也可能是补丁 MD5，必须 loadCode 也是 OK
        val loaded = result?.currentVersion
        val loadOk = result != null && result.loadCode == ShareConstants.ERROR_LOAD_OK

        prefs.edit()
            .remove(KEY_PENDING_ID)
            .remove(KEY_PENDING_VERSION)
            .remove(KEY_PENDING_NAME)
            .apply()

        return if (loadOk && loaded != null && loaded == pendingVersion && pendingVersion.isNotBlank()) {
            prefs.edit().putInt(KEY_APPLIED_ID, pendingId).apply()
            HotfixStartupReport.Applied(pendingName.ifBlank { "修复 #$pendingId" })
        } else {
            val attempts = prefs.getInt(attemptKey(pendingId), 0) + 1
            prefs.edit().putInt(attemptKey(pendingId), attempts).apply()
            Log.w(TAG, "patch $pendingId not loaded (loaded=$loaded, expected=$pendingVersion, attempt=$attempts)")
            HotfixStartupReport.Failed(pendingId)
        }
    }

    // ------------------------------------------------------------- 查 + 下载

    /** 拉清单；没有适用于当前版本的新补丁时返回 null。 */
    suspend fun check(): HotfixInfo? = withContext(Dispatchers.IO) {
        val base = baseUrl.trimEnd('/')
        if (base.isBlank()) return@withContext null
        val raw = fetch(base + "/patch.json?t=" + System.currentTimeMillis()) ?: return@withContext null
        val info = parseManifest(raw) ?: return@withContext null
        if (info.baseCode != BuildConfig.VERSION_CODE) return@withContext null
        if (info.patchId <= prefs.getInt(KEY_APPLIED_ID, 0)) return@withContext null
        if (prefs.getInt(attemptKey(info.patchId), 0) >= MAX_ATTEMPTS) return@withContext null
        info
    }

    /**
     * 下载、校验并把补丁交给 Tinker。成功只代表「已交给补丁服务」，
     * 是否真的生效要等下次启动由 [startupReport] 核对。
     */
    suspend fun downloadAndApply(info: HotfixInfo): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val dir = File(appContext.filesDir, "hotfix").apply { mkdirs() }
            val target = File(dir, "patch-${info.patchId}.apk")
            if (!isUsable(target, info)) {
                download(info, target)
            }
            verify(target, info)?.let { problem ->
                target.delete()
                return@withContext Result.failure(IllegalStateException(problem))
            }
            // 只留这一份，旧补丁文件没有价值还占空间
            dir.listFiles()?.filter { it != target }?.forEach { it.delete() }

            val patchMd5 = md5Of(target)
            withContext(Dispatchers.Main.immediate) {
                TinkerInstaller.onReceiveUpgradePatch(appContext, target.absolutePath)
            }
            prefs.edit()
                .putInt(KEY_PENDING_ID, info.patchId)
                .putString(KEY_PENDING_VERSION, patchMd5)
                .putString(KEY_PENDING_NAME, info.name)
                .apply()
            Log.i(TAG, "patch ${info.patchId} handed off (md5=$patchMd5)")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.w(TAG, "patch ${info.patchId} failed", e)
            Result.failure(e)
        }
    }

    // ------------------------------------------------------------- 重启

    /**
     * 重启 App 让补丁生效。
     *
     * 先约一个 250ms 后的闹钟拉起自己，再杀进程：直接杀会连现场都断掉，
     * 闹钟保证用户松开手指时 App 已经在回来了。
     */
    fun restartApp() {
        val intent = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            appContext,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
        )
        val alarm = appContext.getSystemService(AlarmManager::class.java)
        if (alarm != null) {
            val triggerAt = System.currentTimeMillis() + 250
            // 不精确的 set 在 Android 12+ 会被系统攒批，可能几十秒后才拉起，界面看起来就是「重启后没回来」
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarm.canScheduleExactAlarms()
            val scheduled = runCatching {
                if (exact) {
                    alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
                } else {
                    alarm.set(AlarmManager.RTC_WAKEUP, triggerAt, pending)
                }
            }
            if (scheduled.isFailure) alarm.set(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
        Process.killProcess(Process.myPid())
    }

    // ------------------------------------------------------------- 清单

    private fun parseManifest(raw: String): HotfixInfo? = runCatching {
        val patch = JSONObject(raw).optJSONObject("patch") ?: return@runCatching null
        val base = patch.optInt("base", 0)
        val id = patch.optInt("id", 0)
        if (base <= 0 || id <= 0) return@runCatching null
        val url = patch.optString("url").trim()
        if (!hostAllowed(url)) return@runCatching null
        HotfixInfo(
            baseCode = base,
            patchId = id,
            name = patch.optString("name").trim().ifEmpty { "修复 #$id" },
            url = url,
            size = patch.optLong("size"),
            sha256 = patch.optString("sha256").trim(),
            notes = patch.optString("notes").trim(),
        )
    }.getOrNull()

    /** 清单里的地址只认自家域名：清单被改也不能把用户引去第三方。 */
    private fun hostAllowed(url: String): Boolean {
        if (url.isBlank()) return false
        val scheme = baseUrl.substringBefore("://", "https") + "://"
        val origin = scheme + baseUrl.substringAfter("://", "").substringBefore('/')
        return url == origin || url.startsWith("$origin/")
    }

    private fun fetch(url: String): String? {
        val connection = (URL(url).openConnection() as HttpURLConnection)
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "Nova/" + BuildConfig.VERSION_NAME + " (Android)")
            connection.setRequestProperty("Cache-Control", "no-store")
            if (connection.responseCode !in 200..299) null
            else connection.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    // ------------------------------------------------------------- 下载与校验

    private fun isUsable(file: File, info: HotfixInfo): Boolean {
        if (!file.exists()) return false
        if (info.size > 0 && file.length() != info.size) return false
        if (info.sha256.isNotBlank() && !sha256Of(file).equals(info.sha256, ignoreCase = true)) return false
        return true
    }

    private fun download(info: HotfixInfo, target: File) {
        val part = File(target.parentFile, target.name + ".part")
        part.delete()
        val connection = (URL(info.url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Cache-Control", "no-store")
        }
        try {
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("补丁源返回 ${connection.responseCode}")
            }
            connection.inputStream.use { input ->
                part.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            }
            if (info.size > 0 && part.length() != info.size) {
                throw IllegalStateException("补丁大小不对（${part.length()}/${info.size} 字节）")
            }
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
        } finally {
            connection.disconnect()
            if (part.exists()) part.delete()
        }
    }

    /** 返回 null = 通过；否则是给人看的原因。 */
    private fun verify(file: File, info: HotfixInfo): String? {
        if (info.sha256.isNotBlank() && !sha256Of(file).equals(info.sha256, ignoreCase = true)) {
            return "补丁校验值不对"
        }
        val apk = ApkVerifier.inspect(appContext, file) ?: return "补丁不是可识别的 APK"
        if (apk.packageName != appContext.packageName) return "补丁包名对不上（${apk.packageName}）"
        if (apk.versionCode != info.baseCode.toLong()) {
            return "补丁基线与当前版本不一致（${apk.versionCode} ≠ ${info.baseCode}）"
        }
        if (apk.signerSha256 == null) return "补丁没有签名"
        if (!apk.signerSha256.equals(BuildConfig.UPDATE_SIGN_SHA256, ignoreCase = true)) {
            return "补丁签名不是官方那份，已拦下"
        }
        return null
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

    /** Tinker 用补丁 APK 的 MD5 当版本号，重启后就用它核对。 */
    private fun md5Of(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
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

    private fun attemptKey(patchId: Int) = "attempt_$patchId"
}
