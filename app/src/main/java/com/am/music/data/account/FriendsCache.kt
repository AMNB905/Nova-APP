package com.am.music.data.account

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 好友列表本地快照：上次成功拉到的好友存 SharedPreferences，
 * 进页面先铺快照（秒开），网络回来再覆盖；拉取失败也不至于白屏。
 * 存的是精简 JSON（复用 UserSummary 的 parse/emit），好友列表就几十行，体积可忽略。
 *
 * 0.7.65：多一层进程内快照。启动时后台把磁盘读进内存，进页首帧直接取内存，
 * 组合期不再碰磁盘（冷启动第一次读 SharedPreferences 的 IO 也挪走了）。
 */
class FriendsCache(context: Context) {

    private val prefs = context.getSharedPreferences("friends_snapshot", Context.MODE_PRIVATE)

    @Volatile
    private var memory: List<UserSummary>? = null

    @Volatile
    private var requestsMemory: List<FriendRequest>? = null

    /** 首帧用：内存里有就直接给，没有才退回磁盘（并顺手填内存）。 */
    fun cached(): List<UserSummary> = memory ?: load().also { memory = it }

    /** 启动预热：在 IO 线程把磁盘快照读进内存，进页时零 IO。 */
    fun warmUp() {
        if (memory == null) memory = load()
        if (requestsMemory == null) requestsMemory = loadRequests()
    }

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
        memory = list
        runCatching {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            prefs.edit().putString(KEY, arr.toString()).apply()
        }
    }

    // ── 好友申请也留一份：否则「好友申请」这一段要等网络回来才冒出来，列表会往下跳一下 ──

    fun cachedRequests(): List<FriendRequest> = requestsMemory ?: loadRequests().also { requestsMemory = it }

    fun loadRequests(): List<FriendRequest> = runCatching {
        val raw = prefs.getString(KEY_REQUESTS, null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { index ->
            arr.optJSONObject(index)?.let { json ->
                runCatching {
                    FriendRequest(
                        fromUid = json.optString("fromUid"),
                        username = json.optString("username"),
                        nickname = json.optString("nickname"),
                        avatar = json.optString("avatar"),
                        ts = json.optLong("ts"),
                    )
                }.getOrNull()
            }
        }
    }.getOrDefault(emptyList())

    fun saveRequests(list: List<FriendRequest>) {
        requestsMemory = list
        runCatching {
            val arr = JSONArray()
            list.forEach { req ->
                arr.put(
                    JSONObject()
                        .put("fromUid", req.fromUid)
                        .put("username", req.username)
                        .put("nickname", req.nickname)
                        .put("avatar", req.avatar)
                        .put("ts", req.ts),
                )
            }
            prefs.edit().putString(KEY_REQUESTS, arr.toString()).apply()
        }
    }

    /** 登出清快照：换账号登录不能看到上一个号的好友。 */
    fun clear() {
        memory = emptyList()
        requestsMemory = emptyList()
        prefs.edit().remove(KEY).remove(KEY_REQUESTS).apply()
    }

    private companion object {
        const val KEY = "friends_json"
        const val KEY_REQUESTS = "friend_requests_json"
    }
}

/**
 * 好友头像本地缓存（filesDir/avatars，按 uid 命名）：
 * - 好友列表只认本地文件，零网络、秒开；
 * - 启动 / 拉到好友列表后后台批量补齐（[prefetchAll]），不再等「进过谁的主页」才下载；
 * - 进对方主页时再按 URL 校验刷新一次，头像换了能跟上。
 */
class AvatarCache(context: Context) {

    private val dir = File(context.filesDir, "avatars").apply { mkdirs() }
    private val urls = context.getSharedPreferences("avatar_urls", Context.MODE_PRIVATE)

    /** uid → 本地文件。列表滚动时不再反复 stat 磁盘。 */
    private val memo = java.util.concurrent.ConcurrentHashMap<String, File>()

    /** 列表展示用的图片源：有本地缓存给文件（快），没有退回远端 URL。 */
    fun displayModel(uid: String, remote: String): Any =
        localFile(uid) ?: remote

    fun localFile(uid: String): File? {
        if (uid.isBlank()) return null
        memo[uid]?.let { file ->
            if (file.exists() && file.length() > 0) return file
            memo.remove(uid)
        }
        val file = File(dir, "$uid.img")
        if (file.exists() && file.length() > 0) {
            memo[uid] = file
            return file
        }
        return null
    }

    /** 本地已有同一 URL 的图，就不必再下。 */
    fun hasCurrent(uid: String, url: String): Boolean =
        url.isNotBlank() && localFile(uid) != null && urls.getString(uid, null) == url

