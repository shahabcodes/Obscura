package com.shahaabapps.obscura

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.ui.organize.AlbumsViewModel
import com.shahaabapps.obscura.vault.FileStore
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.UnlockResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Locking while files are being added to an album stops the work; it never takes the app down. */
@RunWith(AndroidJUnit4::class)
class AlbumLockTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fixture = VideoLengthFixture
    private val session get() = fixture.entry.session()

    @Before
    fun setUp() {
        fixture.wipe()
        runBlocking { session.create(fixture.PASSPHRASE.toCharArray()) }
    }

    @After
    fun tearDown() = fixture.wipe()

    @Test
    fun lockingWhileANewAlbumFillsDoesNotCrash() = runBlocking {
        val file = session.openVault!!.files.put("x".toByteArray().inputStream(), IncomingFile("a.txt", "text/plain", 1))
        // Ids that aren't there cost the index the same work, without sealing thousands of files.
        val ids = List(20_000) { FileStore.newId() }
        for (wait in listOf(0L, 5, 20, 60, 150)) {
            val model = AlbumsViewModel(session)
            instrumentation.runOnMainSync { model.create("Filling", 0, ids) }
            Thread.sleep(wait)
            instrumentation.runOnMainSync { session.lock() }
            // An error in the work would end the process here.
            Thread.sleep(700)
            assertTrue(session.unlockWithPassphrase(fixture.PASSPHRASE.toCharArray()) == UnlockResult.Success)
        }
        assertNotNull(session.openVault!!.database.files().get(file.id))
    }

    /** A panic lock waits for a write asked for by a screen only as long as the write takes. */
    @Test
    fun lockingDuringAWriteFromAScreenIsQuick() {
        val vault = session.openVault!!
        val writing = CountDownLatch(1)
        var done = false
        CoroutineScope(Dispatchers.Main).launch {
            vault.whileOpen {
                withContext(Dispatchers.IO) {
                    writing.countDown()
                    Thread.sleep(200)
                    done = true
                }
            }
        }
        assertTrue(writing.await(5, TimeUnit.SECONDS))
        var took = 0L
        instrumentation.runOnMainSync {
            val from = SystemClock.elapsedRealtime()
            session.lock()
            took = SystemClock.elapsedRealtime() - from
        }
        assertTrue("the write finished first", done)
        assertTrue("locking took $took ms", took < 1_200)
    }

    @Test
    fun aNewAlbumGetsEveryFilePicked() = runBlocking {
        val vault = session.openVault!!
        val files = (1..3).map { vault.files.put("x$it".toByteArray().inputStream(), IncomingFile("$it.txt", "text/plain", it.toLong())) }
        instrumentation.runOnMainSync { AlbumsViewModel(session).create("Trip", 0, files.map { it.id }) }
        val end = System.currentTimeMillis() + 5_000
        while (vault.database.files().all().any { it.albumId == null } && System.currentTimeMillis() < end) Thread.sleep(50)
        val album = vault.database.albums().all().single()
        assertEquals(listOf(album.id), vault.database.files().all().map { it.albumId }.distinct())
    }
}
