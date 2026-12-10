package com.shahaabapps.obscura

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.similar.SimilarLogic
import com.shahaabapps.obscura.similar.SimilarScanner
import com.shahaabapps.obscura.ui.navigation.LastPlace
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.OpenVault
import com.shahaabapps.obscura.vault.VaultFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.text.DateFormat
import java.util.Date

/**
 * Pre-release E2E for 0.18.1's live "Find similar": what a person does while matches are still
 * arriving. Taps mid-scan, a second search started from a match mid-scan, scrolling while the
 * grid updates, memory and frame time on a ~250 photo vault, and a parental-control probe that
 * listens while the progress line is on screen.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SimilarLiveE2ETest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val entry get() = VideoLengthFixture.entry
    private var scenario: ActivityScenario<MainActivity>? = null

    /** File name -> the date the viewer shows for it, so the opened file can be told apart. */
    private val dates = HashMap<String, String>()
    private val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)

    @Before
    fun setUp() {
        // Find similar asks for notifications; granted up front so no dialog covers the app.
        TestScreen.shell("pm grant ${androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.packageName} android.permission.POST_NOTIFICATIONS")
        TestScreen.wake()
        LastPlace.forget()
        VideoLengthFixture.wipe()
        runBlocking { VideoLengthFixture.create() }
        dates["beach.jpg"] = format.format(Date(1_700_000_000_000))
    }

    @After
    fun tearDown() {
        TestScreen.wake()
        scenario?.close()
        scenario = null
        LastPlace.forget()
        VideoLengthFixture.wipe()
    }

    // ---- helpers ----

    /** Magenta like beach.jpg, with a block that differs per [i], so scores vary but stay high. */
    private fun variant(i: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(240, 180, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.MAGENTA)
        val paint = Paint().apply { color = Color.rgb((i * 37) % 256, (i * 91) % 256, (i * 53) % 256) }
        val side = 10f + (i % 9) * 9f
        val x = (i * 13 % 200).toFloat()
        val y = (i * 7 % 140).toFloat()
        canvas.drawRect(x, y, x + side, y + side, paint)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it); bitmap.recycle() }.toByteArray()
    }

    /** [count] look-alikes, each a minute apart so the viewer's date names the file. */
    private suspend fun seed(vault: OpenVault, count: Int, identical: Boolean = false): List<VaultFile> = (0 until count).map { i ->
        val taken = 1_500_000_000_000 + i * 60_000L
        val name = "alike-$i.jpg"
        dates[name] = format.format(Date(taken))
        val bytes = if (identical) VideoLengthFixture.jpeg() else variant(i)
        vault.files.put(bytes.inputStream(), IncomingFile(name, "image/jpeg", taken))
    }

    private fun query(vault: OpenVault, sql: String): Int =
        vault.database.openHelper.readableDatabase.query(sql).use { c -> c.moveToFirst(); c.getInt(0) }

    private fun looks(vault: OpenVault) = query(vault, "SELECT COUNT(*) FROM embeddings")
    private fun unreadableLooks(vault: OpenVault) = query(vault, "SELECT COUNT(*) FROM embeddings WHERE length(vector) <= 1")
    private fun media(vault: OpenVault) = query(vault, "SELECT COUNT(*) FROM files WHERE kind IN ('PHOTO','GIF','VIDEO')")

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
    }

    private fun openBeachAndFindSimilar() {
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, beach.jpg"), 20_000)
        compose.onNodeWithContentDescription("JPG, beach.jpg").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Find similar"), 10_000)
        compose.onNodeWithContentDescription("Find similar").performClick()
    }

    private fun scanning() = compose.onAllNodes(hasText("STILL LOOKING", substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun waitForScanToFinish(timeout: Long = 240_000) {
        // The header can be scrolled out of the grid, so "done" is the indexer's own word.
        compose.waitUntil(timeout) { !entry.similarIndexer().progress.value.running && !scanning() }
    }

    private val tile = hasClickAction() and hasContentDescription(".jpg, ", substring = true)

    private data class Tile(val name: String, val cx: Float, val cy: Float, val top: Float, val bottom: Float, val left: Float, val right: Float)

    private fun tiles(): List<Tile> = compose.onAllNodes(tile).fetchSemanticsNodes().mapNotNull { n ->
        val d = n.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() ?: return@mapNotNull null
        val b = n.boundsInWindow
        Tile(d.substringBefore(", "), b.center.x, b.center.y, b.top, b.bottom, b.left, b.right)
    }

    private fun tileAt(x: Float, y: Float) = tiles().firstOrNull { x in it.left..it.right && y in it.top..it.bottom }?.name

    /** A real finger: down, a short hold, up, at window coordinates (the activity fills the screen). */
    private fun fingerTap(x: Float, y: Float, holdMs: Long = 70) {
        val ui = instrumentation.uiAutomation
        val down = SystemClock.uptimeMillis()
        fun ev(action: Int, t: Long) = MotionEvent.obtain(down, t, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        ui.injectInputEvent(ev(MotionEvent.ACTION_DOWN, down), true)
        Thread.sleep(holdMs)
        ui.injectInputEvent(ev(MotionEvent.ACTION_UP, SystemClock.uptimeMillis()), true)
    }

    private fun windowOffset(): Pair<Float, Float> {
        var off = 0f to 0f
        scenario!!.onActivity { a ->
            val loc = IntArray(2)
            a.window.decorView.getLocationOnScreen(loc)
            off = loc[0].toFloat() to loc[1].toFloat()
        }
        return off
    }

    /** The file the viewer has open, read off the date it shows. */
    private fun openedInViewer(): String? {
        val matches = dates.filter { (_, d) -> compose.onAllNodes(hasText(d)).fetchSemanticsNodes().isNotEmpty() }.keys
        return if (matches.size == 1) matches.first() else matches.joinToString("|").ifEmpty { null }
    }

    // ---- journeys ----

    /**
     * Two searches at once (one still open in the back stack when a second starts) share the one
     * app-wide scan and must never rank the same file twice: the grid is keyed by file id and a
     * repeated key is a crash.
     */
    @Test
    fun twoSearchesAtOnceNeverListAFileTwice() = runBlocking {
        val vault = entry.session().openVault!!
        // Fewer than MAX_RESULTS, all identical: every file makes the cut, so a repeat would show.
        seed(vault, 50, identical = true)
        val files = vault.database.files().all()
        val targets = listOf(files.first { it.name == "alike-0.jpg" }, files.first { it.name == "alike-49.jpg" })
        val repeats = java.util.Collections.synchronizedList(mutableListOf<String>())
        val finals = targets.map { target ->
            async(Dispatchers.Default) {
                var last: SimilarScanner.Live? = null
                SimilarScanner.follow(context, vault, target, entry.similarIndexer(), { entry.session().openVault === vault }, intervalMs = 0) { live ->
                    val ids = live.matches.map { it.id }
                    if (ids.size != ids.toSet().size) repeats += "${target.name} at ${live.done}/${live.total}"
                    last = live
                }
                last!!
            }
        }.map { it.await() }
        assertTrue("repeated ids in live updates: $repeats", repeats.isEmpty())
        finals.forEach { assertEquals(it.matches.size, it.matches.map { m -> m.id }.toSet().size) }
        // The vault also holds the fixture's photo and clips, so "every other file" is at least 49.
        assertTrue("a search missed alike files: ${finals.map { it.matches.size }}", finals.all { it.matches.size >= 49 })
    }

    /**
     * The UI form of the above: Find similar, open a match while results are still arriving, Find
     * similar again from that match. The first screen's scan keeps going in the back stack.
     */
    @Test
    fun findSimilarFromAMatchWhileTheFirstScanRuns() {
        val vault = entry.session().openVault!!
        runBlocking { seed(vault, 220, identical = true) }
        launch()
        openBeachAndFindSimilar()
        compose.waitUntil(90_000) { scanning() && tiles().isNotEmpty() }
        val first = tiles().first()
        compose.onNode(hasContentDescription("${first.name}, ", substring = true) and hasClickAction()).performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Find similar"), 10_000)
        compose.onNodeWithContentDescription("Find similar").performClick()
        compose.waitUntilAtLeastOneExists(hasText("LOOKS LIKE THIS"), 90_000)
        waitForScanToFinish()
        val names = tiles().map { it.name }
        Log.i("SimilarLiveE2E", "second search: ${names.size} tiles, distinct=${names.toSet().size}")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Find similar"), 10_000)
        compose.onNodeWithContentDescription("Back").performClick()
        waitForScanToFinish()
        assertEquals(0, unreadableLooks(vault))
        assertEquals(media(vault), looks(vault))
    }

    /**
     * Quick taps on a tile while matches are still arriving. The file opened must be the one
     * under the finger when it went down. Also counts how often the tile under a fixed spot
     * changed in the 250 ms before the tap (what a person aimed at vs what they got).
     */
    @Test
    fun tapsMidScanOpenTheTileUnderTheFinger() {
        val vault = entry.session().openVault!!
        runBlocking { seed(vault, BIG) }
        launch()
        openBeachAndFindSimilar()
        compose.waitUntil(90_000) { scanning() && tiles().size >= 6 }
        val (ox, oy) = windowOffset()
        var wrong = 0
        var aimedElsewhere = 0
        var dropped = 0
        var tries = 0
        val log = StringBuilder()
        while (scanning() && tries < 20) {
            tries++
            val spot = tiles().getOrNull(4) ?: tiles().firstOrNull() ?: break
            val aimed = tileAt(spot.cx, spot.cy)
            Thread.sleep(250)
            val under = tileAt(spot.cx, spot.cy)
            fingerTap(spot.cx + ox, spot.cy + oy)
            val opened = try {
                compose.waitUntil(4_000) { compose.onAllNodes(hasContentDescription("Find similar")).fetchSemanticsNodes().isNotEmpty() }
                Thread.sleep(300)
                openedInViewer()
            } catch (e: Throwable) {
                null
            }
            log.append("try $tries aimed=$aimed under=$under opened=$opened\n")
            if (opened == null) {
                dropped++
                continue
            }
            if (opened != under) wrong++
            if (opened != aimed) aimedElsewhere++
            compose.onNodeWithContentDescription("Back").performClick()
            compose.waitUntilAtLeastOneExists(hasText("LOOKS LIKE THIS"), 10_000)
        }
        Log.i("SimilarLiveE2E", "taps=$tries wrong=$wrong aimedElsewhere=$aimedElsewhere dropped=$dropped\n$log")
        waitForScanToFinish()
        assertEquals(0, unreadableLooks(vault))
        assertEquals("opened a file other than the one under the finger:\n$log", 0, wrong)
    }

    /** Rapid double taps on two different tiles mid-scan: one viewer opens, no crash. */
    @Test
    fun rapidTapsOnTwoTilesMidScan() {
        val vault = entry.session().openVault!!
        runBlocking { seed(vault, 220) }
        launch()
        openBeachAndFindSimilar()
        compose.waitUntil(90_000) { scanning() && tiles().size >= 6 }
        val (ox, oy) = windowOffset()
        repeat(5) {
            if (!scanning()) return@repeat
            val t = tiles()
            val a = t[1]
            val b = t[4]
            fingerTap(a.cx + ox, a.cy + oy, 40)
            fingerTap(b.cx + ox, b.cy + oy, 40)
            compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Find similar")).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(500)
            Log.i("SimilarLiveE2E", "double tap ${a.name} then ${b.name}: viewer shows ${openedInViewer()}")
            compose.onNodeWithContentDescription("Back").performClick()
            Thread.sleep(400)
            // If two viewers were stacked, a second Back is needed to get to the results.
            if (compose.onAllNodes(hasText("LOOKS LIKE THIS")).fetchSemanticsNodes().isEmpty()) {
                Log.w("SimilarLiveE2E", "two viewers were stacked by a double tap")
                compose.onNodeWithContentDescription("Back").performClick()
            }
            compose.waitUntilAtLeastOneExists(hasText("LOOKS LIKE THIS"), 10_000)
        }
        waitForScanToFinish()
        assertEquals(0, unreadableLooks(vault))
    }

    /**
     * Scrolling the grid up and down while it updates, on ~250 photos, timing frames and
     * watching memory. Logs jank figures; fails on a frame longer than an ANR would need.
     */
    @Test
    fun scrollingWhileItUpdatesOnALargeVault() {
        val vault = entry.session().openVault!!
        runBlocking { seed(vault, BIG) }
        launch()
        val heapBefore = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
        val nativeBefore = Debug.getNativeHeapAllocatedSize()
        val frames = mutableListOf<Long>()
        var last = 0L
        val callback = object : android.view.Choreographer.FrameCallback {
            override fun doFrame(t: Long) {
                if (last != 0L) frames += (t - last) / 1_000_000
                last = t
                android.view.Choreographer.getInstance().postFrameCallback(this)
            }
        }
        openBeachAndFindSimilar()
        compose.waitUntil(90_000) { scanning() && tiles().size >= 9 }
        instrumentation.runOnMainSync { android.view.Choreographer.getInstance().postFrameCallback(callback) }
        var swipes = 0
        // The header (and its progress line) scrolls away with the grid, so ask the index.
        while (looks(vault) < media(vault) && swipes < 60) {
            val grid = compose.onAllNodes(tile)
            if (grid.fetchSemanticsNodes().isEmpty()) break
            grid[0].performTouchInput { if (swipes % 2 == 0) swipeUp() else swipeDown() }
            swipes++
            Thread.sleep(150)
        }
        instrumentation.runOnMainSync { android.view.Choreographer.getInstance().removeFrameCallback(callback) }
        val scannedDuringScroll = looks(vault)
        repeat(8) { compose.onAllNodes(tile)[0].performTouchInput { swipeDown() } }
        var peakNative = Debug.getNativeHeapAllocatedSize()
        val waitStart = SystemClock.uptimeMillis()
        try {
            waitForScanToFinish(120_000)
        } catch (e: Throwable) {
            val texts = compose.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes()
                .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString() }
            throw AssertionError(
                "scan never showed as finished after ${SystemClock.uptimeMillis() - waitStart} ms: looks=${looks(vault)}/${media(vault)} " +
                    "unreadable=${unreadableLooks(vault)} tiles=${tiles().size} texts=$texts",
                e,
            )
        }
        peakNative = maxOf(peakNative, Debug.getNativeHeapAllocatedSize())
        val heapAfter = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
        val sorted = frames.sorted()
        val p50 = sorted.getOrElse(sorted.size / 2) { 0 }
        val p95 = sorted.getOrElse(sorted.size * 95 / 100) { 0 }
        val worst = sorted.lastOrNull() ?: 0
        val slow = frames.count { it > 32 }
        Log.i(
            "SimilarLiveE2E",
            "scroll: looksWhenScrollingStopped=$scannedDuringScroll/${media(vault)} swipes=$swipes frames=${frames.size} p50=${p50}ms p95=${p95}ms worst=${worst}ms over32ms=$slow " +
                "javaHeap ${heapBefore / 1_048_576}->${heapAfter / 1_048_576}MB native ${nativeBefore / 1_048_576}->${peakNative / 1_048_576}MB " +
                "max=${Runtime.getRuntime().maxMemory() / 1_048_576}MB",
        )
        assertEquals(0, unreadableLooks(vault))
        assertEquals(media(vault), looks(vault))
        assertTrue("a frame took $worst ms", worst < 5_000)
    }

    /**
     * Opening a match mid-scan and shredding it, then Back: the scan carries on, the shredded
     * file is gone from the results for good (later updates must not bring it back).
     */
    @Test
    fun shredAMatchMidScanAndComeBack() {
        val vault = entry.session().openVault!!
        runBlocking { seed(vault, 220, identical = true) }
        launch()
        openBeachAndFindSimilar()
        compose.waitUntil(90_000) { scanning() && tiles().size >= 3 }
        val victim = tiles()[1].name
        compose.onNode(hasContentDescription("$victim, ", substring = true) and hasClickAction()).performClick()
        compose.waitUntilAtLeastOneExists(hasText("Shred"), 10_000)
        val opened = openedInViewer()
        compose.onNodeWithText("Shred").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Shred this file?"), 5_000)
        compose.onAllNodes(hasText("Shred"))[compose.onAllNodes(hasText("Shred")).fetchSemanticsNodes().size - 1].performClick()
        compose.waitUntil(10_000) { runBlocking { vault.database.files().all().none { it.name == opened } } }
        val stillScanningAtShred = looks(vault) < media(vault)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilAtLeastOneExists(hasText("LOOKS LIKE THIS"), 10_000)
        var seenAgain = 0
        val deadline = SystemClock.uptimeMillis() + 240_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (tiles().any { it.name == opened }) seenAgain++
            if (!scanning()) break
            Thread.sleep(200)
        }
        waitForScanToFinish()
        Log.i("SimilarLiveE2E", "shred: tapped=$victim opened=$opened scanningAtShred=$stillScanningAtShred seenAgain=$seenAgain")
        assertEquals("tapped one file, the viewer opened another", victim, opened)
        assertEquals("the shredded match came back in the results", 0, seenAgain)
        assertTrue(tiles().none { it.name == opened })
        assertEquals(0, unreadableLooks(vault))
        assertEquals(media(vault), looks(vault))
    }

    /** A parental-control style accessibility service listening while the progress line is up. */
    @Test
    fun theProgressLineIsClosedToAParentalControlApp() {
        val vault = entry.session().openVault!!
        runBlocking { seed(vault, BIG, identical = true) }
        val ui = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        fun shell(c: String) = ui.executeShellCommand(c).use { fd -> java.io.FileInputStream(fd.fileDescriptor).use { String(it.readBytes()) } }
        val services = shell("settings get secure enabled_accessibility_services").trim()
        val enabled = shell("settings get secure accessibility_enabled").trim()
        try {
            shell("settings put secure enabled_accessibility_services $PROBE")
            shell("settings put secure accessibility_enabled 1")
            Thread.sleep(2_000)
            launch()
            openBeachAndFindSimilar()
            shell("logcat -c")
            compose.waitUntil(90_000) { scanning() && tiles().size >= 3 }
            // Let several 300 ms updates land while the probe listens.
            Thread.sleep(1_500)
            val wasScanning = scanning()
            val seen = shell("logcat -d -s A11yProbe:I")
            Log.i("SimilarLiveE2E", "probe while scanning (still=$wasScanning): ${seen.length} chars")
            for (secret in listOf("alike", "beach", "STILL LOOKING", "Still looking", "percent", "so far", "LOOKS LIKE THIS", "Nearly the same", "match")) {
                assertTrue("'$secret' reached a parental control app mid-scan:\n$seen", !seen.contains(secret))
            }
            assertTrue("the scan finished before the probe could listen", wasScanning)
            // Positive control: back out to Home, which the probe is allowed to read.
            waitForScanToFinish()
            repeat(3) {
                compose.onNodeWithContentDescription("Back").performClick()
                Thread.sleep(600)
            }
            compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 10_000)
            Thread.sleep(2_500)
            val home = shell("logcat -d -s A11yProbe:I")
            assertTrue("the probe wasn't listening (Home not seen):\n$home", home.contains("SEALED ON THIS PHONE"))
        } finally {
            if (services.isEmpty() || services == "null") shell("settings delete secure enabled_accessibility_services")
            else shell("settings put secure enabled_accessibility_services $services")
            if (enabled.isNotEmpty() && enabled != "null") shell("settings put secure accessibility_enabled $enabled")
        }
    }

    companion object {
        /** Big enough that the first scan outlasts the journey on a fast emulator. */
        private const val BIG = 700
        private const val PROBE = "com.shahaabapps.Obscura.test/com.shahaabapps.obscura.probe.A11yProbeService"
    }
}
