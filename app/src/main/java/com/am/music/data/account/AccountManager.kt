package com.am.music.data.account

import android.content.Context
import com.am.music.data.db.FavoriteEntity
import com.am.music.data.db.toFavoriteEntity
import com.am.music.data.favorites.FavoritesRepository
import com.am.music.data.model.Song
import com.am.music.data.playlist.PlaylistRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 账户会话与云歌单同步的中枢。
 *
 * 会话：token + 用户资料落 SharedPreferences（应用私有目录）。启动时校验一次，
 * 401 就静默退回未登录——用户不会因为 token 过期卡在某个报错里。
 *
 * 同步：单向推 + 差量拉。
 * - 推：本地全部歌单（云端 id = am_<roomId>，稳态映射）与收藏交给服务端，
 *   服务端按 songKey（source:id）并集合并；
 * - 拉：云端歌单里本地没见过的导入成新歌单；收藏做并集（云端多出来的补进来）；
 * - 删：删除任何本地歌单都记云端墓碑，下一次同步带给服务端，
 *   防止并集合并把已删除的歌单复活。
 *
 * v1 已知取舍（后置到好友/资料轮）：歌单内删歌不做墓碑，多设备下删掉的歌会被
 * 并集复活；收藏删除同样不传播。单设备使用无感，多设备以「增量不丢」优先。
 */
