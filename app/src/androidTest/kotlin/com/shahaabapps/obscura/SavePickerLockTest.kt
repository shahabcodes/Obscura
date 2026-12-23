package com.shahaabapps.obscura

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.crypto.KeystoreBinding
import com.shahaabapps.obscura.ui.recovery.RecoveryPdfViewModel
import com.shahaabapps.obscura.vault.AutoLock
import com.shahaabapps.obscura.vault.VaultEntryPoint
import com.shahaabapps.obscura.vault.VaultState
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The recovery-key PDF save, with the auto-lock delay running out while the save picker is up
 * (0.20.1 locked the vault before the PDF was written). Companion to
 * AutoLockTest.aSlowSavePickerStillSavesTheCopy, which covers the gallery's Save copy.
 */
@RunWith(AndroidJUnit4::class)
class SavePickerLockTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val entry get() = EntryPointAccessors.fromApplication(context, VaultEntryPoint::class.java)

    private val pdfPassword = "Paper Kite River 4821"
    private val recoveryKey = "ABCD-EFGH-JKMN-PQRS-TVWX-YZ23-4567-89AB"

    private fun wipe() {
        instrumentation.runOnMainSync { entry.session().lock() }
        Thread.sleep(150) // see AutoLockTest.wipe: let Room's queued close run first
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

    private fun foregroundThenUnlock(): ActivityScenario<MainActivity> {
        wipe()
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        instrumentation.waitForIdleSync()
        runBlocking { entry.session().create("lantern orbit velvet canyon mosaic".toCharArray()) }
        assertTrue(entry.session().state.value is VaultState.Unlocked)
        return scenario
    }

    @Before
    fun wake() {
        TestScreen.wake()
    }

    @After
    fun tearDown() {
        entry.autoLock().delayMs = AutoLock.DEFAULT_DELAY_MS
        wake()
        wipe()
    }

    /** Opens the password sheet, fills it in and gets past ready(): the picker's hold is taken. */
    private fun readyToPick(): RecoveryPdfViewModel {
        lateinit var vm: RecoveryPdfViewModel
        instrumentation.runOnMainSync {
            vm = RecoveryPdfViewModel(context, entry.session(), entry.autoLock())
            vm.open()
            vm.onPassword(pdfPassword)
            vm.onConfirm(pdfPassword)
        }
        assertTrue("the password sheet accepts the password", runBlocking { vm.ready() })
        instrumentation.waitForIdleSync() // hold() posts to the main thread
        return vm
    }

    /** The user leaves for the picker and stays there past the auto-lock delay. */
    private fun slowPick() {
        instrumentation.runOnMainSync { entry.autoLock().onStop(FakeOwner) }
        Thread.sleep(1_200)
    }

    @Test
    fun aSlowRecoveryPdfPickStillSavesThePdf() {
        entry.autoLock().delayMs = 500
        foregroundThenUnlock().use {
            val out = File(context.cacheDir, "recovery-key.pdf").apply { delete() }
            val vm = readyToPick()
            slowPick()
            instrumentation.runOnMainSync {
                entry.autoLock().onStart(FakeOwner) // the picker returns, past the usual delay
                vm.save(Uri.fromFile(out), recoveryKey)
            }
            val end = System.currentTimeMillis() + 15_000
            while (!vm.state.value.saved && vm.state.value.error == null && System.currentTimeMillis() < end) Thread.sleep(100)
            assertTrue("the PDF was saved: ${vm.state.value}", vm.state.value.saved)
            val bytes = out.readBytes()
            assertTrue("a PDF", String(bytes, 0, 5, Charsets.ISO_8859_1) == "%PDF-")
            assertTrue("the whole PDF", String(bytes, Charsets.ISO_8859_1).trimEnd().endsWith("%%EOF"))
            assertTrue("encrypted", String(bytes, Charsets.ISO_8859_1).contains("/Encrypt"))
            assertFalse("the key isn't in the clear", String(bytes, Charsets.ISO_8859_1).contains(recoveryKey))
            // Time in Obscura's own picker isn't time away: the key screen stays, so the key the
            // user was just given can't vanish behind a lock screen.
            Thread.sleep(500)
            assertTrue("still open after the picker", entry.session().state.value is VaultState.Unlocked)
            assertFalse("and not covered", entry.session().covered.value)
            instrumentation.runOnMainSync { entry.autoLock().onStop(FakeOwner) } // leaving the app for real
            assertTrue("then the usual delay locks: no hold left behind", waitForLock(3_000))
            out.delete()
        }
    }

    @Test
    fun aSlowRecoveryPdfPickThatIsCancelledLeavesNoHold() {
        entry.autoLock().delayMs = 500
        foregroundThenUnlock().use {
            val vm = readyToPick()
            slowPick()
            instrumentation.runOnMainSync {
                entry.autoLock().onStart(FakeOwner)
                vm.save(null, recoveryKey) // the user backed out of the picker
            }
            Thread.sleep(500)
            assertTrue("back from the picker, still open", entry.session().state.value is VaultState.Unlocked)
            instrumentation.runOnMainSync { entry.autoLock().onStop(FakeOwner) }
            assertTrue("the picker's hold went back: leaving locks on the usual delay", waitForLock(3_000))
        }
    }

    @Test
    fun aQuickCancelledRecoveryPdfPickLeavesNoHold() {
        entry.autoLock().delayMs = 500
        foregroundThenUnlock().use {
            val vm = readyToPick()
            instrumentation.runOnMainSync { vm.save(null, recoveryKey) } // straight back out
            instrumentation.waitForIdleSync()
            assertTrue("still open while on screen", entry.session().state.value is VaultState.Unlocked)
            instrumentation.runOnMainSync { entry.autoLock().onStop(FakeOwner) } // then leaves the app
            assertTrue("the background timer locks: no hold was left behind", waitForLock(3_000))
        }
    }

    private object FakeOwner : androidx.lifecycle.LifecycleOwner {
        override val lifecycle = androidx.lifecycle.LifecycleRegistry(this)
    }
}
