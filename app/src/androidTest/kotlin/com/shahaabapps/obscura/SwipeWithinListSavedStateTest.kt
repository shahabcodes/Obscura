package com.shahaabapps.obscura

import android.content.Context
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.room.withTransaction
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.vault.Album
import com.shahaabapps.obscura.vault.FileKind
import com.shahaabapps.obscura.vault.FileStore
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.VaultFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The list a photo was opened among is kept in the screen's saved state (rememberSaveable), and
 * saved state crosses Binder when the app goes to the background. A big album (index rows only,
 * the way LargeVaultTest seeds 20,000) must not take the app down when the user presses Home.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SwipeWithinListSavedStateTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private val entry get() = VideoLengthFixture.entry

    private fun seed(rows: Int, withVideo: Boolean = false) = runBlocking {
        entry.session().create(VideoLengthFixture.PASSPHRASE.toCharArray())
        val vault = entry.session().openVault!!
        val album = Album("big-album", "Big", 0xFF5EF0C2, System.currentTimeMillis())
        vault.database.albums().insert(album)
        val now = System.currentTimeMillis()
        val top = vault.files.put(VideoLengthFixture.jpeg().inputStream(), IncomingFile("top.jpg", "image/jpeg", now + 60_000)).id
        vault.database.files().setAlbum(top, album.id)
        if (withVideo) {
            VideoLengthFixture.seal(VideoLengthFixture.encodeMp4(2, "clip-src.mp4"), "clip.mp4", now + 120_000)
            val clip = vault.database.files().observeAll().first().single { it.name == "clip.mp4" }
            vault.database.files().setAlbum(clip.id, album.id)
        }
        val db = vault.database
        db.withTransaction {
            repeat(rows) { i ->
                db.files().insert(
                    VaultFile(
                        id = FileStore.newId(), name = "IMG_%05d.jpg".format(i), mimeType = "image/jpeg",
                        kind = FileKind.PHOTO, sizeBytes = 4_000_000L + i, takenAt = now - i * 3_600_000L,
                        sealedAt = now, wrappedKey = ByteArray(72) { (it + i).toByte() }, sha256 = "%064x".format(i),
                        width = 4032, height = 3024, albumId = album.id,
                    ),
                )
            }
        }
    }

    @Before
    fun setUp() {
        VideoLengthFixture.wipe()
        TestScreen.wake()
        entry.autoLock().delayMs = 30_000
    }

    @After
    fun tearDown() {
        TestScreen.shell("monkey -p ${context.packageName} -c android.intent.category.LAUNCHER 1")
        Thread.sleep(1_000)
        scenario?.close()
        VideoLengthFixture.wipe()
    }

    private fun openTopAndGoHome(rows: Int, playVideo: Boolean = false) {
        seed(rows, playVideo)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
        compose.onNodeWithContentDescription("Albums").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("Album Big", substring = true), 30_000)
        compose.onNodeWithContentDescription("Album Big", substring = true).performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("JPG, top.jpg"), 30_000)
        compose.onNodeWithContentDescription("JPG, top.jpg").performClick()
        compose.waitUntilAtLeastOneExists(hasText(" OF ", substring = true), 30_000)
        if (playVideo) {
            // The clip is the album's newest, just before top.jpg: swipe back to it and play it.
            compose.onRoot().performTouchInput { swipeRight() }
            compose.waitUntilAtLeastOneExists(hasContentDescription("Play video"), 10_000)
            compose.onNodeWithContentDescription("Play video").performClick()
            compose.waitUntilAtLeastOneExists(hasTestTag("Video stage"), 20_000)
            Thread.sleep(1_500)
        }
        // Home: the activity stops and its saved state goes to the system.
        TestScreen.shell("input keyevent KEYCODE_HOME")
        Thread.sleep(4_000)
        val alive = TestScreen.shell("pidof ${context.packageName}").isNotBlank()
        assertTrue("app process gone after Home with a $rows-file album", alive)
    }

    @Test
    fun albumOf3000_goesHomeSafely() = openTopAndGoHome(3_000)

    @Test
    fun albumOf16000_goesHomeSafely() = openTopAndGoHome(16_000)

    /** The viewer and the player opened from it each keep the album's list: two copies. */
    @Test
    fun albumOf7000_viewerThenVideo_goesHomeSafely() = openTopAndGoHome(7_000, playVideo = true)
}
