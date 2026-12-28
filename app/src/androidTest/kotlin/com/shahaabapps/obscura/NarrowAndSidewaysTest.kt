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
import androidx.compose.ui.test.performClick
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

    private fun narrowWithLargeText(scale: String) {
        val width = Regex("""(\d+)x\d+""").find(TestScreen.shell("wm size"))!!.groupValues[1].toInt()
        TestScreen.shell("wm density ${width * 160 / 320}")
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
        val screen = instrumentation.targetContext.resources.displayMetrics
        val at = node.positionOnScreen
        val shown = node.boundsInWindow
        assertTrue("$what is cut off: ${node.size} but $shown shows", shown.height >= node.size.height - 1 && shown.width >= node.size.width - 1)
        assertTrue("$what is off the screen at $at", at.x >= 0 && at.y >= 0 && at.y + node.size.height <= minOf(screen.widthPixels, screen.heightPixels) + 200)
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
