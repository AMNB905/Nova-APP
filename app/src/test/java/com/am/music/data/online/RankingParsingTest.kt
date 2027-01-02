package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RankingParsingTest {

    @Test
    fun boardsParseFullCatalogShapeWithGroupsAndMeta() {
        val body = """
            {"code":200,"data":{"items":[
              {"id":"62","name":"飙升榜","group":0,"groupName":"巅峰榜","note":"每天更新 · 100 首",
               "description":"最快上升的歌曲","cover":"https://y.gtimg.cn/a.jpg",
               "updateFrequency":"每天更新","trackCount":100,"playCount":1234567,"updatedAt":"2026_53"},
              {"id":"4","name":"流行指数榜","group":0,"groupName":"巅峰榜","note":"",
               "updateFrequency":"每日更新","trackCount":50},
              {"id":"62","name":"重复榜","group":0,"groupName":"巅峰榜"}
            ]}}
        """.trimIndent()
        val boards = RankingParsing.boards(body, OnlinePlatform.QQ)
        assertEquals(2, boards.size)
        val first = boards[0]
        assertEquals("62", first.id)
        assertEquals("飙升榜", first.name)
        assertEquals("巅峰榜", first.groupName)
        assertEquals("最快上升的歌曲", first.description)
        assertEquals("https://y.gtimg.cn/a.jpg", first.coverUrl)
        assertEquals("每天更新", first.updateFrequency)
        assertEquals(100, first.trackCount)
        assertEquals(1234567L, first.playCount)
        assertEquals("2026_53", first.updatedAt)
        assertEquals("qq:62", first.key)
        assertEquals("每日更新 · 50 首", boards[1].note)
    }

    @Test
    fun boardsSupportLegacyTopLevelShapeAndInvalid() {
        val legacy = """
            {"items":[{"id":"7036274230471712007","name":"热歌榜","cover":"//p3.douyinpic.com/a.jpg"}]}
        """.trimIndent()
        val boards = RankingParsing.boards(legacy, OnlinePlatform.QISHUI)
        assertEquals(1, boards.size)
        assertEquals("https://p3.douyinpic.com/a.jpg", boards[0].coverUrl)
        assertEquals("官方榜单", boards[0].note)
        assertEquals(OnlinePlatform.QISHUI, boards[0].platform)

        assertTrue(RankingParsing.boards("not json", OnlinePlatform.QQ).isEmpty())
        assertTrue(RankingParsing.boards("""{"code":200,"data":{}}""", OnlinePlatform.QQ).isEmpty())
    }

    @Test
    fun songsParseRankFieldsAndDeduplicate() {
        val body = """
            {"code":200,"data":{"items":[
              {"id":"mid1","name":"歌名","artist":"歌手","album":"专辑","duration":200,
               "cover":"https://y.gtimg.cn/c.jpg","extra":{"song_id":"123"},
               "rank":1,"rankDelta":12,"rankNew":false},
              {"id":"mid2","name":"新歌","artist":"歌手2","durationMs":180000,
               "rank":2,"rankNew":true},
              {"id":"mid1","name":"重复","artist":"重复"}
            ]}}
        """.trimIndent()
        val songs = RankingParsing.rankedFields(body, OnlinePlatform.QQ)
        assertEquals(2, songs.size)
        val first = songs[0].fields
        val firstMeta = songs[0].meta
        assertEquals("mid1", first.id)
        assertEquals("歌名", first.title)
        assertEquals(1, firstMeta.rank)
        assertEquals(12, firstMeta.delta)
        assertFalse(firstMeta.isNew)
        assertEquals("123", first.sourceId)
        assertEquals(200_000L, first.durationMs)
        val secondMeta = songs[1].meta
        assertEquals(2, secondMeta.rank)
        assertNull(secondMeta.delta)
        assertTrue(secondMeta.isNew)
    }

    @Test
    fun rankMetaFallsBackToIndexAndHandlesMissingDelta() {
        val meta = RankingParsing.rankMeta(JSONObject("""{"rankNew":true}"""), fallbackRank = 7)
        assertEquals(7, meta.rank)
        assertNull(meta.delta)
        assertTrue(meta.isNew)

        val flat = RankingParsing.rankMeta(JSONObject("""{"rank":3,"rankDelta":0}"""), fallbackRank = 9)
        assertEquals(3, flat.rank)
        assertEquals(0, flat.delta)
        assertFalse(flat.isNew)
    }

    @Test
    fun songsParseQishuiAndBodianShapes() {
        val qs = """
            {"code":200,"data":{"items":[
              {"id":"7319442150978308097","name":"汽水歌","artist":"歌手","album":"专辑",
               "durationMs":261878,"cover":"https://p3.douyinpic.com/c.jpg",
               "rank":1,"rankDelta":12,"vip":true}
            ]}}
        """.trimIndent()
        val qsEntry = RankingParsing.rankedFields(qs, OnlinePlatform.QISHUI).single()
        assertEquals("7319442150978308097", qsEntry.fields.id)
        assertEquals("汽水歌", qsEntry.fields.title)
        assertEquals("https://p3.douyinpic.com/c.jpg", qsEntry.fields.coverUrl)
        assertEquals(1, qsEntry.meta.rank)
        assertEquals(12, qsEntry.meta.delta)

        val bd = """
            {"code":200,"data":{"items":[
              {"id":"1090336","title":"波点歌","artist":"许嵩","album":"专辑",
               "durationMs":264000,"artworkUrl":"https://img4.kuwo.cn/c.webp",
               "source":"bodian","platformData":{"bodian_id":"1090336"},"rank":1}
            ]}}
        """.trimIndent()
        val bdEntry = RankingParsing.rankedFields(bd, OnlinePlatform.BODIAN).single()
        assertEquals("1090336", bdEntry.fields.id)
        assertEquals("波点歌", bdEntry.fields.title)
        assertEquals("许嵩", bdEntry.fields.artist)
        assertEquals("https://img4.kuwo.cn/c.webp", bdEntry.fields.coverUrl)
        assertEquals(1, bdEntry.meta.rank)
        assertNull(bdEntry.meta.delta)
    }
}
