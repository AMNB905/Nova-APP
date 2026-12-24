package com.am.music.data.account

import org.json.JSONArray
import org.json.JSONObject

/*
 * 账户域的模型与编解码：资料、概要、云库。
 *
 * 从 AccountApi.kt 里拆出来的：那边只该有「怎么发请求」，
 * 而这里的 data class + fromJson / toJson 被会话、好友、快照、云同步多处共用，
 * 混在同一个文件里会让「改一个字段」要去九百行的末尾找。
 */
/** 带业务语义的失败：`message` 已经是给人读的中文（服务端原文或本地兜底文案）。 */
open class AccountException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** token 失效（401）：上层要清掉本地会话回到未登录。 */
class AccountUnauthorized(message: String) : AccountException(message)

/**
 * 资料编辑的「增量」：null = 这个字段这次不动。
 * 服务端 profile 是逐字段覆盖，只有调用方给过的字段才允许进 body。
 */
data class ProfileFields(
    val nickname: String? = null,
    val bio: String? = null,
    val statusEmoji: String? = null,
    val statusText: String? = null,
    /** 主页封面地址；空串表示恢复默认（无封面）。 */
    val banner: String? = null,
)

/** 轻量用户概要（好友 / 搜索结果 / 房间成员共用）。 */
data class UserSummary(
    val id: String,
    val username: String,
    val nickname: String,
    val avatar: String,
    val statusEmoji: String,
    val statusText: String,
    val online: Boolean,
    val lastActiveAt: String,
    val friendStatus: String,
    /** 正在听的那首歌（服务端 statusSong 是曲目 JSON 字符串，没在听就是空）。 */
    val statusSong: com.am.music.data.model.Song? = null,
    val statusCover: String = "",
    val statusLyric: String = "",
    /** 0.7.77：一起听房内统计（其他场景恒为 0 / false）。 */
    val listenSeconds: Int = 0,
    val listenCount: Int = 0,
    val isHost: Boolean = false,
) {
    val displayName: String get() = nickname.ifBlank { username }

    /** 「在线」或「最后上线 X」，好友列表右侧那行字。 */
    val presenceText: String
        get() = if (online) "在线" else formatLastSeen(lastActiveAt)

    /** 一行「正在听」：优先用曲目本身，服务端只给了文案时退回文案。 */
    val listeningText: String
        get() = when {
            statusSong != null -> "正在听《${statusSong.title}》"
            statusText.isNotBlank() -> statusText
            else -> ""
        }

    companion object {
        fun fromJson(o: JSONObject): UserSummary = UserSummary(
            id = o.optString("id"),
            username = o.optString("username"),
            nickname = o.optString("nickname").ifBlank { o.optString("username") },
            avatar = o.optString("avatar"),
            statusEmoji = o.optString("statusEmoji", "🎧"),
            statusText = o.optString("statusText"),
            online = o.optBoolean("online"),
            lastActiveAt = o.optString("lastActiveAt"),
            friendStatus = o.optString("friendStatus"),
            statusSong = o.optString("statusSong").takeIf { it.isNotBlank() }?.let {
                runCatching { CloudLibraryCodec.songFromJson(JSONObject(it)) }.getOrNull()
            },
            statusCover = o.optString("statusCover"),
            statusLyric = o.optString("statusLyric"),
            listenSeconds = o.optInt("listenSeconds"),
            listenCount = o.optInt("listenCount"),
            isHost = o.optBoolean("isHost"),
        )
    }
}

/** 本地快照用：与 [UserSummary.fromJson] 对称，statusSong 存原始 JSON 字符串。 */
fun UserSummary.toJson(): JSONObject = JSONObject()
    .put("id", id)
    .put("username", username)
    .put("nickname", nickname)
    .put("avatar", avatar)
    .put("statusEmoji", statusEmoji)
    .put("statusText", statusText)
    .put("online", online)
    .put("lastActiveAt", lastActiveAt)
    .put("friendStatus", friendStatus)
    .put(
        "statusSong",
        statusSong?.let { runCatching { CloudLibraryCodec.songToJson(it).toString() }.getOrNull() } ?: "",
    )
    .put("statusCover", statusCover)
    .put("statusLyric", statusLyric)
    .put("listenSeconds", listenSeconds)
    .put("listenCount", listenCount)
    .put("isHost", isHost)

