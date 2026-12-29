package com.shahaabapps.obscura.similar

import android.content.Context
import android.graphics.Bitmap
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the on-device models are asked when judging how good a picture is. */
object PhotoTaste {
    private val GOOD = listOf("a sharp, well lit, high quality photo", "a beautiful, professional photograph")
    private val BAD = listOf("a blurry, dark, low quality photo", "a noisy, out of focus, badly lit photo")
    private val MOMENT = listOf(
        "a happy, memorable moment",
        "friends and family smiling together",
        "a beautiful view on a trip",
        "a lovely portrait",
    )
    private val THROWAWAY = listOf(
        "a screenshot of a phone",
        "a photo of a document or a receipt",
        "an accidental photo of the floor",
        "a boring picture of nothing",
    )

    /** The text model's view of each idea. The same on every phone: nothing of the vault is in it. */
    class Ideas(val good: FloatArray, val bad: FloatArray, val moment: FloatArray, val throwaway: FloatArray)

    private val loading = Mutex()
    private var ideas: Ideas? = null

    /** Worked out once, and the text model let go of again straight away. */
    suspend fun ideas(context: Context): Ideas = loading.withLock {
        ideas ?: withContext(Dispatchers.Default) {
            ClipText(context).use { Ideas(blend(it, GOOD), blend(it, BAD), blend(it, MOMENT), blend(it, THROWAWAY)) }
        }.also { ideas = it }
    }

    fun good(model: ClipText): FloatArray = blend(model, GOOD)
    fun bad(model: ClipText): FloatArray = blend(model, BAD)

    /** The text model's vector for several phrasings of one idea, each counted equally. */
    private fun blend(model: ClipText, phrases: List<String>): FloatArray {
        val vectors = phrases.map { v ->
            val e = model.embed(v)
            val n = sqrt(e.sumOf { (it * it).toDouble() }).toFloat().takeIf { it > 0f } ?: 1f
            FloatArray(e.size) { e[it] / n }
        }
        return FloatArray(vectors[0].size) { i -> vectors.sumOf { it[i].toDouble() }.toFloat() / vectors.size }
    }

    /** How much more a stored picture look is like [yes] than [no]; null when it has no look. */
    fun lean(yes: FloatArray, no: FloatArray, stored: ByteArray): Float? {
        val a = TextSearchLogic.score(yes, stored) ?: return null
        val b = TextSearchLogic.score(no, stored) ?: return null
        return a - b
    }

    /** Sharpness and exposure of [bitmap], measured on a small copy. */
    fun measure(bitmap: Bitmap): Pair<Float, Float> {
        val side = 128
        val small = Bitmap.createScaledBitmap(bitmap, side, (side * bitmap.height / bitmap.width.coerceAtLeast(1)).coerceAtLeast(1), true)
        val w = small.width
        val h = small.height
        val argb = IntArray(w * h)
        small.getPixels(argb, 0, w, 0, 0, w, h)
        if (small !== bitmap) small.recycle()
        val luma = IntArray(argb.size) { i ->
            val p = argb[i]
            ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        }
        return LookLogic.sharpness(luma, w, h) to LookLogic.exposure(luma)
    }
}
