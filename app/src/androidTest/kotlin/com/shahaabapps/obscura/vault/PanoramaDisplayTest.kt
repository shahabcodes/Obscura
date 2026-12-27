package com.shahaabapps.obscura.vault

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shahaabapps.obscura.VideoLengthFixture
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * A wide panorama shown whole is decoded at about the size it's shown, not at full size: four of
 * them at full size in split view could run the app out of memory.
 */
@RunWith(AndroidJUnit4::class)
class PanoramaDisplayTest {

    private val fixture = VideoLengthFixture
    private val session get() = fixture.entry.session()

    @Before
    fun setUp() {
        fixture.wipe()
        runBlocking { session.create(VideoLengthFixture.PASSPHRASE.toCharArray()) }
    }

    @After
    fun tearDown() = fixture.wipe()

    @Test
    fun aPanoramaIsDecodedNearTheSizeShownAndThumbnailsAreUnchanged() = runBlocking {
        val jpeg = ByteArrayOutputStream().also { out ->
            Bitmap.createBitmap(8000, 1500, Bitmap.Config.RGB_565).apply { eraseColor(Color.CYAN) }
                .also { it.compress(Bitmap.CompressFormat.JPEG, 70, out) }.recycle()
        }.toByteArray()
        val vault = session.openVault!!
        val file = vault.files.put(jpeg.inputStream(), IncomingFile("pano.jpg", "image/jpeg", 1_700_000_000_000, width = 8000, height = 1500))

        val shown = vault.thumbnails.display(file, 1536)
        assertNotNull(shown)
        assertEquals(1536, maxOf(shown!!.width, shown.height))
        // Decoded at a quarter or less, then fitted: never the 8000-pixel original.
        assertTrue(shown.width * shown.height <= 1536 * 1536)

        // Thumbnails are cropped square and still measured by the short side.
        val thumb = vault.thumbnails.thumbnail(file)
        assertNotNull(thumb)
        assertEquals(ThumbnailStore.THUMB_SIDE, minOf(thumb!!.width, thumb.height))
    }
}
