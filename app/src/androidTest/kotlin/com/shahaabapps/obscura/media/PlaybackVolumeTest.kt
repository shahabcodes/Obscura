package com.shahaabapps.obscura.media

import androidx.annotation.OptIn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.VideoLengthFixture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Every vault player follows the app's own volume, as it changes and after a restart. */
@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class PlaybackVolumeTest {

    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val settings get() = VideoLengthFixture.entry.playbackSettings()

    @After
    fun tearDown() = settings.setVolume(1f)

    private fun volumeOf(player: ExoPlayer): Float {
        var v = -1f
        instrumentation.runOnMainSync { v = player.volume }
        return v
    }

    @Test
    fun aPlayerFollowsTheSettingAsItChanges() {
        settings.setVolume(0f)
        lateinit var player: ExoPlayer
        val factory = DefaultDataSource.Factory(context)
        compose.setContent { player = rememberVaultPlayer(factory) }
        compose.waitForIdle()
        assertEquals("silent at 0%", 0f, volumeOf(player), 0f)

        instrumentation.runOnMainSync { settings.setVolume(0.5f) }
        compose.waitForIdle()
        assertEquals(0.25f, volumeOf(player), 1e-6f)

        instrumentation.runOnMainSync { settings.setVolume(1f) }
        compose.waitForIdle()
        assertEquals(1f, volumeOf(player), 0f)
    }

    @Test
    fun theSettingIsKept() {
        settings.setVolume(0.3f)
        assertEquals(0.3f, PlaybackSettings(context).volume.value, 1e-6f)
    }
}
