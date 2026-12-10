package com.shahaabapps.obscura

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.crypto.KeystoreBinding
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.VaultEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * Not a test: leaves a locked ~250 photo vault on the device (passphrase as the fixture, PIN
 * 135790) with nothing indexed yet, so "Find similar" can be driven by hand over adb: process
 * death, rotation, screen off, and the R8 release build installed over it. Skipped unless asked:
 *
 *   adb shell am instrument -w -e seedSimilar 1 -e class com.shahaabapps.obscura.SimilarLiveSeed \
 *       com.shahaabapps.Obscura.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class SimilarLiveSeed {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val entry get() = EntryPointAccessors.fromApplication(context, VaultEntryPoint::class.java)

    @Test
    fun seed() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("seedSimilar") == "1")
        val count = InstrumentationRegistry.getArguments().getString("count")?.toInt() ?: 250
        instrumentation.runOnMainSync {
            entry.session().lock()
            entry.store().destroy()
            KeystoreBinding().delete()
            context.getSharedPreferences("obscura.lockout", Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences("obscura.gallery", Context.MODE_PRIVATE).edit().clear().commit()
            entry.session().reload()
        }
        entry.session().create(VideoLengthFixture.PASSPHRASE.toCharArray())
        entry.session().setPin("135790".toCharArray())
        val vault = entry.session().openVault!!
        vault.files.put(VideoLengthFixture.jpeg().inputStream(), IncomingFile("beach.jpg", "image/jpeg", 1_700_000_000_000))
        repeat(count) { i ->
            val bitmap = Bitmap.createBitmap(240, 180, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(if (i % 3 == 0) Color.MAGENTA else Color.rgb((i * 41) % 256, (i * 17) % 256, (i * 73) % 256))
            val paint = Paint().apply { color = Color.rgb((i * 37) % 256, (i * 91) % 256, (i * 53) % 256) }
            val side = 10f + (i % 9) * 9f
            canvas.drawRect((i * 13 % 200).toFloat(), (i * 7 % 140).toFloat(), (i * 13 % 200) + side, (i * 7 % 140) + side, paint)
            val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it); bitmap.recycle() }.toByteArray()
            vault.files.put(bytes.inputStream(), IncomingFile("alike-$i.jpg", "image/jpeg", 1_500_000_000_000 + i * 60_000L))
        }
        println("SEEDED ${vault.database.files().all().size} files")
        instrumentation.runOnMainSync { entry.session().lock() }
    }

    /**
     * After a hand-driven journey: unlocks with the passphrase and reports what the index holds.
     *   adb shell am instrument -w -e verifySimilar 1 -e class com.shahaabapps.obscura.SimilarLiveSeed#verify ...
     * Prints a line "VERIFY files=… media=… looks=… unreadable=… orphans=…" into the run's output.
     */
    @Test
    fun verify() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("verifySimilar") == "1")
        if (entry.session().openVault == null) {
            entry.session().unlockWithPassphrase(VideoLengthFixture.PASSPHRASE.toCharArray())
        }
        val vault = entry.session().openVault!!
        fun q(sql: String) = vault.database.openHelper.readableDatabase.query(sql).use { c -> c.moveToFirst(); c.getInt(0) }
        val line = "VERIFY files=${q("SELECT COUNT(*) FROM files")} " +
            "media=${q("SELECT COUNT(*) FROM files WHERE kind IN ('PHOTO','GIF','VIDEO')")} " +
            "looks=${q("SELECT COUNT(*) FROM embeddings")} " +
            "unreadable=${q("SELECT COUNT(*) FROM embeddings WHERE length(vector) <= 1")} " +
            "orphans=${q("SELECT COUNT(*) FROM embeddings WHERE id NOT IN (SELECT id FROM files)")} " +
            "blobsMissing=${vault.database.files().all().count { !vault.files.blobFile(it.id).exists() }}"
        android.util.Log.i("SimilarLiveSeed", line)
        val out = android.os.Bundle().apply { putString("verify", line) }
        instrumentation.sendStatus(0, out)
        instrumentation.runOnMainSync { entry.session().lock() }
    }
}
