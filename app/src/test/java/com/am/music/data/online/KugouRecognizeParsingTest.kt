package com.am.music.data.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 酷狗听歌识曲响应（`/kugou/api/recognize`）→ 曲目字段的映射。 */
class KugouRecognizeParsingTest {

    @Test
    fun hitSongMapsHashAlbumAndCover() {
        val body = """
            {"code":0,"msg":"ok","data":{"version":"v1","hit":true,"pcm_second":"","status":1,"songs":[
              {"songname":"晴天","singername":"周杰伦","songid":"722523194","mixsongid":"32100650",
               "hash_128":"B3A52A7A958BF0AED0EBFBA2E9A818B7","hash_320":"","hash_flac":"",
               "album_id":"966846","timelength_128":269,
               "album":[{"albumid":"966846","albumname":"叶惠美","img":"http://imge.kugou.com/stdmusic/{size}/20200101/cover.jpg"}],
               "authors":[{"author_id":"1","author_name":"周杰伦"}]}
            ]}}
        """.trimIndent()
        val track = MusicParsing.kugouRecognizeTrack(body)!!
        assertEquals("B3A52A7A958BF0AED0EBFBA2E9A818B7-32100650-966846", track.id)
        assertEquals("晴天", track.title)
        assertEquals("周杰伦", track.artist)
        assertEquals("叶惠美", track.album)
        assertEquals(269_000L, track.durationMs)
        assertEquals("B3A52A7A958BF0AED0EBFBA2E9A818B7", track.sourceId)
        assertEquals("https://imge.kugou.com/stdmusic/500/20200101/cover.jpg", track.coverUrl)
    }

    @Test
    fun missReturnsNull() {
        val body = """{"code":0,"msg":"ok","data":{"version":"v1","hit":false,"pcm_second":"","status":1,"songs":[]}}"""
        assertNull(MusicParsing.kugouRecognizeTrack(body))
    }

    @Test
    fun hashFallsBackToNextQualityField() {
        val body = """
            {"code":0,"msg":"ok","data":{"hit":true,"songs":[
              {"songname":"稻香","singername":"周杰伦","mixsongid":"99","album_id":"7",
               "hash_128":"","hash_320":"","hash_flac":"ABCDEF","hash_high":"","hash_hit":""}
            ]}}
        """.trimIndent()
        val track = MusicParsing.kugouRecognizeTrack(body)!!
        assertEquals("ABCDEF-99-7", track.id)
        // 没有任何 hash 可用（取链缺 hash）就不算命中
        val noHash = """{"code":0,"data":{"hit":true,"songs":[{"songname":"x","singername":"y","mixsongid":"1"}]}}"""
        assertNull(MusicParsing.kugouRecognizeTrack(noHash))
    }

    @Test
    fun albumAndAuthorsAcceptSingleObjectAndMissingAlbumId() {
        val body = """
            {"code":0,"msg":"ok","data":{"hit":true,"songs":[
              {"songname":"七里香","singername":"","author_name":"","mixsongid":"555","album_id":"",
               "hash_128":"H1","timelength_320":240000,
               "album":{"albumid":"888","albumname":"七里香","img":"https://imge.kugou.com/stdmusic/400/x.jpg"},
               "authors":{"author_id":"2","author_name":"周杰伦"}}
            ]}}
        """.trimIndent()
        val track = MusicParsing.kugouRecognizeTrack(body)!!
        // album_id 缺失时用 album[0].albumid；album 是单对象也能读
        assertEquals("H1-555-888", track.id)
        assertEquals("周杰伦", track.artist)
        assertEquals("七里香", track.album)
        // 240000 明显是毫秒，不能再乘 1000
        assertEquals(240_000L, track.durationMs)
        assertEquals("https://imge.kugou.com/stdmusic/400/x.jpg", track.coverUrl)
    }

    @Test
    fun authorsArrayJoinsNamesWhenNoSingleSinger() {
        val body = """
            {"code":0,"msg":"ok","data":{"hit":true,"songs":[
              {"songname":"合唱曲","singername":"","mixsongid":"1","album_id":"2","hash_128":"H2",
               "authors":[{"author_name":"甲"},{"author_name":"乙"}]}
            ]}}
        """.trimIndent()
        val track = MusicParsing.kugouRecognizeTrack(body)!!
        assertEquals("甲、乙", track.artist)
        assertTrue(track.coverUrl == null)
    }

    @Test
    fun malformedBodyReturnsNullInsteadOfThrowing() {
        assertNull(MusicParsing.kugouRecognizeTrack("not json"))
        assertNull(MusicParsing.kugouRecognizeTrack("""{"code":400,"msg":"酷狗未登录，无法识曲"}"""))
    }
}