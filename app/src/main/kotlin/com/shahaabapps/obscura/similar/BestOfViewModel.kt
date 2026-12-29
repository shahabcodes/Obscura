package com.shahaabapps.obscura.similar

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.shahaabapps.obscura.ui.gallery.GalleryLogic
import com.shahaabapps.obscura.vault.BULK_CHUNK
import com.shahaabapps.obscura.vault.FileKind
import com.shahaabapps.obscura.vault.OpenVault
import com.shahaabapps.obscura.vault.VaultFile
import com.shahaabapps.obscura.vault.VaultSession
import com.shahaabapps.obscura.vault.VaultState
import com.shahaabapps.obscura.vault.forgottenOn
import com.shahaabapps.obscura.vault.gone
import com.shahaabapps.obscura.vault.whileOpen
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.YearMonth
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

/** Which kinds of file to pick from. */
enum class BestKind(val label: String, val kinds: Set<FileKind>) {
    ALL("All", setOf(FileKind.PHOTO, FileKind.VIDEO, FileKind.GIF)),
    PHOTOS("Photos", setOf(FileKind.PHOTO)),
    VIDEOS("Videos", setOf(FileKind.VIDEO)),
    GIFS("GIFs", setOf(FileKind.GIF)),
}

data class BestUi(
    /** Null until the vault has been looked at, or when it holds no photos or videos at all. */
    val period: BestPeriod? = null,
    /** Months with anything in them, newest first. */
    val months: List<Pair<YearMonth, Int>> = emptyList(),
    val kind: BestKind = BestKind.ALL,
    val top: Int = 20,
    /** The picks, best first. */
    val files: List<VaultFile> = emptyList(),
    /** How many the period holds, and how many of them the model has read. */
    val total: Int = 0,
    val read: Int = 0,
    /** Being worked out; [files] are still the last answer for the same period and kind. */
    val working: Boolean = true,
    val failed: Boolean = false,
)