    /**
     * 刷新某人的头像：URL 没变且本地已有就跳过，
     * 否则下载一份覆盖本地文件——之后列表/邀请弹窗都直接复用这一份。
     */
    suspend fun refresh(uid: String, url: String) {
        if (uid.isBlank() || url.isBlank()) return
        val file = File(dir, "$uid.img")
        if (file.exists() && file.length() > 0 && urls.getString(uid, null) == url) {
            memo[uid] = file
            return
        }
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
                    if (tmp.renameTo(file)) memo[uid] = file else tmp.delete()
                    urls.edit().putString(uid, url).apply()
                }
                conn.disconnect()
            }
        }
    }

    /** 好友列表的批量预热：最多 3 路并发，缺一张补一张。 */
    suspend fun prefetchAll(list: List<UserSummary>) {
        prefetchPairs(list.map { it.id to it.avatar })
    }

    /** 批量预热（uid + 头像 URL 对）：好友申请、邀请弹窗这类非 UserSummary 的数据也能用。 */
    suspend fun prefetchPairs(pairs: List<Pair<String, String>>) {
        val pending = pairs
            .filter { (uid, url) -> uid.isNotBlank() && url.isNotBlank() }
            .distinctBy { it.first }
            .filterNot { (uid, url) -> hasCurrent(uid, url) }
        if (pending.isEmpty()) return
        coroutineScope {
            val slots = Semaphore(3)
            pending.map { (uid, url) ->
                async { slots.withPermit { refresh(uid, url) } }
            }.awaitAll()
        }
    }
}

/**
 * 主页本地快照：上次打开某人主页拿到的资料整体落盘，下次进页先用它铺满首帧。
 * 自己的主页额外有会话兜底（[accountUserProfile]），第一次打开也不等接口。
 */
class ProfileSnapshotCache(context: Context) {

    private val prefs = context.getSharedPreferences("profile_snapshot", Context.MODE_PRIVATE)
    private val memo = HashMap<String, PublicProfile>()

    fun load(username: String): PublicProfile? {
        if (username.isBlank()) return null
        val key = keyOf(username)
        memo[key]?.let { return it }
        return runCatching {
            prefs.getString(key, null)?.let { PublicProfile.fromJson(JSONObject(it)) }
        }.getOrNull()?.also { memo[key] = it }
    }

    fun save(username: String, profile: PublicProfile) {
        if (username.isBlank()) return
        val key = keyOf(username)
        memo[key] = profile
        runCatching { prefs.edit().putString(key, profile.toSnapshotJson()).apply() }
    }

    fun clear() {
        memo.clear()
        prefs.edit().clear().apply()
    }

    private fun keyOf(username: String) = "u:" + username.trim().lowercase()
}

/** 用自己的登录资料拼一份主页快照：自己的主页不联网也能直接铺满。 */fun accountUserProfile(user: AccountUser): PublicProfile = PublicProfile(
    id = user.id,
    username = user.username,
    nickname = user.nickname,
    avatar = user.avatar,
    bio = user.bio,
    statusEmoji = user.statusEmoji,
    statusText = user.statusText,
    statusCover = "",
    statusSongJson = "",
    banner = user.banner,
    wallpaper = user.wallpaper,
    createdAt = user.createdAt,
    favoritesCount = user.favoritesCount,
    playlistsCount = user.playlistsCount,
    friendsCount = user.friendsCount,
    likesCount = user.likesCount,
    visitsCount = 0,
    listenPlayCount = 0,
    listenSec = 0,
    listenSongs = 0,
    visitors = emptyList(),
    publicPlaylists = emptyList(),
    friendStatus = "self",
    online = true,
    lastActiveAt = "",
    historyPublic = true,
    isLiked = false,
)

/** 快照 + 最新登录资料：自己的主页优先用会话里的昵称/头像/简介，统计仍用快照的。 */
fun PublicProfile.withAccountIdentity(user: AccountUser): PublicProfile = copy(
    id = user.id,
    username = user.username,
    nickname = user.nickname,
    avatar = user.avatar,
    bio = user.bio,
    statusEmoji = user.statusEmoji,
    statusText = user.statusText,
    banner = user.banner,
    wallpaper = user.wallpaper,
)

/** 主页快照落盘格式：与 [PublicProfile.fromJson] 的线上结构保持一致，读回来不用另写解析。 */fun PublicProfile.toSnapshotJson(): String = JSONObject()
    .put("id", id)
    .put("username", username)
    .put("nickname", nickname)
    .put("avatar", avatar)
    .put("bio", bio)
    .put("statusEmoji", statusEmoji)
    .put("statusText", statusText)
    .put("statusCover", statusCover)
    .put("statusSong", statusSongJson)
    .put("banner", banner)
    .put("wallpaper", wallpaper)
    .put("createdAt", createdAt)
    .put("friendStatus", friendStatus)
    .put("lastActiveAt", lastActiveAt)
    .put("online", online)
    .put("historyPublic", historyPublic)
    .put("isLiked", isLiked)
    .put("stats", JSONObject().put("favorites", favoritesCount).put("playlists", playlistsCount))
    .put(
        "social",
        JSONObject()
            .put("friendsCount", friendsCount)
            .put("likes", likesCount)
            .put("visits", visitsCount),
    )
    .put(
        "listen",
        JSONObject()
            .put("playCount", listenPlayCount)
            .put("listenSec", listenSec)
            .put("totalSongs", listenSongs),
    )
    .toString()
