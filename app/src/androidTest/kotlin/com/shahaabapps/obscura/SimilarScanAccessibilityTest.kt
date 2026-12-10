package com.shahaabapps.obscura

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.ui.navigation.LastPlace
import com.shahaabapps.obscura.vault.IncomingFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * SimilarAccessibilityTest's vault is scanned in a moment, so it never probes the screen while
 * it is still scanning, nor the notification. This one uses a vault big enough to keep the scan
 * going, probes the Similar screen mid-scan, then goes Home and probes what an ordinary
 * accessibility service hears from the scan's notification.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SimilarScanAccessibilityTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var scenario: ActivityScenario<MainActivity>? = null
    private val entry get() = VideoLengthFixture.entry
    private var services = ""
    private var enabled = ""

    @Before
    fun setUp() {
        // 0.18.2 asks for notifications on the Similar screen; granted so no dialog covers it.
        TestScreen.shell("pm grant ${instrumentation.targetContext.packageName} android.permission.POST_NOTIFICATIONS")
        TestScreen.wake()
        LastPlace.forget()
        VideoLengthFixture.wipe()
        runBlocking {
            VideoLengthFixture.create()
            val vault = entry.session().openVault!!
            vault.files.put(VideoLengthFixture.jpeg().inputStream(), IncomingFile("beach-copy.jpg", "image/jpeg", 1_600_000_000_000))
            repeat(600) { i ->
                val bitmap = Bitmap.createBitmap(240, 180, Bitmap.Config.ARGB_8888)
                Canvas(bitmap).drawColor(Color.rgb((i * 41) % 256, (i * 17) % 256, (i * 73) % 256))
                val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it); bitmap.recycle() }.toByteArray()
                vault.files.put(bytes.inputStream(), IncomingFile("secretname-$i.jpg", "image/jpeg", 1_500_000_000_000 + i * 60_000L))
            }
        }
        services = shell("settings get secure enabled_accessibility_services").trim()
        enabled = shell("settings get secure accessibility_enabled").trim()
        shell("settings put secure enabled_accessibility_services $PROBE")
        shell("settings put secure accessibility_enabled 1")
        Thread.sleep(2_000)
        shell("logcat -c")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
    }

    @After
    fun tearDown() {
        entry.similarIndexer().stop()
        if (services.isEmpty() || services == "null") {
            shell("settings delete secure enabled_accessibility_services")
        } else {
            shell("settings put secure enabled_accessibility_services $services")
        }
        if (enabled.isNotEmpty() && enabled != "null") shell("settings put secure accessibility_enabled $enabled")
        TestScreen.wake()
        scenario?.close()
        LastPlace.forget()
        VideoLengthFixture.wipe()
    }

    private fun shell(command: String): String =
        instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            .executeShellCommand(command).use { fd ->
                java.io.FileInputStream(fd.fileDescriptor).use { String(it.readBytes()) }
            }

    private fun probeSaw(): String {
        Thread.sleep(2_500)
        val log = shell("logcat -d -s A11yProbe:I")
        shell("logcat -c")
        return log
    }

    @Test
    fun midScanTheScreenAndTheNotificationTellAParentalAppNoNames() {
        compose.onNodeWithText("Photos").performClick()
        // With 600 newer-looking photos, beach.jpg may be below the fold: scroll to it.
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, ", substring = true), 20_000)
        compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())[0]
            .performScrollToNode(hasContentDescription("JPG, beach.jpg"))
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
        compose.onNodeWithContentDescription("JPG, beach.jpg").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Find similar"), 10_000)
        probeSaw()
        compose.onNodeWithContentDescription("Find similar").performClick()
        compose.waitUntilAtLeastOneExists(hasText("STILL LOOKING", substring = true), 60_000)
        assertTrue("the scan ended before it could be probed", entry.similarIndexer().progress.value.running)
        val midScan = probeSaw()
        for (secret in listOf("beach", "secretname", "LOOKS LIKE THIS", "STILL LOOKING", "Still looking", "Nearly the same", "match")) {
            assertFalse("'$secret' reached a parental control app mid-scan:\n$midScan", midScan.contains(secret))
        }
        // Home: the scan carries on, under its notification.
        shell("input keyevent KEYCODE_HOME")
        val background = probeSaw()
        android.util.Log.i("SimilarScanA11y", "background events:\n$background")
        for (secret in listOf("beach", "secretname", ".jpg")) {
            assertFalse("'$secret' reached a parental control app from the notification:\n$background", background.contains(secret))
        }
        val notification = shell("dumpsys notification --noredact")
        val ours = notification.lineSequence().dropWhile { !it.contains("pkg=com.shahaabapps.Obscura") }.take(60).joinToString("\n")
        assertFalse("a file name is in the notification:\n$ours", ours.contains("secretname") || ours.contains("beach"))
    }

    companion object {
        private const val PROBE = "com.shahaabapps.Obscura.test/com.shahaabapps.obscura.probe.A11yProbeService"
    }
}
