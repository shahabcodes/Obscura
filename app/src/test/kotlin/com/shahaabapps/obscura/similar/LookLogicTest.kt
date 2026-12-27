package com.shahaabapps.obscura.similar

import com.shahaabapps.obscura.similar.LookLogic.Order
import com.shahaabapps.obscura.similar.LookLogic.Signals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LookLogicTest {

    /** A checkerboard of [cell]-pixel squares: small cells are crisp detail, no cells is flat. */
    private fun board(w: Int, h: Int, cell: Int, dark: Int = 40, light: Int = 215) = IntArray(w * h) { i ->
        if (cell == 0) 128 else if (((i % w) / cell + (i / w) / cell) % 2 == 0) dark else light
    }

    /** The same picture softened by averaging each pixel with its neighbours, as blur does. */
    private fun blur(luma: IntArray, w: Int, h: Int, passes: Int): IntArray {
        var cur = luma
        repeat(passes) {
            val next = cur.copyOf()
            for (y in 1 until h - 1) for (x in 1 until w - 1) {
                val i = y * w + x
                next[i] = (cur[i] + cur[i - 1] + cur[i + 1] + cur[i - w] + cur[i + w]) / 5
            }
            cur = next
        }
        return cur
    }

    @Test
    fun aSharpPictureScoresHigherThanTheSameOneBlurred() {
        val sharp = board(64, 64, 4)
        val soft = blur(sharp, 64, 64, 6)
        assertTrue(LookLogic.sharpness(sharp, 64, 64) > LookLogic.sharpness(soft, 64, 64) * 3)
        assertEquals(0f, LookLogic.sharpness(board(64, 64, 0), 64, 64), 0.0001f)
    }

    @Test
    fun midToneExposureBeatsDarkAndWashedOut() {
        val good = board(32, 32, 4, dark = 70, light = 190)
        val dark = IntArray(32 * 32) { 20 }
        val blownOut = IntArray(32 * 32) { 252 }
        assertTrue(LookLogic.exposure(good) > LookLogic.exposure(dark))
        assertTrue(LookLogic.exposure(good) > LookLogic.exposure(blownOut))
        assertEquals(0f, LookLogic.exposure(blownOut), 0.0001f)
    }

    @Test
    fun bestMatchOrdersByMatchAndTopCuts() {
        val matches = listOf(Signals("a", 0.25f), Signals("b", 0.30f), Signals("c", 0.27f))
        assertEquals(listOf("b", "c", "a"), LookLogic.arrange(matches, Order.MATCH, null))
        assertEquals(listOf("b", "c"), LookLogic.arrange(matches, Order.MATCH, 2))
    }

    @Test
    fun bestLookingPutsTheSharpWellLitHighResCopyFirst() {
        val matches = listOf(
            // The best match, but blurry, dark and small.
            Signals("blurry", match = 0.30f, model = -0.02f, sharpness = 5f, exposure = 0.2f, pixels = 640L * 480),
            Signals("crisp", match = 0.28f, model = 0.04f, sharpness = 900f, exposure = 0.9f, pixels = 4000L * 3000),
            Signals("middling", match = 0.27f, model = 0.01f, sharpness = 200f, exposure = 0.6f, pixels = 1920L * 1080),
        )
        assertEquals(listOf("crisp", "middling", "blurry"), LookLogic.arrange(matches, Order.LOOKS, null))
        assertEquals(listOf("blurry", "crisp", "middling"), LookLogic.arrange(matches, Order.MATCH, null))
    }

    @Test
    fun unknownSignalsAreLeftOutNotCountedAsWorst() {
        // "b" couldn't be read for pixels; it's judged on what is known and still wins on those.
        val matches = listOf(
            Signals("a", match = 0.25f, model = 0.00f, sharpness = 100f, exposure = 0.5f, pixels = 1000L),
            Signals("b", match = 0.29f, model = 0.05f),
        )
        assertEquals(listOf("b", "a"), LookLogic.arrange(matches, Order.LOOKS, null))
    }

    @Test
    fun tiesShareAPlaceAndTheOrderIsStable() {
        val matches = listOf(Signals("y", 0.25f, 0f), Signals("x", 0.25f, 0f))
        assertEquals(listOf("x", "y"), LookLogic.arrange(matches, Order.LOOKS, null))
        assertEquals(listOf("x", "y"), LookLogic.arrange(matches, Order.MATCH, null))
        assertTrue(LookLogic.arrange(emptyList(), Order.LOOKS, 10).isEmpty())
    }

    @Test
    fun windowKeepsOnlyThoseNearTheBest() {
        val sorted = listOf(SimilarLogic.Scored("a", 0.33f), SimilarLogic.Scored("b", 0.28f), SimilarLogic.Scored("c", 0.25f))
        assertEquals(listOf("a", "b"), TextSearchLogic.window(sorted).map { it.id })
    }
}
