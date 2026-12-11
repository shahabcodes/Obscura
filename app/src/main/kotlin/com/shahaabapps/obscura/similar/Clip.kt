package com.shahaabapps.obscura.similar

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import java.io.Closeable
import java.nio.FloatBuffer
import java.nio.IntBuffer

/**
 * The bundled search model (TinyCLIP, from the APK's assets), in two halves that run on the phone
 * itself through ONNX Runtime: one turns a picture into a list of numbers, the other turns typed
 * words into a list of the same kind. Words and pictures about the same thing point the same
 * way. Nothing is downloaded and nothing leaves the device.
 */
private fun loadModel(context: Context, name: String): OrtSession {
    val bytes = context.assets.open(name).use { it.readBytes() }
    val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
    val environment = OrtEnvironment.getEnvironment()
    // Belt and braces: the telemetry provider is stripped from the manifest, and this keeps the
    // runtime from collecting anything even if some later version starts it another way.
    environment.setTelemetry(false)
    return options.use { environment.createSession(bytes, it) }
}

/** The picture half. Not thread-safe; use one per scan and close it. */
class ClipImage(context: Context) : Closeable {
    private val session = loadModel(context, MODEL)
    private val pixels = IntArray(SIDE * SIDE)
    private val input = FloatBuffer.allocate(SIDE * SIDE * 3)
    private val square = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** What [bitmap] means to the model: its middle square, as the model was trained on. */
    fun embed(bitmap: Bitmap): FloatArray {
        val soft = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        val edge = minOf(soft.width, soft.height)
        val left = (soft.width - edge) / 2
        val top = (soft.height - edge) / 2
        square.eraseColor(0)
        Canvas(square).drawBitmap(soft, Rect(left, top, left + edge, top + edge), Rect(0, 0, SIDE, SIDE), paint)
        if (soft !== bitmap) soft.recycle()
        square.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        input.clear()
        // Red, green and blue as 0..1; the model does its own normalising.
        for (p in pixels) {
            input.put(((p shr 16) and 0xFF) / 255f)
            input.put(((p shr 8) and 0xFF) / 255f)
            input.put((p and 0xFF) / 255f)
        }
        input.rewind()
        val env = OrtEnvironment.getEnvironment()
        OnnxTensor.createTensor(env, input, longArrayOf(1, SIDE.toLong(), SIDE.toLong(), 3)).use { tensor ->
            session.run(mapOf("pixels" to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                return (result[0].value as Array<FloatArray>)[0].copyOf()
            }
        }
    }

    override fun close() {
        session.close()
        square.recycle()
    }

    companion object {
        const val MODEL = "models/clip_image.onnx"
        const val SIDE = 224
    }
}

/** The words half. Not thread-safe; keep one per screen and close it. */
class ClipText(context: Context) : Closeable {
    private val session = loadModel(context, MODEL)
    private val tokenizer = ClipTokenizer(
        context.assets.open(MERGES).bufferedReader().useLines { lines -> lines.filter { it.isNotBlank() }.toList() },
    )

    /** What [text] means to the model. */
    fun embed(text: String): FloatArray {
        val encoded = tokenizer.encode(text)
        val env = OrtEnvironment.getEnvironment()
        OnnxTensor.createTensor(env, IntBuffer.wrap(encoded.ids), longArrayOf(1, ClipTokenizer.CONTEXT.toLong())).use { ids ->
            OnnxTensor.createTensor(env, IntBuffer.wrap(intArrayOf(encoded.end)), longArrayOf(1)).use { end ->
                session.run(mapOf("ids" to ids, "eos" to end)).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    return (result[0].value as Array<FloatArray>)[0].copyOf()
                }
            }
        }
    }

    override fun close() = session.close()

    companion object {
        const val MODEL = "models/clip_text.onnx"
        const val MERGES = "models/clip_merges.txt"
    }
}
