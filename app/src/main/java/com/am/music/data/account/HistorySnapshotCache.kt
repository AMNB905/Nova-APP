package com.am.music.data.account

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 主页「最近在听」的本地快照：上次从服务端拉到的列表先拿来铺首帧，网络回来再覆盖。
 *
 * 为什么不用数据库：这份数据完全由服务端派生，存库还要维护清理；几十首歌的 JSON
 * 只有几 KB，放 SharedPreferences 里读一次是微秒级，正好够「进页面就有 40 张封面」。
 */
class HistorySnapshotCache(context: Context) {

    private val prefs = context.getSharedPreferences("profile_history", Context.MODE_PRIVATE)
    private val memo = HashMap<String, List<PublicHistoryItem>>()

    fun load(username: String): List<PublicHistoryItem> {
        if (username.isBlank()) return emptyList()
        val key = keyOf(username)
        memo[key]?.let { return it }
        val raw = prefs.getString(key, null) ?: return emptyList()
        val parsed = runCatching {
            val arr = JSONArray(raw)
            val items = ArrayList<PublicHistoryItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                items += PublicHistoryItem.fromJson(o)
            }
            items
        }.getOrDefault(emptyList())
        if (parsed.isNotEmpty()) memo[key] = parsed
        return parsed
    }

    fun save(username: String, items: List<PublicHistoryItem>) {
        if (username.isBlank()) return
        val key = keyOf(username)
        memo[key] = items
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(JSONObject().apply {
                put("source", item.source)
                put("id", item.id)
                put("name", item.name)
                put("artist", item.artist)
                put("album", item.album)
                put("cover", item.cover)
                put("duration", item.duration)
                put("count", item.count)
            })
        }
        runCatching { prefs.edit().putString(key, arr.toString()).apply() }
    }

    fun clear() {
        memo.clear()
        prefs.edit().clear().apply()
    }

    private fun keyOf(username: String) = "u:" + username.trim().lowercase()
}
