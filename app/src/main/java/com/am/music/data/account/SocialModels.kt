package com.am.music.data.account

import org.json.JSONObject

// ── 好友社交 / 私聊 / 公开主页 / 听歌成就模型 ──────────────

/** 收到的好友申请。 */
data class FriendRequest(
    val fromUid: String,
    val username: String,
    val nickname: String,
    val avatar: String,
    val ts: Long,
)

/** 会话列表一行：对方概要 + 最后一条消息 + 未读数。 */
data class ChatConversation(
    val convId: String,
    val peerUid: String,
    val peerUsername: String,
    val peerNickname: String,
    val peerAvatar: String,
    val lastText: String,
    val lastTs: Long,
    val unread: Int,
    val online: Boolean,
) {
    val displayName: String get() = peerNickname.ifBlank { peerUsername }

    companion object {
        fun fromJson(o: JSONObject): ChatConversation = ChatConversation(
            convId = o.optString("convId"),
            peerUid = o.optString("peerUid"),
            peerUsername = o.optString("peerUsername"),
            peerNickname = o.optString("peerNickname").ifBlank { o.optString("peerUsername") },
            peerAvatar = o.optString("peerAvatar"),
            lastText = o.optString("lastText"),
            lastTs = o.optLong("lastTs"),
            unread = o.optInt("unread"),
            online = o.optBoolean("online"),
        )
    }
}

/** 一条私聊消息（song 非空 = 歌曲分享；recalled = 已撤回，只剩占位提示）。 */
data class PrivateChatMessage(
    val id: Long = 0L,
    val fromUid: String,
    val toUid: String,
    val fromName: String,
    val fromAvatar: String,
    val text: String,
    val ts: Long,
    val song: com.am.music.data.model.Song? = null,
    val recalled: Boolean = false,
    /** 本地乐观回显的标记（0 = 服务端消息）：负数临时 id，用来在发送返回后精确摘掉自己。 */
    val localTag: Long = 0L,
    /** 乐观消息发送失败：保留气泡并标红，可点重发。 */
    val failed: Boolean = false,
) {
    /** 稳定标识：服务端/本地消息用 id，老数据用时间戳兜底。 */
    val key: String get() = if (id != 0L) "id:$id" else "ts:$ts:$text"

    companion object {
        fun fromJson(o: JSONObject): PrivateChatMessage = PrivateChatMessage(
            id = o.optLong("id"),
            fromUid = o.optString("fromUid"),
            toUid = o.optString("toUid"),
            fromName = o.optString("fromName"),
            fromAvatar = o.optString("fromAvatar"),
            text = o.optString("text"),
            ts = o.optLong("ts"),
            song = o.optJSONObject("song")?.let { CloudLibraryCodec.songFromJson(it) },
            recalled = o.optBoolean("recalled"),
        )
    }
}

data class ChatHistoryPage(
    val peer: UserSummary?,
    val items: List<PrivateChatMessage>,
)

data class ProfileVisitor(
    val visitorId: String,
    val visitorName: String,
    val visitorAvatar: String,
    val time: String,
)

/** 主页隐私开关（0.7.81）：都由本人决定别人能看到什么。 */
data class ProfilePrivacy(
    val showOnline: Boolean = true,
    val showNowPlaying: Boolean = true,
    val showVisitors: Boolean = true,
) {
    companion object {
        fun fromJson(o: org.json.JSONObject?): ProfilePrivacy {
            if (o == null) return ProfilePrivacy()
            return ProfilePrivacy(
                showOnline = o.optBoolean("showOnline", true),
                showNowPlaying = o.optBoolean("showNowPlaying", true),
                showVisitors = o.optBoolean("showVisitors", true),
            )
        }
    }
}

data class PublicPlaylistBrief(
    val id: String,
    val name: String,
    val cover: String,
    val songCount: Int,
    val createdAt: Long,
)

