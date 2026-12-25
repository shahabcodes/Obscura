package com.shahaabapps.obscura.duplicates

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shahaabapps.obscura.VideoLengthFixture
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.VaultFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The duplicate finder on real, really encoded videos: the same clip saved twice at different
 * sizes and quality (as a chat app re-sends it) is found, and different clips are not.
 */
@RunWith(AndroidJUnit4::class)
class DuplicateVideoTest {

    private val fixture = VideoLengthFixture
    private val context get() = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        fixture.wipe()
        runBlocking { fixture.entry.session().create(VideoLengthFixture.PASSPHRASE.toCharArray()) }
    }

    @After
    fun tearDown() = fixture.wipe()

    /** One frame of a scene: a sky, a sun that moves across it, and ground. [scene] changes all of it. */
    private fun draw(canvas: Canvas, w: Int, h: Int, t: Float, scene: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(if (scene == 0) Color.rgb(59, 91, 255) else Color.rgb(230, 120, 40))
        paint.color = if (scene == 0) Color.rgb(40, 160, 60) else Color.rgb(60, 30, 90)
        canvas.drawRect(0f, h * (if (scene == 0) 0.65f else 0.4f), w.toFloat(), h.toFloat(), paint)
        paint.color = Color.YELLOW
        val x = w * (0.1f + 0.8f * t)
        canvas.drawCircle(if (scene == 0) x else w - x, h * 0.3f, h * 0.12f, paint)
        paint.color = Color.WHITE
        canvas.drawRect(w * 0.6f, h * 0.5f, w * 0.75f, h * 0.9f, paint)
    }

    /** A real H.264 MP4 of [scene], [seconds] long, at [width]×[height] and [bitRate]. */
    private fun encode(name: String, scene: Int, seconds: Int, width: Int, height: Int, bitRate: Int): File {
        val file = File(context.cacheDir, name)
        val fps = 10
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        val info = MediaCodec.BufferInfo()
        fun drain() {
            while (true) {
                val index = encoder.dequeueOutputBuffer(info, 10_000)
                when {
                    index == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                    }
                    index >= 0 -> {
                        val data = encoder.getOutputBuffer(index)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && track >= 0) muxer.writeSampleData(track, data, info)
                        val done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        encoder.releaseOutputBuffer(index, false)
                        if (done) return
                    }
                }
            }
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val argb = IntArray(width * height)
        val nv12 = ByteArray(width * height * 3 / 2)
        val frames = fps * seconds
        repeat(frames) { frame ->
            draw(canvas, width, height, frame.toFloat() / frames, scene)
            bitmap.getPixels(argb, 0, width, 0, 0, width, height)
            for (y in 0 until height) for (x in 0 until width) {
                val p = argb[y * width + x]
                val r = Color.red(p); val g = Color.green(p); val b = Color.blue(p)
                nv12[y * width + x] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
                if (y % 2 == 0 && x % 2 == 0) {
                    val uv = width * height + (y / 2) * width + x
                    nv12[uv] = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte()
                    nv12[uv + 1] = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte()
                }
            }
            var index = encoder.dequeueInputBuffer(1_000_000)
            while (index < 0) { drain(); index = encoder.dequeueInputBuffer(1_000_000) }
            encoder.getInputBuffer(index)!!.apply { clear(); put(nv12) }
            encoder.queueInputBuffer(index, 0, nv12.size, frame * 1_000_000L / fps, 0)
            drain()
        }
        var tail = encoder.dequeueInputBuffer(1_000_000)
        while (tail < 0) { drain(); tail = encoder.dequeueInputBuffer(1_000_000) }
        encoder.queueInputBuffer(tail, 0, 0, frames * 1_000_000L / fps, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain()
        encoder.stop(); encoder.release()
        muxer.stop(); muxer.release()
        bitmap.recycle()
        return file
    }

    private suspend fun seal(file: File): VaultFile {
        val retriever = MediaMetadataRetriever()
        val (duration, w, h) = try {
            retriever.setDataSource(file.path)
            Triple(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong(),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt(),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt(),
            )
        } finally {
            retriever.release()
        }
        val sealed = fixture.entry.session().openVault!!.files.put(
            file.inputStream(),
            IncomingFile(file.name, "video/mp4", 1_700_000_000_000, width = w, height = h, durationMs = duration),
        )
        file.delete()
        return sealed
    }

    @Test
    fun theSameClipSavedTwiceIsFoundAndDifferentClipsAreNot() = runBlocking {
        val original = seal(encode("original.mp4", scene = 0, seconds = 4, width = 320, height = 240, bitRate = 1_500_000))
        // The same clip as a chat app re-sends it: smaller and far more compressed.
        val resent = seal(encode("resent.mp4", scene = 0, seconds = 4, width = 160, height = 128, bitRate = 120_000))
        // A different scene of the same length, and the same scene at a different length.
        seal(encode("other.mp4", scene = 1, seconds = 4, width = 320, height = 240, bitRate = 1_500_000))
        seal(encode("longer.mp4", scene = 0, seconds = 9, width = 320, height = 240, bitRate = 1_500_000))

        val groups = DuplicateScanner.scan(fixture.entry.session().openVault!!) { _, _ -> }
        val g = groups.single()
        assertEquals(DuplicateKind.LOOK_ALIKE, g.kind)
        assertEquals(setOf(original.id, resent.id), g.files.map { it.id }.toSet())
        assertEquals("the sharper copy is kept", original.id, g.best.id)
        assertEquals(listOf(resent.id), g.extras.map { it.id })

        // The frames read to confirm the match are kept, so the next scan (say after a lock cut
        // this one short) reads none again and finds the same group.
        val vault = fixture.entry.session().openVault!!
        val stored = vault.database.files().all().filter { it.vframes != null }.map { it.id }.toSet()
        assertTrue("the two copies' frames are kept", stored.containsAll(setOf(original.id, resent.id)))
        var reread = 0
        val again = DuplicateScanner.scan(vault, onVideoProgress = { _, _ -> reread++ }) { _, _ -> }
        assertEquals("no video read twice", 0, reread)
        assertEquals(setOf(original.id, resent.id), again.single().files.map { it.id }.toSet())
    }

    @Test
    fun anExactCopyOfAVideoIsStillFound() = runBlocking {
        val file = encode("clip.mp4", scene = 1, seconds = 3, width = 320, height = 240, bitRate = 800_000)
        val copy = File(context.cacheDir, "clip copy.mp4").also { file.copyTo(it, overwrite = true) }
        seal(file)
        seal(copy)
        val g = DuplicateScanner.scan(fixture.entry.session().openVault!!) { _, _ -> }.single()
        assertEquals(DuplicateKind.EXACT, g.kind)
        assertTrue(g.files.size == 2)
    }
}
