package com.shahaabapps.obscura.duplicates

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.VideoLengthFixture
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.VaultState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * E2E finding, 0.21.0 pass: the vault locking (screen off, Home with Instantly, panic) while
 * Duplicates is shredding. shredMarked() has no try/catch and takes no hold, so the next
 * dao.delete() reopens the closed index with the wiped key and the
 * SQLiteNotADatabaseException kills the app (FATAL EXCEPTION: main). The row of the file being
 * shredded can already be gone while its blob stays: an orphan nobody can see or free.
 */
@RunWith(AndroidJUnit4::class)
class DuplicatesShredLockTest {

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

    @Test
    fun lockingWhileShreddingDuplicatesNeitherCrashesNorOrphansBlobs() {
        // 150 files sealed twice: 150 exact-copy groups, one extra each marked to shred.
        runBlocking {
            val files = session.openVault!!.files
            repeat(150) { i ->
                val bytes = ByteArray(64 * 1024) { (it * 31 + i * 7).toByte() }
                files.put(bytes.inputStream(), IncomingFile("doc-$i.bin", "application/octet-stream", 1_700_000_000_000 + i))
                files.put(bytes.inputStream(), IncomingFile("doc-$i copy.bin", "application/octet-stream", 1_700_000_500_000 + i))
            }
        }
        lateinit var vm: DuplicatesViewModel
        instrumentation.runOnMainSync { vm = DuplicatesViewModel(session, fixture.entry.shredUndo()) }
        val end = System.currentTimeMillis() + 30_000
        while (vm.ui.value !is DuplicatesUi.Results && System.currentTimeMillis() < end) Thread.sleep(50)
        val results = vm.ui.value as DuplicatesUi.Results
        assertEquals(150, results.marked.size)

        instrumentation.runOnMainSync { vm.shredMarked() }
        // Lock part way through, as the screen going off would.
        while ((vm.ui.value as? DuplicatesUi.Shredding)?.done.let { it == null || it < 5 } &&
            vm.ui.value !is DuplicatesUi.Done && System.currentTimeMillis() < end
        ) Thread.sleep(5)
        instrumentation.runOnMainSync { session.lock() }
        Thread.sleep(2_000) // a crash on the main thread would end the run here

        assertTrue(session.state.value is VaultState.Locked)
        runBlocking { session.unlockWithPassphrase(VideoLengthFixture.PASSPHRASE.toCharArray()) }
        val vault = session.openVault!!
        // What had been taken when the lock came is destroyed on unlocking.
        while (runBlocking { vault.database.shredding().count() } > 0 && System.currentTimeMillis() < end) Thread.sleep(50)
        Thread.sleep(300)
        val rows = runBlocking { vault.database.files().count() }
        val blobs = vault.store.blobDir.walkTopDown().count(File::isFile)
        assertEquals("every blob still has its row (no orphans)", rows, blobs)
        assertTrue("every original is still there", rows >= 150)
    }
}
