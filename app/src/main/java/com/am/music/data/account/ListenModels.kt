package com.am.music.data.account

import org.json.JSONArray
import org.json.JSONObject

/** 一起听房间（含成员、队列与当前曲目）。 */
data class ListenRoom(
    val code: String,
    val name: String,
    val hostUid: String,
    val hostName: String,
    val members: List<UserSummary>,
    val song: com.am.music.data.model.Song?,
    val queue: List<com.am.music.data.model.Song>,
    val queueIndex: Int,
    val positionMs: Long,
    val playing: Boolean,
    val pushedAtMs: Long,
    val revision: Int,
    /** 0.7.33：房主开启的强制跟听；成员本地 follow 被锁定为 true。 */
    val forceFollow: Boolean = false,
    /** 0.7.35：房内聊天（最近 60 条，时间升序）。 */
    val chat: List<RoomChatMessage> = emptyList(),
    val chatSeq: Int = 0,
) {
    /** 服务端 songKey（"id|source"）：拖动排序回传用。 */
    fun queueKeyAt(index: Int): String {
        val song = queue.getOrNull(index) ?: return ""
        return song.id + "|" + (song.platform?.key ?: "local")
    }
    /** 按服务端锚点外推当前播放位置：pushedAtMs 之后每过 1 秒，进度 +1 秒。 */
    fun projectedPositionMs(): Long {
        if (!playing || pushedAtMs <= 0L) return positionMs
        return positionMs + (System.currentTimeMillis() - pushedAtMs).coerceAtLeast(0L)
    }

    companion object {
        fun fromJson(o: JSONObject): ListenRoom {
            val arr = o.optJSONArray("members") ?: JSONArray()
            val members = buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(UserSummary.fromJson(it)) }
                }
            }
            val queue = buildList {
                o.optJSONArray("queue")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { CloudLibraryCodec.songFromJson(it) }?.let { add(it) }
                    }
                }
            }
            return ListenRoom(
                code = o.optString("code"),
                name = o.optString("name"),
                hostUid = o.optString("hostUid"),
                hostName = o.optString("hostName"),
                members = members,
                song = o.optJSONObject("song")?.let { CloudLibraryCodec.songFromJson(it) }
                    ?: queue.getOrNull(o.optInt("queueIndex")),
                queue = queue,
                queueIndex = o.optInt("queueIndex"),
                positionMs = o.optLong("positionMs"),
                playing = o.optBoolean("playing"),
                pushedAtMs = o.optLong("pushedAtMs"),
                revision = o.optInt("revision"),
                forceFollow = o.optBoolean("forceFollow"),
                chat = buildList {
                    o.optJSONArray("chat")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            arr.optJSONObject(i)?.let { add(RoomChatMessage.fromJson(it)) }
                        }
                    }
                },
                chatSeq = o.optInt("chatSeq"),
            )
        }
    }
}

/** listen-state 返回：房间 + 发给我的未处理邀请。 */
data class ListenStateSnapshot(
    val room: ListenRoom?,
    val invites: List<ListenInvite>,
)

/** 房内成员发来的「一起听」邀请（1 小时有效）。 */
data class ListenInvite(
    val id: String,
    val code: String,
    val roomName: String,
    val fromUid: String,
    val fromName: String,
    val createdAtMs: Long,
) {
    companion object {
        fun fromJson(o: JSONObject): ListenInvite = ListenInvite(
            id = o.optString("id"),
            code = o.optString("code"),
            roomName = o.optString("roomName"),
            fromUid = o.optString("fromUid"),
            fromName = o.optString("fromName"),
            createdAtMs = o.optLong("createdAtMs"),
        )
    }
}

/** 房间列表里的一行。 */
data class ListenRoomBrief(
    val code: String,
    val name: String,
    val hostName: String,
    val memberCount: Int,
    val songName: String,
)

/** 持久化的房间邀请（服务端 invites.json）。 */
data class RoomInvitation(
    val id: String,
    val fromUid: String,
    val fromUsername: String,
    val fromNickname: String,
    val fromAvatar: String,
    val roomId: String,
    val roomName: String,
    val ts: Long,
    val status: String,
) {
    val pending: Boolean get() = status == "pending"

    companion object {
        fun fromJson(o: JSONObject): RoomInvitation = RoomInvitation(
            id = o.optString("id"),
            fromUid = o.optString("fromUid"),
            fromUsername = o.optString("fromUsername"),
            fromNickname = o.optString("fromNickname").ifBlank { o.optString("fromUsername") },
            fromAvatar = o.optString("fromAvatar"),
            roomId = o.optString("roomId"),
            roomName = o.optString("roomName"),
            ts = o.optLong("ts"),
            status = o.optString("status", "pending"),
        )
    }
}

/** 房内聊天一条消息。 */
data class RoomChatMessage(
    val id: String,
    val uid: String,
    val name: String,
    val avatar: String,
    val text: String,
    val ts: Long,
) {
    companion object {
        fun fromJson(o: JSONObject): RoomChatMessage = RoomChatMessage(
            id = o.optString("id"),
            uid = o.optString("uid"),
            name = o.optString("name"),
            avatar = o.optString("avatar"),
            text = o.optString("text"),
            ts = o.optLong("ts"),
        )
    }
}
