package com.am.music.data.stats

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 回忆坐标：一首歌与你的全部故事。
 *
 * 口径与后端 `handlers_song_memory.go` 对齐：本地按听歌统计桶 + 收藏时间算一份，
 * 登录后再和云端计算结果合并，删除 App / 换设备后仍能完整恢复。
 */
data class SongMemory(
    val songKey: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val coverUrl: String? = null,
    val firstPlayedAt: Long,
    val lastPlayedAt: Long,
    val playCount: Int,
    val totalListenMs: Long,
    val playDays: Int,
    val longestStreakDays: Int,
    val bestDay: String? = null,
    val bestDayPlays: Int = 0,
    val bestDayListenMs: Long = 0L,
    /** 最集中时段的起始小时（0..21），展示为连续 3 小时。 */
    val favoriteHourStart: Int = 0,
    val thisYearPlayCount: Int = 0,
    val monthlyPlayCounts: List<Int> = List(12) { 0 },
)

/** 云端 song-memory 接口的返回；包含本地算不出来的全站超越比例与个人曲库排名。 */
data class CloudSongMemory(
    val songKey: String = "",
    val hasMemory: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val coverUrl: String? = null,
    val firstPlayedAt: Long = 0L,
    val lastPlayedAt: Long = 0L,
    val playCount: Int = 0,
    val totalListenMs: Long = 0L,
    val playDays: Int = 0,
    val longestStreakDays: Int = 0,
    val bestDay: String? = null,
    val bestDayPlays: Int = 0,
    val bestDayListenMs: Long = 0L,
    val favoriteHourStart: Int = 0,
    val liked: Boolean = false,
    val likedAt: Long = 0L,
    val beatPercent: Int = 0,
    val playRank: Int = 0,
    val totalSongs: Int = 0,
) {
    companion object {
        fun fromJson(json: JSONObject): CloudSongMemory {
            return CloudSongMemory(
                songKey = json.optString("songKey"),
                hasMemory = json.optBoolean("hasMemory", false),
                title = json.optString("title"),
                artist = json.optString("artist"),
                album = json.optString("album"),
                coverUrl = json.optString("coverUrl").takeIf { it.isNotBlank() },
                firstPlayedAt = json.optLong("firstPlayedAt", 0L),
                lastPlayedAt = json.optLong("lastPlayedAt", 0L),
                playCount = json.optInt("playCount", 0),
                totalListenMs = json.optLong("totalListenMs", 0L),
                playDays = json.optInt("playDays", 0),
                longestStreakDays = json.optInt("longestStreakDays", 0),
                bestDay = json.optString("bestDay").takeIf { it.isNotBlank() },
                bestDayPlays = json.optInt("bestDayPlays", 0),
                bestDayListenMs = json.optLong("bestDayListenMs", 0L),
                favoriteHourStart = json.optInt("favoriteHourStart", 0).coerceIn(0, 21),
                liked = json.optBoolean("liked", false),
                likedAt = json.optLong("likedAt", 0L),
                beatPercent = json.optInt("beatPercent", 0),
                playRank = json.optInt("playRank", 0),
                totalSongs = json.optInt("totalSongs", 0),
            )
        }
    }
}

/** 页面最终展示的快照：本地明细 + 云端荣誉数据合并后的结果。 */
data class SongMemorySnapshot(
    val memory: SongMemory,
    val liked: Boolean,
    val likedAt: Long,
    val beatPercent: Int = 0,
    val playRank: Int = 0,
    val totalSongs: Int = 0,
    val fromCloud: Boolean = false,
)

object SongMemoryCalculator {

    private const val HOUR_MS = 60 * 60 * 1000L

