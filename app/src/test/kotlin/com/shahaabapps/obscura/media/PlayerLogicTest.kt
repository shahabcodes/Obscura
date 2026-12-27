package com.shahaabapps.obscura.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerLogicTest {
    @Test
    fun onlyAPlaceWorthComingBackToIsKept() {
        assertEquals(30_000L, ResumeLogic.keep(30_000, 90_000))
        assertNull("just started", ResumeLogic.keep(4_999, 90_000))
        assertNull("as good as finished", ResumeLogic.keep(80_001, 90_000))
        assertNull("finished", ResumeLogic.keep(90_000, 90_000))
        assertNull("a short clip", ResumeLogic.keep(30_000, 59_999))
        assertNull("length not known", ResumeLogic.keep(30_000, 0))
    }

    @Test
    fun theOuterThirdsSkipAndTheMiddleZooms() {
        assertEquals(-1, PlayerChrome.skipSide(10f, 300))
        assertEquals(0, PlayerChrome.skipSide(150f, 300))
        assertEquals(1, PlayerChrome.skipSide(290f, 300))
        assertEquals(0, PlayerChrome.skipSide(10f, 0))
    }

    @Test
    fun aSkipStaysInsideTheVideo() {
        assertEquals(0L, PlayerChrome.skipTo(4_000, -10_000, 60_000))
        assertEquals(14_000L, PlayerChrome.skipTo(4_000, 10_000, 60_000))
        assertEquals(59_500L, PlayerChrome.skipTo(55_000, 10_000, 60_000))
        assertEquals("already past that: not backwards", 59_900L, PlayerChrome.skipTo(59_900, 10_000, 60_000))
        assertEquals("length not known yet", 14_000L, PlayerChrome.skipTo(4_000, 10_000, -1))
    }
}
