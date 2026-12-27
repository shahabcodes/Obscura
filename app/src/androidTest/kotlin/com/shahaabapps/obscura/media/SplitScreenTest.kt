package com.shahaabapps.obscura.media

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.doubleClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.VideoLengthFixture
import com.shahaabapps.obscura.vault.IncomingFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Two videos and two photos on screen at once: all shown, playing together, and resizable. */
@RunWith(AndroidJUnit4::class)
class SplitScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fixture = VideoLengthFixture
    private val session get() = fixture.entry.session()

    @Before
    fun setUp() {
        fixture.wipe()
        runBlocking { session.create(VideoLengthFixture.PASSPHRASE.toCharArray()) }
    }

    @After
    fun tearDown() = fixture.wipe()

    @Test
    fun fourAtOnceShowPlayAndResize() {
        val ids = runBlocking {
            val files = session.openVault!!.files
            val videos = (0..1).map { i ->
                val clip = fixture.encodeMp4(4, "clip$i.mp4")
                files.put(clip.inputStream(), IncomingFile("clip$i.mp4", "video/mp4", 1_700_000_000_000 + i, width = 320, height = 240, durationMs = 4_000))
                    .also { clip.delete() }
            }
            val photos = (0..1).map { i ->
                files.put(fixture.jpeg().inputStream(), IncomingFile("photo$i.jpg", "image/jpeg", 1_700_000_000_100 + i, width = 120, height = 90))
            }
            listOf(videos[0], photos[0], videos[1], photos[1]).map { it.id }
        }
        lateinit var vm: SplitViewModel
        instrumentation.runOnMainSync { vm = SplitViewModel(session) }
        var closed = false
        compose.setContent { SplitScreen(ids, onBack = { closed = true }, viewModel = vm) }

        // Every one is there, the photos drawn and the videos playing.
        // Nothing is drawn until the files are read, so wait for the panes, then their pictures.
        compose.waitUntil(15_000) { compose.onAllNodesWithContentDescription("Video, double-tap to make it big").fetchSemanticsNodes().size == 2 }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Loading…").fetchSemanticsNodes().isEmpty() }
        compose.onAllNodesWithContentDescription("Photo, double-tap to make it big").assertCountEquals(2)
        compose.onNodeWithContentDescription("Pause all").assertExists()

        // Sound from one video at a time.
        compose.onNodeWithContentDescription("Sound from this video").assertExists()
        compose.onNodeWithContentDescription("Hear this video").performClick()
        compose.onAllNodesWithContentDescription("Sound from this video").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hear this video").assertCountEquals(1)

        // The lines move, and a double-tap makes one big.
        val before = compose.onAllNodesWithContentDescription("Video, double-tap to make it big").fetchSemanticsNodes()[0].size.width
        compose.onNodeWithContentDescription("Resize line, main").performTouchInput { swipeRight() }
        compose.waitForIdle()
        val wider = compose.onAllNodesWithContentDescription("Video, double-tap to make it big").fetchSemanticsNodes()[0].size.width
        assert(wider > before) { "dragging the line right widens the left side ($before -> $wider)" }
        compose.onAllNodesWithContentDescription("Photo, double-tap to make it big")[1].performTouchInput { doubleClick() }
        compose.waitForIdle()
        val photos = compose.onAllNodesWithContentDescription("Photo, double-tap to make it big").fetchSemanticsNodes()
        val big = photos[1].size.let { it.width * it.height }
        val small = photos[0].size.let { it.width * it.height }
        assert(big > small * 4) { "the double-tapped photo is the main one ($big vs $small)" }
        // Again: everything evens out, including the line dragged earlier.
        compose.onAllNodesWithContentDescription("Photo, double-tap to make it big")[1].performTouchInput { doubleClick() }
        compose.waitForIdle()
        val areas = (compose.onAllNodesWithContentDescription("Photo, double-tap to make it big").fetchSemanticsNodes() +
            compose.onAllNodesWithContentDescription("Video, double-tap to make it big").fetchSemanticsNodes()).map { it.size.width * it.size.height }
        assert(areas.max() - areas.min() <= areas.max() / 20) { "evened out: $areas" }

        // Paused together; turned the other way.
        compose.onNodeWithContentDescription("Pause all").performClick()
        compose.onNodeWithContentDescription("Play all").assertExists()
        compose.onNodeWithContentDescription("Split top and bottom").performClick()
        compose.onNodeWithContentDescription("Split side by side").assertExists()
        compose.onAllNodesWithContentDescription("Video, double-tap to make it big").assertCountEquals(2)

        compose.onNodeWithContentDescription("Close split view").performClick()
        assertEquals(true, closed)
    }
}
