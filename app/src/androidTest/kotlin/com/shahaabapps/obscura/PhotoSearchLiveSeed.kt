package com.shahaabapps.obscura

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.crypto.KeystoreBinding
import com.shahaabapps.obscura.similar.ClipText
import com.shahaabapps.obscura.similar.PhotoSearchViewModel
import com.shahaabapps.obscura.similar.TextSearchLogic
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.VaultEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Not a test: tools for driving photo search by hand over adb (E2E pass for 0.20.0).
 *
 * Seed a locked vault (passphrase [VideoLengthFixture.PASSPHRASE], PIN 135790) of [count]
 * synthetic photos plus the four CLIP samples under meaningless names (IMG_9001..9004 =
 * cat, coffee, astronaut, coins) and two short videos, nothing read yet:
 *
 *   adb shell am instrument -w -e seedSearch 1 -e count 400 -e side 1600 \
 *       -e class com.shahaabapps.obscura.PhotoSearchLiveSeed#seed com.shahaabapps.Obscura.test/androidx.test.runner.AndroidJUnitRunner
 *
 * After a journey, unlock and report what the index holds, whether every sealed file still
 * decrypts to its recorded size, whether "a cat" still finds IMG_9001, and whether anything in
 * the app's private storage looks like plaintext media:
 *
 *   adb shell am instrument -w -e verifySearch 1 -e class com.shahaabapps.obscura.PhotoSearchLiveSeed#verify ...
 */
@RunWith(AndroidJUnit4::class)
class PhotoSearchLiveSeed {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val entry get() = EntryPointAccessors.fromApplication(context, VaultEntryPoint::class.java)
    private val args get() = InstrumentationRegistry.getArguments()

    private fun sample(name: String): ByteArray = instrumentation.context.assets.open("clip/$name.jpg").use { it.readBytes() }

