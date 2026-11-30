package com.shahaabapps.obscura

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onFirst

import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shahaabapps.obscura.ui.navigation.LastPlace
import com.shahaabapps.obscura.vault.VaultState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Locking while the photo viewer is open must land on the lock screen.
 *
 * Found while testing 0.16.3 share holds: with the viewer open, a lock (screen off, or the panic
 * flip) left a blank screen with nothing to tap; only Back and relaunching recovered. The
 * suspected cause is two navigations at once: the nav host replaces the stack with the lock
 * screen, and the viewer, seeing its file list go empty when the vault closes, calls
 * popBackStack() -- which then pops the lock screen itself, leaving an empty back stack.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ViewerLockBlankScreenTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private val entry get() = VideoLengthFixture.entry

    @Before
    fun setUp() {
        TestScreen.wake()
        LastPlace.forget()
        VideoLengthFixture.wipe()
        runBlocking { VideoLengthFixture.create() }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
    }

    @After
    fun tearDown() {
        TestScreen.wake()
        scenario?.close()
        runCatching { entry.panicLock().acknowledge() }
        VideoLengthFixture.wipe()
    }

    private fun openBeach() {
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("beach.jpg", substring = true), 10_000)
        compose.onAllNodes(hasContentDescription("beach.jpg", substring = true)).onFirst().performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Back"), 10_000)
        Thread.sleep(1_000)
    }

    private fun assertLockScreen(how: String) {
        assertTrue(entry.session().state.value is VaultState.Locked)
        val shown = runCatching {
            compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase", substring = true), 10_000)
        }.isSuccess
        assertTrue("locked by $how from the photo viewer, and the lock screen never appeared (blank screen)", shown)
    }

    @Test
    fun screenOffInThePhotoViewerShowsTheLockScreen() {
        openBeach()
        TestScreen.sleep()
        TestScreen.wake()
        assertLockScreen("screen off")
    }

    @Test
    fun panicLockInThePhotoViewerShowsTheLockScreen() {
        openBeach()
        entry.panicLock().trigger()
        Thread.sleep(1_000)
        entry.panicLock().acknowledge()
        assertLockScreen("panic lock")
    }
}
