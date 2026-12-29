package com.shahaabapps.obscura

import android.content.pm.ActivityInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.VaultState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Screens that must stay usable on a phone held sideways, and on a narrow one with very large text. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class NarrowAndSidewaysTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fixture = VideoLengthFixture
    private val session get() = fixture.entry.session()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        TestScreen.shell("pm grant ${instrumentation.targetContext.packageName} android.permission.POST_NOTIFICATIONS")
        fixture.wipe()
        com.shahaabapps.obscura.ui.navigation.LastPlace.forget()
        runBlocking {
            session.create(fixture.PASSPHRASE.toCharArray())
            repeat(12) {
                session.openVault!!.files.put(fixture.jpeg().inputStream(), IncomingFile("p$it.jpg", "image/jpeg", 1_700_000_000_000 + it))
            }
        }
    }

    @After
    fun tearDown() {
        scenario?.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        scenario?.close()
        TestScreen.shell("wm density reset")
        TestScreen.shell("settings put system font_scale 1.0")
        fixture.entry.similarIndexer().stop()
        fixture.wipe()
    }

    private fun narrowWithLargeText(scale: String, widthDp: Int = 320) {
        val width = Regex("""(\d+)x\d+""").find(TestScreen.shell("wm size"))!!.groupValues[1].toInt()
        TestScreen.shell("wm density ${width * 160 / widthDp}")
        TestScreen.shell("settings put system font_scale $scale")
        Thread.sleep(2_000)
    }

    private fun sideways() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario!!.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        Thread.sleep(1_500)
    }

    /** Whole and on screen, not merely composed or cut off at an edge. */
    private fun whole(node: SemanticsNode, what: String) {
        var width = 0
        var height = 0
        scenario!!.onActivity { it.windowManager.currentWindowMetrics.bounds.let { b -> width = b.width(); height = b.height() } }
        val at = node.positionOnScreen
        val shown = node.boundsInWindow
        assertTrue("$what is cut off: ${node.size} but $shown shows", shown.height >= node.size.height - 1 && shown.width >= node.size.width - 1)
        assertTrue("$what is off the screen at $at", at.x >= 0 && at.y >= 0 && at.x + node.size.width <= width && at.y + node.size.height <= height)
    }

    @Test
    fun thePinPadFitsSidewaysAndUnlocks() {
        runBlocking { session.setPin("246810".toCharArray()) }
        instrumentation.runOnMainSync { session.lock() }
        sideways()
        compose.waitUntilAtLeastOneExists(hasText("Enter your 6-digit PIN"), 10_000)
        for (key in listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "Use passphrase", "Forgot? Use recovery key")) {
            compose.onNodeWithText(key).assertIsDisplayed()
            whole(compose.onNodeWithText(key).fetchSemanticsNode(), key)
        }
        whole(compose.onNodeWithContentDescription("Delete digit").fetchSemanticsNode(), "Delete")
        for (digit in "246810") compose.onNodeWithText(digit.toString()).performClick()
        compose.waitUntil(15_000) { session.state.value is VaultState.Unlocked }
    }

    @Test
    fun theGalleryShowsPhotosAtDoubleTextOnANarrowScreen() {
        narrowWithLargeText("2.0")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("Photos"), 20_000)
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Gallery"), 10_000)
        compose.waitUntilAtLeastOneExists(hasContentDescription("p11.jpg", substring = true), 10_000)
        val tiles = compose.onAllNodes(hasContentDescription(".jpg", substring = true)).fetchSemanticsNodes()
        assertTrue("whole photos in view", tiles.count { it.boundsInWindow.height >= it.size.height - 1 && it.size.height > 0 } >= 3)
        for (name in listOf("Gallery", "Reel mode", "Duplicates")) {
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(layouts)
            assertEquals("$name on one line", 1, layouts.single().lineCount)
        }
        compose.onNodeWithContentDescription("Sort, ", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Select").assertIsDisplayed()
    }

    @Test
    fun theFirstSearchResultShowsAboveTheTabsSideways() {
        sideways()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Search"), 20_000)
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasSetTextAction(), 10_000)
        compose.onNode(hasSetTextAction()).performTextInput("p1.jpg")
        scenario!!.onActivity { it.window.insetsController!!.hide(android.view.WindowInsets.Type.ime()) }
        compose.waitUntilAtLeastOneExists(hasContentDescription("photo, p1.jpg"), 10_000)
        Thread.sleep(2_500) // the keyboard sliding away
        compose.waitForIdle()
        val tabs = compose.onNode(hasContentDescription("Search") and isSelectable()).fetchSemanticsNode().boundsInRoot
        val first = compose.onAllNodes(hasContentDescription("photo, p", substring = true)).fetchSemanticsNodes().minBy { it.boundsInRoot.top }.boundsInRoot
        assertTrue("the first result ends at ${first.bottom}, the tabs start at ${tabs.top}", first.bottom <= tabs.top && first.height > 0)
        // The options scrolled in with the results still work.
        compose.onNodeWithText("Videos").performClick()
        compose.waitUntilDoesNotExist(hasContentDescription("photo, p1.jpg"), 10_000)
    }

    /** Words that don't fit give way to icons: Shred was simply missing from the bar before. */
    private fun everyActionShowsWhileSelecting(widthDp: Int, scale: String) {
        narrowWithLargeText(scale, widthDp)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("Photos"), 20_000)
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("p11.jpg", substring = true), 10_000)
        compose.onNode(hasContentDescription("p11.jpg", substring = true)).performTouchInput { longClick() }
        val shred = hasText("Shred") or hasContentDescription("Shred")
        compose.waitUntilAtLeastOneExists(shred, 10_000)
        for (action in listOf("Share", "Save copy", "Album", "Favourite", "Split", "Shred")) {
            val node = compose.onNode((hasText(action) or hasContentDescription(action)) and androidx.compose.ui.test.hasClickAction())
            node.assertIsDisplayed()
            whole(node.fetchSemanticsNode(), action)
            assertTrue("$action is wide enough to tap", node.fetchSemanticsNode().size.width > 0)
        }
        val tiles = compose.onAllNodes(hasContentDescription(".jpg", substring = true)).fetchSemanticsNodes()
        assertTrue("photos stay in view to pick from", tiles.count { it.boundsInWindow.height >= it.size.height - 1 && it.size.height > 0 } >= 3)
        compose.onNode(shred and androidx.compose.ui.test.hasClickAction()).performClick()
        compose.waitUntilAtLeastOneExists(hasText("Shred 1", substring = true), 10_000)
    }

    @Test
    fun everyActionShowsOnANarrowScreen() = everyActionShowsWhileSelecting(320, "1.0")

    @Test
    fun everyActionShowsWithLargerText() = everyActionShowsWhileSelecting(360, "1.3")

    @Test
    fun everyActionShowsWithDoubleTextOnANarrowScreen() = everyActionShowsWhileSelecting(320, "2.0")

    @Test
    fun thePinScreenLinksStayOnOneLineEachWithLargeText() {
        runBlocking { session.setPin("246810".toCharArray()) }
        instrumentation.runOnMainSync { session.lock() }
        narrowWithLargeText("1.3", 360)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("Use passphrase"), 20_000)
        for (link in listOf("Use passphrase", "Forgot? Use recovery key")) {
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(link, useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(layouts)
            assertEquals("$link on one line", 1, layouts.single().lineCount)
        }
        compose.onNodeWithText("Use passphrase").performScrollTo().performClick()
        compose.waitUntilDoesNotExist(hasText("Enter your 6-digit PIN"), 10_000)
    }

    @Test
    fun aPinCanBeChosenInSettingsSideways() {
        sideways()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Settings"), 20_000)
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Set a PIN"), 10_000)
        compose.onNodeWithText("Set a PIN").performClickAnyway()
        compose.waitUntilAtLeastOneExists(hasText("Choose a new 6-digit PIN"), 10_000)
        Thread.sleep(1_000)
        for (key in listOf("1", "7", "8", "9", "0")) whole(compose.onNodeWithText(key).fetchSemanticsNode(), key)
        whole(compose.onNodeWithContentDescription("Delete digit").fetchSemanticsNode(), "Delete")
        for (digit in "789012") compose.onNodeWithText(digit.toString()).performClick()
        compose.waitUntilAtLeastOneExists(hasText("Repeat the new PIN"), 5_000)
        for (digit in "789012") compose.onNodeWithText(digit.toString()).performClick()
        compose.waitUntil(15_000) { session.hasPin() }
    }

    @Test
    fun noMatchesShowsAboveTheTabsSideways() {
        sideways()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Search"), 20_000)
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasSetTextAction(), 10_000)
        compose.onNodeWithText("Docs").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("zzqqxx")
        scenario!!.onActivity { it.window.insetsController!!.hide(android.view.WindowInsets.Type.ime()) }
        compose.waitUntilAtLeastOneExists(hasText("No matches."), 10_000)
        Thread.sleep(2_500) // the keyboard sliding away
        val tabs = compose.onNode(hasContentDescription("Search") and isSelectable()).fetchSemanticsNode().boundsInRoot
        val text = compose.onNodeWithText("Nothing sealed matches", substring = true).fetchSemanticsNode().boundsInRoot
        assertTrue("the message ends at ${text.bottom}, the tabs start at ${tabs.top}", text.height > 0 && text.bottom <= tabs.top)
    }

    /** With double text on a narrow phone, and sideways, the loading message is above the tabs. */
    @Test
    fun searchSaysItIsLookingAboveTheTabsWithDoubleText() {
        narrowWithLargeText("2.0")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        loadingShowsAboveTheTabs()
    }

    @Test
    fun searchSaysItIsLookingAboveTheTabsSideways() {
        sideways()
        loadingShowsAboveTheTabs()
    }

    private fun loadingShowsAboveTheTabs() {
        // More to read than can be done before the message is measured.
        runBlocking { repeat(150) { session.openVault!!.files.put(fixture.jpeg().inputStream(), IncomingFile("q$it.jpg", "image/jpeg", 1_700_000_100_000 + it)) } }
        compose.waitUntilAtLeastOneExists(hasContentDescription("Search"), 20_000)
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasSetTextAction(), 10_000)
        compose.onNode(hasSetTextAction()).performTextInput("a dog on the beach")
        scenario!!.onActivity { it.window.insetsController!!.hide(android.view.WindowInsets.Type.ime()) }
        val message = hasText("Reading your photos…")
        compose.waitUntilAtLeastOneExists(message, 20_000)
        val tabs = compose.onNode(hasContentDescription("Search") and isSelectable()).fetchSemanticsNode().boundsInRoot
        compose.waitUntil(5_000) { compose.onAllNodes(message).fetchSemanticsNodes().any { it.boundsInRoot.height > 0 && it.boundsInRoot.bottom <= tabs.top } }
    }

    /** The best of a month can be reached and picked from however large the text. */
    @Test
    fun theBestOfAMonthFitsWithDoubleTextAndSideways() {
        narrowWithLargeText("2.0")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("Best of"), 20_000)
        compose.onNodeWithText("Best of").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) // the tabs float over it
        val waiting = hasText("Reading your photos and videos", substring = true)
        compose.waitUntil(20_000) { compose.onAllNodes(waiting).fetchSemanticsNodes().any { it.boundsInRoot.height > 0 } }
        val first = hasContentDescription("Number 1,", substring = true)
        compose.waitUntil(60_000) {
            // Below the choices, however far down those reach.
            runCatching { compose.onNode(androidx.compose.ui.test.hasScrollToKeyAction()).performScrollToNode(first) }.isSuccess
        }
        compose.onNode(androidx.compose.ui.test.hasScrollToKeyAction()).performScrollToIndex(0)
        whole(compose.onNodeWithText("Best of").fetchSemanticsNode(), "the title")
        whole(compose.onNodeWithText("All").fetchSemanticsNode(), "the kinds")
        scenario!!.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        Thread.sleep(2_000)
        compose.waitUntilAtLeastOneExists(hasText("Whole year"), 10_000)
        compose.onNode(androidx.compose.ui.test.hasScrollToKeyAction()).performScrollToNode(first)
        compose.onNode(first).assertExists()
    }

    /** The lock button cuts off a shared file at once, though the vault still has shredding to finish. */
    @Test
    fun theLockButtonEndsSharesBeforeTheVaultCloses() {
        val vault = session.openVault!!
        val files = runBlocking { vault.database.files().all() }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasContentDescription("Settings"), 20_000)
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Lock now"), 10_000)
        val resolver = instrumentation.targetContext.contentResolver
        val link = fixture.entry.shareGrants().grant(listOf(files[0])).single()
        val open = resolver.openInputStream(link)!!
        assertTrue(open.read() >= 0)
        val release = java.util.concurrent.CountDownLatch(1)
        val started = java.util.concurrent.CountDownLatch(1)
        val shred = Thread {
            runBlocking { fixture.entry.shredUndo().shred(files.drop(1)) { started.countDown(); release.await() } }
        }.apply { start() }
        assertTrue(started.await(10, java.util.concurrent.TimeUnit.SECONDS))
        try {
            compose.onNodeWithText("Lock now").performClickAnyway()
            compose.waitUntil(5_000) { session.covered.value }
            assertTrue("still shredding, so still open", session.openVault === vault)
            assertTrue("a new read is refused", runCatching { resolver.openInputStream(link)!!.use { it.read() } }.isFailure)
        } finally {
            release.countDown()
        }
        shred.join()
        compose.waitUntil(10_000) { session.state.value is VaultState.Locked }
        open.close()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performClickAnyway() {
        fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action!!.let { act ->
            instrumentation.runOnMainSync { act() }
        }
    }
}
