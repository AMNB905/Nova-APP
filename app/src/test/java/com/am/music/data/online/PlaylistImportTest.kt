package com.am.music.data.online

import com.am.music.data.model.OnlinePlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistImportTest {

    @Test
    fun parsesKugouGcidShareLink() {
        val raw = "https://m.kugou.com/songlist/gcid_3z16err5az3z0d6/?src_cid=3z16err5az3z0d6&uid=2175596510&chl=message&iszlist=1"
        val result = PlaylistLinkParser.parse("分享歌单 " + raw + " 快来听")
        assertTrue(result is PlaylistLinkResult.Ok)
        result as PlaylistLinkResult.Ok
        assertEquals(OnlinePlatform.KUGOU, result.platform)
        assertEquals("gcid_3z16err5az3z0d6", result.id)
    }

    @Test
    fun parsesKugouNumericSpecialId() {
        val result = PlaylistLinkParser.parse("https://www.kugou.com/yy/special/single/123456.html")
        assertTrue(result is PlaylistLinkResult.Ok)
        result as PlaylistLinkResult.Ok
        assertEquals(OnlinePlatform.KUGOU, result.platform)
        assertEquals("123456", result.id)
    }

    @Test
    fun parsesKugouPlistLink() {
        val result = PlaylistLinkParser.parse("https://m.kugou.com/plist/list/123456?specialid=123456")
        assertTrue(result is PlaylistLinkResult.Ok)
        result as PlaylistLinkResult.Ok
        assertEquals(OnlinePlatform.KUGOU, result.platform)
        assertEquals("123456", result.id)
    }

    @Test
    fun stillParsesNeteaseAndQqLinks() {
        val netease = PlaylistLinkParser.parse("https://music.163.com/m/playlist?id=7415309581&creatorId=1")
        assertEquals(PlaylistLinkResult.Ok(OnlinePlatform.NETEASE, "7415309581"), netease)
        val qq = PlaylistLinkParser.parse("https://y.qq.com/n/ryqq/playlist/8319686015")
        assertEquals(PlaylistLinkResult.Ok(OnlinePlatform.QQ, "8319686015"), qq)
    }
}