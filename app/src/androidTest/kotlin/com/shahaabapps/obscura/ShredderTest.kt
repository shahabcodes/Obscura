package com.shahaabapps.obscura

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shahaabapps.obscura.vault.IncomingFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Shredding outlives the screen that started it: the lock screen coming up closes every screen,
 * which used to cancel a long shred part way and leave the rest without a word.
 */
@RunWith(AndroidJUnit4::class)
class ShredderTest {

    private val fixture = VideoLengthFixture
    private val session get() = fixture.entry.session()

    @Before
    fun setUp() {
        fixture.wipe()
        runBlocking { session.create(VideoLengthFixture.PASSPHRASE.toCharArray()) }
    }

    @After
    fun tearDown() = fixture.wipe()

    private fun blobCount(): Int =
        fixture.entry.store().blobDir.walkTopDown().count { it.isFile }

    @Test
    fun closingTheScreenThatStartedAShredDoesntStopIt() = runBlocking {
        val vault = session.openVault!!
        val files = (1..300).map { i ->
            vault.files.put(ByteArray(2_000) { (it * i).toByte() }.inputStream(), IncomingFile("f$i.bin", "application/octet-stream", i.toLong()))
        }
        val before = blobCount()
        // Stands in for a screen's own scope, cancelled when the lock screen pops it.
        val screen = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        screen.launch { fixture.entry.shredder().shred(files) { done -> if (done >= 50) screen.cancel() } }
        val end = System.currentTimeMillis() + 30_000
        while (vault.database.files().count() > 0 && System.currentTimeMillis() < end) Thread.sleep(100)
        Thread.sleep(500)
        assertEquals("every file shredded, though its screen went away", 0, vault.database.files().count())
        assertEquals("and every sealed copy with it", before - 300, blobCount())
    }
}
