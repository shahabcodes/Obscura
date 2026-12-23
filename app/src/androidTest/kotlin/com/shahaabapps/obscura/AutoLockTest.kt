package com.shahaabapps.obscura

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.crypto.KeystoreBinding
import com.shahaabapps.obscura.vault.AutoLock
import com.shahaabapps.obscura.vault.VaultEntryPoint
import com.shahaabapps.obscura.vault.VaultState
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The vault must lock when the screen turns off and when the app goes to the background. */
@RunWith(AndroidJUnit4::class)
class AutoLockTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val entry get() = EntryPointAccessors.fromApplication(context, VaultEntryPoint::class.java)

    private fun shell(command: String) {
        instrumentation.uiAutomation.executeShellCommand(command).close()
    }

    private fun wipe() {
        instrumentation.runOnMainSync { entry.session().lock() }
        // Closing the index leaves work queued on the main thread. It has to run before the
        // files it points at are deleted, or Room reopens a vault that is no longer there and
        // brings the whole process down with it.
        Thread.sleep(150)
        instrumentation.runOnMainSync {
            entry.store().destroy()
            KeystoreBinding().delete()
            context.getSharedPreferences("obscura.lockout", Context.MODE_PRIVATE).edit().clear().commit()
            entry.session().reload()
        }
    }

    private fun waitForLock(timeoutMs: Long = 5_000): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (entry.session().state.value is VaultState.Locked) return true
            Thread.sleep(100)
        }
        return false
    }

    private fun unlockedVaultInForeground(): ActivityScenario<MainActivity> {
        wipe()
        runBlocking { entry.session().create("lantern orbit velvet canyon mosaic".toCharArray()) }
        assertTrue(entry.session().state.value is VaultState.Unlocked)
        return ActivityScenario.launch(MainActivity::class.java)
    }

    @Before
    fun wake() {
        TestScreen.wake()
    }

    /**
     * These tests turn the screen off on purpose and shorten the auto-lock delay, both of which
     * are shared state. Left as they are, nothing after them can bring an activity up, and any
     * test that takes more than half a second has its vault locked out from under it.
     */
    @After
    fun putTheDeviceBack() {
        entry.autoLock().delayMs = AutoLock.DEFAULT_DELAY_MS
        wake()
    }

    @After
    fun tearDown() {
        entry.autoLock().delayMs = AutoLock.DEFAULT_DELAY_MS
        wake()
        wipe()
    }

    @Test
    fun screenOffLocksImmediately() {
        unlockedVaultInForeground().use {
            TestScreen.sleep()
            assertTrue("Vault should lock when the screen turns off", waitForLock())
        }
    }

    @Test
    fun leavingTheAppLocksAfterTheDelay() {
        entry.autoLock().delayMs = 500
        unlockedVaultInForeground().use {
            shell("input keyevent KEYCODE_HOME")
            assertTrue("Vault should lock after leaving the app", waitForLock())
        }
    }

    /** Activity first, then unlock: so the app's own onStart can't race the test's. */
    private fun foregroundThenUnlock(): ActivityScenario<MainActivity> {
        wipe()
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        instrumentation.waitForIdleSync()
        runBlocking { entry.session().create("lantern orbit velvet canyon mosaic".toCharArray()) }
        assertTrue(entry.session().state.value is VaultState.Unlocked)
        return scenario
    }

    /**
     * A lock that came due while long work held the vault open must survive the user coming
     * back. This is the system-picker case: the picker holds the vault open, the lock falls due
     * behind it, and returning used to wipe it, leaving the vault unlocked for good.
     */
    @Test
    fun aLockThatFellDueWhileHeldSurvivesComingBack() {
        val autoLock = entry.autoLock()
        autoLock.delayMs = 500
        foregroundThenUnlock().use {
            autoLock.hold() // what the file picker and a running import do
            try {
                instrumentation.runOnMainSync { autoLock.onStop(FakeOwner) }
                Thread.sleep(1_200) // the lock falls due behind the picker
                instrumentation.runOnMainSync { autoLock.onStart(FakeOwner) } // the user comes back
                assertTrue("still unlocked while the work runs", entry.session().state.value is VaultState.Unlocked)
                assertTrue("but a lock is still owed", autoLock.isLockDeferred)
            } finally {
                autoLock.release() // the picker closed, or the import finished
            }
            assertTrue("locks as soon as the work ends", waitForLock(3_000))
        }
    }

    /** Screen off while work holds the vault open: it locks the moment that work ends. */
    @Test
    fun screenOffWhileHeldLocksWhenTheWorkEnds() {
        val autoLock = entry.autoLock()
        autoLock.delayMs = 60_000
        foregroundThenUnlock().use {
            autoLock.hold()
            try {
                TestScreen.sleep()
                Thread.sleep(1_000)
                assertTrue("held open while the work runs", entry.session().state.value is VaultState.Unlocked)
                wake()
                instrumentation.runOnMainSync { autoLock.onStart(FakeOwner) }
            } finally {
                autoLock.release()
            }
            assertTrue("the screen went off, so it still locks", waitForLock(3_000))
        }
    }

    /**
     * Screen off while work holds the vault open: the lock screen goes up at once, even though the
     * work keeps its keys. Unlocking again shows the vault and settles the lock, so the work
     * ending later doesn't lock the vault in the user's face.
     */
    @Test
    fun screenOffWhileHeldCoversTheVaultUntilUnlocked() {
        val autoLock = entry.autoLock()
        autoLock.delayMs = 60_000
        val session = entry.session()
        foregroundThenUnlock().use {
            autoLock.hold()
            try {
                TestScreen.sleep()
                Thread.sleep(1_000)
                assertTrue("the work keeps its keys", session.state.value is VaultState.Unlocked)
                assertTrue("but the lock screen is up", session.covered.value)
                wake()
                instrumentation.runOnMainSync { autoLock.onStart(FakeOwner) }
                assertTrue("still covered on the way back", session.covered.value)
                val result = runBlocking { session.unlockWithPassphrase("lantern orbit velvet canyon mosaic".toCharArray()) }
                assertTrue("unlocking works: $result", result is com.shahaabapps.obscura.vault.UnlockResult.Success)
                assertTrue("the vault shows again", !session.covered.value)
                assertTrue("the same vault, still open", session.state.value is VaultState.Unlocked)
                instrumentation.waitForIdleSync()
                assertTrue("the lock is settled", !autoLock.isLockDeferred)
            } finally {
                autoLock.release()
            }
            Thread.sleep(1_000)
            assertTrue("the work ending doesn't lock a vault the user just unlocked", session.state.value is VaultState.Unlocked)
        }
    }

    /** Covered, and the work ends before the user is back: the vault really locks. */
    @Test
    fun aCoveredVaultLocksWhenTheWorkEnds() {
        val autoLock = entry.autoLock()
        autoLock.delayMs = 500
        val session = entry.session()
        foregroundThenUnlock().use {
            autoLock.hold()
            try {
                instrumentation.runOnMainSync { autoLock.onStop(FakeOwner) }
                Thread.sleep(1_200)
                assertTrue("covered once the delay ran out", session.covered.value)
                assertTrue("the work keeps its keys", session.state.value is VaultState.Unlocked)
            } finally {
                autoLock.release()
            }
            assertTrue("locks as soon as the work ends", waitForLock(3_000))
            assertTrue("nothing left covered", !session.covered.value)
        }
    }

    /**
     * Save copy, with the auto-lock delay running out while the save picker is up (0.20.1 lost
     * the copy). The lock screen comes up on the way back, but the copy is still written behind
     * it, and the vault locks once it's done.
     */
    @Test
    fun aSlowSavePickerStillSavesTheCopy() {
        val autoLock = entry.autoLock()
        autoLock.delayMs = 500
        val session = entry.session()
        foregroundThenUnlock().use {
            val bytes = ByteArray(200_000) { (it * 31).toByte() }
            val file = runBlocking {
                session.openVault!!.files.put(bytes.inputStream(), com.shahaabapps.obscura.vault.IncomingFile("IMG_0001.jpg", "image/jpeg", 1_700_000_000_000))
            }
            val out = java.io.File(context.cacheDir, "saved-copy.jpg").apply { delete() }
            lateinit var gallery: com.shahaabapps.obscura.ui.gallery.GalleryViewModel
            instrumentation.runOnMainSync {
                gallery = com.shahaabapps.obscura.ui.gallery.GalleryViewModel(
                    session, entry.gallerySettings(), entry.exportManager(), entry.shareGrants(), autoLock,
                )
                gallery.beginPicking() // Save copy opens the save picker
                autoLock.onStop(FakeOwner)
            }
            Thread.sleep(1_200) // the user takes their time in the picker
            instrumentation.runOnMainSync {
                autoLock.onStart(FakeOwner)
                gallery.exportFile(android.net.Uri.fromFile(out), file) // the picker returns
            }
            try {
                val end = System.currentTimeMillis() + 10_000
                while (!entry.exportManager().progress.value.finished && System.currentTimeMillis() < end) Thread.sleep(100)
                val progress = entry.exportManager().progress.value
                assertTrue("the copy was saved: $progress", progress.exported == 1)
                assertTrue("the copy is whole", out.readBytes().contentEquals(bytes))
                assertTrue("then the lock that fell due happens", waitForLock(3_000))
            } finally {
                out.delete()
                entry.exportManager().reset()
            }
        }
    }

    /** Stands in for the process lifecycle owner, so leaving and returning can be driven exactly. */
    private object FakeOwner : androidx.lifecycle.LifecycleOwner {
        override val lifecycle = androidx.lifecycle.LifecycleRegistry(this)
    }
}
