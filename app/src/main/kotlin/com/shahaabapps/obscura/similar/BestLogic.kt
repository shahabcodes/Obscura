package com.shahaabapps.obscura.similar

import com.shahaabapps.obscura.vault.FileKind
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.ln

/** A month, or a whole year when [month] is null. */
data class BestPeriod(val year: Int, val month: Int? = null) {
    /** "2024" or "2024-03", as it travels in a screen's address. */
    val key: String get() = if (month == null) "%04d".format(Locale.ROOT, year) else "%04d-%02d".format(Locale.ROOT, year, month)

    fun label(locale: Locale = Locale.getDefault()): String =
        if (month == null) year.toString() else "${monthName(month, locale)} $year"

    /** From its first moment to the first one after it, in milliseconds. */
    fun range(zone: ZoneId = ZoneId.systemDefault()): LongRange {
        val first = YearMonth.of(year, month ?: 1)
        val after = if (month == null) first.plusYears(1) else first.plusMonths(1)
        fun start(m: YearMonth) = m.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return start(first) until start(after)
    }

    companion object {
        fun parse(key: String?): BestPeriod? {
            val parts = Regex("(\\d{4})(?:-(\\d{2}))?").matchEntire(key.orEmpty())?.groupValues ?: return null
            val month = parts[2].toIntOrNull()
            if (month != null && month !in 1..12) return null
            return BestPeriod(parts[1].toInt(), month)
        }

        fun monthName(month: Int, locale: Locale = Locale.getDefault()): String =
            java.time.Month.of(month).getDisplayName(TextStyle.FULL, locale)
    }
}

/**
 * Picking the best of a month or a year, free of Android so it can be unit-tested. A file's score
 * blends what the search model makes of it (a good picture, a moment worth keeping) with how sharp
 * and well lit it is; favourites get a head start. The picks are then kept varied: one of each
 * burst, and not all from a single week of the year.
 */
object BestLogic {
    val TOPS = listOf(10, 20, 30, 50)

    /** Shots this alike are the same moment; the bar is lower for those taken close together. */
    const val SAME_SHOT = 0.85f
    const val SAME_BURST = 0.72f
    const val BURST_MS = 10 * 60_000L

    /** Only this many are judged by their pixels, which means decrypting a preview of each. */
    fun shortlistSize(top: Int): Int = maxOf(120, top * 4)

    data class Candidate(
        val id: String,
        val kind: FileKind,
        val takenAt: Long,
        val favourite: Boolean = false,
        /** The search model's good picture minus bad picture, and memorable minus throwaway. */
        val quality: Float? = null,
        val moment: Float? = null,
        val sharpness: Float? = null,
        val exposure: Float? = null,
        val pixels: Long? = null,
    )

    private const val W_QUALITY = 0.3f
    private const val W_MOMENT = 0.25f
    private const val W_SHARP = 0.2f
    private const val W_EXPOSURE = 0.15f
    private const val W_PIXELS = 0.1f
    private const val FAVOURITE = 0.15f

    /** Each month that has anything in it, with how many. Newest first. */
    fun months(times: List<Long>, zone: ZoneId = ZoneId.systemDefault()): List<Pair<YearMonth, Int>> =
        times.groupingBy { YearMonth.from(Instant.ofEpochMilli(it).atZone(zone)) }.eachCount()
            .toList().sortedByDescending { it.first }

