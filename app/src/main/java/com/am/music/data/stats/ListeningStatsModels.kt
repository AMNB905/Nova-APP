package com.am.music.data.stats

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** 统计周期：日 / 周 / 月 / 年。 */
enum class StatsPeriod(val label: String) {
    DAY("日"),
    WEEK("周"),
    MONTH("月"),
    YEAR("年"),
}

/** 统计页消费的一条聚合记录（与 Room 实体解耦，便于单测）。 */
data class ListenStatRecord(
    val dayKey: String,
    val hour: Int,
    val songKey: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val coverUrl: String? = null,
    val durationMs: Long,
    val lastPlayedAt: Long,
    val playCount: Int = 0,
    val firstPlayedAt: Long = 0,
)

/** 单曲本机听歌统计摘要（歌曲百科「听歌记录」用）。 */
data class SongListenSummary(
    val totalListenMs: Long,
    val firstPlayedAt: Long,
    val lastPlayedAt: Long,
    val playCount: Int = 0,
)

/** 统计桶主键：日期 + 小时 + 歌曲。 */
val ListenStatRecord.key: Triple<String, Int, String>
    get() = Triple(dayKey, hour, songKey)

/** 云端听歌统计桶：字段与本地 [ListenStatEntity] 对齐，仅去掉不参与统计的 uri。 */
data class CloudListenStat(
    val dayKey: String,
    val hour: Int,
    val songKey: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val coverUrl: String? = null,
    val durationMs: Long,
    val lastPlayedAt: Long,
    val playCount: Int = 0,
    val firstPlayedAt: Long = 0,
) {
    val key: Triple<String, Int, String> get() = Triple(dayKey, hour, songKey)
}

fun ListenStatRecord.toCloud(): CloudListenStat = CloudListenStat(
    dayKey = dayKey,
    hour = hour,
    songKey = songKey,
    title = title,
    artist = artist,
    album = album,
    coverUrl = coverUrl,
    durationMs = durationMs,
    lastPlayedAt = lastPlayedAt,
    playCount = playCount,
    firstPlayedAt = firstPlayedAt,
)

fun CloudListenStat.toRecord(): ListenStatRecord = ListenStatRecord(
    dayKey = dayKey,
    hour = hour,
    songKey = songKey,
    title = title,
    artist = artist,
    album = album,
    coverUrl = coverUrl,
    durationMs = durationMs,
    lastPlayedAt = lastPlayedAt,
    playCount = playCount,
    firstPlayedAt = firstPlayedAt,
)

data class StatsDateRange(val start: LocalDate, val end: LocalDate)

data class StatsRankItem(
    val key: String,
    val title: String,
    val subtitle: String?,
    val coverUrl: String?,
    val durationMs: Long,
)

/** 页面一次计算所需的全部统计结果；切日期/周期都在内存里重算，不需要重新查库。 */
data class ListeningStats(
    val period: StatsPeriod,
    val anchor: LocalDate,
    val today: LocalDate,
    val rangeLabel: String,
    val totalLabel: String,
    val totalDurationMs: Long,
    val hourlyMs: List<Long>,
    /** 近 30 天（含今天）每天各小时的平均听歌时长，画在环形图内圈。 */
    val average30dHourlyMs: List<Double>,
    val mostActiveHour: Int?,
    val topSongs: List<StatsRankItem>,
) {
    val isEmpty: Boolean get() = totalDurationMs <= 0L
}

/** 周从周一开始，对齐国内习惯；跨年周也是完整的周一到周日。 */
fun StatsPeriod.rangeFor(anchor: LocalDate): StatsDateRange = when (this) {
    StatsPeriod.DAY -> StatsDateRange(anchor, anchor)
    StatsPeriod.WEEK -> {
        val start = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        StatsDateRange(start, start.plusDays(6))
    }
    StatsPeriod.MONTH -> StatsDateRange(
        anchor.withDayOfMonth(1),
        anchor.with(TemporalAdjusters.lastDayOfMonth()),
    )
    StatsPeriod.YEAR -> StatsDateRange(
        LocalDate.of(anchor.year, 1, 1),
        LocalDate.of(anchor.year, 12, 31),
    )
}

