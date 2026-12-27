package com.shahaabapps.obscura

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shahaabapps.obscura.media.PlayerChrome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The full-screen player: picks up where it was left, skips on a double-tap, mutes with one tap. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ResumeVideoJourneyTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private val entry get() = VideoLengthFixture.entry

    @Before
    fun setUp() {
        VideoLengthFixture.wipe()
        TestScreen.wake()
        runBlocking {
            entry.session().create(VideoLengthFixture.PASSPHRASE.toCharArray())
            VideoLengthFixture.seal(VideoLengthFixture.encodeMp4(90, "long-src.mp4"), "long.mp4", 1_800_000_000_000L)
        }
        entry.playbackSettings().setVolume(0.8f)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
        compose.onNodeWithText("Photos").performClick()
    }

    @After
    fun tearDown() {
        scenario?.close()
        entry.playbackSettings().setVolume(1f)
        VideoLengthFixture.wipe()
    }

    private fun play() {
        compose.waitUntilAtLeastOneExists(hasContentDescription("Video, long.mp4"), 20_000)
        compose.onNodeWithContentDescription("Video, long.mp4").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("Video stage"), 15_000)
        compose.waitUntilAtLeastOneExists(hasText("1:30"), 10_000)
    }

    private fun stoppedAt() = runBlocking { entry.session().openVault!!.database.positions().all().singleOrNull()?.positionMs }

    private fun doubleTap(at: Float) {
        compose.onNodeWithTag("Video stage").performTouchInput { doubleClick(Offset(width * at, height * 0.35f)) }
        compose.waitForIdle()
    }

    @Test
    fun leavingAndComingBackPicksUpWhereItStopped_andStartOverGoesToTheStart() {
        play()
        repeat(3) { doubleTap(0.85f) }
        compose.waitUntilAtLeastOneExists(hasContentDescription("Pause"), 5_000)
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil(10_000) { (stoppedAt() ?: 0) >= 30_000 }

        play()
        compose.waitUntilAtLeastOneExists(hasText("Picked up where you stopped"), 5_000)
        compose.onNodeWithText("Start over").performClick()
        compose.waitUntilAtLeastOneExists(hasText("0:0", substring = true), 5_000)
        compose.waitUntilAtLeastOneExists(hasContentDescription("Pause"), 5_000)
        compose.onNodeWithContentDescription("Pause").performClick()
        doubleTap(0.15f)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil(10_000) { stoppedAt() == null }
    }

    @Test
    fun muteSilencesTheAppAndGivesTheVolumeBack() {
        play()
        compose.onNodeWithContentDescription("Mute").performClick()
        compose.waitUntil(3_000) { entry.playbackSettings().volume.value == 0f }
        compose.onNodeWithContentDescription("Unmute").performClick()
        compose.waitUntil(3_000) { entry.playbackSettings().volume.value > 0f }
        assertEquals(0.8f, entry.playbackSettings().volume.value, 0.001f)
    }

    @Test
    fun theControlsLeaveAPlayingVideoAlone_andATapBringsThemBack() {
        PlayerChrome.hideAfterMs = 1_000
        play()
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Seek").fetchSemanticsNodes().isEmpty() }
        PlayerChrome.hideAfterMs = null
        compose.onNodeWithTag("Video stage").performTouchInput { click(Offset(width * 0.5f, height * 0.3f)) }
        compose.mainClock.advanceTimeBy(600)
        compose.waitUntilAtLeastOneExists(hasContentDescription("Seek"), 5_000)
        assertTrue(compose.onAllNodesWithContentDescription("Pause").fetchSemanticsNodes().isNotEmpty())
    }

    /** The next video begins where it was left when the one before runs out, and a jump is kept at once. */
    @Test
    fun theNextVideoPlayingByItselfPicksUpToo_andAJumpIsWrittenDownAtOnce() {
        val db = entry.session().openVault!!.database
        val (long, next) = runBlocking {
            VideoLengthFixture.seal(VideoLengthFixture.encodeMp4(70, "next-src.mp4"), "next.mp4", 1_700_000_000_000L)
            val all = db.files().all().associateBy { it.name }
            all.getValue("long.mp4").id to all.getValue("next.mp4").id
        }
        fun place(id: String) = runBlocking { db.positions().all().firstOrNull { it.id == id }?.positionMs }
        runBlocking { db.positions().put(next, 40_000) }
        play()
        repeat(3) { doubleTap(0.85f) }
        // While playing, and well before the five-second save.
        compose.waitUntil(2_500) { (place(long) ?: 0) >= 30_000 }
        repeat(6) { doubleTap(0.85f) }
        compose.waitUntilAtLeastOneExists(hasText("1:10"), 30_000)
        compose.waitUntilAtLeastOneExists(hasText("Picked up where you stopped"), 5_000)
        compose.waitUntilAtLeastOneExists(hasText("0:4", substring = true), 5_000)
        assertTrue("its place is kept", (place(next) ?: 0) >= 40_000)
        compose.waitUntil(5_000) { place(long) == null }
    }

    @Test
    fun turningThePhoneKeepsThePlaybackSpeed() {
        play()
        compose.onNodeWithContentDescription("More").performClick()
        compose.waitUntilAtLeastOneExists(hasText("2.0\u00d7"), 5_000)
        compose.onNodeWithText("2.0\u00d7").performClick()
        val chosen = hasText("2.0\u00d7") and androidx.compose.ui.test.isSelected()
        compose.waitUntilAtLeastOneExists(chosen, 5_000)
        scenario!!.recreate()
        compose.waitUntilAtLeastOneExists(hasText("2.0\u00d7"), 15_000)
        compose.waitUntilAtLeastOneExists(chosen, 5_000)
    }
}
