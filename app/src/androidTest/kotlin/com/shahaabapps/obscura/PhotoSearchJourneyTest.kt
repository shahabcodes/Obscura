package com.shahaabapps.obscura

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.crypto.KeystoreBinding
import com.shahaabapps.obscura.vault.AutoLock
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.UnlockResult
import com.shahaabapps.obscura.vault.VaultEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import com.shahaabapps.obscura.vault.VaultState
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/** Searching photos by what's in them, driven through the real UI with the real model. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class PhotoSearchJourneyTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val entry get() = EntryPointAccessors.fromApplication(context, VaultEntryPoint::class.java)
    private var scenario: ActivityScenario<MainActivity>? = null
    private val passphrase = "lantern orbit velvet canyon mosaic"

    private fun sample(name: String): ByteArray = instrumentation.context.assets.open("clip/$name.jpg").use { it.readBytes() }

    private fun wipe() {
        instrumentation.runOnMainSync { entry.session().lock() }
        // Closing the index leaves work queued on the main thread. It has to run before the
        // files it points at are deleted, or Room reopens a vault that is no longer there and
        // brings the whole process down with it.
        Thread.sleep(150)
        instrumentation.runOnMainSync {
            entry.store().destroy()
            KeystoreBinding().delete()
            entry.autoLock().delayMs = AutoLock.DEFAULT_DELAY_MS
            context.getSharedPreferences("obscura.lockout", Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences("obscura.gallery", Context.MODE_PRIVATE).edit().clear().commit()
            entry.session().reload()
        }
    }

    @Before
    fun setUp() {
        TestScreen.shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        wipe()
        runBlocking {
            entry.session().create(passphrase.toCharArray())
            val files = entry.session().openVault!!.files
            // Names say nothing about what's in them: only the model can tell which is the cat.
            files.put(sample("cat").inputStream(), IncomingFile("IMG_0001.jpg", "image/jpeg", 1_700_000_000_000))
            files.put(sample("coffee").inputStream(), IncomingFile("IMG_0002.jpg", "image/jpeg", 1_700_000_100_000))
            files.put(sample("astronaut").inputStream(), IncomingFile("IMG_0003.jpg", "image/jpeg", 1_700_000_200_000))
            files.put("tins, litter".toByteArray().inputStream(), IncomingFile("cat shopping.txt", "text/plain", 1_700_000_300_000))
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE"), 20_000)
    }

    @After
    fun tearDown() {
        scenario?.close()
        entry.similarIndexer().stop()
        wipe()
    }

    /** The next vault opened may be the decoy, so nothing about how this one was searched stays. */
    @Test
    fun lockingForgetsHowItWasSearched() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Search the vault"), 5_000)
        compose.onNodeWithContentDescription("Search the vault").performTextInput("cat")
        compose.waitUntilAtLeastOneExists(hasText("IN YOUR PHOTOS · 1"), 60_000)
        val best = hasText("Best looking")
        compose.onNode(best).performClick()
        compose.waitUntilAtLeastOneExists(best and androidx.compose.ui.test.isSelected(), 5_000)
        compose.onNodeWithContentDescription("Home").performClick() // the Search tab is kept aside
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE"), 10_000)
        instrumentation.runOnMainSync { entry.session().lock() }
        compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase."), 10_000)
        compose.onNode(hasSetTextAction()).performTextInput(passphrase)
        compose.onNodeWithText("Unlock").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Search"), 20_000)
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Search the vault"), 10_000)
        compose.onNodeWithContentDescription("Search the vault").performTextInput("cat")
        compose.waitUntilAtLeastOneExists(hasText("IN YOUR PHOTOS · 1"), 60_000)
        compose.onNode(best and androidx.compose.ui.test.isSelected()).assertDoesNotExist()
        compose.onNode(hasText("Best match") and androidx.compose.ui.test.isSelected()).assertExists()
    }

    /** Something moves while photos are read and looked through, and nothing is ruled out early. */
    @Test
    fun aSearchShowsItIsLoadingUntilItIsDone() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Search the vault"), 5_000)
        val spinner = androidx.compose.ui.test.hasProgressBarRangeInfo(androidx.compose.ui.semantics.ProgressBarRangeInfo.Indeterminate)
        var early = false
        compose.onNodeWithContentDescription("Search the vault").performTextInput("cat")
        compose.waitUntilAtLeastOneExists(spinner, 10_000)
        compose.waitUntil(60_000) {
            early = early || compose.onAllNodes(hasText("NOTHING CLOSE", substring = true)).fetchSemanticsNodes().isNotEmpty()
            compose.onAllNodes(hasText("IN YOUR PHOTOS · 1")).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue("said nothing was close while still looking", !early)
        compose.waitUntilDoesNotExist(spinner, 10_000)
    }

    /**
     * The screen going off while the search scan holds the vault open puts the lock screen up at
     * once: nothing of the vault shows until the passphrase is typed, though the scan keeps its
     * keys. Unlocking goes back to the photo, and the scan ending afterwards doesn't lock again.
     */
    @Test
    fun screenOffMidScanShowsTheLockScreenAndUnlockingComesBack() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Search the vault"), 5_000)
        compose.onNodeWithContentDescription("Search the vault").performTextInput("cat")
        compose.waitUntilAtLeastOneExists(hasText("IN YOUR PHOTOS · 1"), 60_000)
        compose.onNodeWithContentDescription("photo, IMG_0001.jpg").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("IMG_0001.jpg"), 10_000)

        val autoLock = entry.autoLock()
        autoLock.hold() // the scan of a large vault, still running
        try {
            TestScreen.sleep()
            Thread.sleep(1_000)
            TestScreen.wake()
            compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase."), 10_000)
            compose.onAllNodes(hasContentDescription("IMG_0001.jpg")).assertCountEquals(0)
            assertTrue("the scan keeps its keys", entry.session().state.value is VaultState.Unlocked)

            compose.onNode(hasSetTextAction()).performTextInput(passphrase)
            compose.onNodeWithText("Unlock").performClick()
            compose.waitUntilAtLeastOneExists(hasContentDescription("IMG_0001.jpg"), 15_000)
        } finally {
            autoLock.release() // the scan finishes
        }
        Thread.sleep(1_000)
        assertTrue("still open after the scan ends", entry.session().state.value is VaultState.Unlocked)
        compose.onNodeWithContentDescription("IMG_0001.jpg").assertExists()
    }

    @Test
    fun typingFindsThePhotoByWhatsInItAndOpensIt() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Search the vault"), 5_000)
        compose.onNodeWithContentDescription("Search the vault").performTextInput("cat")
        // The first search reads the photos, then finds the cat among them.
        compose.waitUntilAtLeastOneExists(hasText("IN YOUR PHOTOS · 1"), 60_000)
        compose.onNodeWithContentDescription("photo, IMG_0001.jpg").assertExists()
        compose.onAllNodes(hasContentDescription("photo, IMG_0002.jpg")).assertCountEquals(0)
        // Search by name still works beside it.
        compose.onNodeWithText("NAMES · 1").assertExists()
        compose.onNodeWithText("cat shopping.txt").assertExists()
        compose.onNodeWithContentDescription("photo, IMG_0001.jpg").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("IMG_0001.jpg"), 10_000)
    }

    /** A photo found by what's in it leaves the results when shredded, and an undo returns it. */
    @Test
    fun shreddingAFoundPhotoTakesItOffTheScreenAndUndoBringsItBack() {
        val cat = hasContentDescription("photo, IMG_0001.jpg")
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Search the vault"), 5_000)
        compose.onNodeWithContentDescription("Search the vault").performTextInput("cat")
        compose.waitUntilAtLeastOneExists(hasText("IN YOUR PHOTOS · 1"), 60_000)
        compose.onNode(cat).performTouchInput { longClick() }
        compose.waitUntilAtLeastOneExists(hasText("Shred") and !hasAnyAncestor(isDialog()), 5_000)
        compose.onNode(hasText("Shred") and !hasAnyAncestor(isDialog())).performClick()
        compose.waitUntilAtLeastOneExists(hasText("Shred 1 file?"), 5_000)
        compose.onNode(hasText("Shred") and hasAnyAncestor(isDialog())).performClick()
        compose.waitUntilAtLeastOneExists(hasText("Undo"), 5_000)
        compose.waitUntilDoesNotExist(cat, 5_000)
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntilAtLeastOneExists(cat, 5_000)
        compose.onNodeWithText("IN YOUR PHOTOS · 1").assertExists()

        // The same when the search ran again in between, without the photo.
        compose.onNode(cat).performTouchInput { longClick() }
        compose.waitUntilAtLeastOneExists(hasText("Shred"), 5_000)
        compose.onNode(hasText("Shred") and !hasAnyAncestor(isDialog())).performClick()
        compose.waitUntilAtLeastOneExists(hasText("Shred 1 file?"), 5_000)
        compose.onNode(hasText("Shred") and hasAnyAncestor(isDialog())).performClick()
        compose.waitUntilDoesNotExist(cat, 5_000)
        compose.onNodeWithText("Top 10").performClick()
        compose.waitUntilAtLeastOneExists(hasText("IN YOUR PHOTOS · NOTHING CLOSE"), 3_000)
        Thread.sleep(1_000)
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntilAtLeastOneExists(cat, 5_000)
    }

    @Test
    fun aSecondSearchIsInstantAndDifferent() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Search the vault"), 5_000)
        compose.onNodeWithContentDescription("Search the vault").performTextInput("cat")
        compose.waitUntilAtLeastOneExists(hasText("IN YOUR PHOTOS · 1"), 60_000)
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithContentDescription("Search the vault").performTextInput("a cup of coffee")
        compose.waitUntilAtLeastOneExists(hasContentDescription("photo, IMG_0002.jpg"), 10_000)
        compose.onAllNodes(hasContentDescription("photo, IMG_0001.jpg")).assertCountEquals(0)
        // Nothing reads in the background any more: every photo has been read.
        assertEquals(false, entry.similarIndexer().progress.value.running)
    }

    @Test
    fun somethingNoPhotoShowsSaysSo() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Search the vault"), 5_000)
        compose.onNodeWithContentDescription("Search the vault").performTextInput("a dog on the beach")
        compose.waitUntilAtLeastOneExists(hasText("No matches."), 60_000)
    }
}
