package com.am.music.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 自动换源的硬约束：歌名和作者都要完全一致。 */
class SongExactMatchTest {

    @Test
    fun exactTitleAndArtistMatches() {
        assertTrue(
            SongExactMatch.sameTitleArtist(
                "Born a Stranger", "Kan R. Gao",
                "Born a Stranger", "Kan R. Gao",
            ),
        )
    }

    @Test
    fun differentVersionSuffixDoesNotMatch() {
        assertFalse(
            SongExactMatch.sameTitleArtist(
                "晴天", "周杰伦",
                "晴天 (Live)", "周杰伦",
            ),
        )
        assertFalse(
            SongExactMatch.sameTitleArtist(
                "晴天", "周杰伦",
                "晴天 伴奏", "周杰伦",
            ),
        )
    }

    @Test
    fun partialArtistDoesNotMatch() {
        assertFalse(
            SongExactMatch.sameTitleArtist(
                "夜曲", "周杰伦",
                "夜曲", "周杰伦 / 费玉清",
            ),
        )
        assertFalse(
            SongExactMatch.sameTitleArtist(
                "夜曲", "周杰伦",
                "夜曲", "周杰",
            ),
        )
    }

    @Test
    fun formattingDifferencesAreTolerated() {
        assertTrue(
            SongExactMatch.sameTitleArtist(
                "  Born a Stranger ", "Kan R. Gao",
                "ｂｏｒｎ　ａ　ｓｔｒａｎｇｅｒ", "ｋａｎ　ｒ．　ｇａｏ",
            ),
        )
        // 多歌手：分隔符、顺序、全半角写法不同都算同一组作者
        assertTrue(
            SongExactMatch.sameTitleArtist(
                "珊瑚海", "周杰伦 / 梁心颐",
                "珊瑚海", "梁心颐、周杰伦",
            ),
        )
        assertTrue(
            SongExactMatch.sameTitleArtist(
                "珊瑚海", "周杰伦 feat. 梁心颐",
                "珊瑚海", "周杰伦 & 梁心颐",
            ),
        )
    }

    @Test
    fun differentTitleDoesNotMatch() {
        assertFalse(
            SongExactMatch.sameTitleArtist(
                "夜曲", "周杰伦",
                "夜曲2", "周杰伦",
            ),
        )
    }

    @Test
    fun blankArtistNeverMatches() {
        assertFalse(SongExactMatch.sameTitleArtist("晴天", "", "晴天", ""))
        assertFalse(SongExactMatch.sameTitleArtist("晴天", "  ", "晴天", "  "))
    }

    @Test
    fun identityIgnoresArtistOrderAndCase() {
        assertEquals(
            SongExactMatch.identity("珊瑚海", "周杰伦 / 梁心颐"),
            SongExactMatch.identity("珊瑚海", "梁心颐、周杰伦"),
        )
        assertEquals(
            SongExactMatch.identity("Born a Stranger", "Kan R. Gao"),
            SongExactMatch.identity("born a stranger", "kan r. gao"),
        )
    }
}