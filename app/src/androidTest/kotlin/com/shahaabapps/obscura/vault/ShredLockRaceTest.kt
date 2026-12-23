package com.shahaabapps.obscura.vault

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.VideoLengthFixture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * E2E finding, 0.21.0 follow-up pass: a panic lock landing while Shredder is between batches can
 * leave a whole batch of sealed blobs whose index rows are already gone (seen on the device as
 * rows=3600 blobs=3650 after a gallery Shred + face-down). Room 2.6's withTransaction commits,
 * then calls inTransaction() on openHelper.writableDatabase, which reopens the now-closed index
 * with the wiped key and throws SQLiteNotADatabaseException. Shredder reads that as "rolled back"
 * and skips dropContents for a batch that actually committed.
 *
 * Race-dependent, so it locks at many different moments and asserts no orphan in any round.
 */
@OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class ShredLockRaceTest {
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
    fun lockingAtAnyMomentOfAShredLeavesNoOrphanBlobs() {
        val rounds = InstrumentationRegistry.getArguments().getString("rounds")?.toInt() ?: 25
        val report = StringBuilder()
        var orphansTotal = 0
        var writeFailures = 0
        for (round in 0 until rounds) {
            if (session.openVault == null) runBlocking { session.unlockWithPassphrase(VideoLengthFixture.PASSPHRASE.toCharArray()) }
            val vault = session.openVault!!
            runBlocking {
                repeat(400) { i ->
                    val bytes = ByteArray(2048) { (it + i * 3 + round * 101).toByte() }
                    vault.files.put(bytes.inputStream(), IncomingFile("r$round-$i.bin", "application/octet-stream", 1_700_000_000_000 + i))
                }
            }
            val targets = runBlocking { vault.database.files().all() }
            val delayMs = 5L + (round * 7L) % 120L
            val done = java.util.concurrent.CountDownLatch(1)
            GlobalScope.launch(Dispatchers.Default) {
                runCatching { fixture.entry.shredder().shred(targets) }
                done.countDown()
            }
            Thread.sleep(delayMs)
            instrumentation.runOnMainSync { session.lock() }
            done.await()
            Thread.sleep(300)
            runBlocking { session.unlockWithPassphrase(VideoLengthFixture.PASSPHRASE.toCharArray()) }
            val v = session.openVault!!
            val rowIds = runBlocking { v.database.files().all() }.map { it.id }.toSet()
            val blobIds = v.store.blobDir.walkTopDown().filter(File::isFile).map { it.name }.toSet()
            val orphans = (blobIds - rowIds).size
            val missing = (rowIds - blobIds).size
            // After unlocking again the vault must take writes: shred what's left (also the clean
            // slate for the next round).
            val write = runCatching { runBlocking { fixture.entry.shredder().shred(v.database.files().all()) } }
            val writeOk = write.isSuccess
            report.append("round=$round delay=$delayMs rows=${rowIds.size} blobs=${blobIds.size} orphans=$orphans missing=$missing writeAfterUnlock=${if (writeOk) "ok" else "FAILED " + write.exceptionOrNull()}\n")
            orphansTotal += orphans + missing
            if (!writeOk) { writeFailures++; break }
            v.store.blobDir.walkTopDown().filter(File::isFile).forEach { it.delete() }
        }
        println("SHREDRACE\n$report")
        assertEquals("writes failing after unlock:\n$report", 0, writeFailures)
        assertEquals("blobs without rows or rows without blobs, summed over rounds:\n$report", 0, orphansTotal)
    }
}
