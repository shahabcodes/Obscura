package com.shahaabapps.obscura.similar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class TextSearchLogicTest {

    /** A unit vector at [angle] radians from the first axis, in the first two dimensions. */
    private fun at(angle: Double, size: Int = 8) = FloatArray(size).also { it[0] = cos(angle).toFloat(); it[1] = sin(angle).toFloat() }

    /** The angle whose cosine is [score]. */
    private fun scoring(score: Double) = kotlin.math.acos(score)

    @Test
    fun storedLooksCarryTheirOwnVersion() {
        val stored = TextSearchLogic.encode(at(0.3))
        assertEquals(TextSearchLogic.VERSION, stored[0])
        assertTrue(TextSearchLogic.usable(stored))
        assertFalse(TextSearchLogic.usable(TextSearchLogic.unreadable()))
        assertFalse(TextSearchLogic.usable(null))
    }

    @Test
    fun scoreIsTheCosine() {
        val score = TextSearchLogic.score(at(0.0), TextSearchLogic.encode(at(scoring(0.3))))!!
        assertEquals(0.3f, score, 0.01f)
    }

    @Test
    fun cannotScoreAgainstAnUnreadableOrMismatchedLook() {
        assertNull(TextSearchLogic.score(at(0.0), TextSearchLogic.unreadable()))
        assertNull(TextSearchLogic.score(at(0.0), TextSearchLogic.encode(at(0.0, size = 4))))
    }

    @Test
    fun picksTheBestAndDropsWeakGuesses() {
        val picker = TextSearchLogic.Picker(at(0.0))
        picker.offer("strong", TextSearchLogic.encode(at(scoring(0.30))))
        picker.offer("close", TextSearchLogic.encode(at(scoring(0.26))))
        picker.offer("far", TextSearchLogic.encode(at(scoring(0.215))))
        picker.offer("wrong", TextSearchLogic.encode(at(scoring(0.10))))
        assertEquals(listOf("strong", "close"), picker.results().map { it.id })
    }

    @Test
    fun nothingCloseEnoughFindsNothing() {
        val picker = TextSearchLogic.Picker(at(0.0))
        picker.offer("a", TextSearchLogic.encode(at(scoring(0.15))))
        assertEquals(emptyList<String>(), picker.results().map { it.id })
    }

    @Test
    fun keepsAtMostTheLimit() {
        val picker = TextSearchLogic.Picker(at(0.0), limit = 3)
        for (i in 0 until 10) picker.offer("f$i", TextSearchLogic.encode(at(scoring(0.25 + i * 0.02))))
        assertEquals(listOf("f9", "f8", "f7"), picker.results().map { it.id })
    }
}
