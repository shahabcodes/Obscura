package com.shahaabapps.obscura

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
import com.shahaabapps.obscura.vault.IncomingFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Similar screen, while it scans and once it shows matches, must be as closed to an
 * ordinary accessibility service (a parental control app) as the gallery is: no file names,
 * no progress, no "looks like this". Same probe as ParentalAccessibilityTest.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SimilarAccessibilityTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var scenario: ActivityScenario<MainActivity>? = null
    private val entry get() = VideoLengthFixture.entry
    private var services = ""
    private var enabled = ""

    @Before
    fun setUp() {
        // Find similar asks for notifications; granted up front so no dialog covers the app.
        TestScreen.shell("pm grant ${androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.packageName} android.permission.POST_NOTIFICATIONS")
        TestScreen.wake()
        LastPlace.forget()
        VideoLengthFixture.wipe()
        runBlocking {
            VideoLengthFixture.create()
            entry.session().openVault!!.files.put(
                VideoLengthFixture.jpeg().inputStream(),
                IncomingFile("beach-copy.jpg", "image/jpeg", 1_600_000_000_000),
            )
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
        if (services.isEmpty() || services == "null") {
            shell("settings delete secure enabled_accessibility_services")
        } else {
            shell("settings put secure enabled_accessibility_services $services")
        }
        if (enabled.isNotEmpty() && enabled != "null") shell("settings put secure accessibility_enabled $enabled")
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
    fun theSimilarScreenIsClosedToAParentalControlApp() {
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
        compose.onNodeWithContentDescription("JPG, beach.jpg").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Find similar"), 10_000)
        probeSaw()
        compose.onNodeWithContentDescription("Find similar").performClick()
        compose.waitUntilAtLeastOneExists(hasText("LOOKS LIKE THIS"), 60_000)
        compose.waitUntilAtLeastOneExists(hasContentDescription("beach-copy.jpg, Nearly the same"), 5_000)
        val seen = probeSaw()
        for (secret in listOf("beach", "LOOKS LIKE THIS", "STILL LOOKING", "Still looking", "Similar", "Nearly the same", "Looking", "match")) {
            assertFalse("'$secret' reached a parental control app from the Similar screen:\n$seen", seen.contains(secret))
        }
        // Back to Home: the probe should see Home again, which proves it was listening all along.
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Find similar"), 10_000)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 10_000)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 10_000)
        val home = probeSaw()
        org.junit.Assert.assertTrue("the probe wasn't listening (Home not seen):\n$home", home.contains("[SEALED ON THIS PHONE]"))
    }

    companion object {
        private const val PROBE = "com.shahaabapps.Obscura.test/com.shahaabapps.obscura.probe.A11yProbeService"
    }
}
