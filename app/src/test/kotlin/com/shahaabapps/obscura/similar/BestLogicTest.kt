package com.shahaabapps.obscura.similar

import com.shahaabapps.obscura.similar.BestLogic.Candidate
import com.shahaabapps.obscura.vault.FileKind
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BestLogicTest {
    private val zone = ZoneId.of("Asia/Karachi")
    private fun at(year: Int, month: Int, day: Int, hour: Int = 12) = LocalDateTime.of(year, month, day, hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun photo(id: String, quality: Float, takenAt: Long = at(2024, 3, 5), favourite: Boolean = false, kind: FileKind = FileKind.PHOTO) =
        Candidate(id, kind, takenAt, favourite, quality, moment = quality, sharpness = quality * 100, exposure = quality, pixels = 1000)
    private val nothingAlike = { _: Candidate, _: Candidate -> 0f }

    @Test
    fun aPeriodTravelsAsTextAndBack() {
        for (p in listOf(BestPeriod(2024), BestPeriod(2024, 3), BestPeriod(1999, 12))) assertEquals(p, BestPeriod.parse(p.key))
        for (bad in listOf(null, "", "2024-13", "2024-00", "24", "2024-3", "2024-03-01")) assertNull(BestPeriod.parse(bad))
        assertEquals("March 2024", BestPeriod(2024, 3).label(Locale.ENGLISH))
    }

    @Test
    fun aMonthRunsFromItsFirstMomentToItsLastWhereThePhoneIs() {
        val march = BestPeriod(2024, 3).range(zone)
        assertTrue(at(2024, 3, 1, 0) in march)
        assertTrue(at(2024, 4, 1, 0) - 1 in march)
        assertTrue(at(2024, 4, 1, 0) !in march)
        assertTrue(at(2024, 3, 1, 0) - 1 !in march)
        val year = BestPeriod(2024).range(zone)
        assertTrue(at(2024, 12, 31, 23) in year && at(2025, 1, 1, 0) !in year)
    }

    @Test
    fun monthsAreCountedNewestFirst() {
        val months = BestLogic.months(listOf(at(2024, 3, 1, 0), at(2023, 12, 31, 23), at(2024, 3, 9)), zone)
        assertEquals(listOf(YearMonth.of(2024, 3) to 2, YearMonth.of(2023, 12) to 1), months)
        assertEquals(emptyList<Any>(), BestLogic.months(emptyList(), zone))
    }

    @Test
    fun betterOnesComeFirstAndAFavouriteGetsAHeadStart() {
        val plain = (1..10).map { photo("p$it", it / 10f) }
        assertEquals((10 downTo 1).map { "p$it" }, BestLogic.ranked(plain).map { it.id })
        val withFavourite = plain.map { if (it.id == "p9") it.copy(favourite = true) else it }
        assertEquals("p9", BestLogic.ranked(withFavourite).first().id)
        // A head start, not a free pass.
        assertEquals("p10", BestLogic.ranked(plain.map { if (it.id == "p1") it.copy(favourite = true) else it }).first().id)
    }

    @Test
    fun theOnlyGifIsNotBestJustForBeingAlone() {
        val photos = (1..9).map { photo("p$it", it / 10f) }
        val gif = photo("gif", 0.05f, kind = FileKind.GIF)
        assertEquals("p9", BestLogic.ranked(photos + gif).first().id)
        assertTrue(BestLogic.ranked(photos + gif).indexOfFirst { it.id == "gif" } > 4)
    }

    @Test
    fun oneOfABurstIsEnough() {
        val burst = (0..4).map { photo("b$it", 0.9f - it / 100f, at(2024, 3, 5) + it * 1000L) }
        val other = photo("other", 0.1f)
        val alike = { a: Candidate, b: Candidate -> if (a.id[0] == 'b' && b.id[0] == 'b') 0.75f else 0.1f }
        assertEquals(listOf("b0", "other"), BestLogic.pick(BestLogic.ranked(burst + other), 10, false, zone, alike).map { it.id })
        // As alike, but days apart: two moments, both kept.
        val later = burst.take(2).mapIndexed { i, c -> c.copy(takenAt = at(2024, 3, 5 + i * 3)) }
        assertEquals(2, BestLogic.pick(BestLogic.ranked(later), 10, false, zone, alike).size)
    }

    @Test
    fun aShortlistOfOneSceneLeavesRoomForTheOthers() {
        val scene = (1..30).map { photo("b$it", 0.9f - it / 100f) }
        val others = (1..5).map { photo("o$it", 0.3f - it / 100f) }
        val alike = { a: Candidate, b: Candidate -> if (a.id[0] == b.id[0] && a.id[0] == 'b') 0.95f else 0.1f }
        val order = BestLogic.ranked(scene + others)
        val picks = BestLogic.pick(order.take(10), 4, false, zone, alike)
        assertEquals(listOf("b1"), picks.map { it.id })
        assertEquals(listOf("o1", "o2", "o3"), BestLogic.others(order.drop(10), picks, 3, alike).map { it.id })
        assertEquals(emptyList<Candidate>(), BestLogic.others(scene.drop(10), picks, 3, alike))
    }

    @Test
    fun aYearsPicksAreSpreadOverItsMonths() {
        val march = (1..40).map { photo("m$it", 0.5f + it / 100f, at(2024, 3, 1 + it % 28)) }
        val rest = (4..12).flatMap { m -> (1..5).map { photo("$m-$it", it / 100f, at(2024, m, it)) } }
        val picks = BestLogic.pick(BestLogic.ranked(march + rest), 20, true, zone, nothingAlike)
        assertEquals(20, picks.size)
        assertTrue("one month took ${picks.count { it.id[0] == 'm' }}", picks.count { it.id[0] == 'm' } <= 3)
        assertEquals("m40", picks.first().id)
        // Hardly anything in the other months: March fills the places left.
        assertEquals(20, BestLogic.pick(BestLogic.ranked(march + rest.take(2)), 20, true, zone, nothingAlike).size)
    }

    @Test
    fun nothingKnownOrNothingThereIsFine() {
        assertEquals(emptyList<Candidate>(), BestLogic.pick(BestLogic.ranked(emptyList()), 10, true, zone, nothingAlike))
        val bare = Candidate("x", FileKind.VIDEO, at(2024, 1, 1))
        assertEquals(listOf("x"), BestLogic.pick(BestLogic.ranked(listOf(bare)), 10, true, zone) { _, _ -> null }.map { it.id })
    }
}