/**
 * The best photos, videos and GIFs of a month or a year, chosen on this phone by the models Search
 * and Find similar already use. Nothing about the choice is stored; it is worked out when looked at.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BestOfViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: VaultSession,
    private val indexer: SimilarIndexer,
    saved: SavedStateHandle,
) : ViewModel() {
    /** What was asked for; null is the newest month. */
    private val chosen = MutableStateFlow(BestPeriod.parse(saved.get<String>("period")))
    private val kind = MutableStateFlow(BestKind.ALL)
    private val top = MutableStateFlow(20)
    private val again = MutableStateFlow(0)
    val progress: StateFlow<SimilarIndexer.Progress> = indexer.progress

    // Sharpness and exposure of each preview, measured once while this screen is up.
    private val measured = ConcurrentHashMap<String, Pair<Float, Float>>()

    private class Held(val vault: OpenVault?, val months: List<Pair<YearMonth, Int>>)
    private data class Asked(val period: BestPeriod?, val kind: BestKind, val top: Int)

    // Again whenever a file comes, goes or becomes a favourite, but at most once a second, so an
    // import of thousands doesn't keep starting the choice over.
    private val held = session.state.flatMapLatest { state ->
        val vault = (state as? VaultState.Unlocked)?.vault
        if (vault == null) {
            flowOf(Held(null, emptyList()))
        } else {
            vault.database.files().observeMediaTimes().map { Held(vault, BestLogic.months(it)) }.whileOpen(Held(null, emptyList()))
                .conflate().transform { emit(it); delay(1_000) }
        }
    }

    // Better picks may turn up as the background scan reads more files, and once it ends.
    private val scanStep = indexer.progress.map { it.running to it.done / REFRESH_EVERY }.distinctUntilChanged()

    /** The last answer, and the vault it is about. */
    @Volatile private var last: Pair<OpenVault?, BestUi>? = null

    private val gone = session.gone()

    init {
        // Names and picks go with the lock, not only when this screen does.
        viewModelScope.launch {
            gone.collect {
                if (it) {
                    last = null
                    measured.clear()
                }
            }
        }
    }

    val ui: StateFlow<BestUi> = combine(held, combine(chosen, kind, top, ::Asked), scanStep, again) { h, asked, _, _ -> h to asked }
        .transformLatest { (h, asked) ->
            val period = asked.period ?: h.months.firstOrNull()?.first?.let { BestPeriod(it.year, it.monthValue) }
            val before = last?.takeIf { it.first === h.vault }?.second?.takeIf { it.period == period && it.kind == asked.kind }
            val waiting = BestUi(
                period, h.months, asked.kind, asked.top,
                files = before?.files ?: emptyList(),
                total = before?.total ?: 0,
                read = before?.read ?: 0,
            )
            last = h.vault to waiting
            emit(waiting)
            val answer = try {
                if (h.vault == null || period == null) waiting.copy(working = false) else choose(h.vault, waiting, period)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // The vault locked part way, or the model couldn't load.
                waiting.copy(files = emptyList(), working = false, failed = true)
            }
            coroutineContext.ensureActive() // not after a lock has cleared it
            last = h.vault to answer
            emit(answer)
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, forgottenOn(gone), BestUi())

    fun choose(period: BestPeriod) { chosen.value = period }
    fun choose(kind: BestKind) { this.kind.value = kind }
    fun choose(top: Int) { this.top.value = top }
    fun tryAgain() { again.value++ }

    /** Reads what the models haven't seen yet, unless that's already happening. */
    fun readMissing() {
        val vault = session.openVault ?: return
        if (!indexer.progress.value.running) indexer.start(vault, startService = true, first = ui.value.period?.range())
    }

    private var asked = false

    /** True once: reading starts by itself on opening the screen, not again after a Stop. */
    fun firstAsk(): Boolean = !asked.also { asked = true }

    fun stop() = indexer.stop()

    suspend fun thumbnail(file: VaultFile): Bitmap? = session.openVault?.thumbnails?.thumbnail(file)

    private suspend fun choose(vault: OpenVault, ui: BestUi, period: BestPeriod): BestUi {
        val ideas = PhotoTaste.ideas(context)
        val looks = vault.database.embeddings()
        val range = period.range()
        val files = vault.database.files().mediaBetween(range.first, range.last, ui.kind.kinds.map { it.name })
            .filterNot(GalleryLogic::isScreenshot)
        var read = 0
        val judged = files.chunked(BULK_CHUNK).flatMap { some ->
            coroutineContext.ensureActive()
            val stored = looks.clipVectors(some.map { it.id }).associate { it.id to it.vector }
            some.mapNotNull { f ->
                val look = stored[f.id]?.takeIf { it.firstOrNull() == TextSearchLogic.VERSION } ?: return@mapNotNull null
                read++
                // Read, but nothing could be made of it (a damaged video, say): never a pick.
                val quality = PhotoTaste.lean(ideas.good, ideas.bad, look) ?: return@mapNotNull null
                BestLogic.Candidate(
                    f.id, f.kind, f.takenAt, f.favorite, quality,
                    moment = PhotoTaste.lean(ideas.moment, ideas.throwaway, look),
                    pixels = f.width?.let { w -> f.height?.let { h -> w.toLong() * h } },
                )
            }
        }
        val byId = files.associateBy { it.id }
        val similar = HashMap<String, ByteArray>()
        val alike = { a: BestLogic.Candidate, b: BestLogic.Candidate -> SimilarLogic.similarity(similar[a.id], similar[b.id]) }
        suspend fun compare(some: List<BestLogic.Candidate>) = some.map { it.id }.chunked(BULK_CHUNK).forEach { ids ->
            coroutineContext.ensureActive()
            looks.vectors(ids).forEach { similar[it.id] = it.vector }
        }
        suspend fun look(some: List<BestLogic.Candidate>) = some.map { c ->
            coroutineContext.ensureActive()
            val pixels = pixels(vault, byId.getValue(c.id))
            c.copy(sharpness = pixels?.first, exposure = pixels?.second)
        }
        fun pick(from: List<BestLogic.Candidate>) = BestLogic.pick(BestLogic.ranked(from), ui.top, spread = period.month == null, alike = alike)

        val order = BestLogic.ranked(judged)
        val size = BestLogic.shortlistSize(ui.top)
        var shortlist = look(order.take(size)).also { compare(it) }
        var picks = pick(shortlist)
        // Long bursts can take up the whole shortlist: look further down for something different.
        if (picks.size < ui.top && order.size > size) {
            // A few at a time, keeping only the looks of those that differ: a year can hold
            // tens of thousands, and a lock must be able to stop this at any point.
            var rounds = 0
            val more = mutableListOf<BestLogic.Candidate>()
            suspend fun again() {
                shortlist = shortlist + look(more)
                more.clear()
                picks = pick(shortlist)
                rounds++
            }
            for (some in order.drop(size).chunked(BULK_CHUNK)) {
                compare(some)
                val different = BestLogic.others(some, picks, size - more.size, alike)
                val keep = different.mapTo(HashSet()) { it.id }
                some.forEach { if (it.id !in keep) similar.remove(it.id) }
                more += different
                if (more.size >= size) again()
                if (picks.size >= ui.top || rounds == MORE_ROUNDS) break
            }
            if (more.isNotEmpty()) again()
        }
        return ui.copy(files = picks.map { byId.getValue(it.id) }, total = files.size, read = read, working = false)
    }

    private suspend fun pixels(vault: OpenVault, file: VaultFile): Pair<Float, Float>? = try {
        measured[file.id] ?: vault.thumbnails.thumbnail(file)?.let { bitmap -> PhotoTaste.measure(bitmap).also { measured[file.id] = it } }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // One odd picture is judged without these, rather than failing the whole choice.
        null
    }

    private companion object {
        const val REFRESH_EVERY = 40

        /** How many more shortlists to look through when the first is mostly one scene. */
        const val MORE_ROUNDS = 4
    }
}
