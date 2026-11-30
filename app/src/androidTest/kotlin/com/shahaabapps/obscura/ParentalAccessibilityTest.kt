package com.shahaabapps.obscura

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.ui.navigation.LastPlace
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.runBlocking

/**
 * What an ordinary accessibility service, as a parental control app is, can read. The lock
 * screen and Home are open to it; the gallery is not, and neither is the passphrase field on the
 * lock screen, even though the screen around it is.
 *
 * The service lives in the test APK (probe/A11yProbeService.java) and logs what it sees.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ParentalAccessibilityTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var scenario: ActivityScenario<MainActivity>? = null
    private val entry get() = VideoLengthFixture.entry
    private var services = ""
    private var enabled = ""

    @Before
    fun setUp() {
        TestScreen.wake()
        LastPlace.forget()
        VideoLengthFixture.wipe()
        runBlocking { VideoLengthFixture.create() }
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
        VideoLengthFixture.wipe()
    }

    /**
     * Shell commands through a connection that leaves other accessibility services running: the
     * default one (TestScreen.shell) switches them all off, the probe included.
     */
    private fun shell(command: String): String =
        instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            .executeShellCommand(command).use { fd ->
                java.io.FileInputStream(fd.fileDescriptor).use { String(it.readBytes()) }
            }

    /** Everything the probe logged since the last call, after giving it time to look. */
    private fun probeSaw(): String {
        Thread.sleep(2_500)
        val log = shell("logcat -d -s A11yProbe:I")
        shell("logcat -c")
        return log
    }

    @Test
    fun homeAndTheLockScreenAreReadableButNotTheGalleryOrThePassphrase() {
        val home = probeSaw()
        assertTrue("a parental control app can't see Home:\n$home", home.contains("[SEALED ON THIS PHONE]"))

        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
        val gallery = probeSaw()
        assertFalse("the gallery's file names reached a parental control app:\n$gallery", gallery.contains("beach.jpg"))

        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 10_000)
        val again = probeSaw()
        assertTrue("Home didn't open up again after the gallery:\n$again", again.contains("[SEALED ON THIS PHONE]"))

        instrumentation.runOnMainSync { entry.session().lock() }
        compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase", substring = true), 10_000)
        compose.onNodeWithContentDescription("Passphrase").performTextInput("wrong horse")
        val lock = probeSaw()
        assertTrue("a parental control app can't see the lock screen:\n$lock", lock.contains("[Enter your passphrase.]"))
        assertFalse("the passphrase field reached a parental control app:\n$lock", lock.contains("[Passphrase]"))
        assertFalse("what was typed reached a parental control app:\n$lock", lock.contains("wrong horse") || lock.contains("•"))
    }

    companion object {
        private const val PROBE = "com.shahaabapps.Obscura.test/com.shahaabapps.obscura.probe.A11yProbeService"
    }
}
