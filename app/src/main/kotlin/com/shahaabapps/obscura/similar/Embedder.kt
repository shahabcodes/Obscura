package com.shahaabapps.obscura.similar

import android.content.Context
import android.graphics.Bitmap
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter

/**
 * Runs the bundled image model (MobileNetV3 small, from the APK's assets) on the phone itself.
 * Nothing is downloaded and nothing leaves the device: a picture goes in, a list of numbers
 * describing what it looks like comes out. Not thread-safe; use one per scan and close it.
 */
class Embedder(context: Context) : Closeable {

    private val interpreter: Interpreter
    private val side: Int
    private val input: ByteBuffer
    private val output: Array<FloatArray>
    private val pixels: IntArray

    init {
        val bytes = context.assets.open(MODEL).use { it.readBytes() }
        val model = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes)
        model.rewind()
        interpreter = Interpreter(model, Interpreter.Options().setNumThreads(2))
        val inShape = interpreter.getInputTensor(0).shape()
        check(inShape.size == 4 && inShape[3] == 3 && inShape[1] == inShape[2]) { "Unexpected model input" }
        check(interpreter.getInputTensor(0).dataType() == DataType.FLOAT32) { "Unexpected model input type" }
        side = inShape[1]
        input = ByteBuffer.allocateDirect(4 * side * side * 3).order(ByteOrder.nativeOrder())
        output = Array(1) { FloatArray(interpreter.getOutputTensor(0).shape().last()) }
        pixels = IntArray(side * side)
    }

    /** What [bitmap] looks like to the model, as an unnormalised vector. */
    fun embed(bitmap: Bitmap): FloatArray {
        val scaled = if (bitmap.width == side && bitmap.height == side) bitmap else Bitmap.createScaledBitmap(bitmap, side, side, true)
        val soft = if (scaled.config == Bitmap.Config.HARDWARE) scaled.copy(Bitmap.Config.ARGB_8888, false) else scaled
        soft.getPixels(pixels, 0, side, 0, 0, side, side)
        if (soft !== scaled) soft.recycle()
        if (scaled !== bitmap) scaled.recycle()
        input.rewind()
        // The model wants red, green and blue as 0..1.
        for (p in pixels) {
            input.putFloat(((p shr 16) and 0xFF) / 255f)
            input.putFloat(((p shr 8) and 0xFF) / 255f)
            input.putFloat((p and 0xFF) / 255f)
        }
        input.rewind()
        interpreter.run(input, output)
        return output[0].copyOf()
    }

    override fun close() = interpreter.close()

    companion object {
        const val MODEL = "models/mobilenet_v3_small.tflite"
    }
}
