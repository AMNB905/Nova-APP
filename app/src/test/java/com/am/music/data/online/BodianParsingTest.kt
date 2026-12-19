package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BodianParsingTest {

    @Test
    fun parsesNewSearchResponseWithArtworkUrl() {
        val body = """
            {"code":200,"data":{"items":[{
              "id":"228908","title":"晴天","artist":"周杰伦","album":"叶惠美",
              "durationMs":269000,"source":"bodian","remoteId":"228908",
              "artworkUrl":"https://img.example.com/qingtian.jpg"
            }],"total":1}}
        """.trimIndent()
        val items = MusicParsing.bodianItems(body, "items")
        assertEquals(1, items.size)
        val fields = MusicParsing.songFields(items[0], OnlinePlatform.BODIAN)
        assertNotNull(fields)
        assertEquals("228908", fields!!.id)
        assertEquals("晴天", fields.title)
        assertEquals("周杰伦", fields.artist)
        assertEquals("叶惠美", fields.album)
        assertEquals(269000L, fields.durationMs)
        assertEquals("https://img.example.com/qingtian.jpg", fields.coverUrl)
        assertNull(fields.sourceId)
    }

    @Test
    fun parsesLegacyBodianArrayFallback() {
        val body = """
            {"code":200,"data":[{
              "id":"123","name":"七里香","artist":"周杰伦","album":"七里香",
              "cover":"http://img.example.com/qilixiang.jpg","durationSec":299
            }]}
        """.trimIndent()
        val items = MusicParsing.bodianItems(body, "items")
        assertEquals(1, items.size)
        val fields = MusicParsing.songFields(items[0], OnlinePlatform.BODIAN)
        assertNotNull(fields)
        assertEquals("七里香", fields!!.title)
        assertEquals(299000L, fields.durationMs)
        // 通用解析保持 http → https 抬升
        assertEquals("https://img.example.com/qilixiang.jpg", fields.coverUrl)
    }

    @Test
    fun parsesDailySongsKey() {
        val body = """
            {"code":200,"data":{"title":"每日推荐","source":"bodian","songs":[{
              "id":"228908","title":"晴天","artist":"周杰伦","album":"叶惠美",
              "durationMs":269000,"artworkUrl":"https://img.example.com/a.jpg"
            }]}}
        """.trimIndent()
        val items = MusicParsing.bodianItems(body, "songs")
        assertEquals(1, items.size)
        val fields = MusicParsing.songFields(items[0], OnlinePlatform.BODIAN)
        assertNotNull(fields)
        assertEquals("晴天", fields!!.title)
        assertEquals("https://img.example.com/a.jpg", fields.coverUrl)
    }

    @Test
    fun lyricsPreferWordTimedThenOriginalLrcThenLegacyLrc() {
        val wordBody = """
            {"code":200,"data":{
              "originalLrc":"[00:02.25]故事的小黄花",
              "wordTimedLyrics":"[2250,1800]<0,300,0>故<300,300,0>事<600,300,0>的<900,300,0>小<1200,300,0>黄<1500,300,0>花",
              "wordTimingFormat":"KRC"
            }}
        """.trimIndent()
        assertEquals(
            "[00:02.250]故[00:02.550]事[00:02.850]的[00:03.150]小[00:03.450]黄[00:03.750]花",
            MusicParsing.bodianLyrics(wordBody),
        )

        val originalBody = """{"code":200,"data":{"originalLrc":"[00:02.25]故事的小黄花"}}"""
        assertEquals("[00:02.25]故事的小黄花", MusicParsing.bodianLyrics(originalBody))

        val legacyBody = """{"code":200,"data":{"lrc":"[00:02.25]故事的小黄花"}}"""
        assertEquals("[00:02.25]故事的小黄花", MusicParsing.bodianLyrics(legacyBody))

        assertNull(MusicParsing.bodianLyrics("""{"code":200,"data":{}}"""))
        assertNull(MusicParsing.bodianLyrics("not json"))
    }

    @Test
    fun parsesBodianSingerAndAlbumFields() {
        val singer = Singer.fromBodian(
            org.json.JSONObject(
                """{"id":"5167","name":"周杰伦","artworkUrl":"https://img.example.com/artist.jpg",
                   "aliases":["Jay Chou","周董"],"songCount":320,"albumCount":15}""",
            ),
        )
        assertNotNull(singer)
        assertEquals(OnlinePlatform.BODIAN, singer!!.platform)
        assertEquals("周杰伦", singer.name)
        assertEquals("Jay Chou / 周董", singer.alias)
        assertEquals("https://img.example.com/artist.jpg", singer.avatar)
        assertEquals(320, singer.songCount)
        assertEquals(15, singer.albumCount)

        val album = SingerAlbum.fromBodian(
            org.json.JSONObject(
                """{"id":"9824","name":"叶惠美","artworkUrl":"https://img.example.com/album.jpg",
                   "releaseDate":"2003-07-31","songCount":11}""",
            ),
        )
        assertNotNull(album)
        assertEquals(OnlinePlatform.BODIAN, album!!.platform)
        assertEquals("叶惠美", album.name)
        assertEquals("2003-07-31", album.publishDate)
        assertEquals(11, album.size)
        assertNull(Singer.fromBodian(org.json.JSONObject("""{"name":"无 id"}""")))
    }
}