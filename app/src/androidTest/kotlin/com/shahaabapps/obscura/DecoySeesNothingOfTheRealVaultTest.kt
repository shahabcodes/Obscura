package com.shahaabapps.obscura

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.backup.BackupState
import com.shahaabapps.obscura.importer.ImportOptions
import com.shahaabapps.obscura.importer.ImportSource
import com.shahaabapps.obscura.vault.onlyOwn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The app stays running from one vault to the next, but what the real one was doing must not. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class DecoySeesNothingOfTheRealVaultTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fixture = VideoLengthFixture
    private val session get() = fixture.entry.session()
    private val manager get() = fixture.entry.importManager()
    private val decoy = "harbour lantern thicket pebble"
    private var scenario: ActivityScenario<MainActivity>? = null

    private class Photo(private val bytes: ByteArray) : ImportSource {
        override val displayName = "holiday.jpg"
        override val mimeType = "image/jpeg"
        override val lastModified: Long? = 1_700_000_000_000
        override val sizeBytes: Long = bytes.size.toLong()
        override fun open(): java.io.InputStream = bytes.inputStream()
        override fun deleteOriginal() = true
    }

    @Before
    fun setUp() {
        TestScreen.wake()
        TestScreen.shell("pm grant ${instrumentation.targetContext.packageName} android.permission.POST_NOTIFICATIONS")
        fixture.wipe()
        com.shahaabapps.obscura.ui.navigation.LastPlace.forget()
        runBlocking {
            session.create(fixture.PASSPHRASE.toCharArray())
            session.removeDecoy()
            session.openVault!!.database.albums().insert(album())
        }
    }

    private fun album() = com.shahaabapps.obscura.vault.Album(id = "a1", name = "Secret trip", color = 0xFFFF8800, createdAt = 1_700_000_000_000)

    @After
    fun tearDown() {
        scenario?.close()
        manager.reset()
        fixture.wipe()
    }

    private fun tab(name: String) {
        compose.waitUntilAtLeastOneExists(hasContentDescription(name) and isSelectable(), 20_000)
        compose.onNode(hasContentDescription(name) and isSelectable()).performClick()
        compose.waitForIdle()
    }

    private fun lockThenOpen(passphrase: String) {
        instrumentation.runOnMainSync { session.lock() }
        compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase."), 10_000)
        compose.onNode(hasSetTextAction()).performTextInput(passphrase)
        compose.onNodeWithText("Unlock").performClick()
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE"), 20_000)
    }

    private fun nowhere(text: String) {
        compose.onNode(hasText(text, substring = true)).assertDoesNotExist()
    }

    @Test
    fun noTabShowsWhatTheRealVaultWasDoing() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        // Albums, looked at and left.
        tab("Albums")
        compose.waitUntilAtLeastOneExists(hasText("Secret trip"), 10_000)
        // An import, its summary left up.
        tab("Import files")
        assertTrue(manager.start(listOf(Photo(fixture.jpeg())), ImportOptions(), startService = false))
        compose.waitUntilAtLeastOneExists(hasText("Import more"), 20_000)
        // The decoy made in Settings, which says so.
        tab("Settings")
        compose.waitUntilAtLeastOneExists(hasText("Set up decoy vault"), 10_000)
        compose.onNodeWithText("Set up decoy vault").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Decoy passphrase"), 10_000)
        compose.onNodeWithContentDescription("Decoy passphrase").performTextInput(decoy)
        compose.onNodeWithContentDescription("Repeat decoy passphrase").performTextInput(decoy)
        compose.onNodeWithText("Create decoy vault").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Decoy vault ready", substring = true), 30_000)
        tab("Home")

        lockThenOpen(decoy)
        assertTrue(session.openVault!!.isDecoy)
        compose.mainClock.autoAdvance = false // the very first frames of each tab count too
        for (name in listOf("Settings", "Import files", "Albums")) {
            compose.onNode(hasContentDescription(name) and isSelectable()).performClick()
            repeat(40) {
                compose.mainClock.advanceTimeByFrame()
                for (trace in listOf("Decoy vault", "decoy", "Import more", "Remove the originals", "Secret trip")) nowhere(trace)
                Thread.sleep(10)
            }
        }
        compose.mainClock.autoAdvance = true

        // Back in the real vault its own import is still there to act on.
        tab("Home")
        lockThenOpen(fixture.PASSPHRASE)
        tab("Import files")
        compose.waitUntilAtLeastOneExists(hasText("Import more"), 10_000)
    }

    @Test
    fun aBackupIsOnlySeenFromItsOwnVault() {
        runBlocking { assertEquals(com.shahaabapps.obscura.vault.UnlockResult.Success, session.createDecoy(decoy.toCharArray(), null)) }
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            val work = MutableStateFlow(BackupState(running = com.shahaabapps.obscura.backup.BackupJob.BACKUP))
            assertTrue(session.onlyOwn(work, scope, BackupState()) { it.inDecoy }.value.running != null)
            instrumentation.runOnMainSync { session.lock() }
            runBlocking { session.unlockWithPassphrase(decoy.toCharArray()) }
            assertEquals(null, session.onlyOwn(work, scope, BackupState()) { it.inDecoy }.value.running)
        } finally {
            scope.cancel()
        }
    }
}
