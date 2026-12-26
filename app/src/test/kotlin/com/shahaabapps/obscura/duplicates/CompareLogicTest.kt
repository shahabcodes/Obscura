package com.shahaabapps.obscura.duplicates

import com.shahaabapps.obscura.vault.FileKind
import com.shahaabapps.obscura.vault.VaultFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompareLogicTest {

    private fun video(id: String, w: Int? = 1920, h: Int? = 1080) =
        VaultFile(id, "$id.mp4", "video/mp4", FileKind.VIDEO, 1_000, 0, 0, ByteArray(0), id, w, h, 60_000)

    private fun photo(id: String) =
        VaultFile(id, "$id.jpg", "image/jpeg", FileKind.PHOTO, 100, 0, 0, ByteArray(0), id, 100, 100)

    @Test
    fun dimensionsShowWidthByHeightOrNothing() {
        assertEquals("1920×1080", CompareLogic.dimensions(video("a")))
        assertNull(CompareLogic.dimensions(video("b", w = null)))
        assertNull(CompareLogic.dimensions(video("c", w = 0, h = 0)))
    }

    @Test
    fun theSuggestedCopyPlaysFirst() {
        val a = video("a")
        val b = video("b")
        val group = DuplicateGroup(DuplicateKind.LOOK_ALIKE, listOf(a, b), best = b)
        assertEquals(listOf(b, a), CompareLogic.videos(group))
    }

    @Test
    fun onlyLookAlikeVideoSetsCanBeCompared() {
        val a = video("a")
        val b = video("b")
        assertTrue(CompareLogic.canCompare(DuplicateGroup(DuplicateKind.LOOK_ALIKE, listOf(a, b), a)))
        // Byte-for-byte the same: there is nothing to see.
        assertFalse(CompareLogic.canCompare(DuplicateGroup(DuplicateKind.EXACT, listOf(a, b), a)))
        assertFalse(CompareLogic.canCompare(DuplicateGroup(DuplicateKind.LOOK_ALIKE, listOf(photo("p"), photo("q")), photo("p"))))
        assertFalse(CompareLogic.canCompare(DuplicateGroup(DuplicateKind.LOOK_ALIKE, listOf(a, photo("p")), a)))
    }

    @Test
    fun otherCopySkipsTheOneAlreadyShown() {
        assertEquals(1, CompareLogic.nextCopy(2, current = 1, other = 0))
        assertEquals(2, CompareLogic.nextCopy(3, current = 1, other = 0))
        assertEquals(1, CompareLogic.nextCopy(3, current = 2, other = 0))
        assertEquals(2, CompareLogic.nextCopy(3, current = 0, other = 1))
    }

    @Test
    fun theSecondCopyIsPutBackInStepOnlyWhenItDrifts() {
        assertFalse(CompareLogic.drifted(10_000, 10_200, 60_000))
        assertTrue(CompareLogic.drifted(10_000, 10_400, 60_000))
        assertTrue(CompareLogic.drifted(10_400, 10_000, 60_000))
        // A shorter copy that has finished is left at its end.
        assertFalse(CompareLogic.drifted(60_500, 59_900, 60_000))
    }
}
