package com.am.music.data.account

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 账户服务客户端（accounts.xiaorou.top）。
 *
 * 服务端是 AMBFQ Accounts 的 Node 改写版，接口形制与 PHP 原版逐字段对齐
 * （`api.php?action=…`，除注册/登录外都带 `Authorization: Bearer <token>`）。
 * 这里只做「HTTP + JSON」两件事，不碰存储与会话状态——那些归 [AccountManager]。
 *
 * 网络口径与 MusicApi 一致：HttpURLConnection + org.json，全部跑在 IO 线程。
 * 这个服务是公开的账户服务，不含任何需要隐藏的密钥，地址直接写常量即可
 * （区别于音乐后端那套 Secrets 混淆——那边藏的是带配额的签名密钥）。
 */
class AccountApi(
    /** 首帧快照缓存；null 表示不缓存（测试/无 Context 场景）。 */
    private val cache: ResponseCache? = null,
) {

    companion object {
        private const val ENDPOINT = "https://accounts.xiaorou.top/api.php"
        private const val TIMEOUT_MS = 15_000

        /** 用户名规则与服务端一致：3-32 位字母/数字/下划线。 */
        val USERNAME_REGEX = Regex("^[A-Za-z0-9_]{3,32}$")

        fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
    }

    /** 登录态：token + 用户资料（来自 register/login/me 的 `user` 字段）。 */
    data class Session(val token: String, val user: AccountUser)

    /** 同步结果：服务端合并后的完整云库。 */
    data class SyncResult(val library: CloudLibrary)

    // ── 认证 ────────────────────────────────────────────────

    suspend fun register(username: String, password: String): Session =
        authAction("register", username, password)

    suspend fun login(username: String, password: String): Session =
        authAction("login", username, password)

    private suspend fun authAction(action: String, username: String, password: String): Session {
        val body = JSONObject().put("username", username).put("password", password)
        val json = postJson("$ENDPOINT?action=$action", body, token = null)
        if (!json.has("token")) throw AccountException(json.messageOrNull ?: "服务端没有返回会话")
        return Session(
            token = json.getString("token"),
            user = AccountUser.fromJson(json.optJSONObject("user") ?: JSONObject()),
        )
    }

    /** 校验 token 并刷新资料；401 时抛 [AccountUnauthorized]，由上层清会话。 */
    suspend fun me(token: String): AccountUser {
        val json = getJson("$ENDPOINT?action=me", token)
        return AccountUser.fromJson(json.optJSONObject("user") ?: JSONObject())
    }

    suspend fun heartbeat(token: String) {
        getJson("$ENDPOINT?action=heartbeat", token)
    }

    suspend fun logout(token: String) {
        runCatching { getJson("$ENDPOINT?action=logout", token) }
    }

    /** 资料更新：只提交调用方给过的字段，其余一律不带（服务端按字段覆盖）。 */
    suspend fun updateProfile(token: String, fields: ProfileFields): AccountUser {
        val body = JSONObject()
        fields.nickname?.let { body.put("nickname", it) }
        fields.bio?.let { body.put("bio", it) }
        fields.statusEmoji?.let { body.put("statusEmoji", it) }
        fields.statusText?.let { body.put("statusText", it) }
        val json = postJson("$ENDPOINT?action=profile", body, token)
        return AccountUser.fromJson(json.optJSONObject("user") ?: JSONObject())
    }

    /**
     * 当前在听（0.7.37）：把「正在听《歌名》- 歌手」+ 封面 + 曲目 + 当前歌词行推给服务端，
     * 他人主页 / 好友列表里的「正在听」就是它。
     *
     * 服务端把文案卡在 40 字、歌词卡在 100 字，超了直接 400，所以这里先截好再发；
     * 曲目按服务端 song JSON 序列化成字符串（`statusSong`），空串表示「已经没在听」。
     */
    suspend fun updateStatus(
        token: String,
        text: String,
        cover: String,
        song: JSONObject?,
        lyric: String,
    ): AccountUser {
        val body = JSONObject()
            .put("statusText", text.take(40))
            .put("statusCover", cover)
            .put("statusSong", song?.toString() ?: "")
            .put("statusLyric", lyric.take(100))
        val json = postJson("$ENDPOINT?action=status", body, token)
        return AccountUser.fromJson(json.optJSONObject("user") ?: JSONObject())
    }

    /**
     * 云库同步：把本地序列化好的 library JSON 交给服务端合并，拿回合并结果。
     *
     * `libraryPayload` 由 [CloudLibraryCodec.toServerJson] 产出，服务端会与云端
     * 现有内容按 songKey（source:id）做并集合并，删除过的歌单靠墓碑过滤。
     */
    suspend fun sync(token: String, libraryPayload: JSONObject): CloudLibrary {
        val body = JSONObject().put("library", libraryPayload)
        val json = postJson("$ENDPOINT?action=sync", body, token)
        return CloudLibrary.fromJson(json.optJSONObject("library") ?: JSONObject())
    }

    suspend fun library(token: String): CloudLibrary {
        val json = getJson("$ENDPOINT?action=library", token)
        return CloudLibrary.fromJson(json.optJSONObject("library") ?: JSONObject())
    }

    /** 主页隐私开关（0.7.81）：三个布尔一起交，服务端按字段覆盖。 */
    suspend fun updatePrivacy(
        token: String,
        showOnline: Boolean,
        showNowPlaying: Boolean,
        showVisitors: Boolean,
    ): ProfilePrivacy {
        val body = JSONObject()
            .put("showOnline", showOnline)
            .put("showNowPlaying", showNowPlaying)
            .put("showVisitors", showVisitors)
        val json = postJson("$ENDPOINT?action=profile-privacy", body, token)
        return ProfilePrivacy.fromJson(json.optJSONObject("privacy"))
    }

    /** 歌单公开 / 私有：playlistId 传云端 id（am_&lt;localId&gt;）。 */
    suspend fun setPlaylistVisibility(token: String, playlistId: String, public: Boolean): Boolean {
        val body = JSONObject().put("playlistId", playlistId).put("public", public)
        val json = postJson("$ENDPOINT?action=playlist-visibility", body, token)
        return json.optBoolean("public", public)
    }

    /** 公开歌单完整曲目（拉自己的私有歌单也走这条，服务端对本人放行）。 */
    fun playlistSongsUrl(username: String, playlistId: String): String =
        "$ENDPOINT?action=public-playlist-songs&username=${encode(username)}&playlistId=${encode(playlistId)}"

    /** 一次性 GET（同步拉云端歌单明细用；调用方负责在 IO 线程）。 */
    fun getPublic(url: String, token: String): JSONObject = getJson(url, token)

    // ── 头像 / 社交 / 一起听 ───────────────────────────────

    /**
     * 头像上传（multipart/form-data，字段名 avatar，≤2MB）。
     * 服务端按魔数判类型，所以这里交给它校验，客户端只负责压到 2MB 以内。
     */
    suspend fun uploadAvatar(token: String, bytes: ByteArray, fileName: String): AccountUser {
        val boundary = "----am" + System.nanoTime()
        val head = buildString {
            append("--").append(boundary).append("\r\n")
            append("Content-Disposition: form-data; name=\"avatar\"; filename=\"").append(fileName).append("\"\r\n")
            append("Content-Type: ").append(mimeOf(fileName)).append("\r\n\r\n")
        }.toByteArray(Charsets.UTF_8)
        val tail = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        val body = head + bytes + tail
        val json = request(
            url = "$ENDPOINT?action=avatar",
            method = "POST",
            body = body,
            token = token,
            contentType = "multipart/form-data; boundary=$boundary",
        )
        return AccountUser.fromJson(json.optJSONObject("user") ?: JSONObject())
    }

    private fun mimeOf(fileName: String): String = when (fileName.substringAfterLast('.', "jpg").lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }

    suspend fun searchUsers(keyword: String): List<UserSummary> =
        items("$ENDPOINT?action=search-users&keyword=${encode(keyword)}", token = null)

    suspend fun friends(token: String): List<UserSummary> =
        items("$ENDPOINT?action=friends", token)

    suspend fun friendRequests(token: String): List<FriendRequest> {
        val json = getJson("$ENDPOINT?action=friend-requests", token)
        val arr = json.optJSONArray("items") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    FriendRequest(
                        fromUid = o.optString("fromUid"),
                        username = o.optString("fromUsername"),
                        nickname = o.optString("fromNickname"),
                        avatar = o.optString("fromAvatar"),
                        ts = o.optLong("ts"),
                    ),
                )
            }
        }
    }

    /** 发起好友申请。返回 friendStatus：pending_out / friends；已是好友会抛错由 UI 展示。 */
    suspend fun friendRequest(token: String, username: String): String =
        postJson("$ENDPOINT?action=friend-request", JSONObject().put("username", username), token)
            .optString("friendStatus")

    suspend fun friendHandle(token: String, username: String, accept: Boolean): String =
        postJson(
            "$ENDPOINT?action=friend-handle",
            JSONObject().put("username", username).put("accept", accept),
            token,
        ).optString("friendStatus")

    /** 未读私信 + 好友申请的轻量轮询（通知用，不拉历史）。 */
    suspend fun socialNotify(token: String): SocialNotify {
        val json = getJson("$ENDPOINT?action=social-notify", token)
        val conversations = buildList {
            val arr = json.optJSONArray("conversations") ?: JSONArray()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(SocialNotifyConversation.fromJson(it)) }
            }
        }
        val requests = buildList {
            val arr = json.optJSONArray("friendRequests") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                if (o != null) {
                    add(
                        FriendRequest(
                            fromUid = o.optString("fromUid"),
                            username = o.optString("fromUsername"),
                            nickname = o.optString("fromNickname"),
                            avatar = o.optString("fromAvatar"),
                            ts = o.optLong("ts"),
                        ),
                    )
                }
            }
        }
        return SocialNotify(
            unreadTotal = json.optInt("unreadTotal"),
            conversations = conversations,
            friendRequests = requests,
        )
    }

    suspend fun friendRemove(token: String, username: String) {
        postJson("$ENDPOINT?action=friend-remove", JSONObject().put("username", username), token)
    }

    private fun items(url: String, token: String?): List<UserSummary> {
        val json = getJson(url, token)
        val arr = json.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(UserSummary.fromJson(it)) }
            }
        }
    }

    // ── 一起听 ─────────────────────────────────────────────

    suspend fun listenCreate(token: String, name: String): ListenRoom =
        ListenRoom.fromJson(
            postJson("$ENDPOINT?action=listen-create", JSONObject().put("name", name), token)
                .getJSONObject("room"),
        )

    suspend fun listenJoin(token: String, code: String): ListenRoom =
        ListenRoom.fromJson(
            postJson("$ENDPOINT?action=listen-join", JSONObject().put("code", code), token)
                .getJSONObject("room"),
        )

    suspend fun listenLeave(token: String, code: String) {
        runCatching { postJson("$ENDPOINT?action=listen-leave", JSONObject().put("code", code), token) }
    }

    /** listen-state 的返回：房间（可为 null）+ 发给我的未处理邀请。 */
    suspend fun listenState(token: String, code: String?): ListenStateSnapshot {
        val url = if (code.isNullOrBlank()) "$ENDPOINT?action=listen-state"
        else "$ENDPOINT?action=listen-state&code=${encode(code)}"
        val json = getJson(url, token)
        val invites = buildList {
            json.optJSONArray("invites")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(ListenInvite.fromJson(it)) }
                }
            }
        }
        return ListenStateSnapshot(
            room = json.optJSONObject("room")?.let { ListenRoom.fromJson(it) },
            invites = invites,
        )
    }

    suspend fun listenPush(token: String, code: String, song: JSONObject?, positionMs: Long, playing: Boolean): ListenRoom =
        ListenRoom.fromJson(
            postJson(
                "$ENDPOINT?action=listen-push",
                JSONObject().apply {
                    put("code", code)
                    if (song != null) put("song", song)
                    put("positionMs", positionMs)
                    put("playing", playing)
                },
                token,
            ).getJSONObject("room"),
        )

    /** 所有人可加歌：追加到房车队尾。 */
    suspend fun listenAddSong(token: String, code: String, song: JSONObject): ListenRoom =
        ListenRoom.fromJson(
            postJson(
                "$ENDPOINT?action=listen-addsong",
                JSONObject().put("code", code).put("song", song),
                token,
            ).getJSONObject("room"),
        )

    suspend fun listenRemoveSong(token: String, code: String, index: Int): ListenRoom =
        ListenRoom.fromJson(
            postJson(
                "$ENDPOINT?action=listen-removesong",
                JSONObject().put("code", code).put("index", index),
                token,
            ).getJSONObject("room"),
        )

    /** 队列拖动排序：songKeys = 全量新顺序（服务端 songKey = "id|source"）。 */
    suspend fun listenReorder(token: String, code: String, songKeys: List<String>): ListenRoom =
        ListenRoom.fromJson(
            postJson(
                "$ENDPOINT?action=listen-reorder",
                JSONObject().put("code", code).put("songIds", JSONArray(songKeys)),
                token,
            ).getJSONObject("room"),
        )

    /** 跳到队列第 index 首（任何人可跳）。 */
    suspend fun listenSkip(token: String, code: String, index: Int): ListenRoom =
        ListenRoom.fromJson(
            postJson(
                "$ENDPOINT?action=listen-skip",
                JSONObject().put("code", code).put("index", index),
                token,
            ).getJSONObject("room"),
        )

    /**
     * 0.7.77：收听心跳（incr = 这段时间听了几秒，服务端最多按 15 秒算）。
     * 只累计统计与在线状态，不参与播放控制。
     */
    suspend fun listenHeartbeat(token: String, code: String, incr: Int): ListenRoom =
        ListenRoom.fromJson(
            postJson(
                "$ENDPOINT?action=listen-heartbeat",
                JSONObject().put("code", code).put("incr", incr),
                token,
            ).getJSONObject("room"),
        )

    /** 0.7.33：房主切换「强制跟听」（服务端仅房主可改）。 */
    suspend fun listenForceFollow(token: String, code: String, force: Boolean): ListenRoom =
        ListenRoom.fromJson(
            postJson(
                "$ENDPOINT?action=listen-forcefollow",
                JSONObject().put("code", code).put("force", force),
                token,
            ).getJSONObject("room"),
        )

    suspend fun listenInvite(token: String, code: String, username: String) {
        postJson(
            "$ENDPOINT?action=listen-invite",
            JSONObject().put("code", code).put("username", username),
            token,
        )
    }

    /** 处理邀请；accept=true 且房间还在时返回房间（已自动进房）。 */
    suspend fun listenInviteHandle(token: String, inviteId: String, accept: Boolean): ListenRoom? {
        val json = postJson(
            "$ENDPOINT?action=listen-invite-handle",
            JSONObject().put("inviteId", inviteId).put("accept", accept),
            token,
        )
        return json.optJSONObject("room")?.let { ListenRoom.fromJson(it) }
    }

    suspend fun listenList(token: String): List<ListenRoomBrief> =
        parseListenList(getJson(urlListenList(), token))

    /** 上一次拿到的房间大厅快照（给首帧用，可能为空）。 */
    fun cachedListenRooms(): List<ListenRoomBrief>? =
        cachedJson(urlListenList())?.let { parseListenList(it) }

    private fun parseListenList(json: JSONObject): List<ListenRoomBrief> {
        val arr = json.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    ListenRoomBrief(
                        code = o.optString("code"),
                        name = o.optString("name"),
                        hostName = o.optString("hostName"),
                        memberCount = o.optInt("memberCount"),
                        songName = o.optString("songName"),
                    ),
                )
            }
        }
    }

    // ── 私聊（PHP 版 chat-* 契约，Node 版本轮补齐） ─────────

    /** 我的会话列表（按最后消息时间倒序，含未读数）。 */
    suspend fun chatConversations(token: String): List<ChatConversation> =
        parseConversations(getJson(urlConversations(), token))

    /** 上一次拿到的会话列表快照（给首帧用，可能为空）。 */
    fun cachedConversations(): List<ChatConversation>? =
        cachedJson(urlConversations())?.let { parseConversations(it) }

    private fun parseConversations(json: JSONObject): List<ChatConversation> {
        val arr = json.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(ChatConversation.fromJson(it)) }
            }
        }
    }

    /** 与某位好友的私聊历史（before=0 取最新 limit 条，返回按时间升序）。 */
    suspend fun chatHistory(token: String, toUsername: String, before: Long = 0L, limit: Int = 30): ChatHistoryPage {
        val body = JSONObject()
            .put("toUsername", toUsername.trim().lowercase())
            .put("before", before)
            .put("limit", limit)
        // 只缓存「最新一页」：翻更早的历史不进首帧，免得下次进会话看到的是半截老消息。
        val cacheKey = if (before == 0L) urlChatHistory(toUsername) else null
        return parseChatHistory(postJson("$ENDPOINT?action=chat-history", body, token, cacheKey = cacheKey))
    }

    /** 某个会话最新一页的本地快照（进会话先铺屏，再等网络对齐）。 */
    fun cachedChatHistory(toUsername: String): ChatHistoryPage? =
        cachedJson(urlChatHistory(toUsername))?.let { parseChatHistory(it) }

    private fun parseChatHistory(json: JSONObject): ChatHistoryPage {
        val peer = json.optJSONObject("peer")?.let { UserSummary.fromJson(it) }
        val arr = json.optJSONArray("items") ?: JSONArray()
        val items = buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(PrivateChatMessage.fromJson(it)) }
            }
        }
        return ChatHistoryPage(peer = peer, items = items)
    }

    /** 发送私聊；[song] 非空时作为歌曲分享消息（服务端存 song 字段）。 */
    suspend fun sendChat(
        token: String,
        toUsername: String,
        text: String,
        song: com.am.music.data.model.Song? = null,
    ) {
        val body = JSONObject()
            .put("toUsername", toUsername.trim().lowercase())
            .put("text", text.take(500))
        if (song != null) body.put("song", CloudLibraryCodec.songToJson(song))
        val json = postJson("$ENDPOINT?action=chat-send", body, token)
        if (json.optInt("code", -1) != 0) throw AccountException(json.optString("message", "发送失败"))
    }

    /** 撤回自己发出的私聊（服务端限 2 分钟内）。 */
    suspend fun recallChat(token: String, toUsername: String, messageId: Long) {
        val body = JSONObject()
            .put("toUsername", toUsername.trim().lowercase())
            .put("messageId", messageId)
        val json = postJson("$ENDPOINT?action=chat-recall", body, token)
        if (json.optInt("code", -1) != 0) throw AccountException(json.optString("message", "撤回失败"))
    }

    /** 标记与某好友的会话已读。 */
    suspend fun markChatRead(token: String, toUsername: String) {
        postJson(
            "$ENDPOINT?action=chat-read",
            JSONObject().put("toUsername", toUsername.trim().lowercase()),
            token,
        )
    }

    // ── 一起听房间邀请（持久化，跨设备可见） ────────────────

    suspend fun roomInvitations(token: String): List<RoomInvitation> =
        parseInvitations(getJson(urlInvitations(), token))

    /** 上一次拿到的邀请列表快照（给首帧用）。 */
    fun cachedRoomInvitations(): List<RoomInvitation>? =
        cachedJson(urlInvitations())?.let { parseInvitations(it) }

    private fun parseInvitations(json: JSONObject): List<RoomInvitation> {
        val arr = json.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(RoomInvitation.fromJson(it)) }
            }
        }
    }

    suspend fun sendRoomInvite(token: String, username: String, roomId: String, roomName: String) {
        val body = JSONObject()
            .put("username", username.trim().lowercase())
            .put("roomId", roomId)
            .put("roomName", roomName.take(40))
        val json = postJson("$ENDPOINT?action=room-invite", body, token)
        if (json.optInt("code", -1) != 0) throw AccountException(json.optString("message", "邀请失败"))
    }

    suspend fun handleRoomInvite(token: String, inviteId: String, accept: Boolean) {
        postJson(
            "$ENDPOINT?action=room-invite-handle",
            JSONObject().put("inviteId", inviteId).put("action", if (accept) "accept" else "expire"),
            token,
        )
    }

    // ── 公开主页 / 听歌成就 ────────────────────────────────

    /** 他人公开主页（banner/统计/公开歌单/访客/最近在听开关）。token 可空（游客也能看）。 */
    suspend fun publicProfile(username: String, token: String?): PublicProfile =
        parseProfile(getJson(urlPublicProfile(username), token))

    /** 他人主页的本地快照：点进去先把昵称/头像/统计铺上，再等网络刷新。 */
    fun cachedPublicProfile(username: String): PublicProfile? =
        cachedJson(urlPublicProfile(username))?.let { parseProfile(it) }

    private fun parseProfile(json: JSONObject): PublicProfile =
        PublicProfile.fromJson(json.optJSONObject("user") ?: JSONObject())

    /** 记一次主页访问（未登录算游客）；返回对方累计访客数。 */
    suspend fun visitProfile(username: String, token: String?): Int {
        val json = postJson("$ENDPOINT?action=visit", JSONObject().put("username", username), token)
        return json.optInt("visits")
    }

    /** 主页点赞开关；返回 (是否已赞, 点赞总数)。 */
    suspend fun likeProfile(token: String, username: String): Pair<Boolean, Int> {
        val json = postJson("$ENDPOINT?action=like", JSONObject().put("username", username), token)
        return json.optBoolean("liked") to json.optInt("likes")
    }

    /** 我的听歌成就（完整统计 + 徽章 + Top 榜单）。 */
    suspend fun profileStats(token: String): UserStats {
        val json = getJson("$ENDPOINT?action=profile-stats", token)
        return UserStats.fromJson(json)
    }

    /** 他人听歌成就（按对方 historyPublic 放行；关闭时 listen=null、badges 为空）。 */
    suspend fun publicProfileStats(username: String): UserStats {
        val json = getJson("$ENDPOINT?action=profile-stats-public&username=${encode(username)}", null)
        return UserStats.fromJson(json)
    }

    /** 他人的最近在听（未公开时服务端 403，这里返回空表）。 */
    suspend fun publicHistory(username: String, pageSize: Int = 20): List<PublicHistoryItem> {
        val json = runCatching {
            getJson("$ENDPOINT?action=history-public&username=${encode(username)}&pageSize=$pageSize", null)
        }.getOrNull() ?: return emptyList()
        val arr = json.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(PublicHistoryItem.fromJson(it)) }
            }
        }
    }

    /** 听歌成就公开开关（仅本人）。 */
    suspend fun setHistoryVisibility(token: String, on: Boolean) {
        postJson("$ENDPOINT?action=history-visibility", JSONObject().put("on", on), token)
    }

    /**
     * 听歌记录上报（0.7.37）：一次一批，服务端按 songKey（source:id）折叠。
     *
     * `songs` 每项是服务端 song JSON，额外带 `listenSec` = 本次会话新增的收听秒数，
     * 「累计听歌时长」就是这么长起来的；`completed = true` 表示整首播完，
     * 服务端把该曲的播放次数 +1（其余一律按 listen 记，不清零次数）。
     */
    suspend fun recordHistory(
        token: String,
        songs: List<JSONObject>,
        completed: Boolean,
    ): JSONObject {
        val body = JSONObject()
            .put("songs", JSONArray().apply { songs.forEach { put(it) } })
            .put("type", if (completed) "complete" else "listen")
        return postJson("$ENDPOINT?action=history-record", body, token)
    }

    // ── 一起听房内聊天 ──────────────────────────────────────

    suspend fun sendRoomChat(token: String, code: String, text: String): RoomChatMessage {
        val json = postJson(
            "$ENDPOINT?action=listen-chat",
            JSONObject().put("code", code).put("text", text.take(200)),
            token,
        )
        if (json.optInt("code", -1) != 0) throw AccountException(json.optString("message", "发送失败"))
        return json.optJSONObject("message")?.let { RoomChatMessage.fromJson(it) }
            ?: RoomChatMessage("", "", "", "", text, System.currentTimeMillis() / 1000)
    }

    // ── HTTP 底座 ───────────────────────────────────────────

    private fun getJson(url: String, token: String?): JSONObject =
        request(url, method = "GET", body = null, token = token)

    private fun postJson(
        url: String,
        body: JSONObject,
        token: String?,
        cacheKey: String? = null,
    ): JSONObject =
        request(
            url,
            method = "POST",
            body = body.toString().toByteArray(Charsets.UTF_8),
            token = token,
            cacheKey = cacheKey,
        )

    private fun request(
        url: String,
        method: String,
        body: ByteArray?,
        token: String?,
        contentType: String = "application/json; charset=utf-8",
        cacheKey: String? = null,
    ): JSONObject {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                if (token != null) setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", contentType)
                    setRequestProperty("Content-Length", body.size.toString())
                }
            }
            if (body != null) conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (code == 401) throw AccountUnauthorized(jsonMessageOrNull(text) ?: "登录已过期，请重新登录")
            if (code !in 200..299) {
                throw AccountException(jsonMessageOrNull(text) ?: "服务异常（$code）")
            }
            // GET（或显式给了键的只读 POST）成功即落一份原文：下次进页面先把这份铺上，
            // 网络回来再覆盖。只读接口才缓存，写操作永远以服务端真值为准。
            val snapshotKey = cacheKey ?: url.takeIf { method == "GET" }
            if (snapshotKey != null) cache?.put(snapshotKey, text)
            JSONObject(text)
        } catch (e: AccountException) {
            throw e
        } catch (e: Exception) {
            throw AccountException("网络不通（${e.javaClass.simpleName}），检查网络后重试", e)
        } finally {
            conn?.disconnect()
        }
    }

    private fun jsonMessageOrNull(text: String): String? = runCatching {
        JSONObject(text).messageOrNull
    }.getOrNull()

    // ── 首帧快照的键 ───────────────────────────────────────

    private fun urlConversations(): String = "$ENDPOINT?action=chat-conversations"

    private fun urlChatHistory(toUsername: String): String =
        "$ENDPOINT?action=chat-history&peer=${toUsername.trim().lowercase()}"

    private fun urlListenList(): String = "$ENDPOINT?action=listen-list"

    private fun urlInvitations(): String = "$ENDPOINT?action=room-invitations"

    private fun urlPublicProfile(username: String): String =
        "$ENDPOINT?action=public-profile&username=${encode(username.trim())}"

    /** 读本地快照；解析失败当作没有（坏文件不该拖住首帧）。 */
    private fun cachedJson(key: String): JSONObject? =
        cache?.get(key)?.let { raw -> runCatching { JSONObject(raw) }.getOrNull() }

    /**
     * 启动预热：把最常用的几个页面快照读进内存。
     * 放在 IO 线程跑，进页那一帧就只是查 Map。
     */
    fun warmSnapshots(usernames: Collection<String> = emptyList()) {
        val keys = buildList {
            add(urlConversations())
            add(urlListenList())
            add(urlInvitations())
            usernames.forEach { add(urlChatHistory(it)) }
        }
        cache?.warm(keys)
    }

    // ── 编解码小件 ─────────────────────────────────────────

    private val JSONObject.messageOrNull: String?
        get() = optString("message").takeIf { it.isNotBlank() }
}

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

