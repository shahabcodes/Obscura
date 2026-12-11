package com.shahaabapps.obscura.similar

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.sqrt

/**
 * The bundled search model, run for real on the phone: it must give the same answers as the
 * reference model, and typed words must find the right sealed photos. The sample photos
 * (scikit-image's public-domain set) live only in the test APK.
 */
@RunWith(AndroidJUnit4::class)
class PhotoSearchTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
    private val root = File(context.cacheDir, "photo-search-test-${System.nanoTime()}")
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
            KeystoreBinding("obscura.test.photosearch.pin"), KeystoreGate("obscura.test.photosearch.bio"), KdfParams(1024, 1, 1),
        )
        session.create("passphrase".toCharArray())
        vault = session.openVault!!
    }

    @After
    fun tearDown() {
        session.lock()
        root.deleteRecursively()
        KeystoreBinding("obscura.test.photosearch.pin").delete()
    }

    private fun cosine(a: FloatArray, b: FloatArray): Double {
        var dot = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        return dot / sqrt(na * nb)
    }

    private suspend fun seal(vararg names: String) = names.associateWith { name ->
        val bytes = testAssets.open("clip/$name.jpg").use { it.readBytes() }
        vault.files.put(bytes.inputStream(), IncomingFile("IMG_$name.jpg", "image/jpeg", 1_700_000_000_000)).id
    }

    @Test
    fun theTextModelMatchesTheReference() {
        val reference = JSONObject(testAssets.open("clip/reference.json").bufferedReader().use { it.readText() })
        val expected = reference.getJSONArray("vector").let { a -> FloatArray(a.length()) { a.getDouble(it).toFloat() } }
        val got = ClipText(context).use { it.embed(reference.getString("text")) }
        assertEquals(expected.size, got.size)
        assertTrue("cosine ${cosine(expected, got)}", cosine(expected, got) > 0.995)
    }

    @Test
    fun typedWordsFindTheRightPhoto() = runBlocking {
        val ids = seal("cat", "coffee", "astronaut", "rocket", "coins")
        SimilarScanner.index(context, vault, stillOpen = { session.openVault === vault }) { _, _ -> }
        val dao = vault.database.embeddings()
        assertEquals(5, dao.clipCount(TextSearchLogic.VERSION_HEX))
        assertEquals(5, dao.mediaCount())
        ClipText(context).use { text ->
            for ((words, expected) in listOf("a cat" to "cat", "a cup of coffee" to "coffee", "an astronaut" to "astronaut", "a rocket launch" to "rocket", "old coins" to "coins")) {
                val found = PhotoSearchViewModel.rankByWords(vault, text.embed(words))
                assertTrue("\"$words\" found nothing", found.isNotEmpty())
                assertEquals("\"$words\" ranked ${found.map { it.name }}", ids.getValue(expected), found.first().id)
            }
            // Something none of them show finds nothing rather than a wrong guess.
            val none = PhotoSearchViewModel.rankByWords(vault, text.embed("a dog on the beach"))
            assertTrue("dog found ${none.map { it.name }}", none.isEmpty())
        }
    }

    @Test
    fun theScanAddsSearchLooksWithoutRedoingFindSimilar() = runBlocking {
        val ids = seal("cat", "coffee")
        val dao = vault.database.embeddings()
        // As if Find similar had already read both files before this version.
        SimilarScanner.index(context, vault, stillOpen = { true }) { _, _ -> }
        val similarBefore = ids.values.associateWith { dao.vector(it)!!.copyOf() }
        vault.database.openHelper.writableDatabase.execSQL("DELETE FROM clip_embeddings")
        var total = -1
        SimilarScanner.index(context, vault, stillOpen = { true }) { _, t -> total = t }
        assertEquals(2, total)
        assertEquals(2, dao.clipCount(TextSearchLogic.VERSION_HEX))
        for ((id, before) in similarBefore) assertTrue(before.contentEquals(dao.vector(id)!!))
        // Nothing left to read the next time round.
        SimilarScanner.index(context, vault, stillOpen = { true }) { _, t -> total = t }
        assertEquals(0, total)
    }

    @Test
    fun shreddingAFileTakesItsSearchLookWithIt() = runBlocking {
        val ids = seal("cat", "coffee")
        SimilarScanner.index(context, vault, stillOpen = { true }) { _, _ -> }
        val cat = vault.database.files().get(ids.getValue("cat"))!!
        vault.shred(cat)
        val dao = vault.database.embeddings()
        assertEquals(null, dao.clipVector(cat.id))
        assertEquals(1, dao.clipCount(TextSearchLogic.VERSION_HEX))
        ClipText(context).use { text ->
            assertTrue(PhotoSearchViewModel.rankByWords(vault, text.embed("a cat")).none { it.id == cat.id })
        }
    }
}
