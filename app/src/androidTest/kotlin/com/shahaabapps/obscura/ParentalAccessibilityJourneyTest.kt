package com.shahaabapps.obscura

import android.app.Activity
import android.app.Application
import android.app.UiAutomation
import android.content.Context
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.ui.navigation.LastPlace
import com.shahaabapps.obscura.vault.Album
import com.shahaabapps.obscura.vault.UnlockResult
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections

/**
 * Journeys with an ordinary accessibility service running (probe/A11yProbeService, standing in
 * for a parental control app), with the app interrupted on the way: fast navigation, back
 * mid-transition, rotation, locking from deep screens, the panic overlay, the PIN pad through
 * wrong PINs and a lockout, the recovery screen, and a decoy vault.
 *
 * Two independent checks:
 *  - what the probe actually logged (tag A11yProbe), and
 *  - every frame drawn: if any compose root whose window is open to ordinary services
 *    (isAccessibilityDataSensitive == false) holds a file or album name in its semantics at the
 *    moment it is drawn, that frame was readable by a parental control app. This catches
 *    one-frame windows that the probe would only hit by luck.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ParentalAccessibilityJourneyTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private val entry get() = VideoLengthFixture.entry
    private var services = ""
    private var enabled = ""
    private val automation: UiAutomation by lazy {
        instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    }

    /** Words that must never reach an ordinary accessibility service. */
    private val secrets = listOf("beach", "quick.mp4", "feature.mp4", "Zanzibar", "late.jpg")

    private val frameLeaks: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private var frames = 0
    @Volatile private var step = "start"
    private val app get() = context.applicationContext as Application
    private val watcher = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            val decor = activity.window.decorView
            decor.viewTreeObserver.addOnDrawListener { checkFrame(decor) }
        }
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    private fun composeRoots(view: View, out: MutableList<View>) {
        if (view is RootForTest) out += view
        if (view is ViewGroup) for (i in 0 until view.childCount) composeRoots(view.getChildAt(i), out)
    }

    @Volatile private var watchFrames = true

    private fun checkFrame(decor: View) {
        if (!watchFrames) return
        frames++
        val roots = mutableListOf<View>()
        composeRoots(decor, roots)
        for (root in roots) {
            if (root.isAccessibilityDataSensitive) continue
            val owner = (root as RootForTest).semanticsOwner
            val nodes = runCatching { owner.getAllSemanticsNodes(mergingEnabled = false) }.getOrNull() ?: continue
            for (node in nodes) {
                val config = node.config
                val texts = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                    config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                    listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text)
                texts.firstOrNull { text -> secrets.any { text.contains(it) } }?.let {
                    frameLeaks += "frame $frames (activity ${System.identityHashCode(decor.context)}, decor sensitive=${decor.isAccessibilityDataSensitive}): open window showed [$it]  after step '$step'"
                }
            }
        }
    }

    @Before
    fun setUp() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        automation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        LastPlace.forget()
        VideoLengthFixture.wipe()
        runBlocking {
            VideoLengthFixture.create()
            val vault = entry.session().openVault!!
            vault.database.albums().insert(Album("album-z", "Zanzibar", 0xFF5EF0C2, 1_700_000_000_000))
            val photo = vault.database.files().all().first { it.name == "beach.jpg" }
            vault.database.files().setAlbum(photo.id, "album-z")
        }
        services = shell("settings get secure enabled_accessibility_services").trim()
        enabled = shell("settings get secure accessibility_enabled").trim()
        shell("settings put secure enabled_accessibility_services $PROBE")
        shell("settings put secure accessibility_enabled 1")
        Thread.sleep(2_000)
        shell("logcat -c")
        app.registerActivityLifecycleCallbacks(watcher)
    }

    @After
    fun tearDown() {
        app.unregisterActivityLifecycleCallbacks(watcher)
        automation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        if (services.isEmpty() || services == "null") {
            shell("settings delete secure enabled_accessibility_services")
        } else {
            shell("settings put secure enabled_accessibility_services $services")
        }
        if (enabled.isNotEmpty() && enabled != "null") shell("settings put secure accessibility_enabled $enabled")
        scenario?.close()
        instrumentation.runOnMainSync { entry.panicLock().acknowledge() }
        VideoLengthFixture.wipe()
    }

    private fun shell(command: String): String =
        automation.executeShellCommand(command).use { fd ->
            java.io.FileInputStream(fd.fileDescriptor).use { String(it.readBytes()) }
        }

    /** Everything the probe logged since the last call, after giving it time to look. */
    private fun probeSaw(): String {
        Thread.sleep(2_500)
        val log = shell("logcat -d -s A11yProbe:I A11yToolProbe:I")
        shell("logcat -c")
        return log
    }

    private fun assertNoSecrets(where: String, log: String) {
        secrets.forEach { assertFalse("$it reached the probe ($where):\n$log", log.contains(it)) }
    }

    private fun assertNoFrameLeaks() {
        assertTrue("frames drawn open while showing vault names:\n${frameLeaks.take(20).joinToString("\n")}", frameLeaks.isEmpty())
    }

    private fun launchHome() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
    }

    private fun back() = instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)

    private fun rotate(quarter: Int) {
        step = "rotate to $quarter"
        automation.setRotation(quarter)
        Thread.sleep(1_500)
        compose.waitForIdle()
    }

    private fun lockAndShowLockScreen() {
        instrumentation.runOnMainSync { entry.session().lock() }
        compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase", substring = true), 15_000)
    }

    /** Rotating on Home and then opening the gallery: the gallery must still be closed. */
    @Test
    fun afterARotationOnHomeTheGalleryIsStillClosed() {
        launchHome()
        rotate(UiAutomation.ROTATION_FREEZE_90)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 10_000)
        rotate(UiAutomation.ROTATION_FREEZE_0)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 10_000)
        probeSaw()
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
        assertNoSecrets("gallery after rotations on Home", probeSaw())
        assertNoFrameLeaks()
    }

    /**
     * Unlocking with the keyboard's Enter key must put the keyboard away, as it did in 0.16.3.
     * The passphrase field now lives in a nested ComposeView (SensitiveRegion); when the lock
     * screen goes, the keyboard used to be left open over Home.
     */
    @Test
    fun theKeyboardGoesAwayAfterUnlockingWithIt() {
        instrumentation.runOnMainSync { entry.session().lock() }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase", substring = true), 30_000)
        compose.onNodeWithContentDescription("Passphrase").performClick()
        Thread.sleep(1_500)
        assertTrue("the keyboard never came up for the field", imeShowing())
        shell("input text " + VideoLengthFixture.PASSPHRASE.replace(" ", "%s"))
        shell("input keyevent KEYCODE_ENTER")
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
        Thread.sleep(2_000)
        assertFalse("the keyboard is still open over Home after unlocking", imeShowing())
    }

    private fun imeShowing(): Boolean = shell("dumpsys window").contains("mImeShowing=true")

    /**
     * A parental control app that is watching when Obscura opens straight onto Home (the vault
     * already unlocked) must see Home's totals once they load, not the empty first frame.
     */
    @Test
    fun homeOnAColdStartReachesAParentalAppButNotItsTotals() {
        // Without the frame watcher, so that it cannot be what is in the way.
        watchFrames = false
        launchHome()
        compose.waitUntilAtLeastOneExists(hasText("3 files sealed", substring = true), 15_000)
        val log = probeSaw()
        // A file arriving while Home is on screen (a background import finishing, say).
        runBlocking {
            entry.session().openVault!!.files
                .put(VideoLengthFixture.jpeg().inputStream(), com.shahaabapps.obscura.vault.IncomingFile("late.jpg", "image/jpeg", 1_700_000_300_000))
        }
        compose.waitUntilAtLeastOneExists(hasText("4 files sealed", substring = true), 15_000)
        val later = probeSaw()
        // Home itself reaches it, so it can tell Obscura is open; the totals, which would tell
        // the real vault from the decoy, do not.
        assertTrue("the probe never saw Home on a cold start: $log", log.contains("[SEALED ON THIS PHONE]"))
        assertFalse("Home's totals reached a parental app: $log $later", (log + later).contains("files sealed"))
        assertNoFrameLeaks()
    }

    /** The same after the usual way in: the lock screen, then Home, then a file arriving. */
    @Test
    fun homeAfterUnlockingReachesAParentalAppButNotItsTotals() {
        watchFrames = false
        // The assistive-tool probe too, as a control: what does a tool get that the parental app does not?
        shell("settings put secure enabled_accessibility_services $PROBE:$TOOL_PROBE")
        Thread.sleep(2_000)
        instrumentation.runOnMainSync { entry.session().lock() }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase", substring = true), 30_000)
        unlockWithPassphrase()
        compose.waitUntilAtLeastOneExists(hasText("3 files sealed", substring = true), 15_000)
        val log = probeSaw()
        runBlocking {
            entry.session().openVault!!.files
                .put(VideoLengthFixture.jpeg().inputStream(), com.shahaabapps.obscura.vault.IncomingFile("late.jpg", "image/jpeg", 1_700_000_300_000))
        }
        compose.waitUntilAtLeastOneExists(hasText("4 files sealed", substring = true), 15_000)
        val later = probeSaw()
        fun parental(text: String) = text.lines().filter { it.contains(" A11yProbe:") }.joinToString(" | ")
        assertTrue("the probe never saw Home after unlocking: $log", parental(log).contains("[SEALED ON THIS PHONE]"))
        assertFalse("Home's totals reached a parental app: $log $later", (parental(log) + parental(later)).contains("files sealed"))
        // An assistive tool still reads them.
        assertTrue("TalkBack-style tools lost Home's totals: $log", log.lines().any { it.contains("A11yToolProbe") && it.contains("files sealed") })
    }

    @Test
    fun fastNavigationAndBackMidTransitionNeverOpensAScreenWithNames() {
        launchHome()
        repeat(8) {
            compose.onNodeWithText("Photos").performClick()
            // Back while the slide into the gallery is still running: as soon as the gallery
            // has been composed, plus a varying delay.
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("Gallery")).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep((it * 40L) % 300)
            back()
            compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 10_000)
        }
        // Into the viewer and straight back out, twice.
        repeat(2) {
            compose.onNodeWithText("Photos").performClick()
            compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
            compose.onNodeWithContentDescription("JPG, beach.jpg").performClick()
            Thread.sleep(150)
            back()
            Thread.sleep(100)
            back()
            compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 10_000)
        }
        // Edge-swipe back gesture (predictive back) out of the gallery.
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
        shell("input swipe 2 1500 700 1500 400")
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 10_000)
        // Let the back animation settle before using the bottom bar.
        Thread.sleep(1_000)
        // Albums and search tabs, and into the album.
        compose.onNodeWithContentDescription("Albums").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Album Zanzibar", substring = true), 20_000)
        compose.onNodeWithContentDescription("Album Zanzibar", substring = true).performClick()
        Thread.sleep(200)
        back()
        Thread.sleep(50)
        compose.onNodeWithContentDescription("Home").performClick()
        compose.onNodeWithContentDescription("Search").performClick()
        Thread.sleep(80)
        compose.onNodeWithContentDescription("Home").performClick()
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 10_000)
        val log = probeSaw()
        assertNoSecrets("fast navigation", log)
        assertTrue("Home not readable again at the end:\n$log", log.contains("[SEALED ON THIS PHONE]"))
        assertNoFrameLeaks()
    }

    @Test
    fun rotatingOnHomeGalleryViewerAndAlbumNeverOpensNames() {
        launchHome()
        rotate(UiAutomation.ROTATION_FREEZE_90)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 10_000)
        val home = probeSaw()
        assertTrue("Home not readable after rotation:\n$home", home.contains("[SEALED ON THIS PHONE]"))
        rotate(UiAutomation.ROTATION_FREEZE_0)

        step = "open gallery after rotations on home"
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
        rotate(UiAutomation.ROTATION_FREEZE_90)
        rotate(UiAutomation.ROTATION_FREEZE_0)
        step = "open viewer"
        compose.onNodeWithContentDescription("JPG, beach.jpg").performClick()
        Thread.sleep(1_000)
        rotate(UiAutomation.ROTATION_FREEZE_90)
        rotate(UiAutomation.ROTATION_FREEZE_0)
        // Recreate outright too (same path as a theme, font or locale change).
        step = "recreate"
        scenario!!.recreate()
        compose.waitForIdle()
        step = "back twice"
        back(); back()
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 10_000)
        compose.onNodeWithContentDescription("Albums").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Album Zanzibar", substring = true), 10_000)
        compose.onNodeWithContentDescription("Album Zanzibar", substring = true).performClick()
        Thread.sleep(800)
        rotate(UiAutomation.ROTATION_FREEZE_90)
        rotate(UiAutomation.ROTATION_FREEZE_0)
        val log = probeSaw()
        assertNoFrameLeaks()
        assertNoSecrets("rotation", log)
    }

    @Test
    fun lockingFromViewerGalleryAndAlbumThenUnlockingBackToLastPlace() {
        launchHome()
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
        compose.onNodeWithContentDescription("JPG, beach.jpg").performClick()
        Thread.sleep(1_200)
        probeSaw()
        lockAndShowLockScreen()
        val lock = probeSaw()
        assertTrue("lock screen not readable after a lock from the viewer:\n$lock", lock.contains("[Enter your passphrase.]"))
        assertNoSecrets("lock from viewer", lock)

        // Rotate on the lock screen, with something typed.
        compose.onNodeWithContentDescription("Passphrase").performTextInput("half typed")
        rotate(UiAutomation.ROTATION_FREEZE_90)
        compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase", substring = true), 10_000)
        rotate(UiAutomation.ROTATION_FREEZE_0)
        val rotated = probeSaw()
        assertTrue("lock screen not readable after rotation:\n$rotated", rotated.contains("[Enter your passphrase.]"))
        assertFalse("typed text reached the probe:\n$rotated", rotated.contains("half typed") || rotated.contains("•"))

        // Unlock: back to the viewer (LastPlace).
        compose.onNodeWithContentDescription("Passphrase").performTextClearance()
        compose.onNodeWithContentDescription("Passphrase").performTextInput(VideoLengthFixture.PASSPHRASE)
        compose.onNodeWithContentDescription("Passphrase").performImeAction()
        compose.waitUntil(20_000) { entry.session().openVault != null }
        Thread.sleep(3_000)
        val back = probeSaw()
        assertNoSecrets("unlock back into the viewer", back)

        // Lock from the album, then from the gallery.
        compose.waitForIdle()
        lockAndShowLockScreen()
        unlockWithPassphrase()
        Thread.sleep(2_000)
        // Unlocking puts back the place the lock came from (the viewer or, as of 0.16.3, the
        // gallery under it), with Home underneath: Back until Home.
        repeat(3) {
            if (compose.onAllNodes(hasText("SEALED ON THIS PHONE", substring = true)).fetchSemanticsNodes().isEmpty()) {
                scenario!!.onActivity { a -> a.onBackPressedDispatcher.onBackPressed() }
                Thread.sleep(1_000)
            }
        }
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 10_000)
        compose.onNodeWithContentDescription("Albums").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Album Zanzibar", substring = true), 10_000)
        compose.onNodeWithContentDescription("Album Zanzibar", substring = true).performClick()
        Thread.sleep(800)
        lockAndShowLockScreen()
        unlockWithPassphrase()
        Thread.sleep(3_000)
        lockAndShowLockScreen()
        val end = probeSaw()
        assertNoSecrets("album lock and unlock", end)
        assertNoFrameLeaks()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.printToStringCompat(): String =
        runCatching { fetchSemanticsNodes().indices.joinToString("\n") { get(it).printToString(3) } }.getOrElse { it.toString() }

    private fun unlockWithPassphrase() {
        compose.onNodeWithContentDescription("Passphrase").performTextInput(VideoLengthFixture.PASSPHRASE)
        compose.onNodeWithContentDescription("Passphrase").performImeAction()
        compose.waitUntil(20_000) { entry.session().openVault != null }
    }

    @Test
    fun panicOverlayOverTheGalleryShowsNoNames() {
        launchHome()
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
        probeSaw()
        instrumentation.runOnMainSync { entry.panicLock().trigger() }
        compose.waitUntilAtLeastOneExists(hasText("Locked instantly.", substring = true), 15_000)
        val log = probeSaw()
        assertNoSecrets("panic", log)
        assertNoFrameLeaks()
        assertTrue("vault still open after panic", entry.session().openVault == null)
    }

    @Test
    fun pinPadThroughWrongPinsAndLockoutShowsNoDigits() {
        runBlocking { entry.session().setPin("135790".toCharArray()) }
        instrumentation.runOnMainSync { entry.session().lock() }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("Enter your 6-digit PIN", substring = true), 30_000)
        probeSaw()

        fun type(pin: String) = pin.forEach { compose.onNodeWithText(it.toString()).performClick() }

        // A wrong PIN, then the right one: TalkBack-style use of the pad still works.
        type("246802")
        compose.waitForIdle(); Thread.sleep(1_500)
        type("135790")
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
        val unlock = probeSaw()

        lockAndShowPin()
        rotate(UiAutomation.ROTATION_FREEZE_90)
        rotate(UiAutomation.ROTATION_FREEZE_0)
        // Wrong until the vault freezes.
        var lockedOut = false
        for (i in 0 until 7) {
            if (compose.onAllNodesCompat(hasText("VAULT FROZEN"))) { lockedOut = true; break }
            type("${i}${i}${i}${i}${i}${i}".replace('1', '2'))
            compose.waitForIdle(); Thread.sleep(1_500)
        }
        if (!lockedOut) lockedOut = compose.onAllNodesCompat(hasText("VAULT FROZEN"))
        val wrong = probeSaw()
        val all = unlock + wrong
        val digitNode = Regex("""\[[0-9]\]""")
        assertFalse("a PIN key reached the probe:\n$all", digitNode.containsMatchIn(all))
        assertNoSecrets("pin", all)
        assertTrue("the vault never froze", lockedOut)
        assertTrue("the lockout screen not readable:\n$wrong", wrong.contains("VAULT FROZEN"))
        // What the probe can learn while the PIN is typed, recorded for the report.
        android.util.Log.i("A11yJourney", "pin dots seen: " + Regex("""\[\d of 6 digits entered\]""").findAll(all).count())
        assertNoFrameLeaks()
    }

    private fun lockAndShowPin() {
        instrumentation.runOnMainSync { entry.session().lock() }
        compose.waitUntilAtLeastOneExists(hasText("Enter your 6-digit PIN", substring = true), 15_000)
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesCompat(matcher: androidx.compose.ui.test.SemanticsMatcher): Boolean =
        onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun recoveryScreenTypingRotationAndImeDone() {
        instrumentation.runOnMainSync { entry.session().lock() }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase", substring = true), 30_000)
        compose.onNodeWithText("Forgot? Use recovery key").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Use your recovery key.", substring = true), 10_000)
        compose.onNodeWithContentDescription("Recovery key").performClick()
        compose.onNodeWithContentDescription("Recovery key").performTextInput("ABCD-EFGH-WXYZ")
        rotate(UiAutomation.ROTATION_FREEZE_90)
        compose.waitUntilAtLeastOneExists(hasText("Use your recovery key.", substring = true), 10_000)
        compose.onNodeWithContentDescription("Recovery key").performTextInput("-QQQQ")
        compose.onNodeWithContentDescription("Recovery key").performImeAction()
        Thread.sleep(3_000)
        rotate(UiAutomation.ROTATION_FREEZE_0)
        val log = probeSaw()
        assertTrue("recovery screen not readable:\n$log", log.contains("[Use your recovery key.]"))
        assertFalse("recovery key text reached the probe:\n$log", log.contains("ABCD") || log.contains("QQQQ") || log.contains("[Recovery key]"))
        assertTrue("vault opened on a bad key", entry.session().openVault == null)
        assertNoFrameLeaks()
    }

    @Test
    fun passphraseFieldFocusRotationWhileTypingAndKeyboardDone() {
        instrumentation.runOnMainSync { entry.session().lock() }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase", substring = true), 30_000)
        val field = compose.onNodeWithContentDescription("Passphrase")
        field.performClick()
        Thread.sleep(1_000)
        // Real IME typing through the shell (goes to whatever is focused).
        shell("input text secretword")
        Thread.sleep(500)
        rotate(UiAutomation.ROTATION_FREEZE_90)
        compose.onNodeWithContentDescription("Passphrase").performClick()
        shell("input text more")
        rotate(UiAutomation.ROTATION_FREEZE_0)
        compose.onNodeWithContentDescription("Show Passphrase").performClick()
        shell("input text shown")
        shell("input keyevent KEYCODE_ENTER")
        Thread.sleep(3_000)
        val log = probeSaw()
        assertFalse("typed passphrase reached the probe:\n$log", log.contains("secret") || log.contains("more") || log.contains("shown"))
        assertTrue("vault opened on a wrong passphrase", entry.session().openVault == null)
        // And the right one through the IME Done action unlocks.
        compose.onNodeWithContentDescription("Passphrase").performTextClearance()
        compose.onNodeWithContentDescription("Passphrase").performTextInput(VideoLengthFixture.PASSPHRASE)
        compose.onNodeWithContentDescription("Passphrase").performImeAction()
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
        assertNoFrameLeaks()
    }

    @Test
    fun decoyHomeSaysNothingAboutWhichVaultItIs() {
        launchHome()
        compose.waitUntilAtLeastOneExists(hasText("3 files sealed", substring = true), 15_000)
        val realHome = probeSaw().lines().filter { it.contains("screen ") }.lastOrNull().orEmpty()
        scenario?.close()
        runBlocking {
            entry.session().removeDecoy()
            assertEquals(UnlockResult.Success, entry.session().createDecoy("harbour lantern thicket pebble".toCharArray(), null))
        }
        instrumentation.runOnMainSync { entry.session().lock() }
        runBlocking { assertEquals(UnlockResult.Success, entry.session().unlockWithPassphrase("harbour lantern thicket pebble".toCharArray())) }
        assertTrue(entry.session().openVault!!.isDecoy)
        launchHome()
        val decoyHome = probeSaw().lines().filter { it.contains("screen ") }.lastOrNull().orEmpty()
        android.util.Log.i("A11yJourney", "real home: ${realHome.substringAfter("screen ")}")
        android.util.Log.i("A11yJourney", "decoy home: ${decoyHome.substringAfter("screen ")}")
        assertFalse("decoy home names the decoy:\n$decoyHome", decoyHome.contains("decoy", ignoreCase = true))
        instrumentation.runOnMainSync { entry.session().lock() }
        runBlocking {
            entry.session().unlockWithPassphrase(VideoLengthFixture.PASSPHRASE.toCharArray())
            entry.session().removeDecoy()
        }
        assertNoFrameLeaks()
    }

    companion object {
        private const val PROBE = "com.shahaabapps.Obscura.test/com.shahaabapps.obscura.probe.A11yProbeService"
        private const val TOOL_PROBE = "com.shahaabapps.Obscura.test/com.shahaabapps.obscura.probe.A11yToolProbeService"
    }
}
