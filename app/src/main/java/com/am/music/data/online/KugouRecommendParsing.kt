package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import org.json.JSONObject

/**
 * 酷狗推荐歌单（`/kugou/api/recommend/playlists`、`/kg/api/recommend/playlists`）解析。
 *
 * 后端已把推荐流里的歌单映射成标准字段：`{data:{items:[{id,name,cover,playCount,creator,...}]}}`，
 * 直接复用 [MusicParsing.playlist] 转成 [OnlinePlaylist]，点开歌单仍走酷狗歌单导入接口。
 */
internal object KugouRecommendParsing {

    fun playlists(body: String, platform: OnlinePlatform): List<OnlinePlaylist> = runCatching {
        val data = JSONObject(body).optJSONObject("data") ?: return@runCatching emptyList()
        val array = data.optJSONArray("items") ?: data.optJSONArray("special_list")
            ?: return@runCatching emptyList()
        (0 until array.length()).mapNotNull { index ->
            MusicParsing.playlist(array.optJSONObject(index), platform)
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())
}