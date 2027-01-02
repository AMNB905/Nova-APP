package com.am.music.data.stats

import android.content.Context
import com.am.music.data.account.AccountManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 听歌统计云端同步。
 *
 * - 登录 / 启动 / 进入统计页时拉一次云端全量快照，与本地按桶取较大时长合并；
 * - 播放期间本地落库后延迟上报发生变化的桶，服务端同口径取较大值，重试幂等；
 * - 本地原始数据按账号隔离：换号登录会清掉上一个账号的本机统计，再从云端恢复新账号的数据。
 *
 * 重装 App 后本地为空，登录同一账号即可从云端把历史统计完整拉回来。
 */
class ListeningStatsSync(
    context: Context,
    private val accounts: AccountManager,
    private val repository: ListeningStatsRepository,
    private val scope: CoroutineScope,
) {
    private val prefs = context.getSharedPreferences("am_listening_stats_sync", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val started = AtomicBoolean(false)
    private val retryScheduled = AtomicBoolean(false)
    private data class RemoteState(
        val durationMs: Long = 0L,
        val playCount: Int = 0,
        val firstPlayedAt: Long = 0L,
    )
    private val remoteStates = HashMap<Triple<String, Int, String>, RemoteState>()
    private var remoteOwner: String? = null

    @Volatile
    private var lastFullSyncAt = 0L

    fun start() {
        if (!started.compareAndSet(false, true)) return
        // 会话就绪/切换时拉云端快照；退出登录只清内存映射，保留本机数据等同一账号回来。
        scope.launch {
            accounts.session
                .map { it?.id.orEmpty() }
                .distinctUntilChanged()
                .collect { uid ->
                    if (uid.isBlank()) {
                        mutex.withLock {
                            remoteOwner = null
                            remoteStates.clear()
                            lastFullSyncAt = 0L
                        }
                    } else {
                        scope.launch { syncAll() }
                    }
                }
        }
        // 播放期间每落一次库都会推送 records；collectLatest 做防抖，安静下来后只补传差异桶。
        scope.launch {
            repository.records.collectLatest {
                if (!accounts.isLoggedIn) return@collectLatest
                delay(PUSH_DEBOUNCE_MS)
                pushPending()
            }
        }
    }

    /** 进入统计页时调用：短时间内重复进入不重复拉全量。 */
    suspend fun syncIfStale(maxAgeMs: Long = STATS_PAGE_STALE_MS) {
        if (System.currentTimeMillis() - lastFullSyncAt < maxAgeMs) return
        syncAll()
    }

    /** 全量同步：拉云端 -> 合并到本地 -> 把本地比云端新的桶补传上去。 */
    suspend fun syncAll() {
        mutex.withLock {
            val uid = accounts.session.value?.id?.takeIf { it.isNotBlank() } ?: return@withLock
            if (accounts.currentToken() == null) return@withLock
            ensureOwnerLocked(uid)
            repository.flush()
            val remote = accounts.fetchListeningStats().getOrNull() ?: return@withLock
            if (accounts.session.value?.id != uid) return@withLock
            repository.mergeRemote(remote)

            remoteStates.clear()
            for (item in remote) {
                remoteStates[item.key] = RemoteState(item.durationMs, item.playCount, item.firstPlayedAt)
            }
            remoteOwner = uid
            lastFullSyncAt = System.currentTimeMillis()
            uploadDiffLocked(uid, repository.allRecords())
        }
    }

    /** 只补传本地比云端新的桶，不重新拉全量列表。 */
    suspend fun pushPending() {
        val uid = accounts.session.value?.id?.takeIf { it.isNotBlank() } ?: return
        val needsFull = mutex.withLock { remoteOwner != uid }
        if (needsFull) {
            syncAll()
            return
        }
        mutex.withLock {
            if (accounts.session.value?.id != uid || accounts.currentToken() == null) return@withLock
            ensureOwnerLocked(uid)
            if (remoteOwner != uid) return@withLock
            if (!uploadDiffLocked(uid, repository.allRecords())) {
                scheduleRetry()
            }
        }
    }

    /** 由调用方持锁调用。返回是否全部上传成功。 */
    private suspend fun uploadDiffLocked(uid: String, local: List<ListenStatRecord>): Boolean {
        val diff = local
            .filter { item ->
                val remote = remoteStates[item.key]
                remote == null ||
                    item.durationMs > remote.durationMs ||
                    item.playCount > remote.playCount ||
                    (item.firstPlayedAt > 0L && (remote.firstPlayedAt == 0L || item.firstPlayedAt < remote.firstPlayedAt))
            }
            .map { it.toCloud() }
        if (diff.isEmpty()) return true
        for (chunk in diff.chunked(UPLOAD_BATCH_SIZE)) {
            val uploaded = accounts.uploadListeningStats(chunk).getOrNull() ?: return false
            if (accounts.session.value?.id != uid) return false
            if (uploaded <= 0) return false
            // 服务端按时长/次数取 GREATEST、首次播放取最早值，成功即可推进远端基准。
            for (item in chunk) {
                val prev = remoteStates[item.key]
                val first = when {
                    prev != null && prev.firstPlayedAt > 0L && item.firstPlayedAt > 0L ->
                        minOf(prev.firstPlayedAt, item.firstPlayedAt)
                    prev != null && prev.firstPlayedAt > 0L -> prev.firstPlayedAt
                    else -> item.firstPlayedAt
                }
                remoteStates[item.key] = RemoteState(
                    durationMs = maxOf(prev?.durationMs ?: 0L, item.durationMs),
                    playCount = maxOf(prev?.playCount ?: 0, item.playCount),
                    firstPlayedAt = first,
                )
            }
        }
        return true
    }

    private suspend fun ensureOwnerLocked(uid: String) {
        val saved = prefs.getString(KEY_OWNER, "").orEmpty()
        if (saved == uid) return
        if (saved.isNotBlank()) {
            // 换号：本机统计属于上一个账号，清掉后再从当前账号云端恢复，避免串号。
            repository.clear()
        }
        prefs.edit().putString(KEY_OWNER, uid).apply()
        remoteStates.clear()
        remoteOwner = null
        lastFullSyncAt = 0L
    }

    private fun scheduleRetry() {
        if (!retryScheduled.compareAndSet(false, true)) return
        scope.launch {
            delay(RETRY_DELAY_MS)
            retryScheduled.set(false)
            if (accounts.isLoggedIn) pushPending()
        }
    }

    private companion object {
        const val PUSH_DEBOUNCE_MS = 6_000L
        const val RETRY_DELAY_MS = 30_000L
        const val STATS_PAGE_STALE_MS = 60_000L
        const val UPLOAD_BATCH_SIZE = 500
        const val KEY_OWNER = "stats_owner_uid"
    }
}
