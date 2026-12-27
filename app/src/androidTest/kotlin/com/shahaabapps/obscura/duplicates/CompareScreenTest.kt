package com.shahaabapps.obscura.duplicates

import android.media.MediaMetadataRetriever
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.VideoLengthFixture
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.VaultFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Two copies of a clip play side by side from the Duplicates screen, and can be marked there. */
@RunWith(AndroidJUnit4::class)
class CompareScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val fixture = VideoLengthFixture
    private val session get() = fixture.entry.session()

    @Before
    fun setUp() {
        fixture.wipe()
        runBlocking { session.create(VideoLengthFixture.PASSPHRASE.toCharArray()) }
    }

    @After
    fun tearDown() = fixture.wipe()

    private suspend fun seal(file: File): VaultFile {
        val retriever = MediaMetadataRetriever()
        val (duration, w, h) = try {
            retriever.setDataSource(file.path)
            Triple(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong(),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt(),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt(),
            )
        } finally {
            retriever.release()
        }
        return session.openVault!!.files.put(
            file.inputStream(),
            IncomingFile(file.name, "video/mp4", 1_700_000_000_000, width = w, height = h, durationMs = duration),
        ).also { file.delete() }
    }

    @Test
    fun bothCopiesPlayTogetherAndCanBeMarked() {
        runBlocking {
            seal(TestClips.encode(context, "original.mp4", scene = 0, seconds = 4, width = 320, height = 240, bitRate = 1_500_000))
            seal(TestClips.encode(context, "resent.mp4", scene = 0, seconds = 4, width = 160, height = 128, bitRate = 120_000))
        }
        lateinit var vm: DuplicatesViewModel
        instrumentation.runOnMainSync { vm = DuplicatesViewModel(session, fixture.entry.shredUndo()) }
        val end = System.currentTimeMillis() + 60_000
        while (vm.ui.value !is DuplicatesUi.Results && System.currentTimeMillis() < end) Thread.sleep(50)
        val group = (vm.ui.value as DuplicatesUi.Results).groups.single()
        assertTrue(CompareLogic.canCompare(group))
        val resent = group.extras.single()
        var closed = false

        compose.setContent {
            val ui by vm.ui.collectAsState()
            val marked = (ui as? DuplicatesUi.Results)?.marked.orEmpty()
            CompareScreen(group, marked, canMark = true, viewModel = vm, onClose = { closed = true })
        }

        // Each copy's resolution is shown, and both draw a picture.
        compose.onNodeWithText("320×240", substring = true).assertExists()
        compose.onNodeWithText("160×128", substring = true).assertExists()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Loading…").fetchSemanticsNodes().isEmpty() }

        // One play/pause for both: they start playing, and pause together.
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Pause both").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Pause both").performClick()
        compose.onNodeWithContentDescription("Play both").assertExists()

        // Sound from one copy at a time: the second can be picked.
        compose.onAllNodesWithText("Kept").assertCountEquals(1)
        compose.onNodeWithContentDescription("Hear this copy").performClick()
        compose.onNodeWithContentDescription("Hear this copy").assertExists() // the first is now silent

        // Marking from the compare screen marks it in the set.
        assertTrue(resent.id in (vm.ui.value as DuplicatesUi.Results).marked)
        compose.onNodeWithText("Marked to shred").performClick()
        compose.waitForIdle()
        assertFalse(resent.id in (vm.ui.value as DuplicatesUi.Results).marked)
        compose.onAllNodesWithText("Kept").assertCountEquals(2)

        // Stacked or side by side.
        compose.onNodeWithContentDescription("Show side by side").performClick()
        compose.onNodeWithContentDescription("Show one above the other").assertExists()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Loading…").fetchSemanticsNodes().isEmpty() }

        compose.onNodeWithContentDescription("Close compare").performClick()
        compose.waitForIdle()
        assertEquals(true, closed)
    }

    @Test
    fun compareReplacesTheListSoNothingUnderItCanBeTapped() {
        runBlocking {
            seal(TestClips.encode(context, "a.mp4", scene = 0, seconds = 3, width = 320, height = 240, bitRate = 1_500_000))
            seal(TestClips.encode(context, "b.mp4", scene = 0, seconds = 3, width = 160, height = 128, bitRate = 120_000))
        }
        lateinit var vm: DuplicatesViewModel
        instrumentation.runOnMainSync { vm = DuplicatesViewModel(session, fixture.entry.shredUndo()) }
        compose.setContent { DuplicatesScreen(onBack = {}, viewModel = vm) }
        compose.waitUntil(60_000) { compose.onAllNodesWithText("Compare").fetchSemanticsNodes().isNotEmpty() }
        val before = (vm.ui.value as DuplicatesUi.Results).marked

        compose.onNodeWithText("Compare").performClick()
        compose.onNodeWithContentDescription("Close compare").assertExists()
        // The list is gone from the screen, not just covered: none of it can be tapped or read out.
        compose.onNodeWithText("Keep all").assertDoesNotExist()
        compose.onNodeWithText("Rescan").assertDoesNotExist()
        compose.onAllNodesWithText("Shred", substring = true).assertCountEquals(0)
        assertEquals(before, (vm.ui.value as DuplicatesUi.Results).marked)

        compose.onNodeWithContentDescription("Close compare").performClick()
        compose.onNodeWithText("Keep all").assertExists()
    }
}