/**
 * 本地库 ↔ 服务端云库的序列化。
 *
 * 服务端 songKey = `source:id`，与 App 的 `Song.key`（平台:id）天然同构：
 * - 在线曲 source 直接用 platform.key（qq / netease / qishui）；
 * - 本地曲统一用 `local` 前缀——服务端按字符串合并，不会和在线曲撞车，
 *   拉回来时 `local` 还原成本地曲（还原不出来就丢弃，不产生幽灵行）。
 * - 时长口径：服务端存秒，App 存毫秒，出入都换算。
 */
object CloudLibraryCodec {

    private const val LOCAL_SOURCE = "local"
    private const val AM_PREFIX = "am_"

    /** 本地歌单 → 云端 id 前缀，稳态映射：am_<roomId>，换设备也能对上同一份。 */
    fun playlistKey(localId: Long): String = "$AM_PREFIX$localId"

    fun isOwnedPlaylist(cloudId: String): Boolean = cloudId.startsWith(AM_PREFIX)

    /** songKey 反解：`source:id` → 平台 key / 本地标记。 */
    private fun sourceOf(song: JSONObject): String =
        song.optString("source").takeIf { it.isNotBlank() } ?: "qq"

    /** App 曲目 → 服务端 song JSON。 */
    fun songToJson(song: com.am.music.data.model.Song): JSONObject = JSONObject().apply {
        put("v", 1)
        put("id", song.id)
        put("name", song.title)
        put("artist", song.artist)
        put("album", song.album)
        put("duration", (song.durationMs / 1000L).toInt())
        put("size", 0)
        put("bitrate", 0)
        put(
            "cover",
            // 只上传 http(s) 封面：本地曲的 content:// 传到别的设备是打不开的
            song.coverUrl ?: song.albumArtUri?.toString()?.takeIf { it.startsWith("http") }.orEmpty(),
        )
        put("link", "")
        put("url", "")
        put("is_vip", false)
        put("is_invalid", false)
        put("source", song.platform?.key ?: LOCAL_SOURCE)
    }

