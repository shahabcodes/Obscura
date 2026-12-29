package com.shahaabapps.obscura

import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Debug
import android.util.Log
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.ui.navigation.LastPlace
import com.shahaabapps.obscura.similar.SimilarIndexer
import com.shahaabapps.obscura.similar.SimilarScanner
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.AutoLock
import com.shahaabapps.obscura.vault.OpenVault
import com.shahaabapps.obscura.vault.UnlockResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/**
 * "Find similar" interrupted the way people interrupt it: the vault locking (button, screen
 * off, panic) during the first scan, Back mid-scan, rotation mid-scan, shredding a match, and the
 * decoy vault. After each, every photo and video must end up with a usable look, nothing good
 * may be marked unreadable, and no file may be lost.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SimilarInterruptionTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val entry get() = VideoLengthFixture.entry
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        // Find similar asks for notifications; granted up front so no dialog covers the app.
        TestScreen.shell("pm grant ${androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.packageName} android.permission.POST_NOTIFICATIONS")
        TestScreen.wake()
        LastPlace.forget()
        VideoLengthFixture.wipe()
        runBlocking {
            VideoLengthFixture.create()
            seedPhotos(entry.session().openVault!!, PHOTOS, prefix = "pic")
        }
    }

    @After
    fun tearDown() {
        TestScreen.wake()
        scenario?.close()
        scenario = null
        runBlocking {
            if (entry.session().hasDecoy()) {
                if (entry.session().openVault?.isDecoy != false) {
                    instrumentation.runOnMainSync { entry.session().lock() }
                    entry.session().unlockWithPassphrase(VideoLengthFixture.PASSPHRASE.toCharArray())
                }
                entry.session().removeDecoy()
            }
        }
        LastPlace.forget()
        VideoLengthFixture.wipe()
    }

    // ---- helpers ----

    /** A distinct picture per seed: random shapes on a random background. */
    private fun picture(seed: Int, w: Int = 800, h: Int = 600): ByteArray {
        val r = Random(seed)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(r.nextInt(256), r.nextInt(256), r.nextInt(256)))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(12) {
            paint.color = Color.rgb(r.nextInt(256), r.nextInt(256), r.nextInt(256))
            val x = r.nextFloat() * w
            val y = r.nextFloat() * h
            if (r.nextBoolean()) canvas.drawCircle(x, y, r.nextFloat() * h / 3, paint)
            else canvas.drawRect(x, y, x + r.nextFloat() * w / 2, y + r.nextFloat() * h / 2, paint)
        }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it); bitmap.recycle() }.toByteArray()
    }

    private suspend fun seedPhotos(vault: OpenVault, count: Int, prefix: String, seedBase: Int = 0) {
        repeat(count) { i ->
            vault.files.put(picture(seedBase + i).inputStream(), IncomingFile("$prefix$i.jpg", "image/jpeg", 1_600_000_000_000 + i * 60_000L))
        }
    }

    private fun query(vault: OpenVault, sql: String): Int =
        vault.database.openHelper.readableDatabase.query(sql).use { c -> c.moveToFirst(); c.getInt(0) }

    private fun looks(vault: OpenVault) = query(vault, "SELECT COUNT(*) FROM embeddings")
    private fun usableLooks(vault: OpenVault) = query(vault, "SELECT COUNT(*) FROM embeddings WHERE length(vector) > 1")
    private fun unreadableLooks(vault: OpenVault) = query(vault, "SELECT COUNT(*) FROM embeddings WHERE length(vector) <= 1")
    private fun media(vault: OpenVault) = query(vault, "SELECT COUNT(*) FROM files WHERE kind IN ('PHOTO','GIF','VIDEO')")
    private fun allFiles(vault: OpenVault) = query(vault, "SELECT COUNT(*) FROM files")

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
    }

    /** Photo viewer on beach.jpg, then Find similar, and wait until the scan has really started. */
    private fun startScan(minLooks: Int = 3) {
        val vault = entry.session().openVault!!
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
        compose.onNodeWithContentDescription("JPG, beach.jpg").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Find similar"), 10_000)
        compose.onNodeWithContentDescription("Find similar").performClick()
        compose.waitUntil(30_000) { looks(vault) >= minLooks }
        assertTrue("the scan finished before it could be interrupted", looks(vault) < media(vault))
    }

    /** Results show while the scan runs, so "done" is the results with no progress line left. */
    private fun waitForScanToFinish() {
        compose.waitUntil(120_000) {
            compose.onAllNodes(hasText("LOOKS LIKE THIS")).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodes(hasText("STILL LOOKING", substring = true)).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun unlockInUi() {
        compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase", substring = true), 15_000)
        compose.onNode(hasSetTextAction()).performTextInput(VideoLengthFixture.PASSPHRASE)
        compose.onNodeWithText("Unlock").performClick()
    }

    /**
     * Unlocking returns to the Similar screen the search was started from, which picks the scan
     * up again by itself. Nothing may have been marked bad by the lock, and the scan finishes.
     */
    private fun resumeFromViewer(filesBefore: Int) {
        waitForScanToFinish()
        assertConsistentAfterResume(filesBefore)
    }

    /** After an interruption: nothing lost, nothing good marked bad, and the scan completes. */
    private fun assertConsistentAfterResume(filesBefore: Int) {
        val vault = entry.session().openVault!!
        assertEquals("files were lost", filesBefore, allFiles(vault))
        assertEquals("a good photo was marked unreadable", 0, unreadableLooks(vault))
        compose.waitUntil(120_000) { usableLooks(vault) == media(vault) }
        assertEquals(media(vault), looks(vault))
    }

    // ---- journeys ----

    @Test
    fun lockButtonMidScanThenUnlockResumesWhereItWas() {
        val filesBefore = allFiles(entry.session().openVault!!)
        launch()
        startScan()
        instrumentation.runOnMainSync { entry.session().lock() }
        unlockInUi()
        resumeFromViewer(filesBefore)
    }

    /**
     * The screen going off doesn't end a search: the vault stays open until every file has been
     * read, as it does for an import, and then locks for the screen being off.
     */
    @Test
    fun screenOffMidScanKeepsReadingThenLocks() {
        val vault = entry.session().openVault!!
        val filesBefore = allFiles(vault)
        launch()
        startScan()
        TestScreen.sleep()
        try {
            Thread.sleep(1_500)
            // A fast emulator may already have read everything and locked, which is right; while
            // it is still reading, the vault must still be open.
            if (entry.similarIndexer().progress.value.running) {
                assertTrue("the screen going off ended the search", entry.session().openVault === vault)
            }
            val deadline = System.currentTimeMillis() + 120_000
            while (entry.session().openVault != null && System.currentTimeMillis() < deadline) Thread.sleep(250)
            assertTrue("the vault never locked after the search", entry.session().openVault == null)
        } finally {
            TestScreen.wake()
        }
        unlockInUi()
        compose.waitUntilAtLeastOneExists(hasText("LOOKS LIKE THIS"), 30_000)
        val open = entry.session().openVault!!
        assertEquals("files were lost", filesBefore, allFiles(open))
        assertEquals("every file was read with the screen off", media(open), usableLooks(open))
    }

    @Test
    fun panicLockMidScan() {
        val filesBefore = allFiles(entry.session().openVault!!)
        launch()
        startScan()
        instrumentation.runOnMainSync { entry.panicLock().trigger() }
        compose.waitUntil(5_000) { entry.session().openVault == null }
        entry.panicLock().acknowledge()
        unlockInUi()
        resumeFromViewer(filesBefore)
    }

    /** Leaving the Similar screen leaves the search going; only Stop ends it. */
    @Test
    fun backOutMidScanKeepsTheScanGoing() {
        val vault = entry.session().openVault!!
        launch()
        startScan()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Find similar"), 10_000)
        compose.waitUntil(120_000) { usableLooks(vault) == media(vault) }
        assertEquals(media(vault), looks(vault))
        compose.waitUntil(5_000) { !entry.similarIndexer().progress.value.running }
    }

    /** Going to the home screen doesn't end it either, even with auto-lock set to at once. */
    @Test
    fun goingToTheBackgroundKeepsTheScanGoingThenLocks() {
        val vault = entry.session().openVault!!
        launch()
        startScan()
        val mediaCount = media(vault)
        entry.autoLock().delayMs = 0
        try {
            TestScreen.shell("input keyevent KEYCODE_HOME")
            Thread.sleep(1_500)
            val before = runCatching { looks(vault) }.getOrDefault(mediaCount)
            if (entry.similarIndexer().progress.value.running) {
                assertTrue("leaving Obscura ended the search", entry.session().openVault === vault)
            }
            val deadline = System.currentTimeMillis() + 120_000
            while (entry.session().openVault != null && System.currentTimeMillis() < deadline) Thread.sleep(250)
            assertTrue("the search was over before leaving", before <= mediaCount)
            assertTrue("the vault stayed open after the search", entry.session().openVault == null)
        } finally {
            entry.autoLock().delayMs = AutoLock.DEFAULT_DELAY_MS
        }
        assertTrue(entry.similarIndexer().progress.value.let { !it.running && it.stopped == null })
    }

    /**
     * Android won't start the notification while Obscura is in the background. The scan must
     * then not start either, and must hold nothing: the screen going off still locks at once.
     */
    @Test
    fun aScanRefusedItsNotificationHoldsNothing() {
        val vault = entry.session().openVault!!
        launch()
        TestScreen.shell("input keyevent KEYCODE_HOME")
        Thread.sleep(2_000)
        entry.similarIndexer().start(vault)
        val progress = entry.similarIndexer().progress.value
        if (progress.running) {
            // This Android let it start from the background; nothing to check here.
            entry.similarIndexer().stop()
            org.junit.Assume.assumeTrue("Android allowed the notification from the background", false)
        }
        assertEquals(SimilarIndexer.Stop.FAILED, progress.stopped)
        TestScreen.sleep()
        try {
            val deadline = System.currentTimeMillis() + 5_000
            while (entry.session().openVault != null && System.currentTimeMillis() < deadline) Thread.sleep(100)
            assertTrue("a refused scan kept the vault open with the screen off", entry.session().openVault == null)
        } finally {
            TestScreen.wake()
        }
    }

    /** Stop ends it for good, keeping what was read; Keep looking finishes it. */
    @Test
    fun stopButtonStopsTheScanAndKeepLookingFinishesIt() {
        val vault = entry.session().openVault!!
        launch()
        startScan()
        compose.onNodeWithContentDescription("Stop looking").performClick()
        compose.waitUntilAtLeastOneExists(hasText("STOPPED", substring = true), 10_000)
        val settled = looks(vault)
        Thread.sleep(2_000)
        assertEquals("the scan carried on after Stop", settled, looks(vault))
        assertTrue(settled < media(vault))
        assertEquals("a stopped file was marked unreadable", 0, unreadableLooks(vault))
        compose.onNodeWithText("Keep looking").performClick()
        waitForScanToFinish()
        assertEquals(media(vault), usableLooks(vault))
    }

    @Test
    fun rotatingMidScanKeepsOneScanGoing() {
        val vault = entry.session().openVault!!
        launch()
        startScan()
        scenario!!.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        Thread.sleep(1_500)
        scenario!!.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        waitForScanToFinish()
        assertEquals(media(vault), usableLooks(vault))
        scenario!!.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }

    /**
     * Shred a match from the viewer opened out of the results, then come back. The results
     * must not offer the shredded file any more, and opening what is left must not crash.
     */
    @Test
    fun shreddingAMatchThenComingBackToTheResults() = runBlocking {
        val vault = entry.session().openVault!!
        val copy = vault.files.put(VideoLengthFixture.jpeg().inputStream(), IncomingFile("beach-copy.jpg", "image/jpeg", 1_600_000_000_000))
        launch()
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
        compose.onNodeWithContentDescription("JPG, beach.jpg").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Find similar"), 10_000)
        compose.onNodeWithContentDescription("Find similar").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("beach-copy.jpg, Nearly the same"), 120_000)
        compose.onNodeWithContentDescription("beach-copy.jpg, Nearly the same").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Shred"), 10_000)
        compose.onNodeWithText("Shred").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Shred this file?"), 5_000)
        compose.onAllNodes(hasText("Shred"))[compose.onAllNodes(hasText("Shred")).fetchSemanticsNodes().size - 1].performClick()
        compose.waitUntil(10_000) { runBlocking { vault.database.files().get(copy.id) } == null }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilAtLeastOneExists(hasText("LOOKS LIKE THIS"), 10_000)
        Thread.sleep(1_000)
        val stale = compose.onAllNodes(hasContentDescription("beach-copy.jpg", substring = true)).fetchSemanticsNodes().isNotEmpty()
        Log.i("SimilarInterruption", "shredded match still listed after Back: $stale")
        if (stale) {
            // If it is still offered, tapping it must at least not crash or show something else.
            compose.onNode(hasContentDescription("beach-copy.jpg", substring = true)).performClick()
            Thread.sleep(2_000)
            Log.i("SimilarInterruption", "tapping the shredded match did not crash")
        }
        assertFalse("the results still offer a file that was shredded", stale)
        // Its look goes with its contents, when the ten seconds to undo are over.
        compose.waitUntil(20_000) { query(vault, "SELECT COUNT(*) FROM embeddings WHERE id = '${copy.id}'") == 0 }
    }

    /** The decoy has its own index: neither vault's looks may cross to the other. */
    @Test
    fun theDecoyKeepsItsOwnLooks() = runBlocking {
        // On screen, or the delay an earlier test left running would lock the vault under this one.
        launch()
        val decoy = "harbour lantern thicket pebble"
        val real = entry.session().openVault!!
        SimilarScanner.index(context, real, { entry.session().openVault === real }) { _, _ -> }
        val realIds = real.database.files().observeAll().first().map { it.id }.toSet()
        assertEquals(UnlockResult.Success, entry.session().createDecoy(decoy.toCharArray(), null))
        instrumentation.runOnMainSync { entry.session().lock() }
        assertEquals(UnlockResult.Success, entry.session().unlockWithPassphrase(decoy.toCharArray()))
        val d = entry.session().openVault!!
        assertTrue(d.isDecoy)
        assertEquals("a new decoy starts with no looks", 0, looks(d))
        seedPhotos(d, 5, prefix = "decoy", seedBase = 1000)
        SimilarScanner.index(context, d, { entry.session().openVault === d }) { _, _ -> }
        assertEquals(5, usableLooks(d))
        val decoyIds = d.database.openHelper.readableDatabase.query("SELECT id FROM embeddings").use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0)) }
        }
        assertTrue("real vault ids in the decoy's index", decoyIds.intersect(realIds).isEmpty())
        val first = d.database.files().observeAll().first().first()
        val ranked = SimilarScanner.rank(d, first.id)!!
        assertTrue("decoy results name a real-vault file", ranked.none { it.id in realIds })
        instrumentation.runOnMainSync { entry.session().lock() }
        assertEquals(UnlockResult.Success, entry.session().unlockWithPassphrase(VideoLengthFixture.PASSPHRASE.toCharArray()))
        val back = entry.session().openVault!!
        assertEquals("the real vault's looks changed while the decoy was open", media(back), usableLooks(back))
        val realLookIds = back.database.openHelper.readableDatabase.query("SELECT id FROM embeddings").use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0)) }
        }
        assertTrue("decoy ids in the real vault's index", realLookIds.intersect(decoyIds).isEmpty())
    }

    /** A bigger vault, scanned the way the screen scans it: time and memory, logged. */
    @Test
    fun aLargeVaultScansInReasonableTimeAndMemory() = runBlocking {
        val vault = entry.session().openVault!!
        seedPhotos(vault, LARGE - PHOTOS, prefix = "big", seedBase = 5000)
        // Thumbnails cached during import would hide the real cost of a first scan.
        instrumentation.runOnMainSync { entry.session().lock() }
        assertEquals(UnlockResult.Success, entry.session().unlockWithPassphrase(VideoLengthFixture.PASSPHRASE.toCharArray()))
        val open = entry.session().openVault!!
        val nativeBefore = Debug.getNativeHeapAllocatedSize()
        val start = System.nanoTime()
        var peakNative = 0L
        // The app's indexer holds the vault open while it reads; calling the scanner directly
        // has to do the same, or the 30 s auto-lock closes the index under it.
        // Held for the whole test: the ranking and repeat scans below need the vault open too.
        entry.autoLock().hold()
        try {
        SimilarScanner.index(context, open, { entry.session().openVault === open }) { done, _ ->
            if (done % 25 == 0) peakNative = maxOf(peakNative, Debug.getNativeHeapAllocatedSize())
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        val rankStart = System.nanoTime()
        val first = open.database.files().observeAll().first().first()
        SimilarScanner.rank(open, first.id)
        val rankMs = (System.nanoTime() - rankStart) / 1_000_000
        val rt = Runtime.getRuntime()
        Log.i(
            "SimilarLarge",
            "files=${media(open)} scanMs=$ms perFile=${ms / media(open)} rankMs=$rankMs " +
                "nativeBefore=${nativeBefore / 1_048_576}MB peakNative=${peakNative / 1_048_576}MB " +
                "javaUsed=${(rt.totalMemory() - rt.freeMemory()) / 1_048_576}MB",
        )
        assertEquals(media(open), usableLooks(open))
        assertTrue("ranking took $rankMs ms", rankMs < 2_000)
        // Repeat scans must not leak the model's native memory.
        val afterFirst = Debug.getNativeHeapAllocatedSize()
        repeat(5) {
            open.database.openHelper.writableDatabase.execSQL("DELETE FROM embeddings WHERE id IN (SELECT id FROM embeddings LIMIT 5)")
            SimilarScanner.index(context, open, { entry.session().openVault === open }) { _, _ -> }
        }
        Runtime.getRuntime().gc()
        val afterRepeats = Debug.getNativeHeapAllocatedSize()
        Log.i("SimilarLarge", "native afterFirst=${afterFirst / 1_048_576}MB afterRepeats=${afterRepeats / 1_048_576}MB")
        assertTrue("native heap grew by ${(afterRepeats - afterFirst) / 1_048_576} MB over 5 scans", afterRepeats - afterFirst < 40L * 1_048_576)
        } finally {
            entry.autoLock().release()
        }
    }

    /** No plaintext left in cache or files after a scan with a video in it. */
    @Test
    fun aScanLeavesNoPlaintextBehind() = runBlocking {
        val vault = entry.session().openVault!!
        val before = (context.cacheDir.walkTopDown() + context.filesDir.walkTopDown()).filter { it.isFile }.map { it.path }.toSet()
        SimilarScanner.index(context, vault, { entry.session().openVault === vault }) { _, _ -> }
        val after = (context.cacheDir.walkTopDown() + context.filesDir.walkTopDown()).filter { it.isFile }.toList()
        val added = after.filter { it.path !in before }
        Log.i("SimilarInterruption", "files added by a scan: ${added.map { it.path }}")
        val plaintext = added.filter { f ->
            val head = f.inputStream().use { s -> ByteArray(12).also { s.read(it) } }
            // JPEG, PNG, MP4 (ftyp) or WebP headers would be a picture left in the clear.
            (head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte()) ||
                (head[1] == 'P'.code.toByte() && head[2] == 'N'.code.toByte()) ||
                String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp" ||
                String(head, 0, 4, Charsets.ISO_8859_1) == "RIFF"
        }
        assertTrue("plaintext media left behind: $plaintext", plaintext.isEmpty())
    }

    companion object {
        private const val PHOTOS = 60
        private const val LARGE = 240
    }
}
