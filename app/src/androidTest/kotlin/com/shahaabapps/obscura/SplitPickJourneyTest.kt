package com.shahaabapps.obscura

import org.junit.Assert.assertTrue
import android.content.Context
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.vault.IncomingFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Split view can be started from Favourites (and any album) and from search results by holding. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SplitPickJourneyTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private val entry get() = VideoLengthFixture.entry
    private val ids = mutableMapOf<String, String>()

    @Before
    fun setUp() {
        TestScreen.shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        VideoLengthFixture.wipe()
        TestScreen.wake()
        runBlocking {
            entry.session().create(VideoLengthFixture.PASSPHRASE.toCharArray())
            val vault = entry.session().openVault!!
            (0..2).forEach { i -> vault.files.put(VideoLengthFixture.jpeg().inputStream(), IncomingFile("p$i.jpg", "image/jpeg", 1_800_000_000_000L + i * 86_400_000L)) }
            VideoLengthFixture.seal(VideoLengthFixture.encodeMp4(2, "vA-src.mp4"), "vA.mp4", 1_800_000_000_000L + 5 * 86_400_000L)
            vault.database.files().observeAll().first().forEach { ids[it.name.substringBefore('.')] = it.id }
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
    }

    @After
    fun tearDown() {
        scenario?.close()
        VideoLengthFixture.wipe()
    }

    private fun hold(desc: String) {
        compose.waitUntilAtLeastOneExists(hasContentDescription(desc), 20_000)
        compose.onAllNodes(hasContentDescription(desc))[0].performTouchInput { longClick() }
        compose.waitForIdle()
    }

    private fun tap(desc: String) {
        compose.waitUntilAtLeastOneExists(hasContentDescription(desc), 20_000)
        compose.onAllNodes(hasContentDescription(desc))[0].performClick()
        compose.waitForIdle()
    }

    private fun panes(kind: String) = compose.onAllNodes(hasContentDescription("$kind, double-tap to make it big")).fetchSemanticsNodes().size

    @Test
    fun favourites_holdAPhotoTapAVideo_opensBothInSplitView() {
        runBlocking { listOf("p1", "vA").forEach { entry.session().openVault!!.database.files().setFavorite(ids.getValue(it), true) } }
        compose.onNodeWithContentDescription("Albums").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Album Favourites", substring = true), 20_000)
        compose.onNodeWithContentDescription("Album Favourites", substring = true).performClick()
        hold("JPG, p1.jpg")
        compose.waitUntilAtLeastOneExists(hasText("1 selected"), 5_000)
        tap("Video, vA.mp4")
        compose.waitUntilAtLeastOneExists(hasText("2 selected"), 5_000)
        assertFalse("a tap while picking must not open the video", compose.onAllNodes(hasText(" OF ", substring = true)).fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithText("Split").performClick()
        compose.waitUntil(15_000) { panes("Photo") == 1 && panes("Video") == 1 }
    }

    @Test
    fun searchResults_holdAndTap_opensThemInSplitView() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasSetTextAction(), 10_000)
        compose.onNode(hasSetTextAction()).performTextInput("jpg")
        hold("photo, p0.jpg")
        tap("photo, p2.jpg")
        compose.waitUntilAtLeastOneExists(hasText("2 selected"), 5_000)
        // Tapping one again takes it back out.
        tap("photo, p2.jpg")
        compose.waitUntilAtLeastOneExists(hasText("1 selected"), 5_000)
        tap("photo, p1.jpg")
        compose.onNodeWithText("Split").performClick()
        compose.waitUntil(15_000) { panes("Photo") == 2 }
        assertEquals(0, panes("Video"))
    }

    @Test
    fun searchResults_aPickFilteredOffTheScreenNoLongerCounts() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasSetTextAction(), 10_000)
        compose.onNode(hasSetTextAction()).performTextInput("jpg")
        hold("photo, p0.jpg")
        compose.waitUntilAtLeastOneExists(hasText("1 selected"), 5_000)
        compose.onNodeWithText("Videos").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("selected", substring = true)).fetchSemanticsNodes().isEmpty() }
        compose.onAllNodes(hasText("Shred")).assertCountEquals(0)
    }

    @Test
    fun searchResults_theBarSitsJustAboveTheTabsOncePickingStarts() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasSetTextAction(), 10_000)
        compose.onNode(hasSetTextAction()).performTextInput("jpg")
        hold("photo, p0.jpg")
        compose.waitUntilAtLeastOneExists(hasText("Shred"), 5_000)
        Thread.sleep(1_500) // the keyboard sliding away
        val bar = compose.onNodeWithText("Shred").fetchSemanticsNode().boundsInRoot
        val tabs = compose.onNodeWithContentDescription("Home").fetchSemanticsNode().boundsInRoot
        val gap = (tabs.top - bar.bottom) / InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        assertTrue("gap between the bar and the tabs is $gap dp", gap in 0f..60f)
    }

    @Test
    fun searchResults_canStillBeSeenWhilePickingWithThePhoneSideways() {
        scenario!!.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        try {
            compose.waitUntilAtLeastOneExists(hasContentDescription("Search"), 10_000)
            compose.onNodeWithContentDescription("Search").performClick()
            compose.waitUntilAtLeastOneExists(hasSetTextAction(), 10_000)
            compose.onNode(hasSetTextAction()).performTextInput("jpg")
            // Sideways, the keyboard leaves no room for results until it is put away.
            scenario!!.onActivity { it.window.insetsController!!.hide(android.view.WindowInsets.Type.ime()) }
            hold("photo, p2.jpg")
            compose.waitUntilAtLeastOneExists(hasText("1 selected"), 5_000)
            Thread.sleep(1_500) // the keyboard sliding away
            compose.waitForIdle()
            val bar = compose.onNodeWithText("Shred").fetchSemanticsNode().boundsInRoot
            val inView = compose.onAllNodes(hasContentDescription("photo, p", substring = true)).fetchSemanticsNodes().count { it.boundsInRoot.height > 0 && it.boundsInRoot.center.y < bar.top }
            assertTrue("a result shows above the bar", inView >= 1)
            // The search box is back once nothing is picked.
            tap("photo, p2.jpg")
            compose.waitUntilAtLeastOneExists(hasSetTextAction(), 5_000)
        } finally {
            scenario!!.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        }
    }

    private fun names() = runBlocking { entry.session().openVault!!.database.files().all().map { it.name }.toSet() }

    private fun shredSelected() {
        compose.onNodeWithText("Shred").performClick()
        compose.waitUntilAtLeastOneExists(hasText("You have 10 seconds to undo", substring = true), 5_000)
        compose.onNode(hasText("Shred") and hasAnyAncestor(isDialog())).performClick()
    }

    @Test
    fun anAlbum_offersTheGallerysActions_andAShredThereCanBeUndone() {
        runBlocking { listOf("p0", "p1").forEach { entry.session().openVault!!.database.files().setFavorite(ids.getValue(it), true) } }
        compose.onNodeWithContentDescription("Albums").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Album Favourites", substring = true), 20_000)
        compose.onNodeWithContentDescription("Album Favourites", substring = true).performClick()
        hold("JPG, p1.jpg")
        compose.waitUntilAtLeastOneExists(hasText("1 selected"), 5_000)
        listOf("Share", "Save copy", "Album", "Unfavourite", "Split", "Shred").forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithText("Select all").performClick()
        compose.waitUntilAtLeastOneExists(hasText("2 selected"), 5_000)
        shredSelected()
        compose.waitUntilAtLeastOneExists(hasText("2 files shredded"), 10_000)
        assertEquals(setOf("p2.jpg", "vA.mp4"), names())
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(10_000) { names().size == 4 }
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, p1.jpg"), 10_000)
        compose.onAllNodes(hasText("Undo")).assertCountEquals(0)
    }

    @Test
    fun searchResults_canBeFavourited_andTheSelectionDoesNotOutliveALock() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasSetTextAction(), 10_000)
        compose.onNode(hasSetTextAction()).performTextInput("jpg")
        hold("photo, p0.jpg")
        compose.onNodeWithText("Favourite").performClick()
        compose.waitUntil(5_000) { runBlocking { entry.session().openVault!!.database.files().get(ids.getValue("p0"))!!.favorite } }

        InstrumentationRegistry.getInstrumentation().runOnMainSync { entry.session().lock() }
        compose.waitUntilAtLeastOneExists(hasText("Unlock"), 20_000)
        compose.onNode(hasSetTextAction()).performTextInput(VideoLengthFixture.PASSPHRASE)
        compose.onNodeWithText("Unlock").performClick()
        // Back on Search, where the lock interrupted, with nothing picked and nothing typed.
        compose.waitUntilAtLeastOneExists(hasText("Search runs inside", substring = true), 30_000)
        compose.onAllNodes(hasText("selected", substring = true)).assertCountEquals(0)
    }
}
