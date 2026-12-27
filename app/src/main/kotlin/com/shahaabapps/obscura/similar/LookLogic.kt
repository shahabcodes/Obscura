package com.shahaabapps.obscura.similar

import kotlin.math.abs
import kotlin.math.ln

/**
 * How good a picture looks, free of Android so it can be unit-tested. Judged on technical
 * quality only: sharp, well lit, high resolution, and what the search model thinks of it when
 * asked "a high quality photo" against "a blurry, dark, low quality photo". Not on taste.
 */
object LookLogic {

    /** How a search's matches are ordered. */
    enum class Order(val label: String) { MATCH("Best match"), LOOKS("Best looking") }

    /** How many matches are shown. Null is all of them. */
    val TOPS: List<Int?> = listOf(10, 20, 30, null)

    /** One match's signals. Any can be unknown; an unknown signal is left out of its score. */
    data class Signals(
        val id: String,
        val match: Float,
        /** The search model's high quality minus low quality score. */
        val model: Float? = null,
        val sharpness: Float? = null,
        val exposure: Float? = null,
        val pixels: Long? = null,
    )

    // How much each signal counts in "Best looking". The match itself still counts a little, so
    // a sharp photo that barely shows what was typed doesn't jump a clear one that shows it well.
    private const val W_MATCH = 0.25f
    private const val W_MODEL = 0.35f
    private const val W_SHARP = 0.2f
    private const val W_EXPOSURE = 0.1f
    private const val W_PIXELS = 0.1f

    /**
     * Sharpness: the variance of the Laplacian over [luma] (0-255, row by row, [width] wide).
     * Edges in focus make it large; blur and shake flatten it.
     */
    fun sharpness(luma: IntArray, width: Int, height: Int): Float {
        if (width < 3 || height < 3 || luma.size < width * height) return 0f
        var sum = 0.0
        var sumSq = 0.0
        var n = 0
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val i = y * width + x
                val lap = (4 * luma[i] - luma[i - 1] - luma[i + 1] - luma[i - width] - luma[i + width]).toDouble()
                sum += lap
                sumSq += lap * lap
                n++
            }
        }
        if (n == 0) return 0f
        val mean = sum / n
        return (sumSq / n - mean * mean).toFloat().coerceAtLeast(0f)
    }

    /**
     * Exposure, 0 to 1: highest for a picture whose brightness sits mid-way, lower as it goes
     * dark or washed out, and lower again for each part of it lost to pure black or pure white.
     */
    fun exposure(luma: IntArray): Float {
        if (luma.isEmpty()) return 0f
        var sum = 0L
        var clipped = 0
        for (v in luma) {
            sum += v
            if (v <= 8 || v >= 247) clipped++
        }
        val mean = sum.toFloat() / luma.size
        val level = 1f - abs(mean - 128f) / 128f
        val lost = clipped.toFloat() / luma.size
        return (level - lost).coerceIn(0f, 1f)
    }

    /**
     * Each match's place among the others for every signal (0 for the worst, 1 for the best),
     * weighted together. Places rather than raw values, so no signal's scale drowns the others.
     */
    fun looks(matches: List<Signals>): Map<String, Float> {
        if (matches.isEmpty()) return emptyMap()
        val match = places(matches) { it.match }
        val model = places(matches) { it.model }
        val sharp = places(matches) { it.sharpness }
        val exposure = places(matches) { it.exposure }
        val pixels = places(matches) { s -> s.pixels?.takeIf { it > 0 }?.let { ln(it.toDouble()).toFloat() } }
        return matches.associate { s ->
            var total = 0f
            var weight = 0f
            fun add(place: Float?, w: Float) {
                if (place != null) { total += place * w; weight += w }
            }
            add(match[s.id], W_MATCH)
            add(model[s.id], W_MODEL)
            add(sharp[s.id], W_SHARP)
            add(exposure[s.id], W_EXPOSURE)
            add(pixels[s.id], W_PIXELS)
            s.id to if (weight == 0f) 0f else total / weight
        }
    }

    /** Best first by [order], then the first [top] (all when null). Ties keep a stable order. */
    fun arrange(matches: List<Signals>, order: Order, top: Int?): List<String> {
        val sorted = when (order) {
            Order.MATCH -> matches.sortedWith(compareByDescending<Signals> { it.match }.thenBy { it.id })
            Order.LOOKS -> {
                val looks = looks(matches)
                matches.sortedWith(compareByDescending<Signals> { looks[it.id] ?: 0f }.thenByDescending { it.match }.thenBy { it.id })
            }
        }
        return sorted.map { it.id }.let { if (top != null) it.take(top) else it }
    }

    /** 0 to 1 by rank among those with a value; equal values share their average place. */
    private fun places(matches: List<Signals>, value: (Signals) -> Float?): Map<String, Float> {
        val known = matches.mapNotNull { s -> value(s)?.takeIf { it.isFinite() }?.let { s.id to it } }
        if (known.isEmpty()) return emptyMap()
        if (known.size == 1) return mapOf(known[0].first to 1f)
        val sorted = known.sortedBy { it.second }
        val out = HashMap<String, Float>()
        var i = 0
        while (i < sorted.size) {
            var j = i
            while (j + 1 < sorted.size && sorted[j + 1].second == sorted[i].second) j++
            val place = ((i + j) / 2f) / (sorted.size - 1)
            for (k in i..j) out[sorted[k].first] = place
            i = j + 1
        }
        return out
    }
}
