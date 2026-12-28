package com.shahaabapps.obscura

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.vault.Album
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.ShredUndo
import com.shahaabapps.obscura.vault.VaultFile
import com.shahaabapps.obscura.vault.VaultState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** A shred can be taken back for a few seconds, and never survives a lock. */
@RunWith(AndroidJUnit4::class)
class ShredUndoTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fixture = VideoLengthFixture
    private val entry get() = fixture.entry
    private val session get() = entry.session()
    private val undo get() = entry.shredUndo()
    private val vault get() = session.openVault!!

    @Before
    fun setUp() {
        fixture.wipe()
        runBlocking { session.create(fixture.PASSPHRASE.toCharArray()) }
    }

    @After
    fun tearDown() {
        undo.windowMs = ShredUndo.WINDOW_MS
        undo.lockWaitMs = ShredUndo.LOCK_WAIT_MS
        fixture.wipe()
    }

    private fun seal(n: Int): List<VaultFile> = runBlocking {
        (1..n).map { i -> vault.files.put(ByteArray(500) { (it * i).toByte() }.inputStream(), IncomingFile("f$i.bin", "application/octet-stream", i.toLong())) }
    }

    private fun shred(files: List<VaultFile>) = runBlocking { withContext(Dispatchers.Main) { undo.shred(files) } }
    private fun blobs() = entry.store().blobDir.walkTopDown().count { it.isFile }
    private fun rows() = runBlocking { vault.database.files().count() }
    private fun waiting() = runBlocking { vault.database.shredding().count() }
    private fun until(what: String, test: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!test()) {
            assertTrue(what, System.currentTimeMillis() < end)
            Thread.sleep(50)
        }
    }

    @Test
    fun undoBringsEverythingBackAsItWas() = runBlocking {
        val files = seal(120)
        val db = vault.database
        db.albums().insert(Album("a1", "Kept", 0, 1))
        db.albums().insert(Album("a2", "Deleted meanwhile", 0, 1))
        db.files().setAlbum(files[0].id, "a1")
        db.files().setAlbum(files[1].id, "a2")
        db.files().setFavorite(files[0].id, true)
        db.embeddings().putIfPresent(files[0].id, byteArrayOf(1, 2, 3))
        db.positions().put(files[0].id, 42_000)
        val before = blobs()

        assertEquals(120, shred(files))
        assertEquals("gone from every list at once", 0, rows())
        assertEquals("but not destroyed yet", before, blobs())
        assertEquals(120, undo.pending.value!!.count)

        db.albums().delete("a2")
        undo.undo(undo.pending.value!!.id)
        until("all back") { rows() == 120 }
        until("nothing left waiting") { waiting() == 0 }
        val back = db.files().get(files[0].id)!!
        assertTrue(back.favorite)
        assertEquals("a1", back.albumId)
        assertNull("not put back into an album that's gone", db.files().get(files[1].id)!!.albumId)
        assertNotNull(db.embeddings().vector(files[0].id))
        assertEquals(42_000L, db.positions().all().single().positionMs)
        assertArrayEquals(ByteArray(500) { it.toByte() }, vault.files.open(back).use { it.readBytes() })
        assertNull(undo.pending.value)
    }

    @Test
    fun whenTheTimeRunsOutNothingIsLeft() = runBlocking {
        undo.windowMs = 1_000
        val files = seal(70)
        vault.database.positions().put(files[0].id, 42_000)
        shred(files)
        assertEquals(70, blobs())
        until("contents destroyed") { blobs() == 0 }
        until("rows and keys destroyed") { waiting() == 0 }
        assertTrue(vault.database.positions().all().isEmpty())
        assertNull(undo.pending.value)
        assertEquals(0, rows())
    }

    @Test
    fun aSecondShredEndsTheFirstOnesTime() {
        val files = seal(2)
        shred(files.take(1))
        shred(files.drop(1))
        assertEquals("the first is destroyed", 1, blobs())
        undo.undo(undo.pending.value!!.id)
        until("only the second comes back") { rows() == 1 }
        assertNotNull(runBlocking { vault.database.files().get(files[1].id) })
    }

    /** Asked again for a file already on its way out, from a list a moment behind. */
    @Test
    fun shreddingTheSameFilesAgainLeavesTheUndo() {
        val files = seal(2)
        shred(files.take(1))
        val first = undo.pending.value!!
        assertEquals(0, shred(files.take(1)))
        assertEquals("not destroyed early", 2, blobs())
        assertEquals("still offered", first, undo.pending.value)
        undo.undo(first.id)
        until("back") { rows() == 2 }
        until("the undo is over") { undo.undone.value == first.id }
        Thread.sleep(200)
        // Nothing still holds the vault open.
        instrumentation.runOnMainSync { undo.lockNow() }
        assertTrue(session.state.value is VaultState.Locked)
    }

    @Test
    fun aBackupIsNotReadiedFromAVaultThatHasClosed() {
        shred(seal(2))
        val was = vault
        instrumentation.runOnMainSync { session.lock() }
        var copied = false
        val result = runCatching { runBlocking { undo.settled(was) { copied = true } } }
        assertTrue(result.isFailure)
        assertEquals(false, copied)
    }

    @Test
    fun theLockButtonDestroysThemFirst() {
        shred(seal(3))
        instrumentation.runOnMainSync { undo.lockNow() }
        until("locked") { session.state.value is VaultState.Locked }
        assertEquals(0, blobs())
        assertNull(undo.pending.value)
    }

    /** The lock button pressed while a big shred is still taking files out of the index. */
    @Test
    fun theLockButtonWaitsForAShredStillUnderWay() {
        val files = seal(120)
        var pressed = false
        val taken = runBlocking {
            undo.shred(files) { if (!pressed) { pressed = true; instrumentation.runOnMainSync { undo.lockNow() } } }
        }
        assertEquals("every file asked for", 120, taken)
        until("locked") { session.state.value is VaultState.Locked }
        assertEquals(0, blobs())
    }

    /** Destroying a great many files can't keep the vault open behind the lock screen for long. */
    @Test
    fun theLockButtonLeavesALongClearUpToTheNextUnlock() {
        undo.lockWaitMs = 0
        shred(seal(400))
        instrumentation.runOnMainSync { undo.lockNow() }
        until("locked") { session.state.value is VaultState.Locked }
        assertTrue("some were still to be destroyed", blobs() > 0)
        assertTrue(runBlocking { session.unlockWithPassphrase(fixture.PASSPHRASE.toCharArray()) } == com.shahaabapps.obscura.vault.UnlockResult.Success)
        assertEquals("none come back", 0, rows())
        until("destroyed on unlocking") { blobs() == 0 && waiting() == 0 }
    }

    /** A second shred waits for the first to be destroyed; the lock button doesn't wait for all of it. */
    @Test
    fun theLockButtonIsNotHeldUpByAnEarlierShred() {
        val files = seal(1_500)
        shred(files.drop(1))
        undo.lockWaitMs = 0
        val second = Thread { runBlocking { undo.shred(files.take(1)) } }.apply { start() }
        until("the first is being destroyed") { blobs() < 1_490 }
        instrumentation.runOnMainSync { undo.lockNow() }
        second.join()
        until("locked") { session.state.value is VaultState.Locked }
        assertTrue("locked before the first was all destroyed", blobs() > 0)
        assertTrue(runBlocking { session.unlockWithPassphrase(fixture.PASSPHRASE.toCharArray()) } == com.shahaabapps.obscura.vault.UnlockResult.Success)
        assertEquals("both shreds were seen through", 0, rows())
        until("destroyed on unlocking") { blobs() == 0 && waiting() == 0 }
    }

    @Test
    fun undoBringsBackOnlyItsOwnFiles() {
        val files = seal(2)
        shred(files.take(1))
        undo.undo(undo.pending.value!!.id)
        until("back") { rows() == 2 }
        // Left behind by a shred that failed to finish.
        runBlocking { vault.database.shredding().setAside(listOf(files[0].id)) }
        shred(files.drop(1))
        undo.undo(undo.pending.value!!.id)
        until("the second is back") { rows() == 1 }
        assertNotNull(runBlocking { vault.database.files().get(files[1].id) })
    }

    @Test
    fun theLockScreenGoingUpDestroysThem() {
        shred(seal(3))
        session.cover()
        until("destroyed under the lock screen") { blobs() == 0 }
        assertNull(undo.pending.value)
    }

    /** A panic lock waits for nothing; what was shredded must still never come back. */
    @Test
    fun aPanicLockLeavesThemToTheNextUnlock() {
        shred(seal(3))
        instrumentation.runOnMainSync { session.lock() }
        until("no longer undoable") { undo.pending.value == null }
        assertTrue(runBlocking { session.unlockWithPassphrase(fixture.PASSPHRASE.toCharArray()) } == com.shahaabapps.obscura.vault.UnlockResult.Success)
        assertEquals(0, rows())
        until("destroyed on unlocking") { blobs() == 0 && waiting() == 0 }
    }
}
