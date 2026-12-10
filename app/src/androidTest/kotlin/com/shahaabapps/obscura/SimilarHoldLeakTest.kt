package com.shahaabapps.obscura

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.ui.navigation.LastPlace
import com.shahaabapps.obscura.vault.AutoLock
import com.shahaabapps.obscura.vault.IncomingFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * The app-wide similarity scan takes an AutoLock hold when it starts and gives it back in its
 * coroutine's `finally`. Anything that ends the scan must give the hold back, or the vault can
 * never auto-lock again (screen off included) until the process dies.
 */
@RunWith(AndroidJUnit4::class)
class SimilarHoldLeakTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val entry get() = VideoLengthFixture.entry

    private var holdsAtStart = 0

    @Before
    fun setUp() {
        holdsAtStart = holds()
        TestScreen.wake()
        LastPlace.forget()
        VideoLengthFixture.wipe()
        runBlocking {
            VideoLengthFixture.create()
            val vault = entry.session().openVault!!
            repeat(30) { i ->
                val bitmap = Bitmap.createBitmap(240, 180, Bitmap.Config.ARGB_8888)
                Canvas(bitmap).drawColor(Color.rgb((i * 41) % 256, (i * 17) % 256, (i * 73) % 256))
                val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it); bitmap.recycle() }.toByteArray()
                vault.files.put(bytes.inputStream(), IncomingFile("leak-$i.jpg", "image/jpeg", 1_500_000_000_000 + i * 60_000L))
            }
        }
    }

    @After
    fun tearDown() {
        TestScreen.wake()
        entry.similarIndexer().stop()
        Thread.sleep(500)
        // A leak found here must not keep later tests' vaults open: put the count back.
        val field = AutoLock::class.java.getDeclaredField("holds").apply { isAccessible = true }
        instrumentation.runOnMainSync {
            val now = field.getInt(entry.autoLock())
            if (now != holdsAtStart) Log.w("SimilarHoldLeakTest", "resetting leaked holds $now -> $holdsAtStart")
            field.setInt(entry.autoLock(), holdsAtStart)
        }
        entry.autoLock().delayMs = AutoLock.DEFAULT_DELAY_MS
        LastPlace.forget()
        VideoLengthFixture.wipe()
    }

    private fun holds(): Int {
        val field = AutoLock::class.java.getDeclaredField("holds").apply { isAccessible = true }
        var n = -1
        instrumentation.runOnMainSync { n = field.getInt(entry.autoLock()) }
        return n
    }

    /**
     * Stop arriving before the scan's coroutine was first dispatched (a double tap on
     * Keep looking / Stop looking, or the notification's Stop racing a restart). A coroutine
     * cancelled before it starts never runs its body, so its `finally` never releases.
     */
    @Test
    fun stopRightAfterStartGivesTheHoldBack() {
        val vault = entry.session().openVault!!
        val before = holds()
        repeat(20) {
            instrumentation.runOnMainSync {
                entry.similarIndexer().start(vault, startService = false)
                entry.similarIndexer().stop()
            }
            Thread.sleep(300)
        }
        Thread.sleep(3_000)
        val progress = entry.similarIndexer().progress.value
        Log.i("SimilarHoldLeakTest", "holds before=$before after=${holds()} progress=$progress")
        val after = holds()
        assertEquals("AutoLock holds leaked by stopped scans (progress=$progress)", before, after)
        assertFalse("the indexer still says it is running: $progress", progress.running)
    }

    /** The user-facing consequence: with a leaked hold, turning the screen off never locks. */
    @Test
    fun screenOffLocksAfterAStopRightAfterStart() {
        val vault = entry.session().openVault!!
        repeat(5) {
            instrumentation.runOnMainSync {
                entry.similarIndexer().start(vault, startService = false)
                entry.similarIndexer().stop()
            }
            Thread.sleep(300)
        }
        Thread.sleep(2_000)
        TestScreen.sleep()
        try {
            val deadline = System.currentTimeMillis() + 10_000
            while (entry.session().openVault != null && System.currentTimeMillis() < deadline) Thread.sleep(200)
            assertNull("the vault stayed unlocked with the screen off (holds=${holds()})", entry.session().openVault)
        } finally {
            TestScreen.wake()
        }
    }

    /**
     * A decoy switch mid-scan: start on the real vault, then the vault is replaced and a new
     * scan starts at once. The first scan must give its hold back.
     */
    @Test
    fun aRestartForAnotherVaultGivesTheFirstHoldBack() = runBlocking {
        val before = holds()
        val vault = entry.session().openVault!!
        instrumentation.runOnMainSync { entry.similarIndexer().start(vault, startService = false) }
        Thread.sleep(1_500)
        instrumentation.runOnMainSync { entry.session().lock() }
        entry.session().unlockWithPassphrase(VideoLengthFixture.PASSPHRASE.toCharArray())
        val again = entry.session().openVault!!
        instrumentation.runOnMainSync { entry.similarIndexer().start(again, startService = false) }
        val deadline = System.currentTimeMillis() + 120_000
        while (entry.similarIndexer().progress.value.running && System.currentTimeMillis() < deadline) Thread.sleep(250)
        Thread.sleep(1_000)
        assertFalse(entry.similarIndexer().progress.value.running)
        assertEquals("holds leaked across a lock and restart", before, holds())
    }
}
