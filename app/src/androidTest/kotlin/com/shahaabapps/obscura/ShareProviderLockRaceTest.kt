package com.shahaabapps.obscura

import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.vault.UnlockResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference

/**
 * A receiving app reads a share link at the very moment the vault locks. On a real phone this
 * is what happens when Obscura is frozen in the background with a picked share: the screen-off
 * broadcast is queued for the frozen process, and the receiving app's read is what thaws it, so
 * the read and the lock run together (one on a binder thread, one on the main thread).
 *
 * A link that dies under the reader must look like a dead link (null / FileNotFoundException),
 * never an SQLite error from an index that was closed and wiped mid-query, and the lock must
 * not leave the index reopened behind it.
 */
@RunWith(AndroidJUnit4::class)
class ShareProviderLockRaceTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val entry get() = VideoLengthFixture.entry
    private val resolver get() = instrumentation.targetContext.contentResolver

    @Before
    fun setUp() {
        TestScreen.wake()
        VideoLengthFixture.wipe()
        runBlocking { VideoLengthFixture.create() }
    }

    @After
    fun tearDown() {
        entry.shareGrants().revokeAll()
        VideoLengthFixture.wipe()
    }

    private fun link(): Uri = runBlocking {
        val beach = entry.session().openVault!!.database.files().observeAll().first().single { it.name == "beach.jpg" }
        var uri: Uri? = null
        instrumentation.runOnMainSync { uri = entry.shareGrants().grant(listOf(beach)).single() }
        uri!!
    }

    @Test
    fun aReadRacingTheLockSeesADeadLinkNotADatabaseError() {
        val unexpected = mutableListOf<String>()
        var served = 0
        var dead = 0
        repeat(ROUNDS) { round ->
            if (entry.session().openVault == null) runBlocking {
                assertEquals(UnlockResult.Success, entry.session().unlockWithPassphrase(VideoLengthFixture.PASSPHRASE.toCharArray()))
            }
            val uri = link()
            val go = CountDownLatch(1)
            val outcome = AtomicReference<String>()
            val reader = Thread {
                go.await()
                outcome.set(
                    try {
                        resolver.query(uri, null, null, null, null).use { c -> if (c != null && c.moveToFirst()) "served" else "dead" }
                    } catch (e: FileNotFoundException) {
                        "dead"
                    } catch (e: Throwable) {
                        "ERROR ${e.javaClass.simpleName}: ${e.message}"
                    },
                )
            }
            reader.start()
            // Stagger the lock against the read a little differently each round.
            instrumentation.runOnMainSync {
                go.countDown()
                val spin = System.nanoTime() + (round % 5) * 200_000L
                while (System.nanoTime() < spin) Unit
                entry.session().lock()
            }
            reader.join(10_000)
            when (val o = outcome.get()) {
                "served" -> served++
                "dead" -> dead++
                else -> unexpected += "round $round: $o"
            }
        }
        Log.i("ShareRace", "served=$served dead=$dead unexpected=${unexpected.size} ${unexpected.take(3)}")
        // Locked now: nothing may still hold the index open.
        Thread.sleep(500)
        val stillOpen = java.io.File("/proc/self/fd").listFiles().orEmpty()
            .mapNotNull { runCatching { android.system.Os.readlink(it.path) }.getOrNull() }
            .filter { "index.db" in it }
        Log.i("ShareRace", "index handles after lock: $stillOpen")
        // And the index survived every round.
        runBlocking {
            assertEquals(UnlockResult.Success, entry.session().unlockWithPassphrase(VideoLengthFixture.PASSPHRASE.toCharArray()))
            assertEquals(3, entry.session().openVault!!.database.files().observeAll().first().size)
        }
        instrumentation.runOnMainSync { entry.session().lock() }
        assertTrue("the index was left open after the lock: $stillOpen", stillOpen.isEmpty())
        assertTrue("reads racing the lock failed with database errors instead of a dead link: $unexpected", unexpected.isEmpty())
    }

    private companion object {
        const val ROUNDS = 40
    }
}