/** 把任意日期归到所在周期起点，避免 1 月 31 日加一个月跳成 3 月这类问题。 */
fun StatsPeriod.normalize(anchor: LocalDate): LocalDate = when (this) {
    StatsPeriod.DAY -> anchor
    StatsPeriod.WEEK -> anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    StatsPeriod.MONTH -> anchor.withDayOfMonth(1)
    StatsPeriod.YEAR -> LocalDate.of(anchor.year, 1, 1)
}

fun StatsPeriod.shift(anchor: LocalDate, steps: Int): LocalDate = normalize(anchor).let { base ->
    when (this) {
        StatsPeriod.DAY -> base.plusDays(steps.toLong())
        StatsPeriod.WEEK -> base.plusWeeks(steps.toLong())
        StatsPeriod.MONTH -> base.plusMonths(steps.toLong())
        StatsPeriod.YEAR -> base.plusYears(steps.toLong())
    }
}

fun StatsPeriod.isCurrent(anchor: LocalDate, today: LocalDate): Boolean =
    rangeFor(anchor).start == rangeFor(today).start

fun StatsPeriod.canGoNext(anchor: LocalDate, today: LocalDate): Boolean =
    rangeFor(anchor).start < rangeFor(today).start

fun rangeLabel(period: StatsPeriod, anchor: LocalDate, today: LocalDate): String = when (period) {
    StatsPeriod.DAY -> if (anchor.year == today.year) {
        "${anchor.monthValue}月${anchor.dayOfMonth}日"
    } else {
        "${anchor.year}年${anchor.monthValue}月${anchor.dayOfMonth}日"
    }
    StatsPeriod.WEEK -> {
        val range = period.rangeFor(anchor)
        val start = range.start
        val end = range.end
        when {
            start.year != end.year ->
                "${start.year}年${start.monthValue}月${start.dayOfMonth}日 - " +
                    "${end.year}年${end.monthValue}月${end.dayOfMonth}日"
            start.year != today.year ->
                "${start.year}年${start.monthValue}月${start.dayOfMonth}日 - " +
                    "${end.monthValue}月${end.dayOfMonth}日"
            else -> "${start.monthValue}月${start.dayOfMonth}日 - ${end.monthValue}月${end.dayOfMonth}日"
        }
    }
    StatsPeriod.MONTH -> if (anchor.year == today.year) {
        "${anchor.monthValue}月"
    } else {
        "${anchor.year}年${anchor.monthValue}月"
    }
    StatsPeriod.YEAR -> "${anchor.year}年"
}

fun totalLabel(period: StatsPeriod, anchor: LocalDate, today: LocalDate): String {
    val current = period.isCurrent(anchor, today)
    return when (period) {
        StatsPeriod.DAY -> if (current) "今日听歌时长" else "当日听歌时长"
        StatsPeriod.WEEK -> if (current) "本周听歌时长" else "当周听歌时长"
        StatsPeriod.MONTH -> if (current) "本月听歌时长" else "当月听歌时长"
        StatsPeriod.YEAR -> if (current) "今年听歌时长" else "当年听歌时长"
    }
}

private class RankAccumulator(
    val key: String,
    var title: String,
    var subtitle: String?,
    var coverUrl: String?,
    var durationMs: Long,
    var lastPlayedAt: Long,
) {
    fun add(duration: Long, lastAt: Long, title: String, subtitle: String?, coverUrl: String?) {
        durationMs += duration
        if (lastAt >= lastPlayedAt) {
            this.title = title
            this.subtitle = subtitle
            this.lastPlayedAt = lastAt
            if (!coverUrl.isNullOrBlank()) this.coverUrl = coverUrl
        } else if (this.coverUrl.isNullOrBlank() && !coverUrl.isNullOrBlank()) {
            this.coverUrl = coverUrl
        }
    }

    fun toItem() = StatsRankItem(
        key = key,
        title = title,
        subtitle = subtitle,
        coverUrl = coverUrl,
        durationMs = durationMs,
    )
}

private const val RANK_LIMIT = 5
private const val AVERAGE_WINDOW_DAYS = 30L
private const val MINUTE_MS = 60_000L

/**
 * 把聚合记录按所选周期算成页面数据。
 *
 * - 总时长 / 小时分布 / 最活跃时段 / 歌曲榜都只统计所选周期；
 * - 近 30 日平均小时分布固定以「今天」为终点，作为环形图内圈参照，不随所选日期变化；
 * - 排序并列时先看最近播放时间再看名称，保证结果稳定。
 *
 * 所选周期和近 30 日窗口在同一次遍历里算完，历史记录再多也只扫一遍。
 */
