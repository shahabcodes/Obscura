package com.shahaabapps.obscura

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.backup.BackupState
import com.shahaabapps.obscura.importer.ImportOptions
import com.shahaabapps.obscura.importer.ImportSource
import com.shahaabapps.obscura.vault.onlyOwn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The app stays running from one vault to the next, but what the real one was doing must not. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class DecoySeesNothingOfTheRealVaultTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fixture = VideoLengthFixture
    private val session get() = fixture.entry.session()
    private val manager get() = fixture.entry.importManager()
    private val decoy = "harbour lantern thicket pebble"
    private var scenario: ActivityScenario<MainActivity>? = null

    private companion object {
        const val CHUNKS = 80
    }

    private class Photo(private val bytes: ByteArray) : ImportSource {
        override val displayName = "holiday.jpg"
        override val mimeType = "image/jpeg"
        override val lastModified: Long? = 1_700_000_000_000
        override val sizeBytes: Long = bytes.size.toLong()
        override fun open(): java.io.InputStream = bytes.inputStream()
        override fun deleteOriginal() = true
    }

    @Before
    fun setUp() {
        TestScreen.wake()
        TestScreen.shell("pm grant ${instrumentation.targetContext.packageName} android.permission.POST_NOTIFICATIONS")
        fixture.wipe()
        com.shahaabapps.obscura.ui.navigation.LastPlace.forget()
        runBlocking {
            session.create(fixture.PASSPHRASE.toCharArray())
            session.removeDecoy()
            session.openVault!!.database.albums().insert(album())
        }
    }

    private fun album() = com.shahaabapps.obscura.vault.Album(id = "a1", name = "Secret trip", color = 0xFFFF8800, createdAt = 1_700_000_000_000)

    @After
    fun tearDown() {
        scenario?.close()
        manager.reset()
        fixture.wipe()
    }

    private fun tab(name: String) {
        compose.waitUntilAtLeastOneExists(hasContentDescription(name) and isSelectable(), 20_000)
        compose.onNode(hasContentDescription(name) and isSelectable()).performClick()
        compose.waitForIdle()
    }

    private fun lockThenOpen(passphrase: String) {
        instrumentation.runOnMainSync { session.lock() }
        compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase."), 10_000)
        compose.onNode(hasSetTextAction()).performTextInput(passphrase)
        compose.onNodeWithText("Unlock").performClick()
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE"), 20_000)
    }

    private fun nowhere(text: String) {
        compose.onNode(hasText(text, substring = true)).assertDoesNotExist()
    }

    @Test
    fun noTabShowsWhatTheRealVaultWasDoing() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        // Albums, looked at and left.
        tab("Albums")
        compose.waitUntilAtLeastOneExists(hasText("Secret trip"), 10_000)
        // An import, its summary left up.
        tab("Import files")
        assertTrue(manager.start(listOf(Photo(fixture.jpeg())), ImportOptions(), startService = false))
        compose.waitUntilAtLeastOneExists(hasText("Import more"), 20_000)
        // The decoy made in Settings, which says so.
        tab("Settings")
        compose.waitUntilAtLeastOneExists(hasText("Set up decoy vault"), 10_000)
        compose.onNodeWithText("Set up decoy vault").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Decoy passphrase"), 10_000)
        compose.onNodeWithContentDescription("Decoy passphrase").performTextInput(decoy)
        compose.onNodeWithContentDescription("Repeat decoy passphrase").performTextInput(decoy)
        compose.onNodeWithText("Create decoy vault").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Decoy vault ready", substring = true), 30_000)
        tab("Home")

        lockThenOpen(decoy)
        assertTrue(session.openVault!!.isDecoy)
        compose.mainClock.autoAdvance = false // the very first frames of each tab count too
        for (name in listOf("Settings", "Import files", "Albums")) {
            compose.onNode(hasContentDescription(name) and isSelectable()).performClick()
            repeat(40) {
                compose.mainClock.advanceTimeByFrame()
                for (trace in listOf("Decoy vault", "decoy", "Import more", "Remove the originals", "Secret trip")) nowhere(trace)
                Thread.sleep(10)
            }
        }
        compose.mainClock.autoAdvance = true

        // Back in the real vault its own import is still there to act on.
        tab("Home")
        lockThenOpen(fixture.PASSPHRASE)
        tab("Import files")
        compose.waitUntilAtLeastOneExists(hasText("Import more"), 10_000)
    }

    /** The files left to import when the decoy is opened belong to the real vault, or nowhere. */
    @Test
    fun anImportNeverCarriesOnIntoTheDecoy() {
        runBlocking { assertEquals(com.shahaabapps.obscura.vault.UnlockResult.Success, session.createDecoy(decoy.toCharArray(), null)) }
        val slow = object : ImportSource {
            override val displayName = "long.bin"
            override val mimeType = "application/octet-stream"
            override val lastModified: Long? = 1_700_000_000_000
            override val sizeBytes: Long = CHUNKS * 65_536L
            override fun deleteOriginal() = true
            override fun open() = object : java.io.InputStream() {
                private var left = CHUNKS
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (left-- <= 0) return -1
                    Thread.sleep(100)
                    return minOf(len, 65_536)
                }
            }
        }
        val rest = List(3) { Photo(fixture.jpeg() + ByteArray(it + 1)) }
        assertTrue(manager.start(listOf(slow) + rest, ImportOptions(), startService = false))
        Thread.sleep(500)
        // Covered by the lock screen, still importing; then the decoy's passphrase is typed.
        instrumentation.runOnMainSync { session.cover() }
        runBlocking { assertEquals(com.shahaabapps.obscura.vault.UnlockResult.Success, session.unlockWithPassphrase(decoy.toCharArray())) }
        assertTrue(session.openVault!!.isDecoy)
        val end = System.currentTimeMillis() + 40_000
        while (manager.progress.value.running && System.currentTimeMillis() < end) Thread.sleep(50)
        Thread.sleep(1_000)
        assertEquals("files that reached the decoy", 0, runBlocking { session.openVault!!.database.files().all().size })
        assertTrue("the batch ended as stopped", manager.progress.value.cancelled)
        assertEquals("no original offered for removal", 0, manager.deletableOriginals)
    }

    /**
     * The screen goes off during work in one vault, and the other is unlocked before that work has
     * let go. The lock was owed by the first vault: it must not close the one just opened, nor
     * leave an empty Home over a locked vault. A lock asked for after that still counts.
     */
    @Test
    fun workLeftOverFromOneVaultDoesNotLockTheOther() {
        val autoLock = fixture.entry.autoLock()
        runBlocking { assertEquals(com.shahaabapps.obscura.vault.UnlockResult.Success, session.createDecoy(decoy.toCharArray(), null)) }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE"), 20_000)
        autoLock.hold()
        try {
            TestScreen.sleep()
            Thread.sleep(1_000)
            assertTrue("covered while the work runs", session.covered.value)
            TestScreen.wake()
            compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase."), 20_000)
            compose.onNode(hasSetTextAction()).performTextInput(decoy)
            compose.onNodeWithText("Unlock").performClick()
            compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE"), 20_000)
        } finally {
            autoLock.release()
        }
        Thread.sleep(1_500)
        assertTrue("the decoy stays open", session.openVault?.isDecoy == true)
        compose.onNodeWithText("SEALED ON THIS PHONE").assertExists()

        // Screen off again, with work running: this lock is the decoy's own.
        autoLock.hold()
        TestScreen.sleep()
        Thread.sleep(1_000)
        autoLock.release()
        Thread.sleep(1_500)
        assertEquals("locks when its own work ends", null, session.openVault)
        TestScreen.wake()
        compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase."), 20_000)
    }

    /**
     * The screen went off and straight back on, too briefly for the app to be stopped and started,
     * with work running in the real vault. Opening the decoy settles that: it must not lock the
     * first time the user comes back from a picker, losing what they picked.
     */
    @Test
    fun aBriefScreenOffDoesNotLockTheDecoyOnItsFirstReturn() {
        val autoLock = fixture.entry.autoLock()
        runBlocking { assertEquals(com.shahaabapps.obscura.vault.UnlockResult.Success, session.createDecoy(decoy.toCharArray(), null)) }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE"), 20_000)
        val owner = object : androidx.lifecycle.LifecycleOwner {
            override val lifecycle = androidx.lifecycle.LifecycleRegistry(this)
        }
        autoLock.hold()
        try {
            TestScreen.sleep()
            Thread.sleep(1_000)
            assertTrue("covered while the work runs", session.covered.value)
            TestScreen.wake()
            compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase."), 20_000)
            // The screen going off again, as the app hears of it when it was never stopped.
            instrumentation.runOnMainSync {
                com.shahaabapps.obscura.vault.AutoLock::class.java.getDeclaredField("screenWentOff").apply { isAccessible = true }.setBoolean(autoLock, true)
            }
            compose.onNode(hasSetTextAction()).performTextInput(decoy)
            compose.onNodeWithText("Unlock").performClick()
            compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE"), 20_000)
            instrumentation.runOnMainSync {
                autoLock.onStop(owner)
                autoLock.onStart(owner)
            }
            Thread.sleep(500)
            assertTrue("the decoy stays open", session.openVault?.isDecoy == true && !session.covered.value)
        } finally {
            autoLock.release()
        }
        Thread.sleep(500)
        assertTrue("and once the work has ended", session.openVault?.isDecoy == true)
        // Screen off in the decoy itself still locks it.
        TestScreen.sleep()
        Thread.sleep(1_500)
        assertEquals("locks with the screen", null, session.openVault)
        TestScreen.wake()
    }

    /** A real backup under way must not keep running, or keep its notification up, in the decoy. */
    @Test
    fun aBackupStopsWhenTheDecoyOpens() {
        val backups = fixture.entry.backupManager()
        runBlocking {
            assertEquals(com.shahaabapps.obscura.vault.UnlockResult.Success, session.createDecoy(decoy.toCharArray(), null))
            repeat(60) { session.openVault!!.files.put(ByteArray(2_000_000) { i -> (i * it).toByte() }.inputStream(), com.shahaabapps.obscura.vault.IncomingFile("f$it.bin", "application/octet-stream", 1_700_000_000_000)) }
        }
        val folder = java.io.File(instrumentation.targetContext.cacheDir, "decoy-backup").apply { deleteRecursively(); mkdirs() }
        try {
            assertTrue(backups.backup(com.shahaabapps.obscura.backup.FileBackupDir(folder), startService = false))
            instrumentation.runOnMainSync { session.cover() }
            runBlocking { session.unlockWithPassphrase(decoy.toCharArray()) }
            assertTrue(session.openVault!!.isDecoy)
            val end = System.currentTimeMillis() + 3_000
            while (backups.state.value.running != null && System.currentTimeMillis() < end) Thread.sleep(20)
            assertEquals(null, backups.state.value.running)
            Thread.sleep(1_000)
            assertEquals("nothing is recorded in the decoy", null, backups.lastBackupAt())
        } finally {
            folder.deleteRecursively()
            backups.dismiss()
        }
    }

    /** An export the lock cut short says so in its own vault, and nowhere else. */
    @Test
    fun aStoppedExportSaysSoOnlyInItsOwnVault() {
        val exports = fixture.entry.exportManager()
        runBlocking {
            assertEquals(com.shahaabapps.obscura.vault.UnlockResult.Success, session.createDecoy(decoy.toCharArray(), null))
            repeat(40) { session.openVault!!.files.put(ByteArray(2_000_000) { i -> (i * it).toByte() }.inputStream(), com.shahaabapps.obscura.vault.IncomingFile("f$it.bin", "application/octet-stream", 1_700_000_000_000)) }
        }
        val folder = java.io.File(instrumentation.targetContext.cacheDir, "decoy-export").apply { deleteRecursively(); mkdirs() }
        try {
            scenario = ActivityScenario.launch(MainActivity::class.java)
            compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE"), 20_000)
            assertTrue(exports.exportEverything(com.shahaabapps.obscura.backup.FileBackupDir(folder), startService = false))
            val end = System.currentTimeMillis() + 10_000
            while (exports.progress.value.done < 1 && System.currentTimeMillis() < end) Thread.sleep(5)
            assertTrue("never caught it running", exports.progress.value.running)
            for ((phrase, says) in listOf(decoy to false, fixture.PASSPHRASE to true)) {
                lockThenOpen(phrase)
                assertEquals(!says, session.openVault!!.isDecoy)
                tab("Settings")
                compose.waitUntilAtLeastOneExists(hasText("Watching"), 10_000)
                if (says) {
                    compose.onNodeWithText("Export everything to a folder").performScrollTo().performClick()
                    compose.waitUntilAtLeastOneExists(hasText("STOPPED"), 10_000)
                } else {
                    nowhere("Export everything")
                    nowhere("STOPPED")
                    tab("Home")
                }
            }
        } finally {
            exports.cancel()
            exports.reset()
            folder.deleteRecursively()
        }
    }

    /** A batch cut off in the other vault doesn't stand in the way, or get mentioned. */
    @Test
    fun theDecoyCanImportWhileTheRealVaultsBatchIsStillLettingGo() {
        runBlocking { assertEquals(com.shahaabapps.obscura.vault.UnlockResult.Success, session.createDecoy(decoy.toCharArray(), null)) }
        val letGo = java.util.concurrent.CountDownLatch(1)
        val stuck = object : ImportSource {
            override val displayName = "stuck.bin"
            override val mimeType = "application/octet-stream"
            override val lastModified: Long? = 1_700_000_000_000
            override val sizeBytes: Long = 65_536
            override fun deleteOriginal() = true
            override fun open() = object : java.io.InputStream() {
                override fun read(): Int { letGo.await(); return -1 }
                override fun read(b: ByteArray, off: Int, len: Int): Int = read()
            }
        }
        try {
            assertTrue(manager.start(listOf(stuck), ImportOptions(), startService = false))
            Thread.sleep(300)
            instrumentation.runOnMainSync { session.lock() }
            runBlocking { session.unlockWithPassphrase(decoy.toCharArray()) }
            assertTrue(session.openVault!!.isDecoy)
            assertTrue("refused because of the real vault's import", manager.start(listOf(Photo(fixture.jpeg())), ImportOptions(), startService = false))
            val end = System.currentTimeMillis() + 10_000
            while (manager.progress.value.running && System.currentTimeMillis() < end) Thread.sleep(20)
            assertEquals(1, manager.progress.value.sealed)
        } finally {
            letGo.countDown()
        }
        Thread.sleep(500)
        assertEquals("the old batch reported over the new one", 1, manager.progress.value.sealed)
        assertEquals(1, runBlocking { session.openVault!!.database.files().count() })
    }

    /** The same for an export stuck on a slow drive, which also leaves no file's name behind. */
    @Test
    fun theDecoyCanExportWhileTheRealVaultsIsStillLettingGo() {
        // On screen, or the delay an earlier test left running would lock the decoy under this one.
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val exports = fixture.entry.exportManager()
        fun file(name: String) = com.shahaabapps.obscura.vault.IncomingFile(name, "image/jpeg", 1_700_000_000_000)
        val mine = runBlocking {
            assertEquals(com.shahaabapps.obscura.vault.UnlockResult.Success, session.createDecoy(decoy.toCharArray(), null))
            listOf("one.jpg", "two.jpg").mapIndexed { i, n -> session.openVault!!.files.put((fixture.jpeg() + byteArrayOf(i.toByte())).inputStream(), file(n))!! }
        }
        val folder = java.io.File(instrumentation.targetContext.cacheDir, "stuck-export").apply { deleteRecursively(); mkdirs() }
        val letGo = java.util.concurrent.CountDownLatch(1)
        val drive = com.shahaabapps.obscura.backup.FileBackupDir(folder)
        val elsewhere = com.shahaabapps.obscura.backup.FileBackupDir(java.io.File(instrumentation.targetContext.cacheDir, "decoy-export-elsewhere"))
        val stuck = object : com.shahaabapps.obscura.backup.BackupDir by drive {
            override fun write(name: String, mimeType: String): java.io.OutputStream {
                if (name == "one.jpg") throw java.io.IOException("bad sector")
                letGo.await()
                return drive.write(name, mimeType)
            }
        }
        try {
            assertTrue(exports.exportToFolder(stuck, mine, startService = false))
            val end = System.currentTimeMillis() + 10_000
            while (exports.progress.value.failed < 1 && System.currentTimeMillis() < end) Thread.sleep(10)
            assertTrue("no failure to forget", exports.progress.value.error!!.contains("one.jpg"))
            instrumentation.runOnMainSync { session.lock() }
            runBlocking { session.unlockWithPassphrase(decoy.toCharArray()) }
            assertTrue(session.openVault!!.isDecoy)
            assertEquals("a file's name outlived the lock", null, exports.progress.value.error)
            val theirs = runBlocking { session.openVault!!.files.put(fixture.jpeg().inputStream(), file("d.jpg"))!! }
            assertTrue("refused because of the real vault's export", exports.exportToFolder(elsewhere, listOf(theirs), startService = false))
            while (exports.progress.value.running && System.currentTimeMillis() < end) Thread.sleep(20)
            assertEquals(1, exports.progress.value.exported)
        } finally {
            letGo.countDown()
        }
        Thread.sleep(500)
        exports.progress.value.let { assertEquals("the old export reported over the new one", listOf(1, 1, 0), listOf(it.total, it.exported, it.failed)) }
        assertTrue(!java.io.File(folder, "two.jpg").exists() || java.io.File(folder, "two.jpg").length() == 0L)
        exports.reset()
        java.io.File(elsewhere.place).deleteRecursively()
        folder.deleteRecursively()
    }

    /** How far the reading of the real vault's photos had got is gone by the time the decoy opens. */
    @Test
    fun noCountOfTheRealVaultsPhotosReachesTheDecoy() {
        // On screen, or the delay an earlier test left running would lock the decoy under this one.
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val indexer = fixture.entry.similarIndexer()
        runBlocking {
            assertEquals(com.shahaabapps.obscura.vault.UnlockResult.Success, session.createDecoy(decoy.toCharArray(), null))
            repeat(30) {
                session.openVault!!.files.put((fixture.jpeg() + byteArrayOf(it.toByte())).inputStream(), com.shahaabapps.obscura.vault.IncomingFile("r$it.jpg", "image/jpeg", 1_700_000_000_000 + it))
            }
        }
        indexer.start(session.openVault!!, startService = false)
        val end = System.currentTimeMillis() + 30_000
        while (indexer.progress.value.total == 0 && System.currentTimeMillis() < end) Thread.sleep(5)
        assertTrue("never caught it running", indexer.progress.value.running)
        instrumentation.runOnMainSync { session.lock() }
        val seen = mutableListOf<com.shahaabapps.obscura.similar.SimilarIndexer.Progress>()
        runBlocking { session.unlockWithPassphrase(decoy.toCharArray()) }
        repeat(100) { seen += indexer.progress.value; Thread.sleep(20) }
        assertTrue(session.openVault!!.isDecoy)
        assertTrue("${seen.toSet()}", seen.all { !it.running && it.total == 0 && it.done == 0 })
    }

    /** A lock asked for with nothing open, over a closed vault's work, doesn't close the next one. */
    @Test
    fun workLeftFromAClosedVaultCannotLockTheNextOne() {
        val autoLock = fixture.entry.autoLock()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE"), 20_000)
        autoLock.hold()
        try {
            instrumentation.runOnMainSync { session.lock() }
            TestScreen.sleep()
            Thread.sleep(1_000)
            TestScreen.wake()
            Thread.sleep(1_500)
            runBlocking { session.unlockWithPassphrase(fixture.PASSPHRASE.toCharArray()) }
            val vault = session.openVault
            assertTrue("didn't open", vault != null)
            assertTrue("still owes a lock", !autoLock.isLockDeferred)
            autoLock.release()
            Thread.sleep(500)
            assertTrue("locked by the old work", session.openVault === vault)
        } catch (e: Throwable) {
            autoLock.release()
            throw e
        }
    }

    @Test
    fun aBackupIsOnlySeenFromItsOwnVault() {
        runBlocking { assertEquals(com.shahaabapps.obscura.vault.UnlockResult.Success, session.createDecoy(decoy.toCharArray(), null)) }
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            val work = MutableStateFlow(BackupState(running = com.shahaabapps.obscura.backup.BackupJob.BACKUP))
            assertTrue(session.onlyOwn(work, scope, BackupState()) { it.inDecoy }.value.running != null)
            instrumentation.runOnMainSync { session.lock() }
            runBlocking { session.unlockWithPassphrase(decoy.toCharArray()) }
            assertEquals(null, session.onlyOwn(work, scope, BackupState()) { it.inDecoy }.value.running)
        } finally {
            scope.cancel()
        }
    }
}