/** 服务端 lastActiveAt 是 ISO8601（+00:00），转成「刚刚 / 5 分钟前 / 昨天 / 3 天前」。 */
fun formatLastSeen(iso: String): String {
    if (iso.isBlank()) return "从未上线"
    val ts = runCatching {
        val normalized = iso.replace(" ", "T").replace(Regex("([+-]\\d{2}:\\d{2})$"), "$1")
        java.time.OffsetDateTime.parse(normalized).toInstant().toEpochMilli()
    }.getOrNull() ?: return "从未上线"
    val diff = System.currentTimeMillis() - ts
    if (diff < 0) return "刚刚"
    val minutes = diff / 60_000
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "${minutes} 分钟前"
        minutes < 60 * 24 -> "${minutes / 60} 小时前"
        minutes < 60 * 24 * 2 -> "昨天"
        minutes < 60 * 24 * 30 -> "${minutes / (60 * 24)} 天前"
        else -> java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date(ts))
    }
}

/** 用户资料（与服务端 `publicUser` 对齐，客户端只留会用到的字段）。 */
data class AccountUser(
    val id: String,
    val username: String,
    val nickname: String,
    val avatar: String,
    val bio: String,
    val statusEmoji: String,
    val statusText: String,
    val banner: String,
    val wallpaper: String,
    val createdAt: String,
    val favoritesCount: Int,
    val playlistsCount: Int,
    val friendsCount: Int,
    val likesCount: Int,
) {
    val displayName: String get() = nickname.ifBlank { username }

    companion object {
        fun fromJson(json: JSONObject): AccountUser = AccountUser(
            id = json.optString("id"),
            username = json.optString("username"),
            nickname = json.optString("nickname").ifBlank { json.optString("username") },
            avatar = json.optString("avatar"),
            bio = json.optString("bio"),
            statusEmoji = json.optString("statusEmoji", "🎧"),
            statusText = json.optString("statusText"),
            banner = json.optString("banner"),
            wallpaper = json.optString("wallpaper"),
            createdAt = json.optString("createdAt"),
            favoritesCount = json.optJSONObject("stats")?.optInt("favorites") ?: 0,
            playlistsCount = json.optJSONObject("stats")?.optInt("playlists") ?: 0,
            friendsCount = json.optJSONObject("social")?.optInt("friendsCount") ?: 0,
            likesCount = json.optJSONObject("social")?.optInt("likes") ?: 0,
        )
    }

    fun toJson(): String = JSONObject().apply {
        put("id", id)
        put("username", username)
        put("nickname", nickname)
        put("avatar", avatar)
        put("bio", bio)
        put("statusEmoji", statusEmoji)
        put("statusText", statusText)
        put("banner", banner)
        put("wallpaper", wallpaper)
        put("createdAt", createdAt)
        put("stats", JSONObject().put("favorites", favoritesCount).put("playlists", playlistsCount))
        put("social", JSONObject().put("friendsCount", friendsCount).put("likes", likesCount))
    }.toString()
}

// ── 云库模型 ────────────────────────────────────────────────

/** 云端歌单（含曲目）。曲目直接来自 sync/library 返回，不看公开状态。 */
data class CloudPlaylist(
    val id: String,
    val name: String,
    val cover: String,
    val isPublic: Boolean,
    val createdAt: Long,
    val updatedAt: String,
    val songCount: Int,
    /** 原始曲目 JSON（songKey → song），导入时逐条还原。 */
    val songs: List<JSONObject>,
)

/** 服务端合并后的云库（客户端只消费歌单与收藏两块）。 */
data class CloudLibrary(
    val playlists: List<CloudPlaylist>,
    val favoriteCount: Int,
    /** 收藏原始 JSON（songKey → song），差量导入时逐条还原。 */
    val favoriteSongs: List<JSONObject>,
) {
    companion object {
        fun fromJson(json: JSONObject): CloudLibrary {
            val list = json.optJSONArray("playlists") ?: JSONArray()
            val playlists = buildList {
                for (i in 0 until list.length()) {
                    val p = list.optJSONObject(i) ?: continue
                    val songArr = p.optJSONArray("songs") ?: JSONArray()
                    add(
                        CloudPlaylist(
                            id = p.optString("id"),
                            name = p.optString("name"),
                            cover = p.optString("cover"),
                            isPublic = p.optBoolean("public"),
                            createdAt = p.optLong("createdAt"),
                            updatedAt = p.optString("updatedAt"),
                            songCount = songArr.length(),
                            songs = buildList {
                                for (j in 0 until songArr.length()) {
                                    songArr.optJSONObject(j)?.let { add(it) }
                                }
                            },
                        ),
                    )
                }
            }
            val favList = json.optJSONArray("favorites") ?: JSONArray()
            return CloudLibrary(
                playlists = playlists,
                favoriteCount = favList.length(),
                favoriteSongs = buildList {
                    for (i in 0 until favList.length()) {
                        favList.optJSONObject(i)?.let { add(it) }
                    }
                },
            )
        }
    }
}

