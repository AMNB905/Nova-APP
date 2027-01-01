package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedDiscoverTest {

    @Test
    fun parsesFeedTrackFieldsFromAllSources() {
        val qq = MusicParsing.songFields(
            JSONObject(
                """{"id":"001e7VNQ43nv4W","name":"牵丝戏","artist":"银临、Aki阿杰","album":"牵丝戏",
                "durationMs":239000,"cover":"https://img.example.com/a.jpg",
                "extra":{"song_id":"104139965"}}""",
            ),
            OnlinePlatform.QQ,
        )
        assertNotNull(qq)
        assertEquals("001e7VNQ43nv4W", qq!!.id)
        assertEquals("牵丝戏", qq.title)
        assertEquals("104139965", qq.sourceId)
        assertEquals("https://img.example.com/a.jpg", qq.coverUrl)

        val wy = MusicParsing.songFields(
            JSONObject(
                """{"id":"186016","name":"晴天","artist":"周杰伦","album":"叶惠美","durationMs":269000,
                "cover":"https://img.example.com/b.jpg"}""",
            ),
            OnlinePlatform.NETEASE,
        )
        assertNotNull(wy)
        assertEquals("186016", wy!!.id)
        assertNull(wy.sourceId)

        val kg = MusicParsing.kugouSongFields(
            JSONObject(
                """{"id":"","title":"晚风心里吹","artist":"花花兔","album":"晚风心里吹",
                "durationMs":186000,"remoteId":"9AA7F6C7F12CF35E939C1F46D13EA98A",
                "artworkUrl":"https://img.example.com/c.jpg",
                "platformData":{"album_audio_id":"437936580","album_id":"66740235","hash":"9AA7F6C7F12CF35E939C1F46D13EA98A"}}""",
            ),
        )
        assertNotNull(kg)
        assertEquals("晚风心里吹", kg!!.title)
        assertEquals("9AA7F6C7F12CF35E939C1F46D13EA98A", kg.sourceId)
        assertEquals("9AA7F6C7F12CF35E939C1F46D13EA98A-437936580-66740235", kg.id)
        assertEquals("https://img.example.com/c.jpg", kg.coverUrl)

        val bd = MusicParsing.songFields(
            JSONObject(
                """{"id":"189118393","title":"反方向的钟","artist":"九三","album":"九三的翻唱",
                "durationMs":114000,"artworkUrl":"https://img.example.com/d.webp",
                "platformData":{"bodian_id":"189118393"}}""",
            ),
            OnlinePlatform.BODIAN,
        )
        assertNotNull(bd)
        assertEquals("189118393", bd!!.id)
        assertEquals("反方向的钟", bd.title)
        assertEquals("https://img.example.com/d.webp", bd.coverUrl)

        val qs = MusicParsing.songFields(
            JSONObject(
                """{"id":"7698840430121191475","name":"你的不经意","artist":"Fozik佛子克",
                "album":"你的不经意","durationMs":191667,"cover":"https://img.example.com/e.jpg",
                "vip":true,"climaxStartMs":57024}""",
            ),
            OnlinePlatform.QISHUI,
        )
        assertNotNull(qs)
        assertEquals("你的不经意", qs!!.title)
        assertEquals(191667L, qs.durationMs)
        // 缺 hash 的酷狗曲目会被跳过，避免生成无法取链的条目
        assertNull(MusicParsing.kugouSongFields(JSONObject("""{"id":"1","title":"无 hash"}""")))
    }

    @Test
    fun rejectsUnhealthyFeedBody() {
        assertNull(MusicParsing.personalizedFeed("""{"code":502,"msg":"upstream"}""", OnlinePlatform.NETEASE))
        assertNull(MusicParsing.personalizedFeed("""{"code":200,"data":{"other":[]}}""", OnlinePlatform.QQ))
        assertNull(MusicParsing.personalizedFeed("not-json", OnlinePlatform.KUGOU))
    }

    @Test
    fun mergesDiscoverInterleavingAndDeduplicates() {
        val qq = song(OnlinePlatform.QQ, "qq1", "晴天", "周杰伦")
        val wySame = song(OnlinePlatform.NETEASE, "wy1", " 晴天 ", "周杰伦")
        val kg = song(OnlinePlatform.KUGOU, "kg1", "七里香", "周杰伦")
        val bd = song(OnlinePlatform.BODIAN, "bd1", "稻香", "周杰伦")
        val merged = UnifiedDiscover.merge(
            hotBySource = mapOf(
                OnlinePlatform.QQ to listOf("周杰伦", "晴天"),
                OnlinePlatform.NETEASE to listOf("晴天", "稻香"),
            ),
            playlistsBySource = mapOf(
                OnlinePlatform.NETEASE to listOf(
                    playlist("wy11", OnlinePlatform.NETEASE),
                    playlist("wy12", OnlinePlatform.NETEASE),
                ),
                OnlinePlatform.KUGOU to listOf(playlist("kg11", OnlinePlatform.KUGOU)),
            ),
            dailyBySource = mapOf(
                OnlinePlatform.QQ to listOf(qq),
                OnlinePlatform.NETEASE to listOf(wySame),
                OnlinePlatform.KUGOU to listOf(kg),
                OnlinePlatform.BODIAN to listOf(bd),
            ),
            reachable = true,
        )
        assertEquals(listOf("周杰伦", "晴天", "稻香"), merged.hotKeywords)
        assertEquals(listOf("wy11", "kg11", "wy12"), merged.playlists.map { it.id })
        assertEquals(listOf("qq1", "kg1", "bd1"), merged.dailySongs.map { it.id })
        assertEquals(true, merged.reachable)
    }

    @Test
    fun mergeFeedsMergesSnapshotsAndReachability() {
        val merged = UnifiedDiscover.mergeFeeds(
            mapOf(
                OnlinePlatform.QQ to DiscoverFeed(
                    hotKeywords = listOf("热歌"),
                    playlists = emptyList(),
                    dailySongs = listOf(song(OnlinePlatform.QQ, "q1", "A", "1")),
                    reachable = false,
                ),
                OnlinePlatform.NETEASE to DiscoverFeed(
                    hotKeywords = listOf("热歌", "新歌"),
                    playlists = listOf(playlist("w1", OnlinePlatform.NETEASE)),
                    dailySongs = listOf(song(OnlinePlatform.NETEASE, "w2", "B", "2")),
                    reachable = true,
                ),
            ),
        )
        assertEquals(listOf("热歌", "新歌"), merged.hotKeywords)
        assertEquals(listOf("w1"), merged.playlists.map { it.id })
        assertEquals(listOf("q1", "w2"), merged.dailySongs.map { it.id })
        assertEquals(true, merged.reachable)
    }

    @Test
    fun mergesPersonalizedAcrossFiveSourcesWithLimit() {
        val bySource = mapOf(
            OnlinePlatform.QQ to listOf(
                song(OnlinePlatform.QQ, "q1", "A", "1"),
                song(OnlinePlatform.QQ, "q2", "B", "1"),
            ),
            OnlinePlatform.NETEASE to listOf(song(OnlinePlatform.NETEASE, "w1", "C", "2")),
            OnlinePlatform.QISHUI to listOf(song(OnlinePlatform.QISHUI, "s1", "D", "3")),
            OnlinePlatform.BODIAN to listOf(song(OnlinePlatform.BODIAN, "b1", "E", "4")),
            OnlinePlatform.KUGOU to listOf(song(OnlinePlatform.KUGOU, "k1", "F", "5")),
        )
        val merged = UnifiedDiscover.mergePersonalized(bySource)
        assertEquals(listOf("q1", "w1", "s1", "b1", "k1", "q2"), merged.map { it.id })
        assertEquals(3, UnifiedDiscover.mergePersonalized(bySource, limit = 3).size)
        // 跨源同曲只保留先出现的那一首
        val dup = mapOf(
            OnlinePlatform.QQ to listOf(song(OnlinePlatform.QQ, "q1", "晴天", "周杰伦")),
            OnlinePlatform.NETEASE to listOf(song(OnlinePlatform.NETEASE, "w1", "晴天 ", "周杰伦")),
        )
        assertEquals(listOf("q1"), UnifiedDiscover.mergePersonalized(dup).map { it.id })
    }

    @Test
    fun discoverRulesExposeExpectedSources() {
        assertEquals(
            listOf(OnlinePlatform.QQ, OnlinePlatform.NETEASE),
            UnifiedDiscover.hotSources,
        )
        assertEquals(
            listOf(OnlinePlatform.NETEASE, OnlinePlatform.KUGOU),
            UnifiedDiscover.playlistSources,
        )
        assertEquals(
            listOf(OnlinePlatform.QQ, OnlinePlatform.NETEASE, OnlinePlatform.KUGOU, OnlinePlatform.BODIAN),
            UnifiedDiscover.dailySources,
        )
        assertEquals(OnlinePlatform.primaryEntries, UnifiedDiscover.feedSources)
        assertTrue(UnifiedDiscover.normalizeText("  Hello   World ") == "hello world")
    }

    private fun playlist(id: String, platform: OnlinePlatform) = OnlinePlaylist(
        id = id,
        name = "歌单$id",
        coverUrl = null,
        playCount = 0,
        trackCount = 0,
        creator = "",
        platform = platform,
    )

    /**
     * 单测里 android.net.Uri.EMPTY 是返回默认值的桩（为 null），无法走 Song 构造器；
     * 用 Unsafe 构造只带合并规则会读取的字段的 Song 壳对象。
     */
    private fun song(platform: OnlinePlatform, id: String, title: String, artist: String): Song {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafeField = unsafeClass.getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null)
        val allocator = unsafeClass.getMethod("allocateInstance", Class::class.java)
        val song = allocator.invoke(unsafe, Song::class.java) as Song
        fun put(name: String, value: Any?) {
            val field = Song::class.java.getDeclaredField(name)
            field.isAccessible = true
            field.set(song, value)
        }
        put("id", id)
        put("title", title)
        put("artist", artist)
        put("album", "专辑")
        put("durationMs", 200000L)
        put("source", com.am.music.data.model.SongSource.ONLINE)
        put("platform", platform)
        return song
    }
}
