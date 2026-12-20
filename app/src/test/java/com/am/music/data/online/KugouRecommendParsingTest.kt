package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouRecommendParsingTest {

    @Test
    fun parsesBackendRecommendItems() {
        val body = """
            {"code":200,"data":{"page":1,"pagesize":16,"module_id":15,"has_next":true,
            "session":"1797745164_0","count":2,"items":[
              {"id":"7179611","name":"深夜emo歌曲 | 抖音最伤感情歌","cover":"https://c1.kgimg.com/custom/500/a.jpg",
               "playCount":82452846,"collectCount":71627,"creator":"西西里","description":"欢迎收听",
               "tags":["流行","伤感"]},
              {"id":"8888","name":"第二个歌单","cover":"https://imge.kugou.com/kugouicon/165/c.jpg",
               "playCount":123,"creator":"作者"}
            ]}}
        """.trimIndent()
        val list = KugouRecommendParsing.playlists(body, OnlinePlatform.KUGOU)
        assertEquals(2, list.size)
        val first = list[0]
        assertEquals("7179611", first.id)
        assertEquals("深夜emo歌曲 | 抖音最伤感情歌", first.name)
        assertEquals("https://c1.kgimg.com/custom/500/a.jpg", first.coverUrl)
        assertEquals(82452846L, first.playCount)
        assertEquals("西西里", first.creator)
        assertEquals(OnlinePlatform.KUGOU, first.platform)
        assertEquals("8888", list[1].id)
        assertEquals(123L, list[1].playCount)
    }

    @Test
    fun keepsConceptPlatformAndSkipsInvalidOrDuplicates() {
        val body = """
            {"code":200,"data":{"items":[
              {"id":"8888","name":"重复","cover":"http://imge.kugou.com/a.jpg"},
              {"id":"8888","name":"重复 2"},
              {"id":"","name":"没有 id"},
              {"id":"9999","name":""}
            ]}}
        """.trimIndent()
        val list = KugouRecommendParsing.playlists(body, OnlinePlatform.KUGOU_CONCEPT)
        assertEquals(listOf("8888", "9999"), list.map { it.id })
        assertEquals("https://imge.kugou.com/a.jpg", list[0].coverUrl)
        assertEquals(OnlinePlatform.KUGOU_CONCEPT, list[0].platform)
        assertEquals("未命名歌单", list[1].name)
    }

    @Test
    fun brokenBodyOrErrorEnvelopeReturnsEmpty() {
        assertTrue(KugouRecommendParsing.playlists("not-json", OnlinePlatform.KUGOU).isEmpty())
        assertTrue(KugouRecommendParsing.playlists("""{"code":424,"msg":"fail"}""", OnlinePlatform.KUGOU).isEmpty())
    }
}