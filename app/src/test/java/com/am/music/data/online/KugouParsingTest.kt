package com.am.music.data.online

import com.am.music.data.lyrics.LrcParser
import com.am.music.data.model.OnlinePlatform
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouParsingTest {

    @Test
    fun trackCodecRoundTripsAndKeepsQueueKeySafe() {
        val id = KugouTrackCodec.encode("B3A52A7A958BF0AED0EBFBA2E9A818B7", "32100650", "966846")
        assertEquals("B3A52A7A958BF0AED0EBFBA2E9A818B7-32100650-966846", id)
        assertFalse(id.contains('|'))
        val ref = KugouTrackCodec.decode(id)
        assertNotNull(ref)
        assertEquals("B3A52A7A958BF0AED0EBFBA2E9A818B7", ref!!.hash)
        assertEquals("32100650", ref.albumAudioId)
        assertEquals("966846", ref.albumId)
    }

    @Test
    fun qualityMappingMatchesBackendContract() {
        assertEquals("highest", kugouQualityParam("auto"))
        assertEquals("flac", kugouQualityParam("flac"))
        assertEquals("320", kugouQualityParam("320"))
        assertEquals("128", kugouQualityParam("128"))
    }

    @Test
    fun kugouStreamUrlKeepsOriginalScheme() {
        val http = "http://fs.youthandroid2.kugou.com/202612191156/abc/yp/full/song.flac"
        assertEquals(http, kugouStreamUrl("  $http  "))
        val https = "https://fsandroid.kugou.com/202612191156/abc/yp/full/song.flac"
        assertEquals(https, kugouStreamUrl(https))
        assertEquals(null, kugouStreamUrl(""))
        assertEquals(null, kugouStreamUrl("ftp://example.com/a.mp3"))
    }

    @Test
    fun kugouLinkRetriesTransientFailureUntilReady() = runBlocking {
        var calls = 0
        val good = """{"data":{"isTrial":false,"url":"http://fsandroid.kugou.com/a.mp3"}}"""
        val body = fetchKugouLinkBody(
            request = {
                calls++
                if (calls < 3) null else good
            },
            isReady = { it.contains("http://") },
            delaysMs = longArrayOf(0L, 1L, 1L),
        )
        assertEquals(good, body)
        assertEquals(3, calls)
    }

    @Test
    fun kugouLinkReturnsFirstReadyBodyWithoutRetry() = runBlocking {
        var calls = 0
        val body = fetchKugouLinkBody(
            request = { calls++; "ready" },
            isReady = { true },
            delaysMs = longArrayOf(0L, 1L, 1L),
        )
        assertEquals("ready", body)
        assertEquals(1, calls)
    }

    @Test
    fun kugouLinkGivesUpAfterLastAttemptAndKeepsLastBody() = runBlocking {
        var calls = 0
        val empty = """{"code":200,"data":{"url":""}}"""
        val body = fetchKugouLinkBody(
            request = { calls++; empty },
            isReady = { false },
            delaysMs = longArrayOf(0L, 1L, 1L),
        )
        assertEquals(3, calls)
        assertEquals(empty, body)
    }

    @Test
    fun kugouLinkStopsWhenAttemptIsSlow() = runBlocking {
        var calls = 0
        fetchKugouLinkBody(
            request = { calls++; null },
            isReady = { false },
            delaysMs = longArrayOf(0L, 1L, 1L),
            slowAttemptMs = 0L,
        )
        assertEquals(1, calls)
    }

    @Test
    fun convertsWordTimedLyricsToWordLrc() {
        val raw = """
            [ti:晴天]
            [ar:周杰伦]
            [2250,1800]<0,300,0>故<300,300,0>事<600,300,0>的<900,300,0>小<1200,300,0>黄<1500,300,0>花
        """.trimIndent()
        val lrc = MusicParsing.kugouWordToLrc(raw)
        val expected = "[00:02.250]故[00:02.550]事[00:02.850]的[00:03.150]小[00:03.450]黄[00:03.750]花"
        assertEquals(expected, lrc)

        val lines = LrcParser.parse(lrc)
        assertEquals(1, lines.size)
        assertEquals(2250L, lines[0].timeMs)
        assertEquals("故事的小黄花", lines[0].text)
        assertTrue(lines[0].hasWords)
        assertEquals(6, lines[0].words.size)
        assertEquals(2550L, lines[0].words[1].timeMs)
    }

    @Test
    fun preservesSpacesInEnglishWords() {
        val raw = "[0,2250]<0,160,0>Jay<480,160,0> <640,160,0>Chou"
        val lrc = MusicParsing.kugouWordToLrc(raw)
        assertEquals("[00:00.000]Jay[00:00.480] [00:00.640]Chou", lrc)
        val lines = LrcParser.parse(lrc)
        assertEquals(1, lines.size)
        assertEquals("Jay Chou", lines[0].text)
    }

    @Test
    fun dropsMetadataAndBlankWordLines() {
        val raw = """
            [ti:晴天]
            [ar:周杰伦]
            [2250,450]<0,450,0>晴天
            [5000,450]<0,450,0>
        """.trimIndent()
        assertEquals("[00:02.250]晴天", MusicParsing.kugouWordToLrc(raw))
    }

    @Test
    fun healthParserReadsLoginAndVipState() {
        val vip = parseKugouHealth("""{"code":200,"data":{"ok":true,"loggedIn":true,"vip":true}}""")
        assertTrue(vip.ok)
        assertTrue(vip.loggedIn)
        assertTrue(vip.vip)
        assertEquals(3, vip.score)

        val guest = parseKugouHealth("""{"code":200,"data":{"ok":true,"loggedIn":false}}""")
        assertTrue(guest.ok)
        assertFalse(guest.loggedIn)
        assertEquals(1, guest.score)

        val failed = parseKugouHealth(null)
        assertFalse(failed.ok)
        assertEquals(0, failed.score)
    }

    @Test
    fun editionChooserPrefersBetterHealthAndTieGoesStandard() {
        val vip = KugouHealth(ok = true, loggedIn = true, vip = true)
        val loggedIn = KugouHealth(ok = true, loggedIn = true, vip = false)
        val guest = KugouHealth(ok = true, loggedIn = false, vip = false)
        val down = KugouHealth(ok = false, loggedIn = false, vip = false)
        assertEquals(KugouEdition.STANDARD, chooseKugouEdition(vip, vip))
        assertEquals(KugouEdition.STANDARD, chooseKugouEdition(vip, loggedIn))
        assertEquals(KugouEdition.CONCEPT, chooseKugouEdition(down, guest))
        assertEquals(KugouEdition.CONCEPT, chooseKugouEdition(loggedIn, vip))
        assertEquals(KugouEdition.STANDARD, chooseKugouEdition(down, down))
        assertEquals(KugouEdition.CONCEPT, KugouEdition.STANDARD.other())
        assertEquals(KugouEdition.STANDARD, KugouEdition.CONCEPT.other())
    }

    @Test
    fun platformEntriesMergeKugouWhileKeepingLegacyKeyParseable() {
        assertEquals(
            listOf(
                OnlinePlatform.QQ,
                OnlinePlatform.NETEASE,
                OnlinePlatform.QISHUI,
                OnlinePlatform.BODIAN,
                OnlinePlatform.KUGOU,
            ),
            OnlinePlatform.primaryEntries,
        )
        assertEquals("酷狗", OnlinePlatform.KUGOU.label)
        assertEquals("酷狗", OnlinePlatform.KUGOU_CONCEPT.label)
        assertEquals(OnlinePlatform.KUGOU, OnlinePlatform.unified(OnlinePlatform.KUGOU_CONCEPT))
        assertEquals(OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT.unified())
        assertEquals(OnlinePlatform.BODIAN, OnlinePlatform.unified(OnlinePlatform.BODIAN))
        assertEquals(OnlinePlatform.KUGOU_CONCEPT, OnlinePlatform.fromKey("kg"))
        assertEquals(OnlinePlatform.KUGOU, OnlinePlatform.fromKey("kugou"))
    }
}