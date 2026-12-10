package com.shahaabapps.obscura.similar

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The arithmetic behind "Find similar", free of Android so it can be unit-tested.
 *
 * The image model turns a picture into a long list of numbers. Pictures of similar things get
 * lists pointing the same way, so similarity is the cosine of the angle between them: 1 for the
 * same picture, falling towards 0 as they have less in common. Lists are stored as signed bytes
 * behind a version byte, which keeps them small and lets a future model be told apart.
 */
object SimilarLogic {
    /** Bumped whenever the model or the way pictures are fed to it changes. */
    const val VERSION: Byte = 1

    /** Below this a file isn't shown as similar at all. */
    const val MIN_SCORE = 0.50f

    /** The most results shown for one file. */
    const val MAX_RESULTS = 60

    /** Scales a vector to length 1 (left as it is when it's all zeros). */
    fun normalise(v: FloatArray): FloatArray {
        var sum = 0.0
        for (x in v) sum += x.toDouble() * x
        val length = sqrt(sum).toFloat()
        return if (length == 0f || length.isNaN()) v.copyOf() else FloatArray(v.size) { v[it] / length }
    }

    /** The average direction of several vectors (the frames of one video). */
    fun average(vectors: List<FloatArray>): FloatArray {
        require(vectors.isNotEmpty())
        val size = vectors.first().size
        val sum = FloatArray(size)
        for (v in vectors) {
            require(v.size == size) { "Vectors differ in size" }
            val n = normalise(v)
            for (i in 0 until size) sum[i] += n[i]
        }
        return normalise(sum)
    }

    /** Version byte, then the normalised vector as signed bytes. */
    fun encode(v: FloatArray): ByteArray {
        val n = normalise(v)
        // Scaled so the largest value uses the full byte range; the angle is unchanged by scaling.
        val peak = n.maxOfOrNull { kotlin.math.abs(it) }?.takeIf { it > 0f } ?: 1f
        val out = ByteArray(n.size + 1)
        out[0] = VERSION
        for (i in n.indices) out[i + 1] = (n[i] / peak * 127f).roundToInt().coerceIn(-127, 127).toByte()
        return out
    }

    /** [VERSION] as SQLite's hex() writes it, for finding looks from older models. */
    val VERSION_HEX: String get() = "%02X".format(VERSION.toInt() and 0xFF)

    /** Marks a file the model tried but couldn't read, so it isn't tried on every scan. */
    fun unreadable(): ByteArray = byteArrayOf(VERSION)

    /** True when [stored] holds a vector from the current model. */
    fun usable(stored: ByteArray?): Boolean = stored != null && stored.size > 1 && stored[0] == VERSION

    /** Cosine similarity of two stored vectors, or null when they can't be compared. */
    fun similarity(a: ByteArray?, b: ByteArray?): Float? {
        if (!usable(a) || !usable(b) || a!!.size != b!!.size) return null
        var dot = 0L
        var na = 0L
        var nb = 0L
        for (i in 1 until a.size) {
            val x = a[i].toInt()
            val y = b[i].toInt()
            dot += x * y
            na += x * x
            nb += y * y
        }
        if (na == 0L || nb == 0L) return null
        return (dot / (sqrt(na.toDouble()) * sqrt(nb.toDouble()))).toFloat()
    }

    data class Scored(val id: String, val score: Float)

    /**
     * Keeps the best [limit] matches at or above [minScore] while ids and vectors stream past,
     * so a vault of any size is ranked without holding every vector at once.
     */
    class Ranker(private val target: ByteArray, private val skipId: String, private val limit: Int = MAX_RESULTS, private val minScore: Float = MIN_SCORE) {
        private val best = java.util.PriorityQueue<Scored>(compareBy { it.score })
        /** Every id offered so far: one file is ranked once, however many times it arrives. */
        private val seen = HashSet<String>()

        fun offer(id: String, vector: ByteArray) {
            if (id == skipId || id in seen) return
            // Only a vector that could be scored counts as seen: one from an older model, read
            // from the index, must not shut out the fresh one the scan stores for the same file.
            val score = similarity(target, vector) ?: return
            seen += id
            if (score < minScore) return
            if (best.size < limit) best += Scored(id, score)
            else if (score > best.peek()!!.score) { best.poll(); best += Scored(id, score) }
        }

        /** Most similar first; ties keep a stable order by id. */
        fun results(): List<Scored> = best.sortedWith(compareByDescending<Scored> { it.score }.thenBy { it.id })
    }

    /** A plain-words label for a score, shown under each match. */
    fun label(score: Float): String = when {
        // Measured on real photos: re-saved, cropped, flipped or brightened copies score 0.83
        // and up, while nine in ten unrelated pairs stay under 0.45.
        score >= 0.85f -> "Nearly the same"
        score >= 0.72f -> "Very similar"
        score >= 0.60f -> "Similar"
        else -> "A little alike"
    }
}
