package com.am.music.data.account

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

/**
 * 好友列表本地快照：上次成功拉到的好友存 SharedPreferences，
 * 进页面先铺快照（秒开），网络回来再覆盖；拉取失败也不至于白屏。
 * 存的是精简 JSON（复用 UserSummary 的 parse/emit），好友列表就几十行，体积可忽略。
 */
class FriendsCache(context: Context) {

    private val prefs = context.getSharedPreferences("friends_snapshot", Context.MODE_PRIVATE)

    fun load(): List<UserSummary> = runCatching {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { index ->
            arr.optJSONObject(index)?.let { json ->
                runCatching { UserSummary.fromJson(json) }.getOrNull()
            }
        }
    }.getOrDefault(emptyList())

    fun save(list: List<UserSummary>) {
        runCatching {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            prefs.edit().putString(KEY, arr.toString()).apply()
        }
    }

    /** 登出清快照：换账号登录不能看到上一个号的好友。 */
    fun clear() {
        prefs.edit().remove(KEY).apply()
    }

    private companion object {
        const val KEY = "friends_json"
    }
}

/**
 * 好友头像本地缓存（filesDir/avatars，按 uid 命名）：
 * - 好友列表只认本地文件，零网络、秒开；
 * - 只有打开对方主页时才刷新一次（URL 变了或还没缓存才下载），之后继续复用。
 */
class AvatarCache(context: Context) {

    private val dir = File(context.filesDir, "avatars").apply { mkdirs() }
    private val urls = context.getSharedPreferences("avatar_urls", Context.MODE_PRIVATE)

    /** 列表展示用的图片源：有本地缓存给文件（快），没有退回远端 URL。 */
    fun displayModel(uid: String, remote: String): Any =
        localFile(uid) ?: remote

    fun localFile(uid: String): File? =
        if (uid.isNotBlank()) File(dir, "$uid.img").takeIf { it.exists() && it.length() > 0 } else null

    /**
     * 刷新某人的头像（进他人主页时调用）：URL 没变且本地已有就跳过，
     * 否则下载一份覆盖本地文件——之后列表/邀请弹窗都直接复用这一份。
     */
    suspend fun refresh(uid: String, url: String) {
        if (uid.isBlank() || url.isBlank()) return
        val file = File(dir, "$uid.img")
        if (file.exists() && file.length() > 0 && urls.getString(uid, null) == url) return
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 8_000
                conn.readTimeout = 15_000
                conn.setRequestProperty("User-Agent", "nova")
                conn.inputStream.use { input ->
                    val tmp = File(dir, "$uid.tmp")
                    tmp.outputStream().use { input.copyTo(it) }
                    if (tmp.length() == 0L) {
                        tmp.delete()
                        return@runCatching
                    }
                    if (file.exists()) file.delete()
                    if (!tmp.renameTo(file)) tmp.delete()
                    urls.edit().putString(uid, url).apply()
                }
                conn.disconnect()
            }
        }
    }
}
