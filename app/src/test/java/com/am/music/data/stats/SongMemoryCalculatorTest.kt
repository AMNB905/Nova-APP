package com.am.music.data.stats

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class SongMemoryCalculatorTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun at(month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(2026, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun record(
        day: Int,
        hour: Int,
        plays: Int,
        durationMs: Long,
        firstMinute: Int,
        lastMinute: Int,
        title: String = "金秋的深夜",
        artist: String = "ゆかな",
    ) = ListenStatRecord(
        dayKey = "2026-12-%02d".format(day),
        hour = hour,
        songKey = "netease:12345",
        title = title,
        artist = artist,
        album = "秋日",
        coverUrl = "https://example.com/cover.jpg",
        durationMs = durationMs,
        lastPlayedAt = at(12, day, hour, lastMinute),
        playCount = plays,
        firstPlayedAt = at(12, day, hour, firstMinute),
    )

    @Test
    fun `build aggregates play count, best day, streak and favorite hours`() {
        val rows = listOf(
            record(27, 5, 2, 100_000, 10, 25),
            record(27, 6, 3, 180_000, 5, 30),
            record(28, 7, 4, 240_000, 0, 20),
            record(28, 20, 1, 60_000, 30, 40),
        )
        val memory = SongMemoryCalculator.build(
            records = rows,
            songKey = "netease:12345",
            nowMs = at(12, 29, 0, 0),
            zoneId = zone,
        )
        assertNotNull(memory)
        memory!!
        assertEquals("金秋的深夜", memory.title)
        assertEquals("ゆかな", memory.artist)
        assertEquals(10, memory.playCount)
        assertEquals(580_000L, memory.totalListenMs)
        assertEquals(2, memory.playDays)
        assertEquals(2, memory.longestStreakDays)
        assertEquals("2026-12-28", memory.bestDay)
        assertEquals(5, memory.bestDayPlays)
        assertEquals(300_000L, memory.bestDayListenMs)
        assertEquals(5, memory.favoriteHourStart)
        assertEquals(at(12, 27, 5, 10), memory.firstPlayedAt)
        assertEquals(at(12, 28, 20, 40), memory.lastPlayedAt)
        assertEquals(10, memory.thisYearPlayCount)
        assertEquals(10, memory.monthlyPlayCounts[11])
    }

    @Test
    fun `build fills legacy rows without play count using duration`() {
        val legacy = ListenStatRecord(
            dayKey = "2026-12-01",
            hour = 3,
            songKey = "qq:legacy",
            title = "旧数据",
            artist = "歌手",
            durationMs = 90_000,
            lastPlayedAt = at(12, 1, 3, 30),
        )
        val memory = SongMemoryCalculator.build(
            records = listOf(legacy),
            songKey = "qq:legacy",
            nowMs = at(12, 2, 0, 0),
            zoneId = zone,
        )
        assertNotNull(memory)
        memory!!
        assertEquals(1, memory.playCount)
        assertEquals(at(12, 1, 3, 30), memory.firstPlayedAt)
        assertEquals("2026-12-01", memory.bestDay)
        assertEquals(0, memory.bestDayPlays)
        assertEquals(90_000L, memory.bestDayListenMs)
        assertEquals(1, memory.favoriteHourStart)
    }

    @Test
    fun `merge prefers earliest first play, larger counts and favorite added time`() {
        val local = SongMemoryCalculator.build(
            records = listOf(record(28, 7, 4, 240_000, 0, 20)),
            songKey = "netease:12345",
            nowMs = at(12, 29, 0, 0),
            zoneId = zone,
        )
        val remote = CloudSongMemory(
            songKey = "netease:12345",
            hasMemory = true,
            title = "金秋的深夜",
            artist = "ゆかな",
            firstPlayedAt = at(12, 20, 0, 0),
            lastPlayedAt = at(12, 28, 23, 0),
            playCount = 9,
            totalListenMs = 500_000,
            playDays = 5,
            longestStreakDays = 3,
            bestDay = "2026-12-27",
            bestDayPlays = 6,
            bestDayListenMs = 300_000,
            favoriteHourStart = 8,
            liked = true,
            likedAt = at(12, 21, 12, 0),
            beatPercent = 96,
            playRank = 3,
            totalSongs = 120,
        )
        val snapshot = SongMemoryCalculator.merge(local, remote, favoriteAddedAt = at(12, 22, 9, 0))
        assertNotNull(snapshot)
        snapshot!!
        assertEquals(at(12, 20, 0, 0), snapshot.memory.firstPlayedAt)
        assertEquals(9, snapshot.memory.playCount)
        assertEquals(500_000L, snapshot.memory.totalListenMs)
        assertEquals(5, snapshot.memory.playDays)
        assertEquals(3, snapshot.memory.longestStreakDays)
        assertEquals("2026-12-27", snapshot.memory.bestDay)
        assertEquals(6, snapshot.memory.bestDayPlays)
        assertEquals(96, snapshot.beatPercent)
        assertEquals(3, snapshot.playRank)
        assertEquals(120, snapshot.totalSongs)
        assertTrue(snapshot.liked)
        assertEquals(at(12, 22, 9, 0), snapshot.likedAt)
        assertTrue(snapshot.fromCloud)
    }

    @Test
    fun `merge returns null without local or cloud memory and builds cloud only snapshot`() {
        assertNull(SongMemoryCalculator.merge(null, null))
        assertNull(SongMemoryCalculator.merge(null, CloudSongMemory(songKey = "x")))

        val snapshot = SongMemoryCalculator.merge(
            local = null,
            remote = CloudSongMemory(
                songKey = "x",
                hasMemory = true,
                title = "云歌曲",
                artist = "云歌手",
                firstPlayedAt = 1000,
                lastPlayedAt = 2000,
                playCount = 2,
                totalListenMs = 3000,
                playDays = 1,
                longestStreakDays = 1,
                liked = true,
                likedAt = 1500,
            ),
        )
        assertNotNull(snapshot)
        snapshot!!
        assertEquals("云歌曲", snapshot.memory.title)
        assertEquals(2, snapshot.memory.playCount)
        assertTrue(snapshot.liked)
        assertEquals(1500L, snapshot.likedAt)
        assertFalse(snapshot.memory.monthlyPlayCounts.any { it != 0 })
    }

    @Test
    fun `cloud memory parses song-memory json`() {
        val json = JSONObject(
            """
            {
              "songKey": "netease:12345",
              "hasMemory": true,
              "title": "金秋的深夜",
              "artist": "ゆかな",
              "album": "秋日",
              "coverUrl": "https://example.com/cover.jpg",
              "firstPlayedAt": 1000,
              "lastPlayedAt": 5000,
              "playCount": 243,
              "totalListenMs": 60000,
              "playDays": 75,
              "longestStreakDays": 12,
              "bestDay": "2026-12-29",
              "bestDayPlays": 8,
              "bestDayListenMs": 70000,
              "favoriteHourStart": 5,
              "liked": true,
              "likedAt": 2000,
              "beatPercent": 96,
              "playRank": 2,
              "totalSongs": 300
            }
            """.trimIndent(),
        )
        val cloud = CloudSongMemory.fromJson(json)
        assertTrue(cloud.hasMemory)
        assertEquals(243, cloud.playCount)
        assertEquals(5, cloud.favoriteHourStart)
        assertEquals(96, cloud.beatPercent)
        assertEquals(300, cloud.totalSongs)
        assertEquals(5..7, cloud.favoriteHourRange())
    }
}
