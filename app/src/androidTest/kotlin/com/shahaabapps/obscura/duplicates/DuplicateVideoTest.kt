package com.shahaabapps.obscura.duplicates

import android.media.MediaMetadataRetriever
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shahaabapps.obscura.VideoLengthFixture
import com.shahaabapps.obscura.vault.IncomingFile
import com.shahaabapps.obscura.vault.VaultFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The duplicate finder on real, really encoded videos: the same clip saved twice at different
 * sizes and quality (as a chat app re-sends it) is found, and different clips are not.
 */
@RunWith(AndroidJUnit4::class)
class DuplicateVideoTest {

    private val fixture = VideoLengthFixture
    private val context get() = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        fixture.wipe()
        runBlocking { fixture.entry.session().create(VideoLengthFixture.PASSPHRASE.toCharArray()) }
    }

    @After
    fun tearDown() = fixture.wipe()

    private fun encode(name: String, scene: Int, seconds: Int, width: Int, height: Int, bitRate: Int): File =
        TestClips.encode(context, name, scene, seconds, width, height, bitRate)

    private suspend fun seal(file: File): VaultFile {
        val retriever = MediaMetadataRetriever()
        val (duration, w, h) = try {
            retriever.setDataSource(file.path)
            Triple(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong(),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt(),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt(),
            )
        } finally {
            retriever.release()
        }
        val sealed = fixture.entry.session().openVault!!.files.put(
            file.inputStream(),
            IncomingFile(file.name, "video/mp4", 1_700_000_000_000, width = w, height = h, durationMs = duration),
        )
        file.delete()
        return sealed
    }

    @Test
    fun theSameClipSavedTwiceIsFoundAndDifferentClipsAreNot() = runBlocking {
        val original = seal(encode("original.mp4", scene = 0, seconds = 4, width = 320, height = 240, bitRate = 1_500_000))
        // The same clip as a chat app re-sends it: smaller and far more compressed.
        val resent = seal(encode("resent.mp4", scene = 0, seconds = 4, width = 160, height = 128, bitRate = 120_000))
        // A different scene of the same length, and the same scene at a different length.
        seal(encode("other.mp4", scene = 1, seconds = 4, width = 320, height = 240, bitRate = 1_500_000))
        seal(encode("longer.mp4", scene = 0, seconds = 9, width = 320, height = 240, bitRate = 1_500_000))

        val groups = DuplicateScanner.scan(fixture.entry.session().openVault!!) { _, _ -> }
        val g = groups.single()
        assertEquals(DuplicateKind.LOOK_ALIKE, g.kind)
        assertEquals(setOf(original.id, resent.id), g.files.map { it.id }.toSet())
        assertEquals("the sharper copy is kept", original.id, g.best.id)
        assertEquals(listOf(resent.id), g.extras.map { it.id })

        // The frames read to confirm the match are kept, so the next scan (say after a lock cut
        // this one short) reads none again and finds the same group.
        val vault = fixture.entry.session().openVault!!
        val stored = vault.database.files().all().filter { it.vframes != null }.map { it.id }.toSet()
        assertTrue("the two copies' frames are kept", stored.containsAll(setOf(original.id, resent.id)))
        var reread = 0
        val again = DuplicateScanner.scan(vault, onVideoProgress = { _, _ -> reread++ }) { _, _ -> }
        assertEquals("no video read twice", 0, reread)
        assertEquals(setOf(original.id, resent.id), again.single().files.map { it.id }.toSet())
    }

    @Test
    fun anExactCopyOfAVideoIsStillFound() = runBlocking {
        val file = encode("clip.mp4", scene = 1, seconds = 3, width = 320, height = 240, bitRate = 800_000)
        val copy = File(context.cacheDir, "clip copy.mp4").also { file.copyTo(it, overwrite = true) }
        seal(file)
        seal(copy)
        val g = DuplicateScanner.scan(fixture.entry.session().openVault!!) { _, _ -> }.single()
        assertEquals(DuplicateKind.EXACT, g.kind)
        assertTrue(g.files.size == 2)
    }
}
