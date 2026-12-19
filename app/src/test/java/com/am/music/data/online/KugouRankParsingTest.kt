package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouRankParsingTest {

    @Test
    fun boardsParseBackendShapeWithGroupsAndNotes() {
        val body = """
            {"code":200,"data":{"page":1,"pagesize":200,"total":3,"count":3,
            "classifyNames":{"1":"综合热门","2":"地区"},
            "items":[
              {"rankid":8888,"rankname":"TOP500","classify":1,"update_frequency":"每天",
               "extra":{"resp":{"all_total":500}}},
              {"rankid":31308,"rankname":"内地榜","classify":2,"update_frequency":"工作日",
               "extra":{"resp":{"all_total":100}}},
              {"rankid":6666,"rankname":"飙升榜","classify":1,"update_frequency":"实时更新"}
            ]}}
        """.trimIndent()
        val boards = KugouRankParsing.boards(body)
        assertEquals(3, boards.size)
        val top = boards[0]
        assertEquals("8888", top.id)
        assertEquals("TOP500", top.name)
        assertEquals("每天 · 500 首", top.note)
        assertEquals(1, top.group)
        assertEquals("综合热门", top.groupName)
        assertEquals(OnlinePlatform.KUGOU, top.platform)
        assertEquals("kugou:8888", top.key)
        assertEquals("工作日 · 100 首", boards[1].note)
        assertEquals("实时更新", boards[2].note)
        assertEquals(2, boards[1].group)
    }

    @Test
    fun boardsSkipInvalidAndDeduplicate() {
        val body = """
            {"code":200,"data":{"items":[
              {"rankid":8888,"rankname":"TOP500","classify":1},
              {"rankid":8888,"rankname":"TOP500 重复","classify":1},
              {"rankid":"","rankname":"坏数据"},
              {"rankid":9999,"rankname":""},
              {"rankid":7777,"rankname":"无分类榜"}
            ]}}
        """.trimIndent()
        val boards = KugouRankParsing.boards(body)
        assertEquals(listOf("8888", "7777"), boards.map { it.id })
        assertEquals("TOP500", boards[0].name)
        assertEquals("综合热门", boards[0].groupName)
        assertEquals("酷狗官方榜单", boards[0].note)
        assertEquals("其他", boards[1].groupName)
    }

    @Test
    fun tracksParseRankSongFields() {
        val body = """
            {"code":200,"data":{"rankid":"8888","page":1,"pagesize":50,"total":500,"count":2,
            "items":[
              {"sort":1,"songname":"小熊","filename":"小熊 - 依然依然","hash":"H128","320hash":"H320",
               "sqhash":"HSQ","duration":228,"album_id":"217907363","album_audio_id":"995881286",
               "album_sizable_cover":"http://imge.kugou.com/stdmusic/{size}/a.jpg",
               "authors":[{"author_id":1,"author_name":"小熊"},{"author_id":2,"author_name":"二熊"}]},
              {"sort":2,"songname":"","filename":"某人 - 某歌","hash":"H2","duration":200,"album_id":"9","album_audio_id":"10",
               "trans_param":{"union_cover":"https://img.example/cover.jpg"}}
            ]}}
        """.trimIndent()
        val tracks = KugouRankParsing.tracks(body)
        assertEquals(2, tracks.size)
        val first = tracks[0]
        assertEquals("H128-995881286-217907363", first.id)
        assertEquals("小熊", first.title)
        assertEquals("小熊、二熊", first.artist)
        assertEquals(228_000L, first.durationMs)
        assertEquals("http://imge.kugou.com/stdmusic/500/a.jpg", first.coverUrl)
        assertEquals("H128", first.sourceId)
        val second = tracks[1]
        assertEquals("H2-10-9", second.id)
        assertEquals("某歌", second.title)
        assertEquals("某人", second.artist)
        assertEquals("https://img.example/cover.jpg", second.coverUrl)
    }

    @Test
    fun trackFallsBackToNextHashAndSkipsMissingHash() {
        val with320 = JSONObject(
            """{"songname":"A","filename":"歌手 - A","320hash":"H320","duration":180000,"album_id":"1","album_audio_id":"2"}"""
        )
        val track = KugouRankParsing.parseTrack(with320)
        assertNotNull(track)
        assertEquals("H320-2-1", track!!.id)
        assertEquals(180_000L, track.durationMs)
        assertNull(track.coverUrl)

        val noHash = JSONObject("""{"songname":"B","filename":"歌手 - B"}""")
        assertNull(KugouRankParsing.parseTrack(noHash))

        val fallbackNames = JSONObject("""{"sqhash":"HSQ","filename":"某歌手 - 某歌"}""")
        val parsed = KugouRankParsing.parseTrack(fallbackNames)
        assertNotNull(parsed)
        assertEquals("某歌", parsed!!.title)
        assertEquals("某歌手", parsed.artist)
        assertTrue(parsed.id.startsWith("HSQ-"))
    }

    @Test
    fun tracksOnMalformedBodyReturnEmpty() {
        assertTrue(KugouRankParsing.tracks("not json").isEmpty())
        assertTrue(KugouRankParsing.boards("""{"code":200,"data":{}}""").isEmpty())
        assertTrue(KugouRankParsing.tracks("""{"code":200,"data":{"items":[]}}""").isEmpty())
    }
}