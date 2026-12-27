package com.shahaabapps.obscura.media

import com.shahaabapps.obscura.media.SplitLogic.Shares
import com.shahaabapps.obscura.vault.FileKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitLogicTest {

    @Test
    fun itemsAreSharedBetweenTheTwoHalves() {
        assertEquals(1 to 1, SplitLogic.halves(2))
        assertEquals(1 to 2, SplitLogic.halves(3))
        assertEquals(2 to 2, SplitLogic.halves(4))
        assertEquals(0 to 0, SplitLogic.place(3, 0))
        assertEquals(1 to 0, SplitLogic.place(3, 1))
        assertEquals(1 to 1, SplitLogic.place(3, 2))
        assertEquals(0 to 1, SplitLogic.place(4, 1))
    }

    @Test
    fun evenSharesGiveEveryoneTheSameRoomAndAllOfTheScreen() {
        for (count in 2..4) {
            val areas = (0 until count).map { SplitLogic.area(Shares(), count, it) }
            assertEquals(1f, areas.sum(), 0.0001f)
        }
        assertEquals(0.25f, SplitLogic.area(Shares(), 4, 3), 0.0001f)
        assertEquals(0.5f, SplitLogic.area(Shares(), 3, 0), 0.0001f)
    }

    @Test
    fun linesStopShortOfSqueezingAPaneAway() {
        assertEquals(SplitLogic.MIN_SHARE, SplitLogic.drag(0.2f, -0.5f), 0.0001f)
        assertEquals(1f - SplitLogic.MIN_SHARE, SplitLogic.drag(0.8f, 0.5f), 0.0001f)
        assertEquals(0.6f, SplitLogic.drag(0.5f, 0.1f), 0.0001f)
    }

    @Test
    fun doubleTapMakesOneTheMainOneAndAgainEvensThemOut() {
        for (count in 2..4) for (i in 0 until count) {
            val focused = SplitLogic.focus(Shares(), count, i)
            val mine = SplitLogic.area(focused, count, i)
            (0 until count).filter { it != i }.forEach { other ->
                assertTrue("item $i of $count is the biggest", mine > SplitLogic.area(focused, count, other))
            }
            assertEquals(1f, (0 until count).sumOf { SplitLogic.area(focused, count, it).toDouble() }.toFloat(), 0.0001f)
            assertEquals("again evens out", Shares(), SplitLogic.focus(focused, count, i))
        }
    }

    @Test
    fun focusKeepsTheChosenDirection() {
        val turned = Shares(across = true)
        assertTrue(SplitLogic.focus(turned, 4, 2).across)
        assertTrue(SplitLogic.focus(SplitLogic.focus(turned, 4, 2), 4, 2).across)
    }

    @Test
    fun twoToFourPhotosOrVideosCanBeShown() {
        assertTrue(SplitLogic.canShow(listOf(FileKind.PHOTO, FileKind.VIDEO)))
        assertTrue(SplitLogic.canShow(listOf(FileKind.VIDEO, FileKind.VIDEO, FileKind.GIF, FileKind.PHOTO)))
        assertFalse(SplitLogic.canShow(listOf(FileKind.PHOTO)))
        assertFalse(SplitLogic.canShow(List(5) { FileKind.PHOTO }))
        assertFalse(SplitLogic.canShow(listOf(FileKind.PHOTO, FileKind.DOCUMENT)))
    }
}
