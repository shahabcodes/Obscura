package com.shahaabapps.obscura

import android.content.Context
import android.content.pm.ActivityInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.vault.Album
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.UnlockResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.text.DateFormat
import java.util.Date

/**
 * Pre-release journeys for swiping within the list a file was opened from (0.19.0): the album,
 * Favourites, Find similar and Search entry points, videos inside a list, and the interruptions
 * a person brings -- shredding, moving out, un-favouriting, turning, locking, the decoy, and
 * Find similar nested deeper than the list cache.
 *
 * Gallery, newest first: vB, vA, p5, vC, p4, p3, p2, p1, p0.
 * Album "Trip": vA, p5, vC, p3, p1.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SwipeWithinListJourneyTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private val entry get() = VideoLengthFixture.entry
    private val passphrase = VideoLengthFixture.PASSPHRASE
    private val decoyPassphrase = "harbor quill meadow ember signal"

    private val day = 86_400_000L
    private val base = 1_800_000_000_000L
    private fun takenAt(i: Int) = base + i * day
    private val tvA = takenAt(6)
    private val tvB = takenAt(7)
    private val tvC = takenAt(4) + 3_600_000L
    private fun fmt(t: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(t))
    private fun date(i: Int) = fmt(takenAt(i))
    private val ids = mutableMapOf<String, String>()
    private val albumId = "trip-album"

    @Before
    fun setUp() {
        TestScreen.shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        VideoLengthFixture.wipe()
        TestScreen.wake()
        runBlocking {
            entry.session().create(passphrase.toCharArray())
            val vault = entry.session().openVault!!
            (0..5).forEach { i ->
                ids["p$i"] = vault.files.put(VideoLengthFixture.jpeg().inputStream(), IncomingFile("p$i.jpg", "image/jpeg", takenAt(i))).id
            }
            listOf("vA" to tvA, "vB" to tvB, "vC" to tvC).forEach { (n, t) ->
                VideoLengthFixture.seal(VideoLengthFixture.encodeMp4(2, "$n-src.mp4"), "$n.mp4", t)
            }
            vault.database.files().observeAll().first().forEach { ids[it.name.substringBefore('.')] = it.id }
            vault.database.albums().insert(Album(albumId, "Trip", 0xFF5EF0C2, System.currentTimeMillis()))
            listOf("vA", "p5", "vC", "p3", "p1").forEach { vault.database.files().setAlbum(ids.getValue(it), albumId) }
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
    }

    @After
    fun tearDown() {
        runCatching { scenario?.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED } }
        scenario?.close()
        entry.autoLock().delayMs = 30_000
        TestScreen.wake()
        VideoLengthFixture.wipe()
    }

    // --- helpers ---

    private fun showing(text: String, substring: Boolean = false) =
        compose.onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty()

    private fun waitShowing(text: String, timeout: Long = 10_000, substring: Boolean = false) =
        compose.waitUntil(timeout) { showing(text, substring) }

    private fun swipe(next: Boolean) {
        compose.onRoot().performTouchInput { if (next) swipeLeft() else swipeRight() }
        Thread.sleep(700)
        compose.waitForIdle()
    }

    /** The viewer's "n OF m" line. */
    private fun counter(): String? = compose.onAllNodes(hasText(" OF ", substring = true)).fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.Text].joinToString() }
        .firstOrNull { Regex("^[\\d,]+ OF [\\d,]+").containsMatchIn(it) }
        ?.substringBefore(" ·")

    private fun openAlbum(name: String) {
        compose.onNodeWithContentDescription("Albums").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Album $name", substring = true), 20_000)
        compose.onNodeWithContentDescription("Album $name", substring = true).performClick()
    }

    private fun tap(desc: String) {
        compose.waitUntilAtLeastOneExists(hasContentDescription(desc), 20_000)
        compose.onNodeWithContentDescription(desc).performClick()
    }

    private fun unlock(secret: String = passphrase) {
        compose.waitUntilAtLeastOneExists(hasText("passphrase", substring = true), 20_000)
        if (compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithText("passphrase", substring = true).performClick()
        }
        compose.waitUntilAtLeastOneExists(hasSetTextAction(), 10_000)
        compose.onNode(hasSetTextAction()).performTextInput(secret)
        compose.onNodeWithText("Unlock").performClick()
    }

    private fun waitLocked() = compose.waitUntil(15_000) { entry.session().openVault == null }

    private fun file(name: String) = runBlocking { entry.session().openVault!!.database.files().get(ids.getValue(name)) }

    private fun upNextNames(): List<String> = listOf("vA.mp4", "vB.mp4", "vC.mp4").filter { showing(it) }

    // --- 1. album entry, ends, videos ---

    @Test
    fun album_swipesOnlyTheAlbum_andStopsAtBothEnds() {
        openAlbum("Trip")
        tap("JPG, p3.jpg")
        waitShowing(date(3))
        assertEquals("4 OF 5", counter())
        swipe(next = true); waitShowing(date(1))
        swipe(next = true); assertTrue("past the album's end", showing(date(1)) && !showing(date(0)))
        swipe(next = false); waitShowing(date(3))
        swipe(next = false); waitShowing(fmt(tvC))
        assertFalse("p4 is not in the album", showing(date(4)))
        swipe(next = false); waitShowing(date(5))
        swipe(next = false); waitShowing(fmt(tvA))
        swipe(next = false)
        assertTrue("past the album's start", showing(fmt(tvA)) && !showing(fmt(tvB)))
        assertEquals("1 OF 5", counter())
    }

    private fun swipeVideo(next: Boolean) {
        compose.onNodeWithTag("Video stage").performTouchInput { if (next) swipeLeft() else swipeRight() }
        Thread.sleep(1_000)
        compose.waitForIdle()
    }

    /** The player's current clip is the one whose date is shown (Up next rows show no date). */
    private fun assertNoVB() = assertFalse("vB (not in the album) reached the player", showing(fmt(tvB)) || showing("vB.mp4"))

    @Test
    fun albumVideo_openedDirectly_movesThroughTheAlbumsVideosOnly() {
        openAlbum("Trip")
        tap("Video, vA.mp4")
        waitShowing(fmt(tvA), 20_000)
        Thread.sleep(1_500)
        // Up next lives in the More sheet.
        compose.onNodeWithContentDescription("More").performClick()
        waitShowing("vC.mp4")
        val upNext = upNextNames()
        assertTrue("Up next should offer vC, got $upNext", "vC.mp4" in upNext)
        assertNoVB()
        androidx.test.espresso.Espresso.pressBack()
        compose.waitUntil(5_000) { !showing("Details") }
        swipeVideo(next = true); waitShowing(fmt(tvC)); assertNoVB()
        swipeVideo(next = true)
        assertTrue("swiped past the album's last video", showing(fmt(tvC))); assertNoVB()
        swipeVideo(next = false); waitShowing(fmt(tvA)); assertNoVB()
        swipeVideo(next = false)
        assertTrue(showing(fmt(tvA))); assertNoVB()
    }

    @Test
    fun albumVideo_fromTheViewersPlayButton_movesThroughTheAlbumsVideosOnly() {
        openAlbum("Trip")
        tap("JPG, p5.jpg")
        waitShowing(date(5))
        swipe(next = true); waitShowing(fmt(tvC))
        compose.waitUntilAtLeastOneExists(hasContentDescription("Play video"), 10_000)
        compose.onNodeWithContentDescription("Play video").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("Video stage"), 20_000)
        waitShowing(fmt(tvC), 20_000); assertNoVB()
        swipeVideo(next = false); waitShowing(fmt(tvA)); assertNoVB()
        swipeVideo(next = false)
        assertTrue(showing(fmt(tvA))); assertNoVB()
        swipeVideo(next = true); waitShowing(fmt(tvC))
        swipeVideo(next = true)
        assertTrue(showing(fmt(tvC))); assertNoVB()
    }

    // --- 2. the current file changes under the list ---

    @Test
    fun album_shreddingTheCurrentPhoto_landsOnAnAlbumNeighbour_andShredsOnlyIt() {
        openAlbum("Trip")
        tap("JPG, p3.jpg")
        waitShowing(date(3))
        compose.onNodeWithText("Shred").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Shred this file?"), 5_000)
        compose.onNode(hasText("Shred") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog())).performClick()
        compose.waitUntil(10_000) { file("p3") == null }
        Thread.sleep(1_000)
        compose.waitForIdle()
        assertFalse("still showing the shredded photo", showing(date(3)))
        assertFalse("landed on p2/p4, which are not in the album", showing(date(2)) || showing(date(4)))
        assertTrue("on neither album neighbour", showing(date(1)) || showing(fmt(tvC)))
        assertEquals("4", counter()?.substringAfter("OF ")?.trim())
        listOf("p0", "p1", "p2", "p4", "p5", "vA", "vB", "vC").forEach { assertTrue("$it went too", file(it) != null) }
        // Then act on what is shown: the heart goes on that file and no other.
        val shown = if (showing(date(1))) "p1" else "vC"
        compose.onNodeWithContentDescription("Add to favourites").performClick()
        compose.waitUntil(5_000) { file(shown)?.favorite == true }
        assertEquals(listOf(shown), ids.keys.filter { it != "p3" && file(it)?.favorite == true })
    }

    @Test
    fun album_movingTheCurrentPhotoOut_keepsShowingIt_andActsOnIt() {
        openAlbum("Trip")
        tap("JPG, p3.jpg")
        waitShowing(date(3))
        runBlocking { entry.session().openVault!!.database.files().setAlbum(ids.getValue("p3"), null) }
        Thread.sleep(1_500)
        compose.waitForIdle()
        assertTrue("the photo on screen changed under the user", showing(date(3)))
        compose.onNodeWithContentDescription("Add to favourites").performClick()
        compose.waitUntil(5_000) { file("p3")?.favorite == true }
        assertEquals(listOf("p3"), ids.keys.filter { file(it)?.favorite == true })
        swipe(next = true); waitShowing(date(1))
        assertFalse(showing(date(2)))
    }

    @Test
    fun favourites_unFavouritingTheCurrent_neverMovesToAnotherFile() {
        runBlocking { listOf("p1", "p3", "p5").forEach { entry.session().openVault!!.database.files().setFavorite(ids.getValue(it), true) } }
        openAlbum("Favourites")
        tap("JPG, p3.jpg")
        waitShowing(date(3))
        assertEquals("2 OF 3", counter())
        compose.onNodeWithContentDescription("Remove from favourites").performClick()
        compose.waitUntil(5_000) { file("p3")?.favorite == false }
        Thread.sleep(1_000)
        compose.waitForIdle()
        assertTrue("left the photo just un-favourited", showing(date(3)))
        assertTrue("p1 and p5 must keep their hearts", file("p1")?.favorite == true && file("p5")?.favorite == true)
        swipe(next = true); waitShowing(date(1))
        swipe(next = true); assertTrue(showing(date(1)) && !showing(date(0)))
        swipe(next = false); swipe(next = false); waitShowing(date(5))
        assertFalse(showing(fmt(tvC)) || showing(date(4)))
    }

    // --- 4. turning, locking ---

    @Test
    fun album_survivesRotation_manualLock_screenOff_andAutoLock() {
        openAlbum("Trip")
        tap("JPG, p3.jpg")
        waitShowing(date(3))
        scenario!!.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        Thread.sleep(2_000); compose.waitForIdle()
        assertEquals("rotation swapped the list", "4 OF 5", counter())
        swipe(next = true); waitShowing(date(1))
        scenario!!.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        Thread.sleep(2_000); compose.waitForIdle()
        assertTrue("rotating back moved off p1", showing(date(1)))
        assertEquals("5 OF 5", counter())

        // Manual lock.
        instrumentation.runOnMainSync { entry.session().lock() }
        unlock()
        compose.waitUntil(15_000) { counter() != null }
        assertTrue("after unlock, not in the album list: ${counter()}", counter()!!.endsWith("OF 5"))

        // Screen off.
        TestScreen.sleep()
        waitLocked()
        TestScreen.wake()
        unlock()
        compose.waitUntil(15_000) { counter() != null }
        assertTrue("after screen-off, not in the album list: ${counter()}", counter()!!.endsWith("OF 5"))

        // Auto-lock while away.
        entry.autoLock().delayMs = 1_000
        TestScreen.shell("input keyevent KEYCODE_HOME")
        waitLocked()
        TestScreen.shell("monkey -p ${context.packageName} -c android.intent.category.LAUNCHER 1")
        unlock()
        compose.waitUntil(15_000) { counter() != null }
        assertTrue("after auto-lock, not in the album list: ${counter()}", counter()!!.endsWith("OF 5"))
        val c = counter()!!
        // And it still swipes within the album.
        if (c.startsWith("4 ")) { swipe(next = true); waitShowing(date(1)) } else { swipe(next = false) }
        assertFalse(showing(date(2)) || showing(date(4)) || showing(date(0)))
    }

    // --- 5. decoy ---

    @Test
    fun lockingFromAnAlbumList_thenTheDecoy_showsNothingOfTheRealVault() {
        runBlocking {
            entry.session().removeDecoy()
            assertEquals(UnlockResult.Success, entry.session().createDecoy(decoyPassphrase.toCharArray(), null))
        }
        openAlbum("Trip")
        tap("JPG, p3.jpg")
        waitShowing(date(3))
        instrumentation.runOnMainSync { entry.session().lock() }
        unlock(decoyPassphrase)
        compose.waitUntil(15_000) { entry.session().openVault?.isDecoy == true }
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 15_000)
        Thread.sleep(1_500)
        assertTrue("decoy shows a viewer", counter() == null)
        assertFalse("decoy shows a real date", (0..5).any { showing(date(it)) })
        instrumentation.runOnMainSync { entry.session().lock() }
        unlock()
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 15_000)
        runBlocking { entry.session().removeDecoy() }
    }

    // --- 6. Find similar, nested deeper than the 16 lists kept ---

    private fun waitForMatches() {
        compose.waitUntilAtLeastOneExists(hasText("LOOKS LIKE THIS"), 60_000)
        compose.waitUntil(120_000) {
            !entry.similarIndexer().progress.value.running &&
                compose.onAllNodes(hasText("STILL LOOKING", substring = true)).fetchSemanticsNodes().isEmpty()
        }
        compose.waitForIdle()
    }

    private fun firstPhotoMatch(): String {
        val labels = listOf("Nearly the same", "Very similar", "Similar", "A little alike")
        return compose.onAllNodes(SemanticsMatcher("a match") { node ->
            val d = node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString()
            d.contains(".jpg, ") && labels.any { d.endsWith(", $it") }
        }).fetchSemanticsNodes()
            .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
            .first().config[SemanticsProperties.ContentDescription].joinToString().substringBefore(",")
    }

    @Test
    fun findSimilar_nested20Deep_thenBackAllTheWayOut() {
        val depth = 20
        compose.onNodeWithText("Photos").performClick()
        tap("JPG, p3.jpg")
        waitShowing(date(3))
        val gallerySize = "OF 9"
        assertEquals("6 OF 9", counter())
        val seen = mutableListOf<String>()
        repeat(depth) { level ->
            compose.waitUntilAtLeastOneExists(hasContentDescription("Find similar"), 10_000)
            compose.onNodeWithContentDescription("Find similar").performClick()
            waitForMatches()
            val name = firstPhotoMatch()
            compose.onNode(hasContentDescription("$name, ", substring = true)).performClick()
            compose.waitUntil(10_000) { counter() != null }
            val c = counter()!!
            assertFalse("level $level: a match swiped the whole gallery ($c)", c.endsWith(gallerySize))
            seen += "$name|$c"
        }
        android.util.Log.i("ObscuraE2E", "nested levels: $seen")
        // Back out: viewer -> similar -> viewer ... -> first viewer -> gallery.
        for (level in depth - 1 downTo 0) {
            TestScreen.shell("input keyevent KEYCODE_BACK") // viewer -> similar
            compose.waitUntilAtLeastOneExists(hasText("LOOKS LIKE THIS"), 20_000)
            TestScreen.shell("input keyevent KEYCODE_BACK") // similar -> previous viewer
            compose.waitUntil(15_000) { counter() != null }
            val c = counter()!!
            if (level == 0) {
                assertEquals("back at the start the gallery list is gone", "6 OF 9", c)
            } else {
                val expected = seen[level - 1].substringAfter('|')
                assertEquals("level ${level - 1} came back with a different list", expected, c)
            }
        }
        TestScreen.shell("input keyevent KEYCODE_BACK")
        compose.waitUntilAtLeastOneExists(hasText("Reel mode"), 15_000)
    }

    // --- 7. Search ---

    @Test
    fun search_stillSwipesTheWholeGallery() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasSetTextAction(), 10_000)
        compose.onNode(hasSetTextAction()).performTextInput("p3")
        tap("photo, p3.jpg")
        waitShowing(date(3))
        assertEquals("6 OF 9", counter())
        swipe(next = true); waitShowing(date(2))
        swipe(next = false); swipe(next = false); waitShowing(date(4))
    }
}
