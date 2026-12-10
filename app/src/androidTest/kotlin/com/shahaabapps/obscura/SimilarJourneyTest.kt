package com.shahaabapps.obscura

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shahaabapps.obscura.ui.gallery.GalleryFilter
import com.shahaabapps.obscura.vault.IncomingFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.text.DateFormat
import java.util.Date

/** "Find similar" from the photo viewer and the video player, through to opening a match. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SimilarJourneyTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private val entry get() = VideoLengthFixture.entry
    private val copyTakenAt = 1_600_000_000_000

    @Before
    fun setUp() {
        // Find similar asks for notifications; granted up front so no dialog covers the app.
        TestScreen.shell("pm grant ${androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.packageName} android.permission.POST_NOTIFICATIONS")
        VideoLengthFixture.wipe()
        runBlocking {
            VideoLengthFixture.create()
            // The same picture again, so the beach photo has a match to find.
            entry.session().openVault!!.files.put(
                VideoLengthFixture.jpeg().inputStream(),
                IncomingFile("beach-copy.jpg", "image/jpeg", copyTakenAt),
            )
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
    }

    @After
    fun tearDown() {
        scenario?.close()
        VideoLengthFixture.wipe()
    }

    @Test
    fun aPhotoFindsItsLookAlikeAndOpensIt() {
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
        compose.onNodeWithContentDescription("JPG, beach.jpg").performClick()

        compose.waitUntilAtLeastOneExists(hasContentDescription("Find similar"), 10_000)
        compose.onNodeWithContentDescription("Find similar").performClick()
        compose.waitUntilAtLeastOneExists(hasText("LOOKS LIKE THIS"), 60_000)
        compose.waitUntilAtLeastOneExists(hasContentDescription("beach-copy.jpg, Nearly the same"), 5_000)

        compose.onNodeWithContentDescription("beach-copy.jpg, Nearly the same").performClick()
        val when_ = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(copyTakenAt))
        compose.waitUntilAtLeastOneExists(hasText(when_), 10_000)

        // Back through the viewer to the results, which are still there.
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilAtLeastOneExists(hasText("LOOKS LIKE THIS"), 10_000)
    }

    /** In a bigger vault, matches show while the model is still reading the rest. */
    @Test
    fun matchesShowWhileTheScanIsStillGoing() {
        runBlocking {
            val files = entry.session().openVault!!.files
            repeat(150) { i ->
                files.put(VideoLengthFixture.jpeg().inputStream(), IncomingFile("more-$i.jpg", "image/jpeg", copyTakenAt + 1_000L + i))
            }
        }
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
        compose.onNodeWithContentDescription("JPG, beach.jpg").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Find similar"), 10_000)
        compose.onNodeWithContentDescription("Find similar").performClick()

        // A match and the scan's progress on screen together.
        compose.waitUntil(60_000) {
            compose.onAllNodes(hasText("STILL LOOKING", substring = true)).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodes(hasContentDescription("Nearly the same", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        // And the progress goes once every file has been read.
        compose.waitUntil(120_000) { compose.onAllNodes(hasText("STILL LOOKING", substring = true)).fetchSemanticsNodes().isEmpty() }
        compose.waitUntilAtLeastOneExists(hasText("LOOKS LIKE THIS"), 5_000)
    }

    @Test
    fun aVideoFindsSimilarFromThePlayer() {
        entry.gallerySettings().update { it.copy(filter = GalleryFilter.VIDEOS) }
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Video, quick.mp4"), 20_000)
        compose.onNodeWithContentDescription("Video, quick.mp4").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("Video stage"), 15_000)

        compose.onNodeWithContentDescription("Find similar").performClick()
        compose.waitUntilAtLeastOneExists(hasText("LOOKS LIKE THIS"), 60_000)
        // The other clip is the same flat grey fade, so it is the closest match.
        compose.waitUntilAtLeastOneExists(hasContentDescription("feature.mp4", substring = true), 5_000)
        compose.onNode(hasContentDescription("feature.mp4", substring = true)).performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("Video stage"), 15_000)
    }
}
