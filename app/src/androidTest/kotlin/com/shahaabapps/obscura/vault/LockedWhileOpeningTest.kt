package com.shahaabapps.obscura.vault

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.VideoLengthFixture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Locking asked for in the second a vault takes to open must win, whenever in it that falls. */
@RunWith(AndroidJUnit4::class)
class LockedWhileOpeningTest {
    private val fixture = VideoLengthFixture
    private val session get() = fixture.entry.session()
    private val decoy = "harbour lantern thicket pebble"
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Before
    fun setUp() {
        fixture.wipe()
        runBlocking {
            session.create(fixture.PASSPHRASE.toCharArray())
            session.removeDecoy()
            assertEquals(UnlockResult.Success, session.createDecoy(decoy.toCharArray(), null))
        }
    }

    @After
    fun tearDown() = fixture.wipe()

    private fun open(passphrase: String, afterMs: Long, lock: () -> Unit): UnlockResult = runBlocking {
        val unlock = async(Dispatchers.Default) { session.unlockWithPassphrase(passphrase.toCharArray()) }
        delay(afterMs)
        lock()
        unlock.await()
    }

    @Test
    fun aLockAtAnyPointOfAnUnlockLeavesItLocked() {
        for (ms in listOf(5L, 40L, 120L, 250L, 400L, 700L)) {
            instrumentation.runOnMainSync { session.lock() }
            open(fixture.PASSPHRASE, ms) { instrumentation.runOnMainSync { session.lock() } }
            assertNull("open after a lock $ms ms in", session.openVault)
        }
        // And the next unlock, with nothing in its way, opens.
        assertEquals(UnlockResult.Success, runBlocking { session.unlockWithPassphrase(fixture.PASSPHRASE.toCharArray()) })
        assertEquals(0, runBlocking { session.openVault!!.database.files().count() })
    }

    /** The screen going off over running work covers rather than locks: the other vault mustn't open either. */
    @Test
    fun coveringDuringASwitchKeepsTheOtherVaultShut() {
        for (ms in listOf(5L, 60L)) {
            runBlocking { session.unlockWithPassphrase(fixture.PASSPHRASE.toCharArray()) }
            instrumentation.runOnMainSync { session.cover() }
            val result = open(decoy, ms) { instrumentation.runOnMainSync { session.cover() } }
            if (result is UnlockResult.Success) continue // it had already opened, and is covered
            assertTrue("$result", session.openVault?.isDecoy != true)
        }
    }

    @Test
    fun aPanicFlipDuringAnUnlockLeavesItLocked() {
        instrumentation.runOnMainSync { session.lock() }
        open(fixture.PASSPHRASE, 30) { fixture.entry.panicLock().trigger(); instrumentation.waitForIdleSync() }
        assertNull(session.openVault)
    }

    @Test
    fun switchingVaultsStillWorks() = runBlocking {
        for (phrase in listOf(decoy, fixture.PASSPHRASE, decoy)) {
            instrumentation.runOnMainSync { session.cover() }
            assertEquals(UnlockResult.Success, session.unlockWithPassphrase(phrase.toCharArray()))
            assertEquals(phrase == decoy, session.openVault!!.isDecoy)
        }
    }
}
