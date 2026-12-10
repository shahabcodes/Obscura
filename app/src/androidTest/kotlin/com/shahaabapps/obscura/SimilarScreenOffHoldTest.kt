package com.shahaabapps.obscura

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Log
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.ui.navigation.LastPlace
import com.shahaabapps.obscura.vault.AutoLock
import com.shahaabapps.obscura.vault.IncomingFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * Screen off mid-scan, started from the real Similar screen, with the scan's AutoLock hold and
 * progress logged step by step, so a vault locking early can be told apart from a scan that
 * simply finished. 200 photos keep the scan going well past the screen-off.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SimilarScreenOffHoldTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val entry get() = VideoLengthFixture.entry
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        TestScreen.shell("pm grant ${instrumentation.targetContext.packageName} android.permission.POST_NOTIFICATIONS")
        TestScreen.wake()
        LastPlace.forget()
        VideoLengthFixture.wipe()
        runBlocking {
            VideoLengthFixture.create()
            val vault = entry.session().openVault!!
            repeat(200) { i ->
                val bitmap = Bitmap.createBitmap(240, 180, Bitmap.Config.ARGB_8888)
                Canvas(bitmap).drawColor(Color.rgb((i * 41) % 256, (i * 17) % 256, (i * 73) % 256))
                val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it); bitmap.recycle() }.toByteArray()
                vault.files.put(bytes.inputStream(), IncomingFile("off-$i.jpg", "image/jpeg", 1_500_000_000_000 + i * 60_000L))
            }
        }
    }

    @After
    fun tearDown() {
        TestScreen.wake()
        entry.similarIndexer().stop()
        entry.autoLock().delayMs = AutoLock.DEFAULT_DELAY_MS
        scenario?.close()
        LastPlace.forget()
        VideoLengthFixture.wipe()
    }

    private fun holds(): Int {
        val field = AutoLock::class.java.getDeclaredField("holds").apply { isAccessible = true }
        var n = -1
        instrumentation.runOnMainSync { n = field.getInt(entry.autoLock()) }
        return n
    }

    private fun state(tag: String) {
        Log.i("SimilarScreenOffHold", "$tag: open=${entry.session().openVault != null} holds=${holds()} progress=${entry.similarIndexer().progress.value} screen=${TestScreen.state()}")
    }

    private fun startFromScreen() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
        compose.onNodeWithContentDescription("JPG, beach.jpg").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Find similar"), 10_000)
        compose.onNodeWithContentDescription("Find similar").performClick()
        compose.waitUntil(30_000) { entry.similarIndexer().progress.value.let { it.running && it.done >= 3 } }
    }

    private fun screenOffThenWatch(label: String) {
        state("$label before sleep")
        TestScreen.sleep()
        try {
            repeat(6) { Thread.sleep(500); state("$label asleep +${(it + 1) * 500}ms") }
            val p = entry.similarIndexer().progress.value
            assertTrue(
                "$label: vault locked while the scan should still be running: progress=$p holds=${holds()}",
                entry.session().openVault != null || (!p.running && p.done == p.total && p.stopped == null),
            )
            val deadline = System.currentTimeMillis() + 180_000
            while (entry.session().openVault != null && System.currentTimeMillis() < deadline) Thread.sleep(250)
            state("$label end")
            assertTrue("$label: the vault never locked after the scan (holds=${holds()})", entry.session().openVault == null)
        } finally {
            TestScreen.wake()
        }
    }

    @Test
    fun screenOffMidScanDefaultDelay() {
        startFromScreen()
        screenOffThenWatch("delay30s")
    }

    @Test
    fun screenOffMidScanAtOnce() {
        startFromScreen()
        // Set once on screen: set before launching, "at once" would lock on arrival for the
        // previous test's time away.
        entry.autoLock().delayMs = 0
        screenOffThenWatch("delay0")
    }
}
