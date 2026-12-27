package com.shahaabapps.obscura.vault

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shahaabapps.obscura.VideoLengthFixture
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Takes the index back to how an older release left it: later tables and columns gone too. */
internal fun SupportSQLiteDatabase.takeBackTo(version: Int) {
    execSQL("DROP TABLE shredding")
    execSQL("DROP TABLE playback_positions")
    if (version < 8) execSQL("DROP TABLE kept_sets")
    if (version < 7) execSQL("ALTER TABLE files DROP COLUMN vframes")
    if (version < 6) execSQL("DROP TABLE clip_embeddings")
    if (version < 5) execSQL("DROP TABLE embeddings")
    execSQL("PRAGMA user_version = $version")
}

/** A vault from the release before undo and resume opens with everything in it, and both work. */
@RunWith(AndroidJUnit4::class)
class IndexUpgradeTest {
    private val fixture = VideoLengthFixture
    private val session get() = fixture.entry.session()

    @Before fun setUp() = fixture.wipe()
    @After fun tearDown() = fixture.wipe()

    @Test
    fun aVaultFromVersion8KeepsItsFilesAlbumsAndFavourites() = runBlocking {
        session.create(fixture.PASSPHRASE.toCharArray())
        val old = session.openVault!!
        val content = ByteArray(5_000) { it.toByte() }
        val file = old.files.put(content.inputStream(), IncomingFile("kept.bin", "application/octet-stream", 1L))
        old.database.albums().insert(Album("a1", "Trip", 0, 1))
        old.database.files().setAlbum(file.id, "a1")
        old.database.files().setFavorite(file.id, true)
        old.database.openHelper.writableDatabase.takeBackTo(8)
        session.lock()

        assertEquals(UnlockResult.Success, session.unlockWithPassphrase(fixture.PASSPHRASE.toCharArray()))
        val vault = session.openVault!!
        val row = vault.database.files().get(file.id)!!
        assertEquals("a1", row.albumId)
        assertEquals(true, row.favorite)
        assertArrayEquals(content, vault.files.open(row).use { it.readBytes() })
        assertEquals(0, vault.database.shredding().count())
        vault.database.positions().put(file.id, 42_000)
        assertEquals(1, vault.database.positions().all().size)
    }
}
