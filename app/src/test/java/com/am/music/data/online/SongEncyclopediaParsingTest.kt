package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongEncyclopediaParsingTest {

    private val fallback = MusicParsing.EncyclopediaFallback(
        id = "186016",
        title = "晴天",
        artist = "周杰伦",
        album = "叶惠美",
        durationMs = 269000L,
        coverUrl = "https://fallback.example/a.jpg",
    )

    @Test
    fun parsesFullEncyclopediaPayload() {
        val body = """
            {
              "code": 200,
              "data": {
                "id": "186016",
                "name": "晴天",
                "artists": ["周杰伦"],
                "album": "叶惠美",
                "album_cover": "http://p1.music.126.net/a.jpg",
                "publish_date": "2003-07-31",
                "company": "杰威尔音乐",
                "genres": ["流行", "华语流行"],
                "tags": ["经典", "青春"],
                "language": "国语",
                "bpm": 69,
                "duration_ms": 269000,
                "description": "《晴天》收录于专辑《叶惠美》。",
                "appearances": ["收录于专辑《叶惠美》"],
                "credits": [
                  {"role": "作词", "names": ["周杰伦"]},
                  {"role": "作曲", "names": ["周杰伦"]}
                ],
                "awards": [
                  {"title": "第15届台湾金曲奖", "detail": "最佳作曲人提名"}
                ],
                "artist": {
                  "id": "6452",
                  "name": "周杰伦",
                  "avatar": "https://p1.music.126.net/avatar.jpg",
                  "brief": "华语流行歌手",
                  "album_count": 49,
                  "song_count": 591
                },
                "related_playlists": [
                  {
                    "id": "123456",
                    "name": "华语经典",
                    "cover": "http://p1.music.126.net/pl.jpg",
                    "play_count": 123456
                  }
                ]
              }
            }
        """.trimIndent()

        val enc = MusicParsing.songEncyclopedia(body, fallback, OnlinePlatform.NETEASE)
        assertNotNull(enc)
        enc!!
        assertEquals("晴天", enc.title)
        assertEquals(listOf("周杰伦"), enc.artists)
        assertEquals("叶惠美", enc.album)
        // http 图片统一升级成 https
        assertEquals("https://p1.music.126.net/a.jpg", enc.albumCover)
        assertEquals("2003-07-31", enc.publishDate)
        assertEquals("杰威尔音乐", enc.company)
        assertEquals(listOf("流行", "华语流行"), enc.genres)
        assertEquals(listOf("经典", "青春"), enc.tags)
        assertEquals("国语", enc.language)
        assertEquals(69, enc.bpm)
        assertEquals(269000L, enc.durationMs)
        assertEquals("《晴天》收录于专辑《叶惠美》。", enc.description)
        assertEquals(listOf("收录于专辑《叶惠美》"), enc.appearances)
        assertEquals(2, enc.credits.size)
        assertEquals("作词", enc.credits[0].role)
        assertEquals(listOf("周杰伦"), enc.credits[0].names)
        assertEquals(1, enc.awards.size)
        assertEquals("第15届台湾金曲奖", enc.awards[0].title)
        assertEquals("最佳作曲人提名", enc.awards[0].detail)

        val artist = enc.artist
        assertNotNull(artist)
        assertEquals("6452", artist!!.id)
        assertEquals("周杰伦", artist.name)
        assertEquals(OnlinePlatform.NETEASE, artist.platform)
        assertEquals("https://p1.music.126.net/avatar.jpg", artist.avatar)
        assertEquals("华语流行歌手", artist.brief)
        assertEquals(49, artist.albumCount)
        assertEquals(591, artist.songCount)

        assertEquals(1, enc.relatedPlaylists.size)
        assertEquals("123456", enc.relatedPlaylists[0].id)
        assertEquals("华语经典", enc.relatedPlaylists[0].name)
        assertEquals("https://p1.music.126.net/pl.jpg", enc.relatedPlaylists[0].cover)
        assertEquals(123456L, enc.relatedPlaylists[0].playCount)
        assertTrue(enc.hasExtendedInfo)
    }

    @Test
    fun fallsBackToSongFieldsWhenEncyclopediaSparse() {
        val body = """
            {"code": 200, "data": {"name": "", "artists": [], "album": ""}}
        """.trimIndent()
        val enc = MusicParsing.songEncyclopedia(body, fallback, OnlinePlatform.QQ)
        assertNotNull(enc)
        enc!!
        assertEquals("186016", enc.id)
        assertEquals("晴天", enc.title)
        assertEquals(listOf("周杰伦"), enc.artists)
        assertEquals("叶惠美", enc.album)
        assertEquals("https://fallback.example/a.jpg", enc.albumCover)
        assertEquals(269000L, enc.durationMs)
        assertNull(enc.bpm)
        assertNull(enc.artist)
    }

    @Test
    fun rejectsErrorCodeAndMissingData() {
        assertNull(MusicParsing.songEncyclopedia("""{"code":404,"data":{}}""", fallback, OnlinePlatform.NETEASE))
        assertNull(MusicParsing.songEncyclopedia("""{"code":200}""", fallback, OnlinePlatform.NETEASE))
        assertNull(MusicParsing.songEncyclopedia("not json", fallback, OnlinePlatform.NETEASE))
    }
}
