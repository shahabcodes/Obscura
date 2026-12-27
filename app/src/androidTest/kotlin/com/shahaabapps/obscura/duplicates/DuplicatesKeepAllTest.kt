package com.shahaabapps.obscura.duplicates

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.VideoLengthFixture
import com.shahaabapps.obscura.vault.IncomingFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** "Keep all" on a set: nothing in it is shredded, and it isn't suggested again, until undone. */
@RunWith(AndroidJUnit4::class)
class DuplicatesKeepAllTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fixture = VideoLengthFixture
    private val session get() = fixture.entry.session()

    @Before
    fun setUp() {
        fixture.wipe()
        runBlocking { session.create(VideoLengthFixture.PASSPHRASE.toCharArray()) }
    }

    @After
    fun tearDown() = fixture.wipe()

    private fun results(): Pair<DuplicatesViewModel, DuplicatesUi.Results> {
        lateinit var vm: DuplicatesViewModel
        instrumentation.runOnMainSync { vm = DuplicatesViewModel(session, fixture.entry.shredUndo()) }
        val end = System.currentTimeMillis() + 30_000
        while (vm.ui.value !is DuplicatesUi.Results && System.currentTimeMillis() < end) Thread.sleep(50)
        return vm to vm.ui.value as DuplicatesUi.Results
    }

    @Test
    fun keepingASetKeepsEveryCopyAndRemembersIt() {
        runBlocking {
            val files = session.openVault!!.files
            repeat(2) { i ->
                val bytes = ByteArray(8 * 1024) { (it * 13 + i * 5).toByte() }
                files.put(bytes.inputStream(), IncomingFile("doc-$i.bin", "application/octet-stream", 1_700_000_000_000 + i))
                files.put(bytes.inputStream(), IncomingFile("doc-$i copy.bin", "application/octet-stream", 1_700_000_500_000 + i))
            }
        }
        val (vm, first) = results()
        assertEquals(2, first.groups.size)
        val keep = first.groups[0]
        instrumentation.runOnMainSync { vm.keepAll(keep) }
        val after = vm.ui.value as DuplicatesUi.Results
        assertEquals(listOf(first.groups[1]), after.groups)
        assertTrue("nothing in the kept set is marked", keep.files.none { it.id in after.marked })
        assertEquals("only the other set's extra is marked", 1, after.markedFiles.size)
        Thread.sleep(500) // the choice is saved in the background

        // A fresh scan (another visit) remembers it.
        val (vm2, second) = results()
        assertEquals(1, second.groups.size)
        assertEquals(listOf(keep.key), second.kept.map { it.key })

        // Undo: suggested again, nothing in it marked until the user marks it.
        instrumentation.runOnMainSync { vm2.suggestAgain(second.kept.single()) }
        val undone = vm2.ui.value as DuplicatesUi.Results
        assertEquals(2, undone.groups.size)
        assertTrue(undone.kept.isEmpty())
        Thread.sleep(500)
        assertEquals("forgotten in the index too", 2, results().second.groups.size)
    }
}
