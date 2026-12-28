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
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.takeWhile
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
    suspend fun scan(
        vault: OpenVault,
        onVideoProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onProgress: (done: Int, total: Int) -> Unit,
    ): List<DuplicateGroup> = withContext(Dispatchers.IO) {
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
        // Videos that match another on length and middle frame are confirmed on frames a
        // quarter, half and three quarters in, by their edges and their colours (the fingerprint
        // sees only light and dark, so two plain scenes in different colours can share one).
        // Reading those frames is the slow part of a scan, so each video's are kept once read:
        // a scan cut short by a lock carries on from there, with its own progress.
        val candidates = DuplicateLogic.videoCandidates(dao.all())
        val unread = candidates.filter { it.vframes == null }
        val confirmed = candidates.size - unread.size
        if (unread.isNotEmpty()) onVideoProgress(confirmed, candidates.size)
        unread.forEachIndexed { index, file ->
            coroutineContext.ensureActive()
            val frames = try {
                vault.thumbnails.videoFramesAt(file, DuplicateLogic.VIDEO_CHECKPOINTS, VIDEO_FRAME_SIDE)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Reading failed for a reason that may pass (low memory, a busy decoder):
                // leave it unread, so it isn't compared this time and is tried again next scan.
                onVideoProgress(confirmed + index + 1, candidates.size)
                return@forEachIndexed
            }
            val packed = if (frames == null) {
                ByteArray(0) // no picture to read: never a match, and not tried again
            } else {
                try {
                    DuplicateLogic.packFrames(frames.map { DuplicateLogic.VideoFrame(fingerprint(it), colours(it)) })
                } finally {
                    frames.forEach { it.recycle() }
                }
            }
            dao.setVideoFrames(file.id, packed)
            onVideoProgress(confirmed + index + 1, candidates.size)
        }
        DuplicateLogic.find(dao.all()) { a, b ->
            val fa = DuplicateLogic.unpackFrames(a.vframes)
            val fb = DuplicateLogic.unpackFrames(b.vframes)
            fa != null && fb != null && DuplicateLogic.sameFrames(fa, fb)
        }
    }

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
    /** [videos]: comparing possible video copies, after every photo and video is fingerprinted. */
    data class Scanning(val done: Int, val total: Int, val videos: Boolean = false) : DuplicatesUi
    /**
     * [groups] are the sets still suggested; [kept] the ones the user chose to keep whole, shown
     * only under the Kept tab ([showKept]) and never shredded from.
     */
    data class Results(
        val groups: List<DuplicateGroup>,
        val marked: Set<String>,
        val filter: DuplicateKind?,
        val kept: List<DuplicateGroup> = emptyList(),
        val showKept: Boolean = false,
    ) : DuplicatesUi {
        val visible get() = when {
            showKept -> kept
            filter == null -> groups
            else -> groups.filter { it.kind == filter }
        }
        val losingEveryCopy get() = DuplicateLogic.setsLosingEveryCopy(groups + kept, marked)
        val markedFiles get() = groups.flatMap { it.files }.distinctBy { it.id }.filter { it.id in marked }
        val markedBytes get() = markedFiles.sumOf { it.sizeBytes }
    }
    data class Shredding(val done: Int, val total: Int) : DuplicatesUi
    /** [undoable] while the copies can still be brought back. */
    data class Done(val count: Int, val bytes: Long, val undoable: Boolean = false) : DuplicatesUi
    data class Failed(val message: String) : DuplicatesUi
}

@HiltViewModel
class DuplicatesViewModel @Inject constructor(
    private val session: VaultSession,
    private val shredder: com.shahaabapps.obscura.vault.ShredUndo,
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
                val groups = DuplicateScanner.scan(
                    vault,
                    onVideoProgress = { done, total -> _ui.value = DuplicatesUi.Scanning(done, total, videos = true) },
                ) { done, total -> _ui.value = DuplicatesUi.Scanning(done, total) }
                val keptKeys = vault.database.keptSets().all().toSet()
                val (kept, suggested) = groups.partition { it.key in keptKeys }
                // Suggest shredding every copy except the best one in each set.
                _ui.value = DuplicatesUi.Results(suggested, DuplicateLogic.suggestedToShred(suggested, kept), null, kept)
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

    fun filter(kind: DuplicateKind?) = _ui.update { if (it is DuplicatesUi.Results) it.copy(filter = kind, showKept = false) else it }

    fun showKept() = _ui.update { if (it is DuplicatesUi.Results) it.copy(showKept = true) else it }

    /** "These aren't duplicates": keep every copy, and don't suggest this set again. */
    fun keepAll(group: DuplicateGroup) {
        val ids = group.files.map { it.id }.toSet()
        _ui.update {
            if (it !is DuplicatesUi.Results) it
            else it.copy(groups = it.groups - group, kept = it.kept + group, marked = it.marked - ids)
        }
        viewModelScope.launch {
            runCatching { session.openVault?.database?.keptSets()?.keep(com.shahaabapps.obscura.vault.KeptSet(group.key)) }
        }
    }

    /** Undo [keepAll]: the set is suggested again, nothing marked until the user marks it. */
    fun suggestAgain(group: DuplicateGroup) {
        _ui.update {
            if (it !is DuplicatesUi.Results) it
            else it.copy(groups = it.groups + group, kept = it.kept - group, showKept = it.kept.size > 1 && it.showKept)
        }
        viewModelScope.launch {
            runCatching { session.openVault?.database?.keptSets()?.forget(group.key) }
        }
    }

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
            // Every copy had already gone, from a list a moment behind: look again.
            if (done == 0) {
                scan()
                return@launch
            }
            // Fewer than asked: the vault was locked first. The rest are still there.
            val result = DuplicatesUi.Done(done, targets.take(done).sumOf { it.sizeBytes })
            val mine = shredder.pending.value?.id
            combine(shredder.pending, shredder.undone) { pending, undone -> (pending?.id == mine) to (undone == mine) }
                .takeWhile { (waiting, undone) ->
                    if (mine == null) {
                        _ui.value = result
                        return@takeWhile false
                    }
                    // Back in the vault: what is on screen is no longer true, so look again.
                    if (undone) scan() else _ui.value = result.copy(undoable = waiting)
                    // Not over yet when nothing waits: an undo shows as that for a moment.
                    !undone
                }
                .collect()
        }
    }

    suspend fun thumbnail(file: VaultFile): Bitmap? = session.openVault?.thumbnails?.thumbnail(file)

    /** Reads sealed copies for the side-by-side player. Null once the vault has locked. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun dataSourceFactory(files: List<VaultFile>): androidx.media3.datasource.DataSource.Factory? {
        val vault = session.openVault ?: return null
        val byId = files.associateBy { it.id }
        return com.shahaabapps.obscura.media.SealedDataSource.Factory(vault.keys.fileCipher, vault.files) { id -> byId[id] }
    }
}