fun calculateListeningStats(
    records: List<ListenStatRecord>,
    anchor: LocalDate,
    today: LocalDate = LocalDate.now(),
    period: StatsPeriod = StatsPeriod.DAY,
): ListeningStats {
    val range = period.rangeFor(anchor)
    val startKey = range.start.toString()
    val endKey = range.end.toString()
    val avgStartKey = today.minusDays(AVERAGE_WINDOW_DAYS - 1).toString()
    val avgEndKey = today.toString()

    val hourly = LongArray(24)
    val avgTotals = DoubleArray(24)
    val songs = HashMap<String, RankAccumulator>()
    var totalMs = 0L

    for (record in records) {
        if (record.durationMs <= 0L) continue
        val dayKey = record.dayKey
        val inPeriod = dayKey >= startKey && dayKey <= endKey
        val inAverageWindow = dayKey >= avgStartKey && dayKey <= avgEndKey
        if (!inPeriod && !inAverageWindow) continue
        val hour = record.hour
        if (inAverageWindow && hour in 0..23) {
            avgTotals[hour] += record.durationMs.toDouble()
        }
        if (!inPeriod) continue
        totalMs += record.durationMs
        if (hour in 0..23) hourly[hour] += record.durationMs

        val songKey = record.songKey.ifBlank { "${record.title}|${record.artist}" }
        val songTitle = record.title.trim().ifBlank { "未知歌曲" }
        val songArtist = record.artist.trim().ifBlank { "未知歌手" }
        val songCover = record.coverUrl?.takeIf { it.isNotBlank() }
        songs.getOrPut(songKey) {
            RankAccumulator(
                key = songKey,
                title = songTitle,
                subtitle = songArtist,
                coverUrl = songCover,
                durationMs = 0L,
                lastPlayedAt = record.lastPlayedAt,
            )
        }.add(record.durationMs, record.lastPlayedAt, songTitle, songArtist, songCover)
    }

    val averageHourly = avgTotals.map { it / AVERAGE_WINDOW_DAYS.toDouble() }

    val mostActive = if (totalMs > 0L) {
        hourly.indices.maxByOrNull { hourly[it] }?.takeIf { hourly[it] > 0L }
    } else {
        null
    }

    val topSongs = songs.values
        .sortedWith(compareByDescending<RankAccumulator> { it.durationMs }.thenByDescending { it.lastPlayedAt }.thenBy { it.title })
        .take(RANK_LIMIT)
        .map { it.toItem() }

    return ListeningStats(
        period = period,
        anchor = anchor,
        today = today,
        rangeLabel = rangeLabel(period, anchor, today),
        totalLabel = totalLabel(period, anchor, today),
        totalDurationMs = totalMs,
        hourlyMs = hourly.toList(),
        average30dHourlyMs = averageHourly,
        mostActiveHour = mostActive,
        topSongs = topSongs,
    )
}

data class HeroDuration(
    val hours: Long,
    val minutes: Long,
    val isZero: Boolean,
    val underOneMinute: Boolean,
)

fun heroDuration(durationMs: Long): HeroDuration {
    val safe = durationMs.coerceAtLeast(0L)
    if (safe == 0L) return HeroDuration(hours = 0L, minutes = 0L, isZero = true, underOneMinute = false)
    if (safe < MINUTE_MS) return HeroDuration(hours = 0L, minutes = 0L, isZero = false, underOneMinute = true)
    val totalMinutes = safe / MINUTE_MS
    return HeroDuration(
        hours = totalMinutes / 60L,
        minutes = totalMinutes % 60L,
        isZero = false,
        underOneMinute = false,
    )
}

/** 榜单/辅助文案的时长口径：17时27分钟、29分钟、不足1分钟。 */
fun formatListeningDuration(durationMs: Long): String {
    val safe = durationMs.coerceAtLeast(0L)
    if (safe <= 0L) return "0分钟"
    if (safe < MINUTE_MS) return "不足1分钟"
    val totalMinutes = safe / MINUTE_MS
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return if (hours > 0L) "${hours}时${minutes}分钟" else "${minutes}分钟"
}