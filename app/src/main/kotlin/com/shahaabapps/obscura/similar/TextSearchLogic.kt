package com.shahaabapps.obscura.similar

import kotlin.math.sqrt

/**
 * The arithmetic behind searching photos by what's in them, free of Android so it can be
 * unit-tested. The search model's picture looks are stored like Find similar's (a version byte,
 * then signed bytes); typed words become a vector of the same kind, and the photos whose looks
 * point most nearly the same way are the matches.
 */
object TextSearchLogic {
    /** Bumped whenever the search model or the way pictures are fed to it changes. */
    const val VERSION: Byte = 1

    val VERSION_HEX: String get() = "%02X".format(VERSION.toInt() and 0xFF)

    /**
     * Words and pictures score far lower together than two pictures do: on sample photos a
     * right match scored 0.24 to 0.33 and the best wrong one rarely passed 0.21.
     */
    const val MIN_SCORE = 0.21f

    /** Matches are kept within this much of the best one, so a strong hit hides weak guesses. */
    const val WINDOW = 0.07f

    /** The most results shown for one search. */
    const val MAX_RESULTS = 120

    fun encode(v: FloatArray): ByteArray = SimilarLogic.encode(v).also { it[0] = VERSION }

    fun unreadable(): ByteArray = byteArrayOf(VERSION)

    fun usable(stored: ByteArray?): Boolean = stored != null && stored.size > 1 && stored[0] == VERSION

    /** Cosine of typed words (as the model's vector) against a stored picture look. */
    fun score(words: FloatArray, stored: ByteArray): Float? {
        if (!usable(stored) || stored.size - 1 != words.size) return null
        var dot = 0.0
        var nw = 0.0
        var ns = 0.0
        for (i in words.indices) {
            val w = words[i].toDouble()
            val s = stored[i + 1].toDouble()
            dot += w * s
            nw += w * w
            ns += s * s
        }
        if (nw == 0.0 || ns == 0.0) return null
        return (dot / (sqrt(nw) * sqrt(ns))).toFloat()
    }

    /** Keeps the best matches while looks stream past, so a vault of any size is searched in pages. */
    class Picker(private val words: FloatArray, private val limit: Int = MAX_RESULTS) {
        private val best = java.util.PriorityQueue<SimilarLogic.Scored>(compareBy { it.score })

        fun offer(id: String, stored: ByteArray) {
            val score = score(words, stored) ?: return
            if (score < MIN_SCORE) return
            if (best.size < limit) best += SimilarLogic.Scored(id, score)
            else if (score > best.peek()!!.score) { best.poll(); best += SimilarLogic.Scored(id, score) }
        }

        /** Best first, only those close enough to the best; ties keep a stable order by id. */
        fun results(): List<SimilarLogic.Scored> = window(all())

        /** Every match kept, best first, before [window] narrows them to those near the best. */
        fun all(): List<SimilarLogic.Scored> =
            best.sortedWith(compareByDescending<SimilarLogic.Scored> { it.score }.thenBy { it.id })
    }

    /** Those of [sorted] (best first) close enough to the best one. */
    fun window(sorted: List<SimilarLogic.Scored>): List<SimilarLogic.Scored> {
        val top = sorted.firstOrNull()?.score ?: return emptyList()
        return sorted.takeWhile { it.score >= top - WINDOW }
    }
}