/** 他人主页全量资料（服务端 publicUser）。 */
data class PublicProfile(
    val id: String,
    val username: String,
    val nickname: String,
    val avatar: String,
    val bio: String,
    val statusEmoji: String,
    val statusText: String,
    val statusCover: String,
    val statusSongJson: String,
    val banner: String,
    val wallpaper: String,
    val createdAt: String,
    val favoritesCount: Int,
    val playlistsCount: Int,
    val friendsCount: Int,
    val likesCount: Int,
    val visitsCount: Int,
    val listenPlayCount: Int,
    val listenSec: Long,
    val listenSongs: Int,
    val visitors: List<ProfileVisitor>,
    val publicPlaylists: List<PublicPlaylistBrief>,
    val friendStatus: String,
    val online: Boolean,
    val lastActiveAt: String,
    val historyPublic: Boolean,
    val isLiked: Boolean,
    /** 对方的三个隐私开关；自己看自己时恒为真实值。 */
    val privacy: ProfilePrivacy = ProfilePrivacy(),
) {
    val displayName: String get() = nickname.ifBlank { username }

    /** 正在听的那首歌（statusSong 是一段 JSON 字符串，服务端原样回传）。 */
    val statusSong: com.am.music.data.model.Song?
        get() = runCatching {
            if (statusSongJson.isBlank()) null
            else CloudLibraryCodec.songFromJson(JSONObject(statusSongJson))
        }.getOrNull()

    companion object {
        fun fromJson(o: JSONObject): PublicProfile {
            val stats = o.optJSONObject("stats") ?: JSONObject()
            val social = o.optJSONObject("social") ?: JSONObject()
            val listen = o.optJSONObject("listen") ?: JSONObject()
            val visitors = buildList {
                o.optJSONArray("visitors")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val v = arr.optJSONObject(i) ?: continue
                        add(
                            ProfileVisitor(
                                visitorId = v.optString("visitorId"),
                                visitorName = v.optString("visitorName"),
                                visitorAvatar = v.optString("visitorAvatar"),
                                time = v.optString("time"),
                            ),
                        )
                    }
                }
            }
            val playlists = buildList {
                o.optJSONArray("publicPlaylists")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val p = arr.optJSONObject(i) ?: continue
                        add(
                            PublicPlaylistBrief(
                                id = p.optString("id"),
                                name = p.optString("name"),
                                cover = p.optString("cover"),
                                songCount = p.optInt("songCount"),
                                createdAt = p.optLong("createdAt"),
                            ),
                        )
                    }
                }
            }
            return PublicProfile(
                id = o.optString("id"),
                username = o.optString("username"),
                nickname = o.optString("nickname").ifBlank { o.optString("username") },
                avatar = o.optString("avatar"),
                bio = o.optString("bio"),
                statusEmoji = o.optString("statusEmoji", "🎧"),
                statusText = o.optString("statusText"),
                statusCover = o.optString("statusCover"),
                statusSongJson = o.optString("statusSong"),
                banner = o.optString("banner"),
                wallpaper = o.optString("wallpaper"),
                createdAt = o.optString("createdAt"),
                favoritesCount = stats.optInt("favorites"),
                playlistsCount = stats.optInt("playlists"),
                friendsCount = social.optInt("friendsCount"),
                likesCount = social.optInt("likes"),
                visitsCount = social.optInt("visits"),
                listenPlayCount = listen.optInt("playCount"),
                listenSec = listen.optLong("listenSec"),
                listenSongs = listen.optInt("totalSongs"),
                visitors = visitors,
                publicPlaylists = playlists,
                friendStatus = o.optString("friendStatus"),
                online = o.optBoolean("online"),
                lastActiveAt = o.optString("lastActiveAt"),
                historyPublic = o.optBoolean("historyPublic", true),
                isLiked = o.optBoolean("isLiked"),
                privacy = ProfilePrivacy.fromJson(o.optJSONObject("privacy")),
            )
        }
    }
}

/** 最近在听 / Top 榜单一条。 */
data class PublicHistoryItem(
    val source: String,
    val id: String,
    val name: String,
    val artist: String,
    val album: String,
    val cover: String,
    val duration: Int,
    val count: Int,
) {
    companion object {
        fun fromJson(o: JSONObject): PublicHistoryItem = PublicHistoryItem(
            source = o.optString("source"),
            id = o.optString("id"),
            name = o.optString("name"),
            artist = o.optString("artist"),
            album = o.optString("album"),
            cover = o.optString("cover"),
            duration = o.optInt("duration"),
            count = o.optInt("count"),
        )
    }
}

data class ListenTotals(
    val playCount: Int,
    val listenSec: Long,
    val totalSongs: Int,
)

data class StatsCounts(
    val favorites: Int,
    val playlists: Int,
    val friendsCount: Int,
    val visits: Int,
    val likes: Int,
    val days: Int,
)

