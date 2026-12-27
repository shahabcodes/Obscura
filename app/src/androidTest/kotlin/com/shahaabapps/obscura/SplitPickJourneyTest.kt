package com.shahaabapps.obscura

import android.content.Context
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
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
        compose.onNodeWithContentDescription(desc).performTouchInput { longClick() }
        compose.waitForIdle()
    }

    private fun tap(desc: String) {
        compose.waitUntilAtLeastOneExists(hasContentDescription(desc), 20_000)
        compose.onNodeWithContentDescription(desc).performClick()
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
}
