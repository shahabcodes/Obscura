package com.shahaabapps.obscura.media

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.VideoLengthFixture
import com.shahaabapps.obscura.vault.IncomingFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Four long, high-bitrate videos in split view play without running the app out of memory.
 * Each player used to read about 130 MB ahead, and four of them crashed the app.
 *
 * Needs a large clip pushed first (skipped otherwise), for example a 45-second 1080p video at
 * 40 Mbit/s: adb push hb.mp4 /sdcard/Android/data/<app id>/files/hb.mp4
 */
@RunWith(AndroidJUnit4::class)
class SplitMemoryTest {

    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fixture = VideoLengthFixture
    private val session get() = fixture.entry.session()
    private val clip get() = File(instrumentation.targetContext.getExternalFilesDir(null), "hb.mp4")

    @Before
    fun setUp() {
        assumeTrue("a large clip was pushed", clip.length() > 100L * 1024 * 1024)
        fixture.wipe()
        runBlocking { session.create(VideoLengthFixture.PASSPHRASE.toCharArray()) }
    }

    @After
    fun tearDown() = fixture.wipe()

    @Test
    fun fourHighBitrateVideosPlayWithinMemory() {
        val ids = runBlocking {
            (1..4).map { i ->
                clip.inputStream().use {
                    session.openVault!!.files.put(it, IncomingFile("hb_$i.mp4", "video/mp4", 1_700_000_000_000 + i, width = 1920, height = 1080, durationMs = 45_000))
                }.id
            }
        }
        val runtime = Runtime.getRuntime()
        fun used(): Long {
            runtime.gc()
            Thread.sleep(200)
            return runtime.totalMemory() - runtime.freeMemory()
        }
        val before = used()
        lateinit var vm: SplitViewModel
        instrumentation.runOnMainSync { vm = SplitViewModel(session) }
        compose.setContent { SplitScreen(ids, onBack = {}, viewModel = vm) }
        compose.waitUntil(15_000) { compose.onAllNodesWithContentDescription("Video, double-tap to make it big").fetchSemanticsNodes().size == 4 }

        var worst = 0L
        repeat(10) {
            Thread.sleep(2_000)
            worst = maxOf(worst, used() - before)
        }
        android.util.Log.i("SplitMemoryTest", "grew ${worst / 1_048_576} MB")
        // About 54 MB at the shared budget; at the old default the four reached the whole heap
        // within seconds.
        assertTrue("split view grew the heap by ${worst / 1_048_576} MB", worst < 80L * 1024 * 1024)
        assertTrue("every video plays", compose.onAllNodesWithText("Can't play this one alongside the others").fetchSemanticsNodes().isEmpty())
    }
}