data class AchievementBadge(
    val id: String,
    val emoji: String,
    val name: String,
    val desc: String,
    val target: Int,
    val value: Int,
    val unlocked: Boolean,
    val progress: Float,
) {
    companion object {
        fun fromJson(o: JSONObject): AchievementBadge = AchievementBadge(
            id = o.optString("id"),
            emoji = o.optString("emoji"),
            name = o.optString("name"),
            desc = o.optString("desc"),
            target = o.optInt("target"),
            value = o.optInt("value"),
            unlocked = o.optBoolean("unlocked"),
            progress = o.optDouble("progress", 0.0).toFloat(),
        )
    }
}

data class TopArtist(
    val artist: String,
    val count: Int,
    val listenSec: Long,
)

/** 听歌成就汇总（本人 / 他人共用）。listen 为 null = 对方未公开。 */
data class UserStats(
    val listen: ListenTotals?,
    val counts: StatsCounts,
    val badges: List<AchievementBadge>,
    val unlockedCount: Int,
    val topSongs: List<PublicHistoryItem>,
    val topArtists: List<TopArtist>,
    val historyPublic: Boolean,
) {
    companion object {
        fun fromJson(o: JSONObject): UserStats {
            val listenObj = o.optJSONObject("listen")
            val countsObj = o.optJSONObject("counts") ?: JSONObject()
            val badges = buildList {
                o.optJSONArray("badges")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(AchievementBadge.fromJson(it)) }
                    }
                }
            }
            val songs = buildList {
                o.optJSONArray("topSongs")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(PublicHistoryItem.fromJson(it)) }
                    }
                }
            }
            val artists = buildList {
                o.optJSONArray("topArtists")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val a = arr.optJSONObject(i) ?: continue
                        add(
                            TopArtist(
                                artist = a.optString("artist"),
                                count = a.optInt("count"),
                                listenSec = a.optLong("listenSec"),
                            ),
                        )
                    }
                }
            }
            return UserStats(
                listen = listenObj?.let {
                    ListenTotals(
                        playCount = it.optInt("playCount"),
                        listenSec = it.optLong("listenSec"),
                        totalSongs = it.optInt("totalSongs"),
                    )
                },
                counts = StatsCounts(
                    favorites = countsObj.optInt("favorites"),
                    playlists = countsObj.optInt("playlists"),
                    friendsCount = countsObj.optInt("friendsCount"),
                    visits = countsObj.optInt("visits"),
                    likes = countsObj.optInt("likes"),
                    days = countsObj.optInt("days"),
                ),
                badges = badges,
                unlockedCount = o.optInt("unlockedCount", badges.count { it.unlocked }),
                topSongs = songs,
                topArtists = artists,
                historyPublic = o.optBoolean("historyPublic", true),
            )
        }
    }
}

/** 账号服务里的在线歌曲（成就 Top / 最近在听）→ 可直接进播放队列的 [com.am.music.data.model.Song]。 */
fun PublicHistoryItem.toPlayableSong(): com.am.music.data.model.Song? {
    val platform = com.am.music.data.model.OnlinePlatform.fromKey(source) ?: return null
    if (name.isBlank() || id.isBlank()) return null
    return com.am.music.data.model.Song(
        id = id,
        title = name,
        artist = artist.ifBlank { "未知艺术家" },
        album = album,
        durationMs = duration.toLong() * 1000L,
        uri = android.net.Uri.parse("am-account://$source/$id"),
        albumArtUri = cover.takeIf { it.isNotBlank() }
            ?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() },
        source = com.am.music.data.model.SongSource.ONLINE,
        platform = platform,
        coverUrl = cover.takeIf { it.isNotBlank() },
    )
}

/** 私信未读 / 好友申请的轻量轮询结果（social-notify）。 */
data class SocialNotify(
    val unreadTotal: Int,
    val conversations: List<SocialNotifyConversation>,
    val friendRequests: List<FriendRequest>,
)

data class SocialNotifyConversation(
    val peerUsername: String,
    val peerNickname: String,
    val peerAvatar: String,
    val lastText: String,
    val lastTs: Long,
    val unread: Int,
) {
    val displayName: String get() = peerNickname.ifBlank { peerUsername }

    companion object {
        fun fromJson(o: org.json.JSONObject): SocialNotifyConversation = SocialNotifyConversation(
            peerUsername = o.optString("peerUsername"),
            peerNickname = o.optString("peerNickname").ifBlank { o.optString("peerUsername") },
            peerAvatar = o.optString("peerAvatar"),
            lastText = o.optString("lastText"),
            lastTs = o.optLong("lastTs"),
            unread = o.optInt("unread"),
        )
    }
}
