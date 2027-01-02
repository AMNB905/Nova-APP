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
        LocalDateTime.of(2027, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun record(
        month: Int = 1,
        day: Int,
        hour: Int,
        plays: Int,
        durationMs: Long,
        firstMinute: Int,
        lastMinute: Int,
        title: String = "金秋的深夜",
        artist: String = "ゆかな",
        firstAtOverride: Long? = null,
    ) = ListenStatRecord(
        dayKey = "2027-%02d-%02d".format(month, day),
        hour = hour,
        songKey = "netease:12345",
        title = title,
        artist = artist,
        album = "秋日",
        coverUrl = "https://example.com/cover.jpg",
        durationMs = durationMs,
        lastPlayedAt = at(month, day, hour, lastMinute),
        playCount = plays,
        firstPlayedAt = firstAtOverride ?: at(month, day, hour, firstMinute),
    )

    @Test
    fun `build aggregates only real plays from launch day`() {
        val rows = listOf(
            record(day = 2, hour = 5, plays = 2, durationMs = 100_000, firstMinute = 10, lastMinute = 25),
            record(day = 2, hour = 6, plays = 3, durationMs = 180_000, firstMinute = 5, lastMinute = 30),
            record(day = 3, hour = 7, plays = 4, durationMs = 240_000, firstMinute = 0, lastMinute = 20),
            record(day = 3, hour = 20, plays = 1, durationMs = 60_000, firstMinute = 30, lastMinute = 40),
        )
        val memory = SongMemoryCalculator.build(
            records = rows,
            songKey = "netease:12345",
            nowMs = at(1, 4, 0, 0),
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
        assertEquals("2027-01-03", memory.bestDay)
        assertEquals(5, memory.bestDayPlays)
        assertEquals(300_000L, memory.bestDayListenMs)
        assertEquals(5, memory.favoriteHourStart)
        assertEquals(at(1, 2, 5, 10), memory.firstPlayedAt)
        assertEquals(at(1, 3, 20, 40), memory.lastPlayedAt)
        assertEquals(10, memory.thisYearPlayCount)
        assertEquals(10, memory.monthlyPlayCounts[0])
    }

    @Test
    fun `build ignores legacy rows without real play fields or before launch day`() {
        val legacy = ListenStatRecord(
            dayKey = "2026-12-01",
            hour = 3,
            songKey = "qq:legacy",
            title = "旧数据",
            artist = "歌手",
            durationMs = 90_000,
            lastPlayedAt = LocalDateTime.of(2026, 12, 1, 3, 30)
                .atZone(zone).toInstant().toEpochMilli(),
        )
        assertNull(SongMemoryCalculator.build(listOf(legacy), "qq:legacy", zoneId = zone))

        val oldWithPlay = record(
            month = 1,
            day = 1,
            hour = 23,
            plays = 2,
            durationMs = 60_000,
            firstMinute = 0,
            lastMinute = 10,
            firstAtOverride = SONG_MEMORY_START_MS - 1,
        )
        assertNull(SongMemoryCalculator.build(listOf(oldWithPlay), oldWithPlay.songKey, zoneId = zone))
    }

    @Test
    fun `merge prefers earliest first play, larger counts and keeps only new favorite time`() {
        val local = SongMemoryCalculator.build(
            records = listOf(record(day = 3, hour = 7, plays = 4, durationMs = 240_000, firstMinute = 0, lastMinute = 20)),
            songKey = "netease:12345",
            nowMs = at(1, 4, 0, 0),
            zoneId = zone,
        )
        val remote = CloudSongMemory(
            songKey = "netease:12345",
            hasMemory = true,
            title = "金秋的深夜",
            artist = "ゆかな",
            firstPlayedAt = SONG_MEMORY_START_MS,
            lastPlayedAt = at(1, 3, 23, 0),
            playCount = 9,
            totalListenMs = 500_000,
            playDays = 5,
            longestStreakDays = 3,
            bestDay = "2027-01-02",
            bestDayPlays = 6,
            bestDayListenMs = 300_000,
            favoriteHourStart = 8,
            liked = true,
            likedAt = SONG_MEMORY_START_MS + 1000,
            beatPercent = 96,
            playRank = 3,
            totalSongs = 120,
        )
        val snapshot = SongMemoryCalculator.merge(local, remote, favoriteAddedAt = at(1, 3, 9, 0))
        assertNotNull(snapshot)
        snapshot!!
        assertEquals(SONG_MEMORY_START_MS, snapshot.memory.firstPlayedAt)
        assertEquals(9, snapshot.memory.playCount)
        assertEquals(500_000L, snapshot.memory.totalListenMs)
        assertEquals(5, snapshot.memory.playDays)
        assertEquals(3, snapshot.memory.longestStreakDays)
        assertEquals("2027-01-02", snapshot.memory.bestDay)
        assertEquals(6, snapshot.memory.bestDayPlays)
        assertEquals(96, snapshot.beatPercent)
        assertEquals(3, snapshot.playRank)
        assertEquals(120, snapshot.totalSongs)
        assertTrue(snapshot.liked)
        assertEquals(at(1, 3, 9, 0), snapshot.likedAt)
        assertTrue(snapshot.fromCloud)
    }

    @Test
    fun `merge hides favorite time before launch day but keeps liked state`() {
        val local = SongMemoryCalculator.build(
            records = listOf(record(day = 2, hour = 10, plays = 1, durationMs = 60_000, firstMinute = 0, lastMinute = 10)),
            songKey = "netease:12345",
            nowMs = at(1, 3, 0, 0),
            zoneId = zone,
        )
        val remote = CloudSongMemory(
            songKey = "netease:12345",
            hasMemory = true,
            playCount = 1,
            firstPlayedAt = SONG_MEMORY_START_MS + 1000,
            liked = true,
            likedAt = 0,
        )
        val snapshot = SongMemoryCalculator.merge(local, remote, favoriteAddedAt = SONG_MEMORY_START_MS - 60_000)
        assertNotNull(snapshot)
        snapshot!!
        assertTrue(snapshot.liked)
        assertEquals(0L, snapshot.likedAt)
    }

    @Test
    fun `merge ignores old cloud summary and returns null without real memory`() {
        assertNull(SongMemoryCalculator.merge(null, null))
        assertNull(SongMemoryCalculator.merge(null, CloudSongMemory(songKey = "x")))
        assertNull(
            SongMemoryCalculator.merge(
                null,
                CloudSongMemory(
                    songKey = "x",
                    hasMemory = true,
                    playCount = 2,
                    firstPlayedAt = SONG_MEMORY_START_MS - 1000,
                    liked = true,
                ),
            ),
        )

        val snapshot = SongMemoryCalculator.merge(
            local = null,
            remote = CloudSongMemory(
                songKey = "x",
                hasMemory = true,
                title = "云歌曲",
                artist = "云歌手",
                firstPlayedAt = SONG_MEMORY_START_MS + 1000,
                lastPlayedAt = SONG_MEMORY_START_MS + 2000,
                playCount = 2,
                totalListenMs = 3000,
                playDays = 1,
                longestStreakDays = 1,
                liked = true,
                likedAt = SONG_MEMORY_START_MS + 1500,
            ),
        )
        assertNotNull(snapshot)
        snapshot!!
        assertEquals("云歌曲", snapshot.memory.title)
        assertEquals(2, snapshot.memory.playCount)
        assertTrue(snapshot.liked)
        assertEquals(SONG_MEMORY_START_MS + 1500, snapshot.likedAt)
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
              "firstPlayedAt": 1798819201000,
              "lastPlayedAt": 1798819205000,
              "playCount": 243,
              "totalListenMs": 60000,
              "playDays": 75,
              "longestStreakDays": 12,
              "bestDay": "2027-01-02",
              "bestDayPlays": 8,
              "bestDayListenMs": 70000,
              "favoriteHourStart": 5,
              "liked": true,
              "likedAt": 1798819202000,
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
