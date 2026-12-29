package com.shahaabapps.obscura

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.UnlockResult
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The best of a month or a year, through the real screens with the real models. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class BestOfJourneyTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fixture = VideoLengthFixture
    private val session get() = fixture.entry.session()
    private val decoy = "harbour lantern thicket pebble"
    private var scenario: ActivityScenario<MainActivity>? = null

    private fun at(year: Int, month: Int, day: Int) =
        LocalDateTime.of(year, month, day, 12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun sample(name: String): Bitmap = instrumentation.context.assets.open("clip/$name.jpg").use(BitmapFactory::decodeStream)

    private fun jpeg(bitmap: Bitmap, quality: Int = 92) = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    /** The same picture, badly taken: out of focus and almost dark. */
    private fun spoiled(name: String): ByteArray {
        val good = sample(name)
        val soft = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(good, 14, 14, true), good.width, good.height, true)
        val dark = Bitmap.createBitmap(good.width, good.height, Bitmap.Config.ARGB_8888)
        val dim = Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(0.12f, 0.12f, 0.12f, 1f) }) }
        Canvas(dark).drawBitmap(soft, 0f, 0f, dim)
        return jpeg(dark)
    }

    private suspend fun put(bytes: ByteArray, name: String, takenAt: Long, mime: String = "image/jpeg") =
        session.openVault!!.files.put(bytes.inputStream(), IncomingFile(name, mime, takenAt))

    @Before
    fun setUp() {
        TestScreen.wake()
        TestScreen.shell("pm grant ${instrumentation.targetContext.packageName} android.permission.POST_NOTIFICATIONS")
        fixture.wipe()
        com.shahaabapps.obscura.ui.navigation.LastPlace.forget()
        runBlocking {
            session.create(fixture.PASSPHRASE.toCharArray())
            session.removeDecoy()
            put(jpeg(sample("cat")), "cat good.jpg", at(2024, 3, 5))
            put(jpeg(sample("cat"), 70), "cat again.jpg", at(2024, 3, 5) + 2_000) // the same burst
            put(spoiled("coffee"), "coffee bad.jpg", at(2024, 3, 9))
            put(jpeg(sample("rocket")), "Screenshot_rocket.jpg", at(2024, 3, 10))
            put(jpeg(sample("astronaut")), "astronaut.jpg", at(2024, 6, 1))
            fixture.seal(fixture.encodeMp4(2, "best.mp4"), "clip.mp4", at(2024, 6, 2))
            put(jpeg(sample("coffee")), "coffee.jpg", at(2023, 11, 1))
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE"), 20_000)
    }

    @After
    fun tearDown() {
        scenario?.close()
        fixture.entry.similarIndexer().stop()
        fixture.wipe()
    }

    private fun openFromHome() {
        compose.onNodeWithText("Best of").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Whole year"), 10_000)
    }

    private fun chip(text: String) {
        compose.onNodeWithText(text).performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText(text) and isSelected(), 5_000)
    }

    private fun waitForPick(place: Int, name: String) =
        compose.waitUntilAtLeastOneExists(hasContentDescription("Number $place,", substring = true) and hasContentDescription(name, substring = true), 90_000)

    private fun missing(name: String) = compose.onAllNodes(hasContentDescription(name, substring = true)).assertCountEquals(0)

    @Test
    fun theBestOfAMonthThenOfAYear() {
        openFromHome()
        // Newest month first, without being asked.
        compose.waitUntilAtLeastOneExists(hasText("June 2024"), 10_000)
        waitForPick(1, "astronaut.jpg")
        chip("March")
        waitForPick(1, "cat good.jpg")
        waitForPick(2, "coffee bad.jpg")
        missing("cat again.jpg") // one of each burst
        missing("Screenshot_rocket.jpg")
        chip("Whole year")
        compose.waitUntilAtLeastOneExists(hasText("BEST 4 OF 5 · CHOSEN ON THIS PHONE"), 20_000)
        missing("coffee.jpg") // another year
        chip("Videos")
        waitForPick(1, "clip.mp4")
        missing("astronaut.jpg")
        chip("GIFs")
        compose.waitUntilAtLeastOneExists(hasText("There are no GIFs", substring = true), 10_000)
        chip("2023")
        chip("All")
        waitForPick(1, "coffee.jpg")
        missing("cat good.jpg")
        // Opens the picture itself, and Back returns to the picks.
        compose.onNodeWithContentDescription("Number 1, photo, coffee.jpg").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("coffee.jpg"), 10_000)
    }

    @Test
    fun aFavouriteOrAShredChangesThePicks() {
        openFromHome()
        chip("March")
        waitForPick(1, "cat good.jpg")
        compose.onNodeWithText("Select all").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Shred"), 5_000)
        val cat = runBlocking { session.openVault!!.database.files().all().single { it.name == "cat good.jpg" } }
        runBlocking { fixture.entry.shredUndo().shred(listOf(cat)) }
        compose.waitUntilDoesNotExist(hasContentDescription("cat good.jpg", substring = true), 10_000)
        waitForPick(1, "cat again.jpg") // the next one of the burst takes its place
    }

    /** A burst long enough to fill the whole shortlist doesn't hide the other picture of the year. */
    @Test
    fun aVeryLongBurstDoesNotHideTheRest() {
        openFromHome()
        chip("March")
        waitForPick(1, "cat good.jpg")
        waitForPick(2, "coffee bad.jpg")
        runBlocking {
            val database = session.openVault!!.database
            val looks = database.embeddings()
            // As the scan would have read them, without the minutes that takes.
            suspend fun like(name: String, bytes: ByteArray, copy: String, takenAt: Long, favourite: Boolean) {
                val from = database.files().all().single { it.name == name }.id
                val id = put(bytes, copy, takenAt).id
                looks.putIfPresent(id, looks.vector(from)!!)
                looks.putClipIfPresent(id, looks.clipVector(from)!!)
                if (favourite) database.files().setFavorite(id, true)
            }
            val cat = jpeg(sample("cat"))
            repeat(130) { like("cat good.jpg", cat, "burst $it.jpg", at(2022, 4, 5) + it * 1_000L, favourite = true) }
            like("coffee bad.jpg", spoiled("coffee"), "the other one.jpg", at(2022, 9, 1), favourite = false)
        }
        chip("2022")
        chip("Whole year")
        waitForPick(2, "the other one.jpg")
        compose.waitUntilAtLeastOneExists(hasText("BEST 2 OF 131 · CHOSEN ON THIS PHONE"), 20_000)
    }

    @Test
    fun theGalleryOpensTheMonthItIsAskedFor() {
        compose.onNodeWithText("Photos").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Best of June 2024"), 20_000)
        compose.onNodeWithContentDescription("Best of June 2024").performClick()
        compose.waitUntilAtLeastOneExists(hasText("June") and isSelected(), 10_000)
        waitForPick(1, "astronaut.jpg")
    }

    /** What was picked in one vault is never seen from the other, on the first frame or later. */
    @Test
    fun theDecoyHasItsOwnBest() {
        runBlocking { assertEquals(UnlockResult.Success, session.createDecoy(decoy.toCharArray(), null)) }
        openFromHome()
        waitForPick(1, "astronaut.jpg")
        instrumentation.runOnMainSync { session.lock() }
        compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase."), 10_000)
        compose.onNode(hasSetTextAction()).performTextInput(decoy)
        compose.onNodeWithText("Unlock").performClick()
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE"), 20_000)
        assertTrue(session.openVault!!.isDecoy)
        compose.onNodeWithText("Best of").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Nothing to choose from yet."), 10_000)
        missing("astronaut.jpg")
        compose.onAllNodes(hasText("2024", substring = true)).assertCountEquals(0)
    }

    /** Locked in the middle of choosing: no crash, and it is there again afterwards. */
    @Test
    fun lockingWhileChoosingIsSafe() {
        openFromHome()
        repeat(3) {
            instrumentation.runOnMainSync { session.lock() }
            compose.waitUntilAtLeastOneExists(hasText("Enter your passphrase."), 10_000)
            compose.onNode(hasSetTextAction()).performTextInput(fixture.PASSPHRASE)
            compose.onNodeWithText("Unlock").performClick()
            compose.waitUntilAtLeastOneExists(hasText("Whole year"), 20_000)
        }
        waitForPick(1, "astronaut.jpg")
    }
}