class AccountManager(
    private val context: Context,
    private val appScope: CoroutineScope,
    private val playlistRepository: PlaylistRepository,
    private val favoritesRepository: FavoritesRepository,
) {

    companion object {
        private const val PREFS = "am_account"
        private const val KEY_TOKEN = "token"
        private const val KEY_USER = "user"
        private const val KEY_KNOWN_PLAYLISTS = "known_cloud_playlists"
        private const val KEY_TOMBSTONES = "deleted_cloud_playlists"
        private const val KEY_LAST_SYNC = "last_sync_at"

        /** 没送出去的听歌记录（网络失败时落盘，登录后补传）。 */
        private const val PENDING_HISTORY = "pending_history_v1"

        /** 积压上限：一首歌一条，超出丢最旧的，别把 prefs 撑爆。 */
        private const val MAX_PENDING_HISTORY = 40

        /** 服务端时间口径是 UTC ISO8601（可 strcmp 比较）。 */
        private fun isoNow(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
    }

    private val responseCache = ResponseCache(context)
    private val api = AccountApi(responseCache)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val syncMutex = Mutex()

    // ── 状态 ────────────────────────────────────────────────

    data class SyncState(
        val syncing: Boolean = false,
        val lastSyncAt: Long = 0L,
        val lastError: String? = null,
        /** 最近一次同步导入的歌单数（「从云端导入 N 个歌单」的一次性提示）。 */
        val lastImported: Int = 0,
    )

    private val _session = MutableStateFlow<AccountUser?>(readUser())
    val session: StateFlow<AccountUser?> = _session.asStateFlow()

    init {
        // 首帧快照按账号分目录：冷启动就定位到当前用户，之后切换会话时再跟着换。
        responseCache.setScope(_session.value?.id.orEmpty())
        appScope.launch(Dispatchers.IO) { api.warmSnapshots() }
    }

    // ── 首帧快照（页面进来先有内容，再等网络覆盖） ──────────

    fun cachedConversations(): List<ChatConversation>? = api.cachedConversations()

    fun cachedChatHistory(username: String): ChatHistoryPage? =
        username.takeIf { it.isNotBlank() }?.let { api.cachedChatHistory(it) }

    fun cachedPublicProfile(username: String): PublicProfile? =
        username.takeIf { it.isNotBlank() }?.let { api.cachedPublicProfile(it) }

    fun cachedListenRooms(): List<ListenRoomBrief>? = api.cachedListenRooms()

    fun cachedRoomInvitations(): List<RoomInvitation>? = api.cachedRoomInvitations()

    private val _syncState = MutableStateFlow(SyncState(lastSyncAt = prefs.getLong(KEY_LAST_SYNC, 0L)))
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    /**
     * 当前一起听房间的进程级缓存：进「一起听」页立刻有房可显示，
     * 不用等第一次 listen-state 网络往返——修掉「返回页面先卡大厅再跳房间」。
     */
    private val _listenRoom = MutableStateFlow<ListenRoom?>(null)
    val listenRoom: StateFlow<ListenRoom?> = _listenRoom.asStateFlow()

    val isLoggedIn: Boolean get() = _session.value != null

    private fun token(): String? = prefs.getString(KEY_TOKEN, null)

    private fun readUser(): AccountUser? = prefs.getString(KEY_USER, null)?.let { raw ->
        runCatching { AccountUser.fromJson(JSONObject(raw)) }.getOrNull()
    }

    private fun saveSession(token: String, user: AccountUser) {
        prefs.edit().putString(KEY_TOKEN, token).putString(KEY_USER, user.toJson()).apply()
        _session.value = user
        responseCache.setScope(user.id)
    }

    private fun saveUser(user: AccountUser) {
        prefs.edit().putString(KEY_USER, user.toJson()).apply()
        _session.value = user
    }

    private fun clearSession() {
        prefs.edit().remove(KEY_TOKEN).remove(KEY_USER).apply()
        _session.value = null
        // 0.7.33：登出把一起听的进程级房间缓存一并清掉——
        // 否则未登录状态下还能看到旧房间页，房内一切操作都在静默失败（表现为「无法播放」）。
        _listenRoom.value = null
        // 0.7.75：首帧快照也一起清——登出后不该再把上一个人的会话/聊天铺到屏幕上。
        responseCache.clear()
        responseCache.setScope("")
    }

    // ── 认证 ────────────────────────────────────────────────

    suspend fun register(username: String, password: String): Result<AccountUser> =
        auth { api.register(username, password) }

    suspend fun login(username: String, password: String): Result<AccountUser> =
        auth { api.login(username, password) }

    private suspend fun auth(action: suspend () -> AccountApi.Session): Result<AccountUser> {
        val session = withContext(Dispatchers.IO) { runCatching { action() } }
            .getOrElse { return Result.failure(it) }
        saveSession(session.token, session.user)
        // 登录成功立刻推本地 + 拉云端差量：第一次登录就有「登录即同步」的体感
        syncNow()
        return Result.success(session.user)
    }

    /** 0.7.34：登出钩子（AppContainer 注入，用于登出即暂停播放）。 */
    var onLogout: (() -> Unit)? = null

    suspend fun logout() {
        token()?.let { api.logout(it) }
        clearSession()
        onLogout?.invoke()
    }

    /**
     * 启动校验：token 还活着就心跳续期 + 后台同步一次；过期就清会话（静默）。
     */
    fun validateAndSyncOnStart() {
        val current = token() ?: return
        appScope.launch {
            runCatching { api.me(current) }
                .onSuccess { user ->
                    saveUser(user)
                    runCatching { api.heartbeat(current) }
                    runCatching { syncNow() }
                }
                .onFailure { error ->
                    if (error is AccountUnauthorized) clearSession()
                }
        }
    }

    // ── 头像 ────────────────────────────────────────────────

    /**
     * 头像上传：把压缩好的 bytes 直接推到服务端（≤2MB，jpg/png/webp），
     * 成功后把返回的新 URL 存回会话，全 App 立刻用新头像。
     */
    suspend fun uploadAvatar(bytes: ByteArray, fileName: String = "avatar.jpg"): Result<AccountUser> {
        val current = token() ?: return Result.failure(AccountException("未登录"))
        return withContext(Dispatchers.IO) {
            runCatching { api.uploadAvatar(current, bytes, fileName) }
        }.onSuccess { saveUser(it) }
    }

    /**
     * 主页封面上传：服务端存好并返回最新资料（banner 字段已更新），
     * 成功后写回会话，侧边栏和主页头图会立刻换成新封面。
     */
    suspend fun uploadBanner(
        bytes: ByteArray,
        fileName: String = "banner.jpg",
        onProgress: ((sent: Int, total: Int) -> Unit)? = null,
    ): Result<AccountUser> {
        val current = token() ?: return Result.failure(AccountException("未登录"))
        return withContext(Dispatchers.IO) {
            runCatching { api.uploadBanner(current, bytes, fileName, onProgress) }
        }.onSuccess { saveUser(it) }
    }

    // ── 社交 ────────────────────────────────────────────────

    suspend fun friends(): Result<List<UserSummary>> = guarded { api.friends(it) }

    suspend fun friendRequests(): Result<List<FriendRequest>> = guarded { api.friendRequests(it) }

    /** 通知轮询：只拿未读会话和最近好友申请。 */
    suspend fun socialNotify(): Result<SocialNotify> = guarded { api.socialNotify(it) }

    suspend fun searchUsers(keyword: String): Result<List<UserSummary>> =
        withContext(Dispatchers.IO) { runCatching { api.searchUsers(keyword) } }

    suspend fun requestFriend(username: String): Result<String> = guarded { api.friendRequest(it, username) }

    suspend fun handleFriend(username: String, accept: Boolean): Result<String> =
        guarded { api.friendHandle(it, username, accept) }

    suspend fun removeFriend(username: String): Result<Unit> = guarded { api.friendRemove(it, username) }

    /**
     * 延迟提交删除好友：给 UI 留出「撤回」窗口。
     *
     * 定时器挂进程级 [appScope]，页面切走 / 退出不会把删除一起取消；取消返回的 Job
     * 会中止尚未发出的请求（撤回），回调统一切回主线程更新界面。
     */
    fun removeFriendDeferred(
        username: String,
        delayMs: Long,
        onCommitStart: () -> Unit = {},
        onResult: (Result<Unit>) -> Unit = {},
    ): Job = appScope.launch {
        if (delayMs > 0L) delay(delayMs)
        withContext(Dispatchers.Main.immediate) { onCommitStart() }
        val result = removeFriend(username)
        withContext(Dispatchers.Main.immediate) { onResult(result) }
    }

    /** 统一「取 token → IO 线程 → runCatching」的样板，401 时清会话。 */
    private suspend fun <T> guarded(block: suspend (String) -> T): Result<T> {
        val current = token() ?: return Result.failure(AccountException("未登录"))
        return withContext(Dispatchers.IO) { runCatching { block(current) } }
            .onFailure { if (it is AccountUnauthorized) clearSession() }
    }

    // ── 一起听 ─────────────────────────────────────────────

    suspend fun listenCreate(name: String): Result<ListenRoom> = guarded {
        api.listenCreate(it, name).also { room -> _listenRoom.value = room }
    }

    suspend fun listenJoin(code: String): Result<ListenRoom> = guarded {
        api.listenJoin(it, code).also { room -> _listenRoom.value = room }
    }

    suspend fun listenLeave(code: String) {
        val current = token() ?: return
        withContext(Dispatchers.IO) {
            api.listenLeave(current, code)
            _listenRoom.value = null
        }
    }

    suspend fun listenState(code: String?): Result<ListenStateSnapshot> = guarded {
        api.listenState(it, code).also { snapshot -> _listenRoom.value = snapshot.room }
    }

    suspend fun listenPush(
        code: String,
        song: Song?,
        positionMs: Long,
        playing: Boolean,
        durationMs: Long = 0L,
    ): Result<ListenRoom> =
        guarded {
            api.listenPush(
                it,
                code,
                song?.let { s -> CloudLibraryCodec.songToJson(s) },
                positionMs,
                playing,
                durationMs,
            ).also { room -> _listenRoom.value = room }
        }

    suspend fun listenAddSong(code: String, song: Song): Result<ListenRoom> = guarded {
        api.listenAddSong(it, code, CloudLibraryCodec.songToJson(song))
            .also { room -> _listenRoom.value = room }
    }

    suspend fun listenRemoveSong(code: String, index: Int): Result<ListenRoom> = guarded {
        api.listenRemoveSong(it, code, index).also { room -> _listenRoom.value = room }
    }

    suspend fun listenReorder(code: String, songKeys: List<String>): Result<ListenRoom> = guarded {
        api.listenReorder(it, code, songKeys).also { room -> _listenRoom.value = room }
    }

    suspend fun listenSkip(code: String, index: Int): Result<ListenRoom> = guarded {
        api.listenSkip(it, code, index).also { room -> _listenRoom.value = room }
    }

    /**
     * 0.7.77：收听心跳。每隔几秒把「这段时间真的听了几秒」报给服务端，
     * 用来算成员在线状态与本房累计收听时长/次数。失败不弹错、不影响播放。
     */
    suspend fun listenHeartbeat(code: String, incrSeconds: Int): Result<ListenRoom> = guarded {
        api.listenHeartbeat(it, code, incrSeconds.coerceIn(0, 15))
            .also { room -> _listenRoom.value = room }
    }

    /**
     * 0.7.76：跟听不再有开关，全房统一跟房主。旧客户端仍会调 listen-forcefollow，
     * 服务端接受但不再改任何状态；新客户端不再调用它。
     */

    /**
     * 邀请好友进房。
     *
     * 在线那一路走 listen-invite（房间内实时弹邀请卡）；同时落一条持久化邀请
     * （invites.json），对方没开着 App 也能在「消息」里看到，不至于错过。
     */
    suspend fun listenInvite(code: String, username: String, roomName: String = ""): Result<Unit> = guarded { tok ->
        api.listenInvite(tok, code, username)
        runCatching { api.sendRoomInvite(tok, username, code, roomName) }
        Unit
    }

    suspend fun listenInviteHandle(inviteId: String, accept: Boolean): Result<ListenRoom?> = guarded {
        api.listenInviteHandle(it, inviteId, accept)
    }

    /** 接受了邀请就顺手把进程级房间缓存也翻新。 */
    suspend fun acceptListenInvite(invite: ListenInvite): Result<ListenRoom?> {
        val result = listenInviteHandle(invite.id, accept = true)
        result.onSuccess { room -> if (room != null) _listenRoom.value = room }
        return result
    }

    suspend fun listenRooms(): Result<List<ListenRoomBrief>> = guarded { api.listenList(it) }

    // ── 一起听的乐观更新（先让本机看到自己的操作，接口回来再对齐） ──

    /**
     * 本机按意图改一份房间状态。
     *
     * 房间对象是 `_listenRoom` 这一条流，改成什么样子，界面就立刻是什么样子；
     * 之后接口返回 / 5 秒轮询拿到真值，会把这份临时状态覆盖掉。失败时调用方
     * 可以再改回来（或者直接 `listenState` 拉一次真值）。
     */
    fun patchListenRoom(code: String, transform: (ListenRoom) -> ListenRoom) {
        val current = _listenRoom.value ?: return
        if (code.isNotEmpty() && current.code != code) return
        _listenRoom.value = transform(current)
    }

    /** 房主点「上一首/下一首」：标题、进度、播放态先切过去，不等 listen-skip 往返。 */
    fun optimisticSkip(code: String, index: Int) {
        patchListenRoom(code) { room ->
            if (index !in room.queue.indices) return@patchListenRoom room
            room.copy(
                song = null,
                queueIndex = index,
                positionMs = 0L,
                playing = true,
                pushedAtMs = System.currentTimeMillis(),
            )
        }
    }

    /** 加歌：先挂到队尾，队列长度和「加的第一首直接开播」都立刻成立。 */
    fun optimisticQueueAppend(code: String, songs: List<Song>) {
        if (songs.isEmpty()) return
        patchListenRoom(code) { room ->
            val existed = room.queue.map { it.key }.toSet()
            val added = songs.filterNot { it.key in existed }
            if (added.isEmpty()) {
                room
            } else {
                room.copy(
                    queue = room.queue + added,
                    // 空房的第一首加上来就是「正在播这首」，和上面服务端口径保持一致
                    song = room.song ?: added.first(),
                    queueIndex = if (room.song == null && room.queue.isEmpty()) room.queue.size else room.queueIndex,
                    playing = room.playing || (room.song == null && room.queue.isEmpty()),
                    pushedAtMs = if (room.song == null && room.queue.isEmpty()) System.currentTimeMillis() else room.pushedAtMs,
                )
            }
        }
    }

    // ── 社交 / 成就（0.7.35） ──────────────────────────────

    /** 当前 token（未登录 null）。公开主页/游客浏览时要按有无登录走不同口径。 */
    fun currentToken(): String? = token()

    // ── 听歌统计云端备份 ───────────────────────────────────

    suspend fun fetchListeningStats(): Result<List<com.am.music.data.stats.CloudListenStat>> =
        guarded { api.listeningStats(it) }

    suspend fun uploadListeningStats(
        items: List<com.am.music.data.stats.CloudListenStat>,
    ): Result<Int> = guarded { api.uploadListeningStats(it, items) }

    /** 回忆坐标：云端单曲记录，登录且重装后用来恢复完整故事与全站对比。 */
    suspend fun fetchSongMemory(songKey: String): Result<com.am.music.data.stats.CloudSongMemory> =
        guarded { api.songMemory(it, songKey) }

    /** 持久化的房间邀请（服务端 invites.json，跨设备可见）。 */
    suspend fun roomInvitations(): Result<List<RoomInvitation>> = guarded { api.roomInvitations(it) }

    suspend fun sendRoomInvite(username: String, roomId: String, roomName: String): Result<Unit> =
        guarded { api.sendRoomInvite(it, username, roomId, roomName) }

    suspend fun handleRoomInvite(inviteId: String, accept: Boolean): Result<Unit> =
        guarded { api.handleRoomInvite(it, inviteId, accept) }

    /** 接受持久化邀请：标记已接受，再按房间号直接进房（roomId 就是房号）。 */
    suspend fun acceptRoomInvite(invite: RoomInvitation): Result<ListenRoom> {
        handleRoomInvite(invite.id, accept = true)
        return listenJoin(invite.roomId).also { r -> r.onSuccess { _listenRoom.value = it } }
    }

    suspend fun chatConversations(): Result<List<ChatConversation>> = guarded { api.chatConversations(it) }

    suspend fun chatHistory(toUsername: String, before: Long = 0L, limit: Int = 30): Result<ChatHistoryPage> =
        guarded { api.chatHistory(it, toUsername, before, limit) }

    suspend fun sendChat(toUsername: String, text: String, song: Song? = null): Result<Unit> =
        guarded { api.sendChat(it, toUsername, text, song) }

    suspend fun recallChat(toUsername: String, messageId: Long): Result<Unit> =
        guarded { api.recallChat(it, toUsername, messageId) }

    suspend fun markChatRead(toUsername: String): Result<Unit> = guarded { api.markChatRead(it, toUsername) }

    /** 我的听歌成就（徽章 / 统计 / Top 榜单）。成功一次就落盘做本地快照。 */
    suspend fun profileStats(): Result<UserStats> = guarded { api.profileStats(it) }
        .onSuccess { cacheStats(it) }

    /**
     * 成就的「本地秒开」版本（0.7.45）。
     *
     * 顺序：上次云端快照 → 用本地收藏/歌单数 + 注册天数覆盖 → 重算徽章。
     * 从没成功拉过（新装/刚登录）返回 null，由 UI 决定显示什么。
     */
    suspend fun localStats(): UserStats? {
        val base = readStatsCache() ?: return null
        val favorites = runCatching { favoritesRepository.allFavorites().size }.getOrNull()
        val playlists = runCatching { playlistRepository.playlistsOnce().size }.getOrNull()
        val days = runCatching {
            val created = _session.value?.createdAt.orEmpty()
            if (created.isBlank()) return@runCatching null
            val start = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.parse(created.take(19))
            if (start == null) null else {
                ((System.currentTimeMillis() - start.time) / 86_400_000L).toInt().coerceAtLeast(0)
            }
        }.getOrNull()
        return StatsCodec.patchLocal(base, favorites, playlists, days)
    }

    private fun cacheStats(stats: UserStats) {
        runCatching {
            prefs.edit().putString(statsCacheKey(), StatsCodec.toJson(stats).toString()).apply()
        }
    }

    private fun readStatsCache(): UserStats? = runCatching {
        val raw = prefs.getString(statsCacheKey(), null) ?: return null
        UserStats.fromJson(JSONObject(raw))
    }.getOrNull()

    /** 按 uid 分开存：换号登录不能读到上一个人的成就。 */
    private fun statsCacheKey(): String {
        val id = _session.value?.id ?: return "stats_cache_anon"
        return "stats_cache_$id"
    }

    /** 他人公开主页（游客也能看：没有会话就按未登录口径请求）。 */
    suspend fun publicProfile(username: String): Result<PublicProfile> = withContext(Dispatchers.IO) {
        runCatching { api.publicProfile(username, token()) }
    }

    /** 他人听歌成就（对方关闭公开时 listen 为空）。 */
    suspend fun profileStatsOf(username: String): Result<UserStats> = withContext(Dispatchers.IO) {
        runCatching { api.publicProfileStats(username) }
    }

    /** 他人最近在听（未公开返回空表）。 */
    suspend fun publicHistoryOf(username: String, pageSize: Int = 50): Result<List<PublicHistoryItem>> =
        withContext(Dispatchers.IO) { runCatching { api.publicHistory(username, pageSize) } }

    suspend fun visitProfile(username: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching { api.visitProfile(username, token()) }
    }

    suspend fun likeProfile(username: String): Result<Pair<Boolean, Int>> = guarded { api.likeProfile(it, username) }

    suspend fun setHistoryVisibility(on: Boolean): Result<Unit> = guarded { api.setHistoryVisibility(it, on) }

    // ── 主页隐私 / 歌单公开（0.7.81）───────────────────────

    /** 自己的三个隐私开关（读自己主页的 privacy 块，不额外开接口）。 */
    suspend fun profilePrivacy(): Result<ProfilePrivacy> = withContext(Dispatchers.IO) {
        runCatching {
            val me = _session.value?.username ?: throw AccountException("未登录")
            api.publicProfile(me, token()).privacy
        }
    }

    suspend fun updatePrivacy(
        showOnline: Boolean,
        showNowPlaying: Boolean,
        showVisitors: Boolean,
    ): Result<ProfilePrivacy> = guarded {
        api.updatePrivacy(it, showOnline, showNowPlaying, showVisitors)
    }

    /**
     * 公开 / 私有某个歌单。
     *
     * 本地标记先落库（列表与设置页立刻反映），云端接着推；这个歌单还没上云时
     * 服务端会回「歌单不存在」，这时先同步一次把歌单建出来再推第二次。
     */
    suspend fun setPlaylistPublic(localId: Long, public: Boolean): Result<Unit> {
        val current = token() ?: return Result.failure(AccountException("未登录"))
        return withContext(Dispatchers.IO) {
            runCatching {
                playlistRepository.setPublic(localId, public)
                val cloudId = cloudIdFor(localId) ?: CloudLibraryCodec.playlistKey(localId)
                try {
                    api.setPlaylistVisibility(current, cloudId, public)
                } catch (first: Exception) {
                    val missing = (first as? AccountException)?.message?.contains("歌单不存在") == true
                    if (!missing) throw first
                    doSync(current)
                    api.setPlaylistVisibility(current, cloudId, public)
                }
                Unit
            }
        }
    }

    /** 别人公开歌单的曲目（游客也能看；服务端按 is_public 放行）。 */
    suspend fun publicPlaylistSongs(username: String, playlistId: String): Result<List<Song>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val json = api.getPublic(api.playlistSongsUrl(username, playlistId), token().orEmpty())
                val arr = json.optJSONObject("playlist")?.optJSONArray("songs") ?: org.json.JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        CloudLibraryCodec.songFromJson(o)?.let { add(it) }
                    }
                }
            }
        }

    /**
     * 克隆别人公开的歌单（0.7.81）：拉公开曲目 → 本地建一份。
     * 重名自动加「 (2)」，和导入走同一套命名规则。
     */
    suspend fun clonePublicPlaylist(username: String, playlistId: String, name: String): Result<Long> =
        withContext(Dispatchers.IO) {
            runCatching {
                val songs = publicPlaylistSongs(username, playlistId).getOrThrow()
                if (songs.isEmpty()) throw AccountException("这个歌单里没有能导入的歌曲")
                val names = playlistRepository.playlistsOnce().map { it.name }.toMutableSet()
                playlistRepository.createWithSongs(uniqueName(name.ifBlank { "克隆歌单" }, names), songs)
            }
        }

    // ── 在听状态 / 心跳 / 听歌时长（0.7.37） ────────────────

    /**
     * 推一次「当前在听」。歌曲是 [songJson]（服务端 song JSON），
     * [lyric] 传当前高亮行，没歌词就空串。
     * 这是锦上添花的上报，失败不抛给播放链路，只在结果里给个 false。
     */
    suspend fun pushListeningStatus(
        text: String,
        cover: String,
        songJson: JSONObject?,
        lyric: String,
    ): Boolean = guarded { api.updateStatus(it, text, cover, songJson, lyric) }
        .onSuccess { saveUser(it) }
        .isSuccess

    /** 在线心跳：60 秒一次，服务端刷新 last_active（他人主页的「x 分钟前在线」）。 */
    suspend fun heartbeat(): Boolean = guarded { api.heartbeat(it) }.isSuccess

    /**
     * 听歌记录：会话累计听满 20 秒记一条 listen，整首播完再记一条 complete。
     * [listenSec] 是本次新增的秒数，服务端会累到「听歌时长」上。
     *
     * 网络抖动 / 后台被杀时上报会失败，失败的那一段先落盘（[PENDING_HISTORY]），
     * 下次任意一条上报成功、或 App 重新打开时再补传——否则「听歌时长」会凭空少一截，
     * 成就里的「十小时 / 百小时」永远解锁不了。
     */
    suspend fun recordHistory(song: Song, listenSec: Long, completed: Boolean): Boolean {
        val payload = CloudLibraryCodec.songToJson(song).apply {
            put("listenSec", listenSec.coerceAtLeast(0L))
        }
        val ok = guarded { api.recordHistory(it, listOf(payload), completed) }.isSuccess
        if (ok) {
            flushPendingHistory()
        } else {
            enqueuePendingHistory(payload, completed)
        }
        return ok
    }

    /** 补传上次没送出去听歌记录；没有积压时几乎零开销。 */
    suspend fun flushPendingHistory() {
        val current = token() ?: return
        val pending = readPendingHistory()
        if (pending.isEmpty()) return
        val remaining = mutableListOf<Pair<JSONObject, Boolean>>()
        for ((payload, completed) in pending) {
            val sent = withContext(Dispatchers.IO) {
                runCatching { api.recordHistory(current, listOf(payload), completed) }
            }.isSuccess
            if (!sent) remaining += payload to completed
        }
        writePendingHistory(remaining)
    }

    private fun readPendingHistory(): List<Pair<JSONObject, Boolean>> {
        val raw = prefs.getString(PENDING_HISTORY, null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Pair<JSONObject, Boolean>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val song = o.optJSONObject("song") ?: continue
            out += song to o.optBoolean("completed")
        }
        return out
    }

    private fun writePendingHistory(items: List<Pair<JSONObject, Boolean>>) {
        val arr = JSONArray()
        items.takeLast(MAX_PENDING_HISTORY).forEach { (song, completed) ->
            arr.put(JSONObject().put("song", song).put("completed", completed))
        }
        prefs.edit().putString(PENDING_HISTORY, arr.toString()).apply()
    }

    /** 同一首歌积压的多条合并成一条：时长相加，播完标记取或。 */
    private fun enqueuePendingHistory(payload: JSONObject, completed: Boolean) {
        val items = readPendingHistory().toMutableList()
        val key = payload.optString("source") + ":" + payload.optString("id")
        val idx = items.indexOfFirst {
            it.first.optString("source") + ":" + it.first.optString("id") == key
        }
        if (idx >= 0) {
            val (old, oldDone) = items[idx]
            old.put("listenSec", old.optLong("listenSec") + payload.optLong("listenSec"))
            items[idx] = old to (oldDone || completed)
        } else {
            items += payload to completed
        }
        writePendingHistory(items)
    }

    /** 房内聊天：发一条（房内成员）。 */
    suspend fun sendRoomChat(code: String, text: String): Result<RoomChatMessage> =
        guarded { api.sendRoomChat(it, code, text) }

    // ── 资料编辑 ────────────────────────────────────────────

    suspend fun updateProfile(fields: ProfileFields): Result<AccountUser> {
        val current = token() ?: return Result.failure(AccountException("未登录"))
        return withContext(Dispatchers.IO) {
            runCatching { api.updateProfile(current, fields) }
        }.onSuccess { saveUser(it) }
    }

    /**
     * 资料改动的乐观更新：先把本地会话改成目标值（昵称/简介/头像处处立刻变），
     * 接口在后台跑，成功会再 saveUser 一次真值；失败调用方负责回滚或提示。
     */
    fun patchProfile(nickname: String? = null, bio: String? = null, avatar: String? = null, banner: String? = null) {
        val current = _session.value ?: return
        val next = current.copy(
            nickname = nickname ?: current.nickname,
            bio = bio ?: current.bio,
            avatar = avatar ?: current.avatar,
            banner = banner ?: current.banner,
        )
        if (next != current) saveUser(next)
    }

    /** 拉一次服务端真值（乐观更新失败后回滚用）。 */
    suspend fun reloadProfile(): Result<AccountUser> {
        val current = token() ?: return Result.failure(AccountException("未登录"))
        return withContext(Dispatchers.IO) { runCatching { api.me(current) } }
            .onSuccess { saveUser(it) }
    }

    // ── 云端歌单映射与墓碑 ──────────────────────────────────

    /**
     * 云端歌单 id → 本地 roomId 的映射表。推送阶段重建（am_* 全量登记），
     * 导入阶段追加（pl_* 云端歌单）。判断「云端歌单本地有没有」的唯一依据。
     */
    private fun knownMap(): MutableMap<String, Long> {
        val json = runCatching { JSONObject(prefs.getString(KEY_KNOWN_PLAYLISTS, "{}") ?: "{}") }
            .getOrDefault(JSONObject())
        val map = mutableMapOf<String, Long>()
        for (key in json.keys()) map[key] = json.optLong(key)
        return map
    }

    private fun saveKnownMap(map: Map<String, Long>) {
        val json = JSONObject()
        for ((k, v) in map) json.put(k, v)
        prefs.edit().putString(KEY_KNOWN_PLAYLISTS, json.toString()).apply()
    }

    private fun tombstones(): MutableMap<String, String> {
        val json = runCatching { JSONObject(prefs.getString(KEY_TOMBSTONES, "{}") ?: "{}") }
            .getOrDefault(JSONObject())
        val map = mutableMapOf<String, String>()
        for (key in json.keys()) map[key] = json.optString(key)
        return map
    }

    private fun saveTombstones(map: Map<String, String>) {
        val json = JSONObject()
        for ((k, v) in map) json.put(k, v)
        prefs.edit().putString(KEY_TOMBSTONES, json.toString()).apply()
    }

    /**
     * 本地删除了对应云端歌单时调用（删除前问 [cloudIdFor]）：
     * 记墓碑 + 解除映射，下一次同步带给服务端防复活。
     */
    fun recordCloudPlaylistDeletion(cloudId: String) {
        val tomb = tombstones()
        tomb[cloudId] = isoNow()
        saveTombstones(tomb)
        val known = knownMap()
        known.remove(cloudId)
        saveKnownMap(known)
    }

    /** 本地歌单 id → 云端 id（没有映射返回 null）。 */
    fun cloudIdFor(localId: Long): String? =
        knownMap().entries.firstOrNull { it.value == localId }?.key

    // ── 同步引擎 ────────────────────────────────────────────

    suspend fun syncNow(): Result<Unit> {
        val current = token() ?: return Result.failure(AccountException("未登录"))
        return syncMutex.withLock {
            withContext(Dispatchers.IO) {
                runCatching { doSync(current) }
            }
        }.onSuccess {
            val now = System.currentTimeMillis()
            prefs.edit().putLong(KEY_LAST_SYNC, now).apply()
            _syncState.value = _syncState.value.copy(syncing = false, lastError = null, lastSyncAt = now)
        }.onFailure { error ->
            _syncState.value = _syncState.value.copy(
                syncing = false,
                lastError = (error as? AccountException)?.message ?: "同步失败，稍后重试",
            )
            if (error is AccountUnauthorized) clearSession()
        }
    }

    private suspend fun doSync(token: String) {
        _syncState.value = _syncState.value.copy(syncing = true, lastError = null)
        // 先读云端全量（含每个歌单的曲目与 public 标记），再推本地——推送时能把
        // 云端的公开状态/封面/创建时间原样带回去，避免「本地覆盖把公开歌单改成私有」。
        val cloud = api.library(token)
        seedPublicFlags(cloud)
        val merged = api.sync(token, buildLocalLibraryPayload(cloud))
        val imported = importFromCloud(merged)
        _syncState.value = _syncState.value.copy(syncing = false, lastImported = imported)
    }

    /**
     * 0.7.81 升级补种：这一版之前「公开」只存在云端，本地歌单没有这个字段。
     * 每个账号第一次同步时把云端的公开标记灌进本地一次，之后就完全以本地为准
     * （否则用户刚关掉的公开会被云端的旧 true 又顶回来）。
     */
    private suspend fun seedPublicFlags(cloud: CloudLibrary) {
        val key = "public_seeded_" + (_session.value?.id.orEmpty())
        if (prefs.getBoolean(key, false)) return
        val cloudById = cloud.playlists.associateBy { it.id }
        for ((cloudId, localId) in knownMap()) {
            val flag = cloudById[cloudId]?.isPublic ?: continue
            runCatching { playlistRepository.setPublic(localId, flag) }
        }
        prefs.edit().putBoolean(key, true).apply()
    }

    /**
     * 本地库 → 服务端 payload。结构与 normalizeLibrary 的白名单对齐。
     *
     * [cloud] 是同步前读到的云端库：本地歌单若在云端已有对应（am_<id>），
     * 就把 public / cover / createdAt 继承过来；否则按新歌单处理。
     */
    private suspend fun buildLocalLibraryPayload(cloud: CloudLibrary): JSONObject {
        val cloudById = cloud.playlists.associateBy { it.id }
        val playlists = playlistRepository.playlistsOnce()
        val playlistJson = JSONArray()
        val knownNow = mutableMapOf<String, Long>()
        val now = isoNow()
        for (playlist in playlists) {
            val cloudId = CloudLibraryCodec.playlistKey(playlist.id)
            val existing = cloudById[cloudId]
            val songs = playlistRepository.songsOnce(playlist.id)
            val songArray = JSONArray()
            for (song in songs) songArray.put(CloudLibraryCodec.playlistSongToJson(song))
            playlistJson.put(
                JSONObject().apply {
                    put("id", cloudId)
                    put("name", playlist.name)
                    put("createdAt", existing?.createdAt?.takeIf { it > 0 } ?: playlist.createdAt)
                    put("updatedAt", now)
                    // 云端已有的公开歌单：保留公开状态与封面，别让本地这一推把它们变私有
                    put("cover", existing?.cover.orEmpty())
                    // 公开状态以本地为准（设置页随时能改）；升级后第一次同步会先从云端播一次种
                    put("public", playlist.isPublic)
                    put("songs", songArray)
                },
            )
            knownNow[cloudId] = playlist.id
        }
        // 本地删掉的（曾上过云端的）歌单：带墓碑，防并集合并复活
        val tombArray = JSONArray()
        for ((cloudId, deletedAt) in tombstones()) {
            tombArray.put(JSONObject().put("id", cloudId).put("deletedAt", deletedAt))
        }
        saveKnownMap(knownNow)

        val favoritesJson = JSONArray()
        for (favorite in favoritesRepository.allFavorites()) {
            favoritesJson.put(CloudLibraryCodec.favoriteToJson(favorite))
        }
        return JSONObject().apply {
            put("playlists", playlistJson)
            put("favorites", favoritesJson)
            put("deletedPlaylists", tombArray)
            put("deletedPlaylistSongs", JSONArray())
            // 收藏墓碑：本地删过的随推送上云，服务端并集合并时不再把歌复活
            put("deletedFavorites", JSONArray().apply {
                for ((songId, deletedAt) in favoritesRepository.deletedFavoritesOnce()) {
                    put(
                        JSONObject()
                            .put("key", songId)
                            .put("deletedAt", java.time.Instant.ofEpochMilli(deletedAt).toString()),
                    )
                }
            })
        }
    }

    /**
     * 云端 → 本地的差量导入。
     *
     * 曲目直接取自 sync 返回的 playlist.songs（服务端返回完整曲目，与公开状态无关）。
     * 判定「本地没见过」依据 known 映射（推送阶段刚重建，am_* 全在里面）；
     * 墓碑里的跳过。本地还原不了的曲目（其他设备的本地曲）静默丢弃。
     */
    private suspend fun importFromCloud(merged: CloudLibrary): Int {
        val known = knownMap()
        val tomb = tombstones().keys
        val localNames = playlistRepository.playlistsOnce().map { it.name }.toMutableSet()
        var imported = 0
        for (playlist in merged.playlists) {
            if (playlist.id in known) continue
            if (playlist.id in tomb) continue
            val songs = playlist.songs.mapNotNull { CloudLibraryCodec.songFromJson(it) }
            if (songs.isEmpty() && playlist.name.isBlank()) continue
            val name = uniqueName(playlist.name, localNames)
            val localId = playlistRepository.createWithSongs(name, songs, isPublic = playlist.isPublic)
            localNames.add(name)
            known[playlist.id] = localId
            imported++
        }
        if (imported > 0) saveKnownMap(known)

        // 收藏并集：云端有的本地没有的补进来（只补还原得出来的曲）
        val existing = favoritesRepository.allFavorites().map { it.songId }.toMutableSet()
        for (songJson in merged.favoriteSongs) {
            val song = CloudLibraryCodec.songFromJson(songJson) ?: continue
            if (song.key in existing) continue
            val addedAt = CloudLibraryCodec.favoriteAddedAt(songJson)
            val entity = song.toFavoriteEntity()
            favoritesRepository.addFavorite(if (addedAt > 0L) entity.copy(addedAt = addedAt) else entity)
            existing.add(song.key)
        }
        return imported
    }

    /** 同名歌单在墙上分不清：导入时撞名追加「 (2)」「 (3)」。 */
    private fun uniqueName(base: String, existing: MutableSet<String>): String {
        val name = base.trim().ifEmpty { "云端歌单" }
        if (name !in existing) return name
        var index = 2
        while ("$name ($index)" in existing) index++
        return "$name ($index)"
    }
}
