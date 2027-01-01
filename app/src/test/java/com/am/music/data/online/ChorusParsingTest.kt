package com.am.music.data.online

import com.am.music.data.model.SongChorus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChorusParsingTest {

    @Test
    fun parsesCode0Range() {
        val chorus = MusicParsing.chorus("""{"code":0,"data":{"startMs":84170,"endMs":142170}}""")!!
        assertEquals(84170L, chorus.main.startMs)
        assertEquals(142170L, chorus.main.endMs)
        assertTrue(chorus.main.hasRange)
        assertFalse(chorus.main.tentative)
    }

    @Test
    fun parsesCode200StartOnlyAsTentative() {
        val chorus = MusicParsing.chorus("""{"code":200,"data":{"startMs":81216}}""")!!
        assertEquals(81216L, chorus.main.startMs)
        assertEquals(0L, chorus.main.endMs)
        assertFalse(chorus.main.hasRange)
        assertTrue(chorus.main.tentative)
        assertTrue(chorus.main.contains(81217L).not())
    }

    @Test
    fun treatsMissingOrZeroEndAsTentative() {
        val chorus = MusicParsing.chorus("""{"code":200,"data":{"startMs":1000,"endMs":1000}}""")!!
        assertTrue(chorus.main.tentative)
        assertEquals(0L, chorus.main.endMs)
    }

    @Test
    fun rejectsUnhealthyEmptyOrInvalidBodies() {
        assertNull(MusicParsing.chorus("""{"code":502,"msg":"upstream"}"""))
        assertNull(MusicParsing.chorus("""{"code":0,"data":null}"""))
        assertNull(MusicParsing.chorus("""{"code":0,"data":{"startMs":0,"endMs":1000}}"""))
        assertNull(MusicParsing.chorus("not-json"))
    }

    @Test
    fun containsUsesHalfOpenRange() {
        val span = SongChorus(com.am.music.data.model.ChorusSpan(1000, 2000)).main
        assertTrue(span.contains(1000))
        assertTrue(span.contains(1999))
        assertFalse(span.contains(2000))
    }
}
