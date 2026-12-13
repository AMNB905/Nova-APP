package com.am.music.data.update

import android.content.Context
import com.am.music.data.online.MusicApi
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 一次远端版本检查的结果。
 *
 * 只保留自家更新源：`{部署根}/update.json`，安装包同样放在自家服务器
 * （`/dl/…apk`）。国内直连、不经过第三方跳转，也不会被大文件链路掐断。
 *
 * 判断规则：
 * - `currentCode < force.belowCode` → **强制更新**（弹窗不可关闭）；
 * - `currentCode < latest.code`     → **普通更新**（可以「稍后」，24 小时内不再打扰）；
 * - 其余                             → 不提示。
 */
data class UpdateInfo(
    val latestCode: Int,
    val latestName: String,
    val url: String,
    val notes: String,
    val forceBelowCode: Int,
    val forceMessage: String,
    /** 资产字节数（服务端给的），用来在 content-length 缺失时算进度。 */
    val assetSize: Long = 0L,
    val assetName: String = "",
    /** 官方给的整包 SHA-256；非空就按它校验，下完对不上算失败重下。 */
    val sha256: String = "",
)

enum class UpdateVerdict { NONE, SOFT, FORCE }

class UpdateChecker(
    context: Context,
    private val baseUrl: String = MusicApi.BASE_URL,
) {

    private val prefs = context.applicationContext
        .getSharedPreferences("am_update", Context.MODE_PRIVATE)

    /** 最近一次检查失败的原因（连不上 / 结构不认识），给设置页一句人话。 */
    @Volatile
    var lastFailure: String? = null
        private set

    /**
     * 拉取官方版本信息；失败返回 null，绝不影响启动。
     *
     * `forceRefresh = true` 给「设置里手动点检查更新」用：人已经主动问了，就不能把
     * 旧答案再喂回去——否则刚发完版，用户点检查更新反而被告知「已是最新」。
     */
    suspend fun load(forceRefresh: Boolean = false): UpdateInfo? = withContext(Dispatchers.IO) {
        ownManifest()
    }

    fun verdict(info: UpdateInfo, currentCode: Int): UpdateVerdict = when {
        currentCode < info.forceBelowCode -> UpdateVerdict.FORCE
        currentCode < info.latestCode && !isSnoozed(info.latestCode) -> UpdateVerdict.SOFT
        else -> UpdateVerdict.NONE
    }

    /** 「稍后」= 这一版 24 小时内不再软提示；强制版不受影响。 */
    fun snooze(info: UpdateInfo) {
        prefs.edit()
            .putInt(KEY_SNOOZE_CODE, info.latestCode)
            .putLong(KEY_SNOOZE_UNTIL, System.currentTimeMillis() + SNOOZE_MS)
            .apply()
    }

    private fun isSnoozed(code: Int): Boolean {
        if (prefs.getInt(KEY_SNOOZE_CODE, 0) != code) return false
        return System.currentTimeMillis() < prefs.getLong(KEY_SNOOZE_UNTIL, 0L)
    }

    // ------------------------------------------------------- 官方更新源

    /**
     * 官方部署根下的 `update.json`，安装包同样放在自家服务器上。
     *
     * 这里的 url 只接受自家域名：清单万一被改，也不能把用户导去第三方。
     */
    private fun ownManifest(): UpdateInfo? {
        val base = baseUrl.trimEnd('/')
        if (base.isBlank()) return null
        val raw = fetchJson(base + "/update.json?t=" + System.currentTimeMillis())
            ?: return null
        val parsed = parseManifest(raw)
        if (parsed == null) {
            lastFailure = "官方更新数据格式不认识"
            return null
        }
        return parsed
    }

    private fun parseManifest(raw: String): UpdateInfo? {
        return runCatching {
            val root = JSONObject(raw)
            val latest = root.optJSONObject("latest") ?: return@runCatching null
            val force = root.optJSONObject("force")
            val code = latest.optInt("code", 0)
            if (code <= 0) return@runCatching null
            val url = latest.optString("url").trim()
            if (!hostAllowed(url)) return@runCatching null
            UpdateInfo(
                latestCode = code,
                latestName = latest.optString("name").trim().ifEmpty { "新版本" },
                url = url,
                notes = latest.optString("notes").trim(),
                forceBelowCode = (force?.optInt("belowCode", 0) ?: 0),
                forceMessage = force?.optString("message").orEmpty().trim(),
                assetSize = latest.optLong("size"),
                assetName = latest.optString("asset").trim(),
                sha256 = latest.optString("sha256").trim(),
            )
        }.getOrNull()
    }

    private fun hostAllowed(url: String): Boolean {
        if (url.isBlank()) return false
        val origin = origin()
        return url == origin || url.startsWith("$origin/")
    }

    private fun origin(): String {
        val scheme = baseUrl.substringBefore("://", "https") + "://"
        return scheme + baseUrl.substringAfter("://", "").substringBefore('/')
    }

    private fun fetchJson(url: String): String? {
        val connection = (URL(url).openConnection() as HttpURLConnection)
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Cache-Control", "no-store")
            val code = connection.responseCode
            if (code !in 200..299) {
                lastFailure = "更新服务返回 $code"
                null
            } else {
                connection.inputStream.bufferedReader().use { it.readText() }
            }
        } catch (e: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val KEY_SNOOZE_CODE = "snooze_code"
        const val KEY_SNOOZE_UNTIL = "snooze_until"
        const val SNOOZE_MS = 24L * 60 * 60 * 1000
        val USER_AGENT get() = "Nova/" + com.am.music.BuildConfig.VERSION_NAME + " (Android)"
    }
}