    @Test
    fun seed() = runBlocking {
        assumeTrue(args.getString("seedSearch") == "1")
        val count = args.getString("count")?.toInt() ?: 300
        val side = args.getString("side")?.toInt() ?: 640
        instrumentation.runOnMainSync {
            entry.session().lock()
            entry.store().destroy()
            KeystoreBinding().delete()
            context.getSharedPreferences("obscura.lockout", Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences("obscura.gallery", Context.MODE_PRIVATE).edit().clear().commit()
            entry.session().reload()
        }
        val short = VideoLengthFixture.encodeMp4(2, "seed-a.mp4")
        val long = VideoLengthFixture.encodeMp4(6, "seed-b.mp4")
        entry.session().create(VideoLengthFixture.PASSPHRASE.toCharArray())
        entry.session().setPin("135790".toCharArray())
        entry.autoLock().hold()
        try {
            val vault = entry.session().openVault!!
            listOf("cat", "coffee", "astronaut", "coins").forEachIndexed { i, s ->
                vault.files.put(sample(s).inputStream(), IncomingFile("IMG_900${i + 1}.jpg", "image/jpeg", 1_700_000_000_000 + i))
            }
            VideoLengthFixture.seal(short, "VID_0001.mp4", 1_700_000_500_000)
            VideoLengthFixture.seal(long, "VID_0002.mp4", 1_700_000_600_000)
            vault.files.put("tins, litter".toByteArray().inputStream(), IncomingFile("cat shopping.txt", "text/plain", 1_700_000_700_000))
            if (args.getString("tricky") == "1") {
                // Things the scan must survive: empty, garbage and truncated "photos", a broken
                // "video", and a picture far past Canvas's size limit (16k x 12k, tiny on disk).
                vault.files.put(ByteArray(0).inputStream(), IncomingFile("BAD_empty.jpg", "image/jpeg", 1_700_000_800_000))
                vault.files.put(ByteArray(50_000) { (it * 31).toByte() }.inputStream(), IncomingFile("BAD_garbage.jpg", "image/jpeg", 1_700_000_800_001))
                vault.files.put(sample("cat").copyOf(4_000).inputStream(), IncomingFile("BAD_truncated.jpg", "image/jpeg", 1_700_000_800_002))
                vault.files.put(ByteArray(80_000) { (it * 7).toByte() }.inputStream(), IncomingFile("BAD_video.mp4", "video/mp4", 1_700_000_800_003, durationMs = 5_000))
                val png = hugePng(16_000, 12_000)
                vault.files.put(png.inputStream(), IncomingFile("BIG_16000x12000.png", "image/png", 1_700_000_800_004))
                vault.files.put(hugePng(30_000, 30_000).inputStream(), IncomingFile("BIG_30000x30000.png", "image/png", 1_700_000_800_005))
                println("TRICKY png=${png.size}")
            }
            repeat(count) { i ->
                val bitmap = Bitmap.createBitmap(side, side * 3 / 4, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.rgb((i * 41) % 256, (i * 17) % 256, (i * 73) % 256))
                val paint = Paint().apply { color = Color.rgb((i * 37) % 256, (i * 91) % 256, (i * 53) % 256) }
                val s = side / 10f + (i % 9) * side / 30f
                canvas.drawCircle((i * 13 % side).toFloat(), (i * 7 % (side / 2)).toFloat(), s, paint)
                val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it); bitmap.recycle() }.toByteArray()
                vault.files.put(bytes.inputStream(), IncomingFile("DSC_%04d.jpg".format(i), "image/jpeg", 1_500_000_000_000 + i * 60_000L))
            }
            println("SEEDED ${vault.database.files().all().size} files")
        } finally {
            entry.autoLock().release()
        }
        instrumentation.runOnMainSync { entry.session().lock() }
    }

    @Test
    fun verify() = runBlocking {
        assumeTrue(args.getString("verifySearch") == "1")
        if (entry.session().openVault == null) {
            entry.session().unlockWithPassphrase(VideoLengthFixture.PASSPHRASE.toCharArray())
        }
        val vault = entry.session().openVault!!
        fun q(sql: String) = vault.database.openHelper.readableDatabase.query(sql).use { c -> c.moveToFirst(); c.getInt(0) }
        val hex = TextSearchLogic.VERSION_HEX
        val all = vault.database.files().all()
        var badDecrypt = 0
        var badNames = mutableListOf<String>()
        for (f in all) {
            val n = try {
                vault.files.open(f).use { input ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) { val r = input.read(buf); if (r < 0) break; total += r }
                    total
                }
            } catch (e: Exception) { -1L }
            if (n != f.sizeBytes) { badDecrypt++; badNames += f.name }
        }
        val top = ClipText(context).use { model ->
            PhotoSearchViewModel.rankByWords(vault, model.embed("a cat")).take(3).joinToString(",") { it.name }
        }
        // Anything in private storage that starts like a JPEG, PNG or MP4 is plaintext media.
        val roots = listOfNotNull(context.filesDir.parentFile)
        val plaintext = mutableListOf<String>()
        var scanned = 0
        roots.forEach { root ->
            root.walkTopDown().filter { it.isFile }.forEach { f ->
                scanned++
                val head = try { f.inputStream().use { s -> ByteArray(12).also { s.read(it) } } } catch (e: Exception) { null }
                if (head != null && looksLikeMedia(head)) plaintext += f.path.removePrefix(root.path)
            }
        }
        val line = "VERIFY files=${all.size} " +
            "media=${q("SELECT COUNT(*) FROM files WHERE kind IN ('PHOTO','GIF','VIDEO')")} " +
            "clip=${q("SELECT COUNT(*) FROM clip_embeddings WHERE hex(substr(vector,1,1))='$hex'")} " +
            "clipUnreadable=${q("SELECT COUNT(*) FROM clip_embeddings WHERE length(vector) <= 1")} " +
            "clipOrphans=${q("SELECT COUNT(*) FROM clip_embeddings WHERE id NOT IN (SELECT id FROM files)")} " +
            "looks=${q("SELECT COUNT(*) FROM embeddings")} " +
            "unreadable=${q("SELECT COUNT(*) FROM embeddings WHERE length(vector) <= 1")} " +
            "orphans=${q("SELECT COUNT(*) FROM embeddings WHERE id NOT IN (SELECT id FROM files)")} " +
            "blobsMissing=${all.count { !vault.files.blobFile(it.id).exists() }} " +
            "badDecrypt=$badDecrypt${if (badNames.isEmpty()) "" else badNames.take(5).toString()} " +
            "catTop3=$top scannedFiles=$scanned plaintext=$plaintext " +
            "dbVersion=${vault.database.openHelper.readableDatabase.version}"
        android.util.Log.i("PhotoSearchLiveSeed", line)
        instrumentation.sendStatus(0, android.os.Bundle().apply { putString("verify", line) })
        instrumentation.runOnMainSync { entry.session().lock() }
    }

    /** A valid grey PNG of [w] x [h] with a white band, streamed row by row so it never needs the pixels in memory. */
    private fun hugePng(w: Int, h: Int): ByteArray {
        val out = ByteArrayOutputStream()
        fun chunk(type: String, data: ByteArray) {
            val crc = java.util.zip.CRC32()
            val t = type.toByteArray(Charsets.US_ASCII)
            out.write(java.nio.ByteBuffer.allocate(4).putInt(data.size).array())
            out.write(t); out.write(data)
            crc.update(t); crc.update(data)
            out.write(java.nio.ByteBuffer.allocate(4).putInt(crc.value.toInt()).array())
        }
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        chunk("IHDR", java.nio.ByteBuffer.allocate(13).putInt(w).putInt(h).put(8).put(0).put(0).put(0).put(0).array())
        val idat = ByteArrayOutputStream()
        java.util.zip.DeflaterOutputStream(idat, java.util.zip.Deflater(9)).use { z ->
            val row = ByteArray(w + 1)
            for (y in 0 until h) {
                java.util.Arrays.fill(row, 1, w + 1, if (y in h / 3 until h / 2) 0xF0.toByte() else 0x30)
                z.write(row)
            }
        }
        chunk("IDAT", idat.toByteArray())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun looksLikeMedia(h: ByteArray): Boolean {
        fun b(i: Int) = h[i].toInt() and 0xFF
        val jpeg = b(0) == 0xFF && b(1) == 0xD8 && b(2) == 0xFF
        val png = b(0) == 0x89 && b(1) == 0x50 && b(2) == 0x4E && b(3) == 0x47
        val mp4 = String(h, 4, 4, Charsets.ISO_8859_1) == "ftyp"
        return jpeg || png || mp4
    }
}
