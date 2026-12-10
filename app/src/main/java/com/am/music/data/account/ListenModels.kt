package com.am.music.data.account

import android.os.SystemClock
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
    /** 0.7.76：服务端响应时刻（服务端时钟）。有了它就不用拿本机时钟去减服务端时间戳。 */
    val serverNowMs: Long = 0L,
    /** 0.7.76：这份快照在本机拿到的时刻，用 elapsedRealtime（不受改系统时间、时区影响）。 */
    val fetchedElapsedMs: Long = SystemClock.elapsedRealtime(),
    /** 0.7.76：当前给房间报进度的账号（服务端只认它；空 = 房主）。 */
    val controllerUid: String = "",
    /** 0.7.35：房内聊天（最近 60 条，时间升序）。 */
    val chat: List<RoomChatMessage> = emptyList(),
    val chatSeq: Int = 0,
    /** 0.7.77：本房统计（累计收听时长/切歌次数/热门排行），对齐旧版一起听。 */
    val stats: ListenRoomStats = ListenRoomStats(),
) {
    /**
     * 房间「真正在放的这首」。
     *
     * 服务端换歌只保证写 song，队列下标不一定同步（push 换歌、加歌插队都会错位），
     * 所以一切以 song 为准，队列下标只当兜底。
     */
    val currentSong: com.am.music.data.model.Song?
        get() = song ?: queue.getOrNull(queueIndex)

    /** 当前曲目在队列里的位置：按 song 反查，查不到才退回服务端下标。 */
    val currentIndex: Int
        get() {
            val key = currentSong?.key ?: return queueIndex.coerceAtLeast(0)
            val found = queue.indexOfFirst { it.key == key }
            return if (found >= 0) found else queueIndex.coerceAtLeast(0)
        }

    /** 服务端 songKey（"id|source"）：拖动排序回传用。 */
    fun queueKeyAt(index: Int): String {
        val song = queue.getOrNull(index) ?: return ""
        return song.id + "|" + (song.platform?.key ?: "local")
    }
    /**
     * 按服务端锚点外推当前播放位置。
     *
     * 0.7.76 之前是 `positionMs + (本机 now - 服务端 pushedAtMs)`——两台手机的时钟差几十秒，
     * 外推出来的进度就整体偏几十秒，跟听立刻开始「跳进度 / 反复 seek」。
     * 现在只用两段本机相对时间：快照时刻已经过去多久（服务端时间算差）+ 拿到快照后又过了多久
     * （本机 elapsedRealtime 算差），跟两端的墙上时钟都没有关系。
     */
    fun projectedPositionMs(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
        if (!playing || pushedAtMs <= 0L) return positionMs
        val ageAtFetch = if (serverNowMs > 0L) {
            (serverNowMs - pushedAtMs).coerceAtLeast(0L)
        } else {
            // 老服务端没给 serverNowMs：退回墙上时钟差（有时钟偏差，但不会崩）
            (System.currentTimeMillis() - pushedAtMs).coerceAtLeast(0L)
        }
        val sinceFetch = (nowElapsedMs - fetchedElapsedMs).coerceAtLeast(0L)
        return positionMs + ageAtFetch + sinceFetch
    }

    /** 一次「换歌」的唯一标识：同一首歌在队列里出现两次也要能分辨。 */
    val syncKey: String
        get() = "$code#${currentIndex}#${currentSong?.key.orEmpty()}"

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
                serverNowMs = o.optLong("serverNowMs"),
                controllerUid = o.optString("controllerUid"),
                chat = buildList {
                    o.optJSONArray("chat")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            arr.optJSONObject(i)?.let { add(RoomChatMessage.fromJson(it)) }
                        }
                    }
                },
                chatSeq = o.optInt("chatSeq"),
                stats = o.optJSONObject("stats")?.let { ListenRoomStats.fromJson(it) } ?: ListenRoomStats(),
            )
        }
    }
}

/** 一起听房间统计：累计收听时长、切歌次数与热门排行。 */
data class ListenRoomStats(
    /** 全房累计收听秒数。 */
    val totalDuration: Long = 0L,
    /** 服务端算好的中文文案（"1小时2分"），本地不重复造。 */
    val totalDurationText: String = "0秒",
    /** 全房累计「切到某首歌」的次数。 */
    val totalCount: Int = 0,
    val rank: List<ListenRankItem> = emptyList(),
) {
    val hasAny: Boolean get() = totalDuration > 0L || totalCount > 0 || rank.isNotEmpty()

    companion object {
        fun fromJson(o: JSONObject): ListenRoomStats {
            val rank = buildList {
                o.optJSONArray("rank")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(ListenRankItem.fromJson(it)) }
                    }
                }
            }
            return ListenRoomStats(
                totalDuration = o.optLong("totalDuration"),
                totalDurationText = o.optString("totalDurationText", "0秒"),
                totalCount = o.optInt("totalCount"),
                rank = rank,
            )
        }
    }
}

/** 排行里的一首歌：title 是「歌名 - 歌手」，playCount 是本房被切到的次数。 */
data class ListenRankItem(
    val source: String,
    val id: String,
    val title: String,
    val playCount: Int,
) {
    companion object {
        fun fromJson(o: JSONObject): ListenRankItem = ListenRankItem(
            source = o.optString("source", "qq"),
            id = o.optString("id"),
            title = o.optString("title"),
            playCount = o.optInt("playCount"),
        )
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
