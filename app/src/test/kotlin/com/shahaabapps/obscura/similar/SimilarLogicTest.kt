package com.shahaabapps.obscura.similar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SimilarLogicTest {

    private fun random(seed: Int, size: Int = 1024) = Random(seed).let { r -> FloatArray(size) { r.nextFloat() * 2 - 1 } }

    @Test
    fun aVectorMatchesItselfFully() {
        val v = SimilarLogic.encode(random(1))
        assertEquals(1f, SimilarLogic.similarity(v, v)!!, 1e-4f)
    }

    @Test
    fun encodingKeepsTheAngleCloseToTheOriginal() {
        val a = random(1)
        val b = FloatArray(a.size) { a[it] + random(2)[it] * 0.5f }
        val exact = a.indices.sumOf { a[it].toDouble() * b[it] } /
            (Math.sqrt(a.sumOf { it.toDouble() * it }) * Math.sqrt(b.sumOf { it.toDouble() * it }))
        assertEquals(exact.toFloat(), SimilarLogic.similarity(SimilarLogic.encode(a), SimilarLogic.encode(b))!!, 0.01f)
    }

    @Test
    fun scaleDoesNotMatterOnlyDirection() {
        val a = random(3)
        val b = FloatArray(a.size) { a[it] * 40f }
        assertEquals(1f, SimilarLogic.similarity(SimilarLogic.encode(a), SimilarLogic.encode(b))!!, 1e-3f)
    }

    @Test
    fun unrelatedVectorsScoreLow() {
        val score = SimilarLogic.similarity(SimilarLogic.encode(random(4)), SimilarLogic.encode(random(5)))!!
        assertTrue("was $score", score < 0.2f)
    }

    @Test
    fun unreadableAndOtherVersionsAreNeverCompared() {
        val good = SimilarLogic.encode(random(6))
        assertNull(SimilarLogic.similarity(good, SimilarLogic.unreadable()))
        assertNull(SimilarLogic.similarity(good, null))
        val otherModel = good.copyOf().also { it[0] = (SimilarLogic.VERSION + 1).toByte() }
        assertNull(SimilarLogic.similarity(good, otherModel))
        assertNull(SimilarLogic.similarity(good, SimilarLogic.encode(random(7, size = 512))))
        assertFalse(SimilarLogic.usable(SimilarLogic.unreadable()))
    }

    @Test
    fun allZeroVectorsDoNotDivideByZero() {
        val zero = SimilarLogic.encode(FloatArray(16))
        assertNull(SimilarLogic.similarity(zero, zero))
    }

    @Test
    fun averageOfFramesPointsBetweenThem() {
        val a = FloatArray(4).also { it[0] = 1f }
        val b = FloatArray(4).also { it[1] = 3f }
        val avg = SimilarLogic.average(listOf(a, b))
        assertEquals(avg[0], avg[1], 1e-6f)
        assertEquals(0f, avg[2], 0f)
    }

    @Test
    fun rankerKeepsTheBestInOrderAndSkipsTheFileItself() {
        val base = random(8)
        val target = SimilarLogic.encode(base)
        val ranker = SimilarLogic.Ranker(target, skipId = "self", limit = 3, minScore = 0.5f)
        ranker.offer("self", target)
        // Closer files are mixed with more noise the further down the list they are.
        listOf(0.1f, 0.3f, 0.5f, 0.7f, 2f).forEachIndexed { i, noise ->
            val v = FloatArray(base.size) { base[it] + random(100 + i)[it] * noise }
            ranker.offer("f$i", SimilarLogic.encode(v))
        }
        ranker.offer("unrelated", SimilarLogic.encode(random(9)))
        ranker.offer("broken", SimilarLogic.unreadable())
        val results = ranker.results()
        assertEquals(listOf("f0", "f1", "f2"), results.map { it.id })
        assertTrue(results.zipWithNext().all { (a, b) -> a.score >= b.score })
    }

    @Test
    fun rankerDropsEverythingBelowTheFloor() {
        val ranker = SimilarLogic.Ranker(SimilarLogic.encode(random(10)), skipId = "x")
        repeat(50) { ranker.offer("r$it", SimilarLogic.encode(random(200 + it))) }
        assertTrue(ranker.results().isEmpty())
    }

    @Test
    fun labelsGoFromCloseToLoose() {
        assertEquals("Nearly the same", SimilarLogic.label(0.9f))
        assertEquals("Very similar", SimilarLogic.label(0.78f))
        assertEquals("Similar", SimilarLogic.label(0.65f))
        assertEquals("A little alike", SimilarLogic.label(0.52f))
    }

    @Test
    fun versionHexMatchesWhatSqliteWrites() {
        assertEquals("01", SimilarLogic.VERSION_HEX)
        assertEquals(SimilarLogic.VERSION_HEX, "%02X".format(SimilarLogic.encode(random(11))[0]))
    }

    @Test
    fun aFileOfferedTwiceIsRankedOnce() {
        val base = random(12)
        val target = SimilarLogic.encode(base)
        val ranker = SimilarLogic.Ranker(target, skipId = "self")
        val near = SimilarLogic.encode(FloatArray(base.size) { base[it] + random(13)[it] * 0.1f })
        // Two scans storing the same file: one pass over the index and one as it's read.
        ranker.offer("twin", near)
        ranker.offer("twin", near)
        assertEquals(listOf("twin"), ranker.results().map { it.id })
    }
}