    fun build(
        records: List<ListenStatRecord>,
        songKey: String,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): SongMemory? {
        val rows = records.filter { it.songKey == songKey && (it.durationMs > 0L || it.playCount > 0) }
        if (rows.isEmpty()) return null

        val metaRow = rows.filter { it.title.isNotBlank() || it.artist.isNotBlank() }
            .maxByOrNull { it.lastPlayedAt }
            ?: rows.maxByOrNull { it.lastPlayedAt }!!
        val cover = rows.sortedByDescending { it.lastPlayedAt }
            .firstNotNullOfOrNull { it.coverUrl?.takeIf { url -> url.isNotBlank() } }
            ?: metaRow.coverUrl?.takeIf { it.isNotBlank() }

        var totalMs = 0L
        var rawPlay = 0
        var maxLast = 0L
        var minFirst = 0L
        val dayPlays = LinkedHashMap<String, Int>()
        val dayMs = LinkedHashMap<String, Long>()
        val hourPlays = IntArray(24)
        val hourMs = LongArray(24)
        val firstBucket = rows.minWithOrNull(compareBy<ListenStatRecord> { it.dayKey }.thenBy { it.hour })

        for (row in rows) {
            totalMs += row.durationMs.coerceAtLeast(0L)
            rawPlay += row.playCount.coerceAtLeast(0)
            if (row.lastPlayedAt > maxLast) maxLast = row.lastPlayedAt
            if (row.firstPlayedAt > 0L && (minFirst == 0L || row.firstPlayedAt < minFirst)) {
                minFirst = row.firstPlayedAt
            }
            dayPlays[row.dayKey] = (dayPlays[row.dayKey] ?: 0) + row.playCount.coerceAtLeast(0)
            dayMs[row.dayKey] = (dayMs[row.dayKey] ?: 0L) + row.durationMs.coerceAtLeast(0L)
            if (row.hour in 0..23) {
                hourPlays[row.hour] += row.playCount.coerceAtLeast(0)
                hourMs[row.hour] += row.durationMs.coerceAtLeast(0L)
            }
        }

        // 旧数据没有 firstPlayedAt：用最早那个桶的 lastPlayedAt（同一小时内的最后播放时刻）近似。
        val fallbackFirst = firstBucket?.let { row ->
            if (row.lastPlayedAt > 0L) row.lastPlayedAt else bucketStartMs(row, zoneId)
        } ?: 0L
        val firstPlayedAt = when {
            minFirst > 0L && fallbackFirst > 0L -> minOf(minFirst, fallbackFirst)
            minFirst > 0L -> minFirst
            else -> fallbackFirst
        }
        val playCount = if (rawPlay > 0) rawPlay else if (totalMs > 0L) 1 else 0

        var bestDay: String? = null
        var bestDayPlays = 0
        var bestDayListen = 0L
        val usePlays = playCount > 0 && dayPlays.values.any { it > 0 }
        for ((day, ms) in dayMs) {
            val plays = dayPlays[day] ?: 0
            val better = bestDay == null || if (usePlays) {
                plays > bestDayPlays || (plays == bestDayPlays && ms > bestDayListen)
            } else {
                ms > bestDayListen
            }
            if (better) {
                bestDay = day
                bestDayPlays = plays
                bestDayListen = ms
            }
        }

        val streak = longestStreak(dayMs.keys)

        val hasPlayScore = hourPlays.any { it > 0 }
        var hourStart = 0
        var bestScore = -1L
        var bestWindowPlays = -1
        for (start in 0..21) {
            var plays = 0
            var ms = 0L
            for (h in start until start + 3) {
                plays += hourPlays[h]
                ms += hourMs[h]
            }
            val score = if (hasPlayScore) plays.toLong() else ms
            if (score > bestScore || (score == bestScore && plays > bestWindowPlays)) {
                bestScore = score
                bestWindowPlays = plays
                hourStart = start
            }
        }

        val year = Instant.ofEpochMilli(nowMs).atZone(zoneId).year
        val monthly = IntArray(12)
        for (row in rows) {
            val date = parseDay(row.dayKey) ?: continue
            if (date.year == year && row.playCount > 0) {
                monthly[date.monthValue - 1] += row.playCount
            }
        }

        return SongMemory(
            songKey = songKey,
            title = metaRow.title.trim().ifBlank { "未知歌曲" },
            artist = metaRow.artist.trim().ifBlank { "未知歌手" },
            album = metaRow.album.trim(),
            coverUrl = cover,
            firstPlayedAt = firstPlayedAt,
            lastPlayedAt = maxLast,
            playCount = playCount,
            totalListenMs = totalMs,
            playDays = dayMs.keys.size,
            longestStreakDays = streak,
            bestDay = bestDay,
            bestDayPlays = bestDayPlays,
            bestDayListenMs = bestDayListen,
            favoriteHourStart = hourStart,
            thisYearPlayCount = monthly.sum(),
            monthlyPlayCounts = monthly.toList(),
        )
    }

