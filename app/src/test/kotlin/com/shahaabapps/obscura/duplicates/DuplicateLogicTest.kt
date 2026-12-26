package com.shahaabapps.obscura.duplicates

import com.shahaabapps.obscura.vault.FileKind
import com.shahaabapps.obscura.vault.VaultFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicateLogicTest {

    private fun photo(id: String, sha: String = id, phash: Long?, taken: Long = 0, size: Long = 100, w: Int = 100, h: Int = 100, sealed: Long = 0) =
        VaultFile(id, "$id.jpg", "image/jpeg", FileKind.PHOTO, size, taken, sealed, ByteArray(0), sha, w, h, phash = phash)

    private fun doc(id: String, sha: String, sealed: Long) =
        VaultFile(id, "$id.pdf", "application/pdf", FileKind.DOCUMENT, 500, 0, sealed, ByteArray(0), sha)

    private fun video(id: String, phash: Long?, durationMs: Long?, size: Long = 1_000, w: Int = 1920, h: Int = 1080, taken: Long = 0) =
        VaultFile(id, "$id.mp4", "video/mp4", FileKind.VIDEO, size, taken, 0, ByteArray(0), id, w, h, durationMs, phash = phash)

    private val clip = 0x0F0F_F0F0_1234_5678L

    @Test
    fun theSameVideoSavedTwiceIsFoundAndTheSharperCopyKept() {
        val original = video("original", clip, 61_000, size = 90_000_000)
        val whatsapp = video("whatsapp", clip xor 0b1011, 61_040, size = 9_000_000, w = 848, h = 480) // 3 bits off
        val other = video("other", clip.inv(), 61_000)
        val g = DuplicateLogic.find(listOf(whatsapp, original, other)).single()
        assertEquals(DuplicateKind.LOOK_ALIKE, g.kind)
        assertEquals("original", g.best.id)
        assertEquals(listOf("whatsapp"), g.extras.map { it.id })
    }

    @Test
    fun videosThatLookAlikeButLastDifferentTimesAreNotTheSame() {
        // Two clips filmed in the same place, 10 s and 40 s long: same middle frame, different videos.
        val groups = DuplicateLogic.find(listOf(video("short", clip, 10_000), video("long", clip, 40_000)))
        assertTrue(groups.isEmpty())
    }

    @Test
    fun aMatchingMiddleFrameIsNotEnoughOnItsOwn() {
        val a = video("a", clip, 30_000)
        val b = video("b", clip, 30_000)
        assertTrue(DuplicateLogic.find(listOf(a, b)) { _, _ -> false }.isEmpty())
        assertEquals(1, DuplicateLogic.find(listOf(a, b)) { _, _ -> true }.size)
    }

    @Test
    fun framesWithTheSameEdgesInOtherColoursAreDifferent() {
        val blue = IntArray(48) { if (it % 3 == 2) 220 else 60 }
        val blueish = IntArray(48) { if (it % 3 == 2) 205 else 70 }
        val orange = IntArray(48) { if (it % 3 == 0) 230 else 90 }
        assertTrue(DuplicateLogic.sameFrame(clip, clip xor 0b11, blue, blueish))
        assertTrue(!DuplicateLogic.sameFrame(clip, clip, blue, orange))
        assertTrue(!DuplicateLogic.sameFrame(clip, clip.inv(), blue, blue))
    }

    @Test
    fun lengthSlackIsASecondOrTwoPercent() {
        assertTrue(DuplicateLogic.sameLength(5_000, 5_900))
        assertTrue(!DuplicateLogic.sameLength(5_000, 6_100))
        assertTrue(DuplicateLogic.sameLength(600_000, 611_000)) // 10 min, 11 s apart: under 2%
        assertTrue(!DuplicateLogic.sameLength(600_000, 615_000))
        assertTrue(!DuplicateLogic.sameLength(null, 5_000))
    }

    @Test
    fun blankFramesNeverMakeVideosTheSame() {
        // A black middle frame has no edges: every such video would look alike.
        val groups = DuplicateLogic.find(listOf(video("a", 0L, 30_000), video("b", 0L, 30_000), video("c", 1L, 30_000)))
        assertTrue(groups.isEmpty())
    }

    @Test
    fun aVideoIsNeverGroupedWithAPhoto() {
        val groups = DuplicateLogic.find(listOf(video("v", clip, 30_000), photo("p", phash = clip)))
        assertTrue(groups.isEmpty())
    }

    @Test
    fun dHashComparesNeighbours() {
        // Brightness rising left to right everywhere: no pixel is brighter than its right neighbour.
        assertEquals(0L, DuplicateLogic.dHash(IntArray(72) { it % 9 }))
        // Falling everywhere: all 64 bits set.
        assertEquals(-1L, DuplicateLogic.dHash(IntArray(72) { 8 - it % 9 }))
    }

    @Test
    fun exactCopiesKeepTheFirstSealed() {
        val groups = DuplicateLogic.find(listOf(doc("b", "same", sealed = 20), doc("a", "same", sealed = 10), doc("c", "other", 5)))
        val g = groups.single()
        assertEquals(DuplicateKind.EXACT, g.kind)
        assertEquals("a", g.best.id)
        assertEquals(listOf("b"), g.extras.map { it.id })
        assertEquals(500L, g.reclaimableBytes)
    }

    @Test
    fun lookAlikesGroupAndKeepTheSharpest() {
        val base = 0x0F0F_F0F0_1234_5678L
        val small = photo("small", phash = base, w = 800, h = 600, size = 90)
        val large = photo("large", phash = base xor 0b111, w = 4000, h = 3000, size = 900) // 3 bits apart
        val other = photo("other", phash = base.inv(), w = 4000, h = 3000)
        val g = DuplicateLogic.find(listOf(small, large, other)).single()
        assertEquals(DuplicateKind.LOOK_ALIKE, g.kind)
        assertEquals("large", g.best.id)
        assertEquals(listOf("small"), g.extras.map { it.id })
    }

    @Test
    fun burstsNeedTimeAndSimilarity() {
        val base = 0x5555_AAAA_5555_AAAAL
        val twelveBits = (1L shl 12) - 1
        val shot1 = photo("s1", phash = base, taken = 1_000)
        val shot2 = photo("s2", phash = base xor twelveBits, taken = 3_000) // 12 bits apart, 2 s later
        // 12 bits from s1 (and 24 from s2) but a minute later: similar, yet not part of the burst.
        val later = photo("late", phash = base xor (twelveBits shl 20), taken = 60_000)
        val g = DuplicateLogic.find(listOf(shot1, shot2, later)).single()
        assertEquals(DuplicateKind.BURST, g.kind)
        assertEquals(setOf("s1", "s2"), g.files.map { it.id }.toSet())
    }

    @Test
    fun exactExtrasAreNotCountedTwice() {
        val h = 0x1111_2222_3333_4444L
        val a = photo("a", sha = "x", phash = h, sealed = 1)
        val b = photo("b", sha = "x", phash = h, sealed = 2)
        val groups = DuplicateLogic.find(listOf(a, b))
        assertEquals(1, groups.size)
        assertEquals(DuplicateKind.EXACT, groups.single().kind)
    }

    @Test
    fun photosWithoutFingerprintsAreIgnoredVisually() {
        assertTrue(DuplicateLogic.find(listOf(photo("a", phash = null), photo("b", phash = null))).isEmpty())
    }

    @Test
    fun chainsOfLookAlikesFormOneGroup() {
        val h = 0L
        val list = listOf(photo("1", phash = h), photo("2", phash = h xor 0b11111), photo("3", phash = h xor (0b11111L shl 5)))
        // 1–2 and 1–3 are 5 bits apart; 2–3 is 10. All three end up together.
        assertEquals(3, DuplicateLogic.find(list).single().files.size)
    }

    @Test
    fun storedVideoFramesReadBackTheSame() {
        val frames = listOf(
            DuplicateLogic.VideoFrame(-1L, IntArray(48) { it * 5 }),
            DuplicateLogic.VideoFrame(0x1234_5678_9ABC_DEF0, IntArray(48) { 255 - it }),
        )
        val back = DuplicateLogic.unpackFrames(DuplicateLogic.packFrames(frames))!!
        assertEquals(frames.map { it.edges }, back.map { it.edges })
        assertEquals(frames.map { it.colours.toList() }, back.map { it.colours.toList() })
        assertTrue(DuplicateLogic.unpackFrames(ByteArray(0)) == null)
        assertTrue(DuplicateLogic.unpackFrames(null) == null)
    }

    @Test
    fun onlyVideosThatMightBeCopiesNeedTheirFramesRead() {
        val h = 0x0F0F_0F0F_0F0F_0F0FL
        val a = video("a", h, 10_000)
        val b = video("b", h xor 0b111, 10_300)
        val far = video("far", h.inv(), 10_000)
        val longer = video("longer", h, 60_000)
        val exact = video("exact", h, 10_000).copy(sha256 = "a")
        assertEquals(setOf("a", "b"), DuplicateLogic.videoCandidates(listOf(a, b, far, longer, exact)).map { it.id }.toSet())
    }

    @Test
    fun aFileKeptInOneSetIsNeverSuggestedForShreddingFromAnother() {
        // a and b are exact copies (a kept, sealed first); a and c look alike, and c is sharper.
        val h = 0L
        val a = photo("a", sha = "x", phash = h, sealed = 1, w = 100, h = 100)
        val b = photo("b", sha = "x", phash = h, sealed = 2, w = 100, h = 100)
        val c = photo("c", sha = "y", phash = h xor 0b11, w = 400, h = 400)
        val groups = DuplicateLogic.find(listOf(a, b, c))
        val marked = DuplicateLogic.suggestedToShred(groups)
        assertTrue("b, the second exact copy, is suggested", "b" in marked)
        assertTrue("a is the copy kept of the exact pair, so not suggested", "a" !in marked)
        assertEquals("no set loses every copy", 0, DuplicateLogic.setsLosingEveryCopy(groups, marked))
        assertEquals("marking a too would empty the exact set", 1, DuplicateLogic.setsLosingEveryCopy(groups, marked + "a"))
    }

    @Test
    fun aSetIsNamedByItsFilesInAnyOrder() {
        val a = photo("a", phash = 0)
        val b = photo("b", phash = 0)
        assertEquals(DuplicateGroup(DuplicateKind.LOOK_ALIKE, listOf(a, b), a).key, DuplicateGroup(DuplicateKind.LOOK_ALIKE, listOf(b, a), b).key)
    }

    @Test
    fun nothingFromAKeptSetIsMarkedFromAnotherSet() {
        // The user kept the exact pair {a, b}; a is also the smaller of the look-alikes {a, c}.
        val h = 0L
        val a = photo("a", sha = "x", phash = h, sealed = 1, w = 100, h = 100)
        val b = photo("b", sha = "x", phash = h, sealed = 2, w = 100, h = 100)
        val c = photo("c", sha = "y", phash = h xor 0b11, w = 400, h = 400)
        val (kept, suggested) = DuplicateLogic.find(listOf(a, b, c)).partition { it.kind == DuplicateKind.EXACT }
        val marked = DuplicateLogic.suggestedToShred(suggested, kept)
        assertTrue("a belongs to a set the user kept whole", "a" !in marked)
    }
}
