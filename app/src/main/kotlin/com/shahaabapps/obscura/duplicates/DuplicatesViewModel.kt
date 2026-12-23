package com.shahaabapps.obscura.duplicates

import android.graphics.Bitmap
import android.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.shahaabapps.obscura.vault.FileKind
import com.shahaabapps.obscura.vault.OpenVault
import com.shahaabapps.obscura.vault.VaultFile
import com.shahaabapps.obscura.vault.VaultSession
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.coroutines.coroutineContext

/** Fingerprints photos (from their encrypted thumbnails) and videos (from their middle frame) and finds duplicate groups. */
object DuplicateScanner {
    private const val VIDEO_FRAME_SIDE = 64

    /** dHash of a bitmap: shrink to 9×8, convert to luminance, compare neighbours. */
    fun fingerprint(bitmap: Bitmap): Long {
        val small = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
        val pixels = IntArray(72)
        small.getPixels(pixels, 0, 9, 0, 0, 9, 8)
        if (small !== bitmap) small.recycle()
        val luma = IntArray(72) { i ->
            val p = pixels[i]
            (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
        }
        return DuplicateLogic.dHash(luma)
    }

    /** Fills in missing fingerprints, then groups every file in the vault. */
    suspend fun scan(vault: OpenVault, onProgress: (done: Int, total: Int) -> Unit): List<DuplicateGroup> = withContext(Dispatchers.IO) {
        val dao = vault.database.files()
        val pictures = dao.all().filter { it.kind == FileKind.PHOTO || it.kind == FileKind.VIDEO }
        val pending = pictures.filter { it.phash == null }
        // Each fingerprint is saved as soon as it's taken, so a scan cut short by a lock picks
        // up where it stopped. Progress counts against every photo and video, so it shows that
        // too instead of starting again from 0%.
        val already = pictures.size - pending.size
        onProgress(already, pictures.size)
        pending.forEachIndexed { index, file ->
            coroutineContext.ensureActive()
            val picture = if (file.kind == FileKind.VIDEO) {
                // The middle of the clip: past any black opening or title card, and the same
                // moment in every copy of it however it was re-encoded.
                vault.thumbnails.videoFrameAt(file, 0.5, VIDEO_FRAME_SIDE)
            } else {
                vault.thumbnails.thumbnail(file)
            }
            picture?.let {
                dao.setPhash(file.id, fingerprint(it))
                if (file.kind == FileKind.VIDEO) it.recycle()
            }
            onProgress(already + index + 1, pictures.size)
        }
        // Candidate videos are confirmed on frames a quarter, half and three quarters in, by their
        // edges and their colours (the fingerprint sees only light and dark, so two plain scenes
        // in different colours can share one). Only pairs that already match on the middle frame
        // and length get this far, so it's a handful.
        val checkpoints = HashMap<String, List<Checkpoint>?>()
        fun checkpointsOf(file: VaultFile): List<Checkpoint>? = checkpoints.getOrPut(file.id) {
            listOf(0.25, 0.5, 0.75).map { at ->
                vault.thumbnails.videoFrameAt(file, at, VIDEO_FRAME_SIDE)?.let { frame ->
                    Checkpoint(fingerprint(frame), colours(frame)).also { frame.recycle() }
                } ?: return@getOrPut null
            }
        }
        DuplicateLogic.find(dao.all()) { a, b ->
            val ca = checkpointsOf(a)
            val cb = checkpointsOf(b)
            ca != null && cb != null && ca.indices.all { DuplicateLogic.sameFrame(ca[it].edges, cb[it].edges, ca[it].colours, cb[it].colours) }
        }
    }

    private class Checkpoint(val edges: Long, val colours: IntArray)

    /** The frame shrunk to 4×4, as 48 colour values: what's where, in what colour. */
    fun colours(bitmap: Bitmap): IntArray {
        val small = Bitmap.createScaledBitmap(bitmap, 4, 4, true)
        val pixels = IntArray(16)
        small.getPixels(pixels, 0, 4, 0, 0, 4, 4)
        if (small !== bitmap) small.recycle()
        return IntArray(48) { i -> val p = pixels[i / 3]; when (i % 3) { 0 -> Color.red(p); 1 -> Color.green(p); else -> Color.blue(p) } }
    }
}

sealed interface DuplicatesUi {
    data class Scanning(val done: Int, val total: Int) : DuplicatesUi
    data class Results(val groups: List<DuplicateGroup>, val marked: Set<String>, val filter: DuplicateKind?) : DuplicatesUi {
        val visible get() = if (filter == null) groups else groups.filter { it.kind == filter }
        val markedFiles get() = groups.flatMap { it.files }.distinctBy { it.id }.filter { it.id in marked }
        val markedBytes get() = markedFiles.sumOf { it.sizeBytes }
    }
    data class Shredding(val done: Int, val total: Int) : DuplicatesUi
    data class Done(val count: Int, val bytes: Long) : DuplicatesUi
    data class Failed(val message: String) : DuplicatesUi
}

@HiltViewModel
class DuplicatesViewModel @Inject constructor(
    private val session: VaultSession,
    private val shredder: com.shahaabapps.obscura.vault.Shredder,
) : ViewModel() {

    private val _ui = MutableStateFlow<DuplicatesUi>(DuplicatesUi.Scanning(0, 0))
    val ui: StateFlow<DuplicatesUi> = _ui.asStateFlow()
    private var job: Job? = null

    init {
        scan()
    }

    fun scan() {
        job?.cancel()
        _ui.value = DuplicatesUi.Scanning(0, 0)
        job = viewModelScope.launch {
            val vault = session.openVault ?: return@launch
            try {
                val groups = DuplicateScanner.scan(vault) { done, total -> _ui.value = DuplicatesUi.Scanning(done, total) }
                // Suggest shredding every copy except the best one in each group.
                _ui.value = DuplicatesUi.Results(groups, groups.flatMap { g -> g.extras.map { it.id } }.toSet(), null)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.value = DuplicatesUi.Failed("The scan stopped: ${e.message}")
            }
        }
    }

    fun toggle(file: VaultFile) = _ui.update {
        if (it !is DuplicatesUi.Results) it
        else it.copy(marked = if (file.id in it.marked) it.marked - file.id else it.marked + file.id)
    }

    fun filter(kind: DuplicateKind?) = _ui.update { if (it is DuplicatesUi.Results) it.copy(filter = kind) else it }

    fun shredMarked() {
        val results = _ui.value as? DuplicatesUi.Results ?: return
        val targets = results.markedFiles
        if (targets.isEmpty()) return
        job = viewModelScope.launch {
            _ui.value = DuplicatesUi.Shredding(0, targets.size)
            val done = try {
                shredder.shred(targets) { n -> _ui.value = DuplicatesUi.Shredding(n, targets.size) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.value = DuplicatesUi.Failed("Shredding stopped: ${e.message}")
                return@launch
            }
            // Fewer than asked: the vault was locked first. The rest are still there.
            _ui.value = DuplicatesUi.Done(done, targets.take(done).sumOf { it.sizeBytes })
        }
    }

    suspend fun thumbnail(file: VaultFile): Bitmap? = session.openVault?.thumbnails?.thumbnail(file)
}