    fun merge(
        local: SongMemory?,
        remote: CloudSongMemory?,
        favoriteAddedAt: Long = 0L,
    ): SongMemorySnapshot? {
        val cloud = remote?.takeIf { it.hasMemory || it.playCount > 0 || it.totalListenMs > 0 || it.firstPlayedAt > 0 }
        if (local == null && cloud == null) return null

        val memory = if (local != null && cloud != null) {
            val remoteBest = cloud.bestDay?.let {
                BestDay(it, cloud.bestDayPlays, cloud.bestDayListenMs)
            }
            val localBest = local.bestDay?.let {
                BestDay(it, local.bestDayPlays, local.bestDayListenMs)
            }
            val useRemoteBest = when {
                remoteBest == null -> false
                localBest == null -> true
                remoteBest.plays != localBest.plays -> remoteBest.plays > localBest.plays
                remoteBest.ms != localBest.ms -> remoteBest.ms > localBest.ms
                else -> false
            }
            val chosenBest = if (useRemoteBest) remoteBest else localBest
            local.copy(
                title = local.title.ifBlank { cloud.title },
                artist = local.artist.ifBlank { cloud.artist },
                album = local.album.ifBlank { cloud.album },
                coverUrl = local.coverUrl?.takeIf { it.isNotBlank() } ?: cloud.coverUrl,
                firstPlayedAt = earlierPositive(local.firstPlayedAt, cloud.firstPlayedAt),
                lastPlayedAt = maxOf(local.lastPlayedAt, cloud.lastPlayedAt),
                playCount = maxOf(local.playCount, cloud.playCount),
                totalListenMs = maxOf(local.totalListenMs, cloud.totalListenMs),
                playDays = maxOf(local.playDays, cloud.playDays),
                longestStreakDays = maxOf(local.longestStreakDays, cloud.longestStreakDays),
                bestDay = chosenBest?.day,
                bestDayPlays = chosenBest?.plays ?: 0,
                bestDayListenMs = chosenBest?.ms ?: 0L,
            )
        } else {
            local ?: SongMemory(
                songKey = cloud!!.songKey,
                title = cloud.title.trim().ifBlank { "未知歌曲" },
                artist = cloud.artist.trim().ifBlank { "未知歌手" },
                album = cloud.album,
                coverUrl = cloud.coverUrl,
                firstPlayedAt = cloud.firstPlayedAt,
                lastPlayedAt = cloud.lastPlayedAt,
                playCount = cloud.playCount,
                totalListenMs = cloud.totalListenMs,
                playDays = cloud.playDays,
                longestStreakDays = cloud.longestStreakDays,
                bestDay = cloud.bestDay,
                bestDayPlays = cloud.bestDayPlays,
                bestDayListenMs = cloud.bestDayListenMs,
                favoriteHourStart = cloud.favoriteHourStart,
            )
        }
        val likedAt = when {
            favoriteAddedAt > 0L -> favoriteAddedAt
            cloud != null && cloud.likedAt > 0L -> cloud.likedAt
            else -> 0L
        }
        return SongMemorySnapshot(
            memory = memory,
            liked = favoriteAddedAt > 0L || cloud?.liked == true,
            likedAt = likedAt,
            beatPercent = cloud?.beatPercent ?: 0,
            playRank = cloud?.playRank ?: 0,
            totalSongs = cloud?.totalSongs ?: 0,
            fromCloud = cloud != null,
        )
    }

    private data class BestDay(val day: String, val plays: Int, val ms: Long)

    private fun earlierPositive(a: Long, b: Long): Long = when {
        a > 0L && b > 0L -> minOf(a, b)
        a > 0L -> a
        else -> b
    }

    private fun bucketStartMs(row: ListenStatRecord, zoneId: ZoneId): Long {
        val date = parseDay(row.dayKey) ?: return row.lastPlayedAt
        return date.atTime(row.hour.coerceIn(0, 23), 0).atZone(zoneId).toInstant().toEpochMilli()
    }

    private fun parseDay(dayKey: String): LocalDate? =
        runCatching { LocalDate.parse(dayKey) }.getOrNull()

    private fun longestStreak(days: Set<String>): Int {
        val dates = days.mapNotNull { parseDay(it) }.distinct().sorted()
        if (dates.isEmpty()) return 0
        var best = 1
        var current = 1
        for (i in 1 until dates.size) {
            current = if (dates[i].toEpochDay() - dates[i - 1].toEpochDay() == 1L) current + 1 else 1
            if (current > best) best = current
        }
        return best
    }
}

/** 供 UI 使用：把 CloudSongMemory 按小时转换，避免界面直接依赖 JSON。 */
fun CloudSongMemory.favoriteHourRange(): IntRange = favoriteHourStart until favoriteHourStart + 3