    /**
     * How good each one is, about 0 to 1. Sharpness and size are only held against files of the
     * same kind: a GIF or a video's preview is never as crisp as a photo, and shouldn't have to be.
     */
    fun scores(all: List<Candidate>): Map<String, Float> {
        val quality = places(all) { it.quality }
        val moment = places(all) { it.moment }
        val exposure = places(all) { it.exposure }
        val kinds = all.groupBy { it.kind }.values
        val sharp = kinds.map { k -> places(k) { it.sharpness } }.fold(emptyMap<String, Float>()) { a, b -> a + b }
        val pixels = kinds.map { k -> places(k) { c -> c.pixels?.takeIf { it > 0 }?.let { ln(it.toDouble()).toFloat() } } }
            .fold(emptyMap<String, Float>()) { a, b -> a + b }
        return all.associate { c ->
            var total = 0f
            var weight = 0f
            fun add(place: Float?, w: Float) {
                if (place != null) { total += place * w; weight += w }
            }
            add(quality[c.id], W_QUALITY)
            add(moment[c.id], W_MOMENT)
            add(sharp[c.id], W_SHARP)
            add(exposure[c.id], W_EXPOSURE)
            add(pixels[c.id], W_PIXELS)
            c.id to (if (weight == 0f) 0f else total / weight) + if (c.favourite) FAVOURITE else 0f
        }
    }

    /** Best first; ties keep a stable order. */
    fun ranked(all: List<Candidate>): List<Candidate> {
        val scores = scores(all)
        return all.sortedWith(compareByDescending<Candidate> { scores.getValue(it.id) }.thenByDescending { it.takenAt }.thenBy { it.id })
    }

    /**
     * The first [top] of [ranked] worth showing together, best first. One that looks like a pick
     * already made is left out. With [spread] (a year), no month takes much more than its share
     * unless the others have too little to fill the places.
     */
    fun pick(
        ranked: List<Candidate>,
        top: Int,
        spread: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
        alike: (Candidate, Candidate) -> Float?,
    ): List<Candidate> {
        fun month(c: Candidate) = YearMonth.from(Instant.ofEpochMilli(c.takenAt).atZone(zone))
        val share = if (spread) {
            maxOf(2, ceil(top * 1.5 / ranked.map(::month).distinct().size.coerceAtLeast(1)).toInt())
        } else {
            Int.MAX_VALUE
        }
        val picked = mutableListOf<Candidate>()
        fun repeats(c: Candidate) = picked.any { repeats(it, c, alike) }
        val perMonth = HashMap<YearMonth, Int>()
        val waiting = mutableListOf<Candidate>()
        for (c in ranked) {
            if (picked.size == top) break
            val month = month(c)
            if ((perMonth[month] ?: 0) >= share) {
                waiting += c
            } else if (!repeats(c)) {
                picked += c
                perMonth.merge(month, 1, Int::plus)
            }
        }
        for (c in waiting) {
            if (picked.size == top) break
            if (!repeats(c)) picked += c
        }
        val place = ranked.withIndex().associate { (i, c) -> c.id to i }
        return picked.sortedBy { place.getValue(it.id) }
    }

    /** True when the two are the same moment, so one of them is enough. */
    private fun repeats(a: Candidate, b: Candidate, alike: (Candidate, Candidate) -> Float?): Boolean {
        val score = alike(a, b)
        val bar = if (kotlin.math.abs(a.takenAt - b.takenAt) <= BURST_MS) SAME_BURST else SAME_SHOT
        return score != null && score >= bar
    }

    /** Those of [rest], at most [count], that show something none of [picked] does. */
    fun others(rest: List<Candidate>, picked: List<Candidate>, count: Int, alike: (Candidate, Candidate) -> Float?): List<Candidate> =
        rest.asSequence().filter { c -> picked.none { repeats(it, c, alike) } }.take(count).toList()

    /**
     * Between 0 and 1 by rank among those with a value; equal values share their place. The only
     * one of its kind lands in the middle, not first: being alone is no sign of being good.
     */
    private fun places(all: List<Candidate>, value: (Candidate) -> Float?): Map<String, Float> {
        val sorted = all.mapNotNull { c -> value(c)?.takeIf { it.isFinite() }?.let { c.id to it } }.sortedBy { it.second }
        val out = HashMap<String, Float>()
        var i = 0
        while (i < sorted.size) {
            var j = i
            while (j + 1 < sorted.size && sorted[j + 1].second == sorted[i].second) j++
            for (k in i..j) out[sorted[k].first] = ((i + j) / 2f + 0.5f) / sorted.size
            i = j + 1
        }
        return out
    }
}
