package com.shahaabapps.obscura

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shahaabapps.obscura.vault.Album
import com.shahaabapps.obscura.vault.IncomingFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.text.DateFormat
import java.util.Date

/**
 * Swiping in the viewer follows the list a photo was opened from: the whole gallery from
 * Photos, the matches from Find similar, the album from an album.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SwipeWithinListTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private val entry get() = VideoLengthFixture.entry

    // Newest first in the gallery and in an album: p5, p4, p3, p2, p1, p0. A day apart, so each
    // shows its own date in the viewer.
    private val day = 86_400_000L
    private val base = 1_800_000_000_000L
    private fun takenAt(i: Int) = base + i * day
    private fun date(i: Int) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(takenAt(i)))

    @Before
    fun setUp() {
        TestScreen.shell("pm grant ${androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.packageName} android.permission.POST_NOTIFICATIONS")
        VideoLengthFixture.wipe()
        runBlocking {
            VideoLengthFixture.create()
            val vault = entry.session().openVault!!
            val ids = (0..5).map { i ->
                vault.files.put(VideoLengthFixture.jpeg().inputStream(), IncomingFile("p$i.jpg", "image/jpeg", takenAt(i))).id
            }
            val album = Album("trip-album", "Trip", 0xFF5EF0C2, System.currentTimeMillis())
            vault.database.albums().insert(album)
            listOf(1, 3, 5).forEach { vault.database.files().setAlbum(ids[it], album.id) }
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
    }

    @After
    fun tearDown() {
        scenario?.close()
        VideoLengthFixture.wipe()
    }

    private fun showing(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun swipeTo(next: Boolean, expect: String, timeout: Long = 8_000) {
        compose.onRoot().performTouchInput { if (next) swipeLeft() else swipeRight() }
        compose.waitUntil(timeout) { showing(expect) }
    }

    private fun open(name: String) {
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, $name"), 20_000)
        compose.onNodeWithContentDescription("JPG, $name").performClick()
    }

    @Test
    fun fromPhotosItSwipesThroughTheWholeGallery() {
        compose.onNodeWithText("Photos").performClick()
        open("p3.jpg")
        compose.waitUntilAtLeastOneExists(hasText(date(3)), 10_000)
        swipeTo(next = true, expect = date(2))
        swipeTo(next = false, expect = date(3))
        swipeTo(next = false, expect = date(4))
    }

    @Test
    fun fromAnAlbumItSwipesThroughThatAlbumOnly() {
        compose.onNodeWithContentDescription("Albums").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Album Trip", substring = true), 20_000)
        compose.onNodeWithContentDescription("Album Trip", substring = true).performClick()
        open("p3.jpg")
        compose.waitUntilAtLeastOneExists(hasText(date(3)), 10_000)
        // Next in the album is p1; p2 is in the gallery between them but not in the album.
        swipeTo(next = true, expect = date(1))
        assertTrue("swiped out of the album", !showing(date(2)))
        // p1 is the album's last: no further.
        compose.onRoot().performTouchInput { swipeLeft() }
        Thread.sleep(1_000)
        compose.waitForIdle()
        assertTrue("swiped past the album's end", showing(date(1)))
        swipeTo(next = false, expect = date(3))
        swipeTo(next = false, expect = date(5))
    }

    @Test
    fun fromFindSimilarItSwipesThroughTheMatchesInTheirOrder() {
        compose.onNodeWithText("Photos").performClick()
        open("p3.jpg")
        compose.waitUntilAtLeastOneExists(hasContentDescription("Find similar"), 10_000)
        compose.onNodeWithContentDescription("Find similar").performClick()
        compose.waitUntilAtLeastOneExists(hasText("LOOKS LIKE THIS"), 60_000)
        compose.waitUntil(120_000) {
            !entry.similarIndexer().progress.value.running &&
                compose.onAllNodes(hasText("STILL LOOKING", substring = true)).fetchSemanticsNodes().isEmpty()
        }
        compose.waitForIdle()
        // The matches as the grid shows them, best first.
        // Photos and clips alike: every match tile is "<name>, <how alike>".
        val labels = listOf("Nearly the same", "Very similar", "Similar", "A little alike")
        val tiles = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("a match") { node ->
            val d = node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString()
            labels.any { d.endsWith(", $it") }
        }).fetchSemanticsNodes()
            .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
            .map { it.config[SemanticsProperties.ContentDescription].joinToString().substringBefore(",") }
        assertTrue("expected at least three matches, got $tiles", tiles.size >= 3)
        assertTrue("the photo searched from is not its own match", "p3.jpg" !in tiles)
        // Each match's date as the viewer shows it.
        val all = runBlocking { entry.session().openVault!!.database.files().observeAll().first() }
        val shown = tiles.map { name ->
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(all.single { it.name == name }.takenAt))
        }

        compose.onNode(hasContentDescription("${tiles[0]}, ", substring = true)).performClick()
        compose.waitUntilAtLeastOneExists(hasText(shown[0]), 10_000)
        swipeTo(next = true, expect = shown[1])
        swipeTo(next = true, expect = shown[2])
        swipeTo(next = false, expect = shown[1])
    }
}
