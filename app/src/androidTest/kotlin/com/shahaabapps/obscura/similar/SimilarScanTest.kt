package com.shahaabapps.obscura.similar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.VideoLengthFixture
import com.shahaabapps.obscura.crypto.KdfParams
import com.shahaabapps.obscura.crypto.KeystoreBinding
import com.shahaabapps.obscura.crypto.KeystoreGate
import com.shahaabapps.obscura.vault.DeviceClock
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.LockoutPolicy
import com.shahaabapps.obscura.vault.LockoutStorage
import com.shahaabapps.obscura.vault.OpenVault
import com.shahaabapps.obscura.vault.VaultSession
import com.shahaabapps.obscura.vault.VaultStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/** The bundled model, run for real on sealed photos and videos in a real vault. */
@RunWith(AndroidJUnit4::class)
class SimilarScanTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(context.cacheDir, "similar-test-${System.nanoTime()}")
    private lateinit var session: VaultSession
    private lateinit var vault: OpenVault

    private object Storage : LockoutStorage {
        override var failures = 0
        override var lockedUntilElapsed = 0L
        override var bootCount = -1
    }

    private object Clock : DeviceClock {
        override fun elapsedRealtime() = 1L
        override fun bootCount() = 1
    }

    @Before
    fun setUp() = runBlocking {
        session = VaultSession(
            context, VaultStore(root), LockoutPolicy(Storage, Clock),
            KeystoreBinding("obscura.test.similar.pin"), KeystoreGate("obscura.test.similar.bio"), KdfParams(1024, 1, 1),
        )
        session.create("passphrase".toCharArray())
        vault = session.openVault!!
    }

    @After
    fun tearDown() {
        session.lock()
        root.deleteRecursively()
        KeystoreBinding("obscura.test.similar.pin").delete()
    }

    private fun jpeg(bitmap: Bitmap, quality: Int = 90) =
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    /** A sunny sea scene with shapes, the sun at [sunX]. */
    private fun scene(w: Int, h: Int, sunX: Float): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        Canvas(this).apply {
            drawColor(Color.rgb(59, 91, 255))
            drawCircle(sunX * w, h * 0.3f, h * 0.2f, Paint().apply { color = Color.rgb(255, 225, 77) })
            drawRect(0f, h * 0.65f, w.toFloat(), h.toFloat(), Paint().apply { color = Color.rgb(36, 64, 214) })
            drawRect(w * 0.1f, h * 0.45f, w * 0.3f, h * 0.65f, Paint().apply { color = Color.BLACK })
        }
    }

    /** Nothing like the scene: diagonal pink bands on white. */
    private fun stripes(w: Int, h: Int): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        val canvas = Canvas(this)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply { color = Color.rgb(255, 122, 182); strokeWidth = w / 14f }
        for (i in -10..20) canvas.drawLine(i * w / 8f, 0f, i * w / 8f + h, h.toFloat(), paint)
    }

    private suspend fun put(name: String, bytes: ByteArray, taken: Long = 1_000_000) =
        vault.files.put(bytes.inputStream(), IncomingFile(name, "image/jpeg", taken))

    private suspend fun index(): Pair<Int, Int> {
        var last = -1 to -1
        SimilarScanner.index(context, vault, stillOpen = { session.openVault === vault }) { d, t -> last = d to t }
        return last
    }

    @Test
    fun aResizedEditRanksAboveAnUnrelatedPhoto() = runBlocking {
        val original = put("pier.jpg", jpeg(scene(1600, 1200, 0.7f)))
        val edit = put("pier-edit.jpg", jpeg(scene(640, 480, 0.62f), quality = 55))
        val other = put("stripes.jpg", jpeg(stripes(1600, 1200)))
        assertEquals(3 to 3, index())

        val ranked = SimilarScanner.rank(vault, original.id)!!
        val scores = ranked.associate { it.id to it.score }
        Log.i("SimilarScan", "edit=${scores[edit.id]} stripes=${scores[other.id]}")
        assertTrue("the edit is found: $scores", edit.id in scores)
        assertFalse("the file isn't its own match", original.id in scores)
        assertEquals("the edit comes first", edit.id, ranked.first().id)
        scores[other.id]?.let { assertTrue("stripes rank below the edit", it < scores[edit.id]!!) }

        // Every file is looked at once; a second search reuses what the index holds.
        assertEquals(0 to 0, index())
    }

    @Test
    fun videosAreComparedByTheirFrames() = runBlocking {
        val clip = VideoLengthFixture.encodeMp4(3, "similar-clip.mp4")
        val video = vault.files.put(clip.inputStream(), IncomingFile("clip.mp4", "video/mp4", 2_000_000, durationMs = 3_000))
        clip.delete()
        val photo = put("pier.jpg", jpeg(scene(800, 600, 0.5f)))
        assertEquals(2 to 2, index())
        assertTrue(SimilarLogic.usable(vault.database.embeddings().vector(video.id)))
        assertNotNull(SimilarScanner.rank(vault, video.id))
        assertNotNull(SimilarScanner.rank(vault, photo.id))
    }

    @Test
    fun aFileThatCannotBeReadIsMarkedOnceAndNotRanked() = runBlocking {
        val broken = put("broken.jpg", ByteArray(4096) { (it * 31).toByte() })
        val good = put("pier.jpg", jpeg(scene(800, 600, 0.5f)))
        assertEquals(2 to 2, index())
        assertFalse(SimilarLogic.usable(vault.database.embeddings().vector(broken.id)))
        assertNotNull("tried, so not tried again", vault.database.embeddings().vector(broken.id))
        assertNull(SimilarScanner.rank(vault, broken.id))
        assertTrue("a broken file is never anyone's match", SimilarScanner.rank(vault, good.id)!!.none { it.id == broken.id })
        assertEquals(0 to 0, index())
    }

    @Test
    fun shreddingAFileRemovesWhatTheModelSawOfIt() = runBlocking {
        val a = put("a.jpg", jpeg(scene(800, 600, 0.5f)))
        val b = put("b.jpg", jpeg(scene(800, 600, 0.55f)))
        index()
        assertNotNull(vault.database.embeddings().vector(b.id))
        vault.shred(b)
        assertNull(vault.database.embeddings().vector(b.id))
        assertTrue(SimilarScanner.rank(vault, a.id)!!.none { it.id == b.id })
    }

    @Test
    fun aVaultLockingMidScanMarksNothingAsUnreadable() = runBlocking {
        val broken = put("broken.jpg", ByteArray(4096) { (it * 31).toByte() })
        // Told the vault has gone: a file the model couldn't read is left for next time, since
        // the failure may only have been the lock.
        SimilarScanner.index(context, vault, stillOpen = { false }) { _, _ -> }
        assertNull(vault.database.embeddings().vector(broken.id))
        assertEquals(1 to 1, index())
        assertNotNull(vault.database.embeddings().vector(broken.id))
    }

    /** The app's indexer, minus the notification and auto-lock: the real scan on this vault. */
    private inner class TestFeed : IndexFeed {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        override val progress = MutableStateFlow(SimilarIndexer.Progress())
        override val looked = MutableSharedFlow<SimilarIndexer.Looked>(extraBufferCapacity = 64)
        var starts = 0

        override fun start(vault: OpenVault) {
            if (progress.value.running) return
            starts++
            progress.value = SimilarIndexer.Progress(running = true)
            scope.launch {
                SimilarScanner.index(
                    context, vault,
                    stillOpen = { session.openVault === vault },
                    onLooked = { id, stored -> looked.emit(SimilarIndexer.Looked(vault, id, stored)) },
                ) { d, t -> progress.update { it.copy(done = d, total = t) } }
                progress.update { it.copy(running = false) }
            }
        }
    }

    private suspend fun search(targetId: String, feed: TestFeed = TestFeed()): List<SimilarScanner.Live> {
        val target = vault.database.files().get(targetId)!!
        val updates = mutableListOf<SimilarScanner.Live>()
        SimilarScanner.follow(context, vault, target, feed, stillOpen = { session.openVault === vault }, intervalMs = 0) { updates += it }
        return updates
    }

    @Test
    fun matchesAlreadyInTheIndexShowBeforeTheScanReadsAnythingNew() = runBlocking {
        val original = put("pier.jpg", jpeg(scene(800, 600, 0.6f)))
        val edit = put("pier-edit.jpg", jpeg(scene(640, 480, 0.58f), quality = 60))
        index()
        repeat(12) { put("stripes-$it.jpg", jpeg(stripes(400 + it * 10, 300))) }

        val updates = search(original.id)
        val first = updates.first()
        assertTrue("shown while the scan was still going", first.running)
        assertEquals(edit.id, first.matches.first().id)
        val last = updates.last()
        assertFalse(last.running)
        assertNull(last.stopped)
        assertEquals(12 to 12, last.done to last.total)
        assertEquals("the live ranking ends where a full ranking does", SimilarScanner.rank(vault, original.id), last.matches)
    }

    @Test
    fun aNewTargetIsReadFirstAndItsMatchesArriveAsTheyAreRead() = runBlocking {
        val edit = put("pier-edit.jpg", jpeg(scene(640, 480, 0.58f), quality = 60))
        repeat(8) { put("stripes-$it.jpg", jpeg(stripes(400 + it * 10, 300)), taken = it.toLong()) }
        val original = put("pier.jpg", jpeg(scene(800, 600, 0.6f)))

        val updates = search(original.id)
        // Sealed last, but read before the scan starts, so it has matches from the first update.
        assertTrue(SimilarLogic.usable(vault.database.embeddings().vector(original.id)))
        val seenAt = updates.first { u -> u.matches.any { it.id == edit.id } }
        assertTrue("the edit showed while the scan was still going", seenAt.running)
        assertEquals(edit.id, updates.last().matches.first().id)
        assertEquals(SimilarScanner.rank(vault, original.id), updates.last().matches)
    }

    @Test
    fun anUnreadableTargetStopsTheSearchBeforeAnyScan() = runBlocking {
        repeat(6) { put("p$it.jpg", jpeg(scene(400, 300, 0.2f + it * 0.1f))) }
        val broken = put("broken.jpg", ByteArray(4096) { (it * 31).toByte() })
        val feed = TestFeed()
        var threw = false
        try {
            search(broken.id, feed)
        } catch (e: SimilarScanner.TargetUnreadable) {
            threw = true
        }
        assertTrue(threw)
        assertEquals("the scan never started", 0, feed.starts)
        val looked = vault.database.files().all().count { vault.database.embeddings().vector(it.id) != null }
        assertEquals("only the target was read", 1, looked)
    }

    /**
     * Not a pass/fail check: scores real photos pushed to the emulator against each other, to
     * see where the cut-offs belong. Skipped unless photos were pushed to [CALIBRATION].
     */
    @Test
    fun calibrateOnRealPhotos() = runBlocking {
        val dir = File(CALIBRATION)
        val photos = dir.listFiles { f -> f.name.endsWith(".jpg") }?.sortedBy { it.name }.orEmpty()
        assumeTrue("no calibration photos", photos.isNotEmpty())
        val sealed = photos.map { f ->
            val bitmap = BitmapFactory.decodeFile(f.path)
            put(f.name, jpeg(bitmap, 92)).also { bitmap.recycle() }
        }
        index()
        for (file in sealed) {
            val line = SimilarScanner.rank(vault, file.id)!!.joinToString { s -> "${sealed.first { it.id == s.id }.name}=${"%.2f".format(s.score)}" }
            Log.i("SimilarCalib", "${file.name}: $line")
        }
        val dao = vault.database.embeddings()
        val vectors = sealed.associate { it.name to dao.vector(it.id) }
        for (a in sealed) for (b in sealed) if (a.name < b.name) {
            Log.i("SimilarPair", "${a.name} ${b.name} ${"%.3f".format(SimilarLogic.similarity(vectors[a.name], vectors[b.name]))}")
        }
    }

    companion object {
        const val CALIBRATION = "/data/local/tmp/similar-calib"
    }
}