    /** 收藏行（Room 实体）→ 服务端 song JSON；platform 为空的行按本地曲处理。 */
    fun favoriteToJson(entity: com.am.music.data.db.FavoriteEntity): JSONObject = JSONObject().apply {
        put("v", 1)
        put("id", entity.songId.substringAfter(':', missingDelimiterValue = entity.songId))
        put("name", entity.title ?: "未命名歌曲")
        put("artist", entity.artist ?: "未知艺术家")
        put("album", entity.album ?: "")
        put("duration", ((entity.durationMs) / 1000L).toInt())
        put("size", 0)
        put("bitrate", 0)
        put("cover", entity.coverUrl ?: "")
        put("link", "")
        put("url", "")
        put("is_vip", false)
        put("is_invalid", false)
        put("source", entity.platform ?: LOCAL_SOURCE)
    }

    /** 歌单里的曲目行 → 服务端 song JSON。 */
    fun playlistSongToJson(entity: com.am.music.data.db.PlaylistSongEntity): JSONObject = JSONObject().apply {
        put("v", 1)
        put("id", entity.songId.substringAfter(':', missingDelimiterValue = entity.songId))
        put("name", entity.title ?: "未命名歌曲")
        put("artist", entity.artist ?: "未知艺术家")
        put("album", entity.album ?: "")
        put("duration", ((entity.durationMs) / 1000L).toInt())
        put("size", 0)
        put("bitrate", 0)
        put("cover", entity.coverUrl ?: "")
        put("link", "")
        put("url", "")
        put("is_vip", false)
        put("is_invalid", false)
        put("source", entity.platform ?: LOCAL_SOURCE)
    }

    /** 服务端 song JSON → App 曲目；还原不了的（陌生 source、空 id）返回 null。 */
    fun songFromJson(song: JSONObject): com.am.music.data.model.Song? {
        val source = sourceOf(song)
        val id = song.optString("id")
        if (id.isBlank()) return null
        val platform = com.am.music.data.model.OnlinePlatform.fromKey(source)
        val title = song.optString("name").ifBlank { "未命名歌曲" }
        val artist = song.optString("artist").ifBlank { "未知艺术家" }
        val cover = song.optString("cover").takeIf { it.isNotBlank() }
        val durationSec = song.optLong("duration")
        return if (platform != null) {
            com.am.music.data.model.Song(
                id = id,
                title = title,
                artist = artist,
                album = song.optString("album"),
                durationMs = durationSec * 1000L,
                uri = android.net.Uri.EMPTY,
                albumArtUri = cover?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() },
                source = com.am.music.data.model.SongSource.ONLINE,
                platform = platform,
                coverUrl = cover,
            )
        } else if (source == LOCAL_SOURCE) {
            // 本地曲只能在本机还原：调用方有本地曲库时自行匹配，匹配不上就丢
            null
        } else {
            null
        }
    }
}
