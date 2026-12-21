package com.am.music.data.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ListeningStatsModelsTest {

    @Test
    fun periodRangesUseMondayWeekAndCalendarMonthYear() {
        val day = LocalDate.of(2026, 12, 18)
        assertEquals(day, StatsPeriod.DAY.rangeFor(day).start)
        assertEquals(day, StatsPeriod.DAY.rangeFor(day).end)

        val week = StatsPeriod.WEEK.rangeFor(day)
        assertEquals(LocalDate.of(2026, 12, 14), week.start)
        assertEquals(LocalDate.of(2026, 12, 20), week.end)

        val crossYearWeek = StatsPeriod.WEEK.rangeFor(LocalDate.of(2026, 1, 1))
        assertEquals(LocalDate.of(2025, 12, 29), crossYearWeek.start)
        assertEquals(LocalDate.of(2026, 1, 4), crossYearWeek.end)

        val month = StatsPeriod.MONTH.rangeFor(LocalDate.of(2024, 2, 10))
        assertEquals(LocalDate.of(2024, 2, 1), month.start)
        assertEquals(LocalDate.of(2024, 2, 29), month.end)

        val year = StatsPeriod.YEAR.rangeFor(day)
        assertEquals(LocalDate.of(2026, 1, 1), year.start)
        assertEquals(LocalDate.of(2026, 12, 31), year.end)
    }

    @Test
    fun shiftAndCanGoNextStopAtCurrentPeriod() {
        val today = LocalDate.of(2026, 12, 21)

        assertEquals(LocalDate.of(2026, 12, 20), StatsPeriod.DAY.shift(today, -1))
        assertFalse(StatsPeriod.DAY.canGoNext(today, today))
        assertTrue(StatsPeriod.DAY.canGoNext(today.minusDays(1), today))

        val thisMonth = StatsPeriod.MONTH.normalize(today)
        assertEquals(LocalDate.of(2026, 12, 1), thisMonth)
        assertFalse(StatsPeriod.MONTH.canGoNext(thisMonth, today))
        assertTrue(StatsPeriod.MONTH.canGoNext(StatsPeriod.MONTH.shift(thisMonth, -1), today))

        val previousMonth = StatsPeriod.MONTH.shift(LocalDate.of(2026, 1, 31), -1)
        assertEquals(LocalDate.of(2025, 12, 1), previousMonth)

        val previousYear = StatsPeriod.YEAR.shift(LocalDate.of(2026, 12, 21), -1)
        assertEquals(LocalDate.of(2025, 1, 1), previousYear)
        assertTrue(StatsPeriod.YEAR.canGoNext(previousYear, today))
    }

    @Test
    fun labelsSwitchBetweenCurrentAndPastWording() {
        val today = LocalDate.of(2026, 12, 18)
        assertEquals("12月18日", rangeLabel(StatsPeriod.DAY, today, today))
        assertEquals("今日听歌时长", totalLabel(StatsPeriod.DAY, today, today))
        assertEquals("12月14日 - 12月20日", rangeLabel(StatsPeriod.WEEK, today, today))
        assertEquals("本周听歌时长", totalLabel(StatsPeriod.WEEK, today, today))
        assertEquals("12月", rangeLabel(StatsPeriod.MONTH, today, today))
        assertEquals("本月听歌时长", totalLabel(StatsPeriod.MONTH, today, today))
        assertEquals("2026年", rangeLabel(StatsPeriod.YEAR, today, today))
        assertEquals("今年听歌时长", totalLabel(StatsPeriod.YEAR, today, today))

        val yesterday = today.minusDays(1)
        assertEquals("当日听歌时长", totalLabel(StatsPeriod.DAY, yesterday, today))
        assertEquals("2025年12月", rangeLabel(StatsPeriod.MONTH, LocalDate.of(2025, 12, 1), today))
        assertEquals("当年听歌时长", totalLabel(StatsPeriod.YEAR, LocalDate.of(2025, 1, 1), today))
        assertEquals(
            "2025年12月29日 - 2026年1月4日",
            rangeLabel(StatsPeriod.WEEK, LocalDate.of(2026, 1, 1), today),
        )
    }

    @Test
    fun dayStatsAggregateHoursSongsArtistsAndThirtyDayAverage() {
        val today = LocalDate.of(2026, 12, 20)
        val records = listOf(
            record("2026-12-20", 14, "song-a", "晴天", "周杰伦", 600_000, lastAt = 300),
            record("2026-12-20", 14, "song-b", "七里香", "周杰伦", 300_000, lastAt = 200),
            record("2026-12-20", 9, "song-a", "晴天", "周杰伦", 300_000, lastAt = 100),
            record("2026-12-18", 20, "song-c", "光年之外", "邓紫棋", 1_800_000, lastAt = 400),
            // 上周但在近 30 天里：不进当日/本周，但要进内圈平均值
            record("2026-12-13", 20, "song-d", "上周的歌", "某人", 1_200_000, lastAt = 500),
            // 30 天窗口之外：内外圈都不算
            record("2026-11-20", 8, "song-e", "很久以前", "某人", 900_000, lastAt = 600),
            record("2026-12-20", 10, "song-zero", "零时长", "某人", 0L, lastAt = 700),
        )

        val stats = calculateListeningStats(records, anchor = today, today = today, period = StatsPeriod.DAY)

        assertEquals(1_200_000L, stats.totalDurationMs)
        assertEquals(14, stats.mostActiveHour)
        assertEquals(300_000L, stats.hourlyMs[9])
        assertEquals(900_000L, stats.hourlyMs[14])
        assertEquals(0L, stats.hourlyMs[20])

        assertEquals(listOf("晴天", "七里香"), stats.topSongs.map { it.title })
        assertEquals(listOf(900_000L, 300_000L), stats.topSongs.map { it.durationMs })
        assertEquals(listOf("周杰伦"), stats.topArtists.map { it.title })

        assertEquals(900_000.0 / 30.0, stats.average30dHourlyMs[14], 0.001)
        assertEquals(300_000.0 / 30.0, stats.average30dHourlyMs[9], 0.001)
        assertEquals(3_000_000.0 / 30.0, stats.average30dHourlyMs[20], 0.001)
        assertEquals(0.0, stats.average30dHourlyMs[8], 0.001)
        assertFalse(stats.isEmpty)
        assertEquals("今日听歌时长", stats.totalLabel)
    }

    @Test
    fun weekStatsIncludeWholeWeekAndRankArtistsByTotalDuration() {
        val today = LocalDate.of(2026, 12, 20)
        val records = listOf(
            record("2026-12-14", 8, "song-b", "七里香", "周杰伦", 300_000, lastAt = 200),
            record("2026-12-18", 20, "song-c", "光年之外", "邓紫棋", 1_800_000, lastAt = 400),
            record("2026-12-20", 14, "song-a", "晴天", "周杰伦", 900_000, lastAt = 300),
            record("2026-12-21", 14, "song-x", "下周一", "别人", 500_000, lastAt = 800),
        )

        val stats = calculateListeningStats(records, anchor = today, today = today, period = StatsPeriod.WEEK)

        assertEquals(3_000_000L, stats.totalDurationMs)
        assertEquals(20, stats.mostActiveHour)
        assertEquals("本周听歌时长", stats.totalLabel)
        assertEquals(listOf("光年之外", "晴天", "七里香"), stats.topSongs.map { it.title })
        assertEquals(listOf("邓紫棋", "周杰伦"), stats.topArtists.map { it.title })
        assertEquals(listOf(1_800_000L, 1_200_000L), stats.topArtists.map { it.durationMs })
    }

    @Test
    fun emptyPeriodHasNoActiveHourAndEmptyRanks() {
        val stats = calculateListeningStats(
            records = emptyList(),
            anchor = LocalDate.of(2026, 12, 20),
            today = LocalDate.of(2026, 12, 20),
            period = StatsPeriod.DAY,
        )
        assertTrue(stats.isEmpty)
        assertEquals(0L, stats.totalDurationMs)
        assertNull(stats.mostActiveHour)
        assertTrue(stats.topSongs.isEmpty())
        assertTrue(stats.topArtists.isEmpty())
        assertTrue(stats.hourlyMs.all { it == 0L })
        assertTrue(stats.average30dHourlyMs.all { it == 0.0 })
    }

    @Test
    fun rankKeepsTopFiveAndDurationFormatsForDisplay() {
        val records = (1..7).map { index ->
            record(
                dayKey = "2026-12-20",
                hour = 12,
                songKey = "song-$index",
                title = "歌曲$index",
                artist = "歌手$index",
                durationMs = index * 60_000L,
                lastAt = index.toLong(),
            )
        }
        val stats = calculateListeningStats(records, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 20), StatsPeriod.DAY)
        assertEquals(5, stats.topSongs.size)
        assertEquals(5, stats.topArtists.size)
        assertEquals("歌曲7", stats.topSongs.first().title)

        assertEquals(HeroDuration(20, 35, isZero = false, underOneMinute = false), heroDuration(74_100_000L))
        assertTrue(heroDuration(30_000L).underOneMinute)
        assertTrue(heroDuration(0L).isZero)

        assertEquals("17时27分钟", formatListeningDuration(62_820_000L))
        assertEquals("29分钟", formatListeningDuration(29 * 60_000L))
        assertEquals("不足1分钟", formatListeningDuration(45_000L))
        assertEquals("0分钟", formatListeningDuration(0L))
    }

    private fun record(
        dayKey: String,
        hour: Int,
        songKey: String,
        title: String,
        artist: String,
        durationMs: Long,
        lastAt: Long,
    ) = ListenStatRecord(
        dayKey = dayKey,
        hour = hour,
        songKey = songKey,
        title = title,
        artist = artist,
        coverUrl = null,
        durationMs = durationMs,
        lastPlayedAt = lastAt,
    )
}