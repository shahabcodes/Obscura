package com.shahaabapps.obscura.media

import androidx.annotation.OptIn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.VideoLengthFixture
import com.shahaabapps.obscura.vault.IncomingFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A player lets go of the vault the moment it locks, without waiting for its screen to be
 * redrawn: with the screen off nothing is drawn, and before this the player kept its decoders,
 * frames and open sealed file until the phone woke.
 */
@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class PlayerLockTest {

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

    /** A player from [rememberVaultPlayer], playing a sealed clip. */
    private fun playing(): ExoPlayer {
        val clip = fixture.encodeMp4(6, "clip.mp4")
        val file = runBlocking {
            session.openVault!!.files.put(clip.inputStream(), IncomingFile("clip.mp4", "video/mp4", 1_700_000_000_000, width = 320, height = 240, durationMs = 6_000))
        }
        clip.delete()
        val vault = session.openVault!!
        val factory = SealedDataSource.Factory(vault.keys.fileCipher, vault.files) { if (it == file.id) file else null }

        lateinit var player: ExoPlayer
        compose.setContent { player = rememberVaultPlayer(factory) }
        compose.waitForIdle()
        instrumentation.runOnMainSync {
            player.setMediaItem(mediaItem(file))
            player.prepare()
            player.play()
        }
        val ready = System.currentTimeMillis() + 10_000
        var isPlaying = false
        while (!isPlaying && System.currentTimeMillis() < ready) {
            instrumentation.runOnMainSync { isPlaying = player.isPlaying }
            Thread.sleep(50)
        }
        assertTrue("the clip plays", isPlaying)
        // No more frames from here on, as with the screen off.
        compose.mainClock.autoAdvance = false
        return player
    }

    private fun assertLetGo(player: ExoPlayer) {
        Thread.sleep(1_000)
        var state = 0
        var count = -1
        var wants = true
        instrumentation.runOnMainSync {
            state = player.playbackState
            count = player.mediaItemCount
            wants = player.playWhenReady
        }
        assertEquals("stopped", Player.STATE_IDLE, state)
        assertEquals("nothing from the vault left queued", 0, count)
        assertFalse(wants)
    }

    @Test
    fun lockingStopsThePlayerWithoutAFrameBeingDrawn() {
        val player = playing()
        // From a background thread, as a failed unlock's wipe or a vault switch does.
        session.lock()
        assertLetGo(player)
    }

    @Test
    fun theLockScreenCoveringWorkInProgressStopsThePlayerToo() {
        val player = playing()
        // An import or scan keeps the vault open, so auto-lock covers it instead of locking.
        session.cover()
        assertLetGo(player)
    }
}
