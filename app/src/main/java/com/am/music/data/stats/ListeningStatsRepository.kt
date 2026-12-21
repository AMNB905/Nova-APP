package com.am.music.data.stats

import android.net.Uri
import com.am.music.data.db.ListenStatEntity
import com.am.music.data.db.ListeningStatsDao
import com.am.music.data.model.Song
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId

/**
 * 听歌统计本地仓库。
 *
 * 播放采集器每秒钟报一小段时长，先在内存里按「日期 + 小时 + 歌曲」合并，
 * 最多攒 [FLUSH_INTERVAL_MS] 再写一次数据库，避免一秒一条写放大；
 * 暂停、切歌时由采集器强制落库，App 被杀最多丢最后几秒。
 */
class ListeningStatsRepository(
    private val dao: ListeningStatsDao,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) {
    private data class PendingKey(val dayKey: String, val hour: Int, val songKey: String)

    private data class PendingEntry(
        var song: Song,
        val dayKey: String,
        val hour: Int,
        var durationMs: Long,
        var lastPlayedAt: Long,
    )

    private val mutex = Mutex()
    private val pending = LinkedHashMap<PendingKey, PendingEntry>()
    private var lastFlushWallMs = 0L

    /** 全量聚合记录；页面按周期/日期在内存里筛，避免每次切日期都查一次库。 */
    val records: Flow<List<ListenStatRecord>> = dao.observeAll().map { rows ->
        rows.map { it.toRecord() }
    }

    suspend fun record(
        song: Song,
        deltaMs: Long,
        atWallMs: Long = System.currentTimeMillis(),
        forceFlush: Boolean = false,
    ) {
        if (deltaMs <= 0L || song.key.isBlank()) return
        mutex.withLock {
            val zoned = Instant.ofEpochMilli(atWallMs).atZone(zoneId)
            val dayKey = zoned.toLocalDate().toString()
            val hour = zoned.hour
            val key = PendingKey(dayKey, hour, song.key)
            val existing = pending[key]
            if (existing == null) {
                pending[key] = PendingEntry(
                    song = song,
                    dayKey = dayKey,
                    hour = hour,
                    durationMs = deltaMs,
                    lastPlayedAt = atWallMs,
                )
            } else {
                existing.song = song
                existing.durationMs += deltaMs
                existing.lastPlayedAt = atWallMs
            }
            if (forceFlush || atWallMs - lastFlushWallMs >= FLUSH_INTERVAL_MS) {
                flushLocked()
            }
        }
    }

    suspend fun flush() {
        mutex.withLock { flushLocked() }
    }

    suspend fun clear() {
        mutex.withLock {
            pending.clear()
            lastFlushWallMs = 0L
        }
        dao.clear()
    }

    private suspend fun flushLocked() {
        val now = System.currentTimeMillis()
        if (pending.isEmpty()) {
            lastFlushWallMs = now
            return
        }
        val entries = pending.values.toList()
        pending.clear()
        try {
            for (entry in entries) {
                val song = entry.song
                dao.addDuration(
                    dayKey = entry.dayKey,
                    hour = entry.hour,
                    songKey = song.key,
                    title = song.title.trim().ifBlank { "未知歌曲" },
                    artist = song.artist.trim().ifBlank { "未知歌手" },
                    album = song.album,
                    coverUrl = song.artworkUri?.toString(),
                    uri = song.uri.toString().takeIf { song.uri != Uri.EMPTY },
                    deltaMs = entry.durationMs,
                    lastPlayedAt = entry.lastPlayedAt,
                )
            }
            lastFlushWallMs = now
        } catch (_: Throwable) {
            // 写库短暂失败就把这批数据放回内存，下一拍再试，不让统计循环中断。
            for (entry in entries) {
                val key = PendingKey(entry.dayKey, entry.hour, entry.song.key)
                val existing = pending[key]
                if (existing == null) {
                    pending[key] = entry
                } else {
                    existing.song = entry.song
                    existing.durationMs += entry.durationMs
                    existing.lastPlayedAt = maxOf(existing.lastPlayedAt, entry.lastPlayedAt)
                }
            }
            lastFlushWallMs = now
        }
    }

    private companion object {
        const val FLUSH_INTERVAL_MS = 5_000L
    }
}

internal fun ListenStatEntity.toRecord(): ListenStatRecord = ListenStatRecord(
    dayKey = dayKey,
    hour = hour,
    songKey = songKey,
    title = title,
    artist = artist,
    album = album,
    coverUrl = coverUrl,
    durationMs = durationMs,
    lastPlayedAt = lastPlayedAt,
)