package com.shahaabapps.obscura.similar

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.shahaabapps.obscura.vault.OpenVault
import com.shahaabapps.obscura.vault.VaultFile
import com.shahaabapps.obscura.vault.VaultSession
import com.shahaabapps.obscura.vault.VaultState
import com.shahaabapps.obscura.vault.forgottenOn
import com.shahaabapps.obscura.vault.gone
import com.shahaabapps.obscura.vault.whileOpen
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Photos and videos found by what's in them, for what's typed in Search. */
data class PhotoMatches(
    val query: String = "",
    val files: List<VaultFile> = emptyList(),
    /** True once [query] has been searched (results may still be empty). */
    val searched: Boolean = false,
    /** How many photos, GIFs and videos the search model has read, of how many there are. */
    val read: Int = 0,
    val media: Int = 0,
    val failed: Boolean = false,
    /** Which search this answers, to compare with [PhotoSearchViewModel.asked]; 0 when nothing was searched. */
    val turn: Int = 0,
    /** Found while photos were still being read, so one more search follows when that ends. */
    val duringScan: Boolean = false,
)

/**
 * Searches photos and videos by what's in them: typed words go through the on-device text model
 * and are compared with what the picture model saw in each file. Files it hasn't read yet are
 * read by the shared background scan ([SimilarIndexer]), and results refresh as it goes.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class PhotoSearchViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: VaultSession,
    private val indexer: SimilarIndexer,
    shredder: com.shahaabapps.obscura.vault.ShredUndo,
) : ViewModel() {
    val query = MutableStateFlow("")

    /** Which kinds of file to search; null is every kind. Applied before [top] counts. */
    val kinds = MutableStateFlow<Set<com.shahaabapps.obscura.vault.FileKind>?>(null)
    val order = MutableStateFlow(LookLogic.Order.MATCH)
    /** How many matches to show; null is all of them. */
    val top = MutableStateFlow<Int?>(null)
    val progress: StateFlow<SimilarIndexer.Progress> = indexer.progress

    private val modelLock = Mutex()
    private var model: ClipText? = null
    // The text model's view of a high quality and a low quality photo, worked out once.
    private var quality: Pair<FloatArray, FloatArray>? = null
    // What each file's picture looks like (sharpness, exposure), read once per unlock.
    private val pixelLooks = java.util.concurrent.ConcurrentHashMap<String, Pair<Float, Float>>()

    private data class Options(val kinds: Set<com.shahaabapps.obscura.vault.FileKind>?, val order: LookLogic.Order, val top: Int?)
    private data class Asked(val query: String, val state: VaultState, val reading: Boolean, val options: Options)
    private val options = combine(kinds, order, top) { k, o, t -> Options(k, o, t) }

    // Results are refreshed every so often while the scan reads more files, and when it ends.
    private val scanStep = indexer.progress.map { it.running to it.done / REFRESH_EVERY }.distinctUntilChanged()

    /** The search being worked out, or the last one: [matches] answers it once their turns agree. */
    private val _asked = MutableStateFlow(0)
    val asked: StateFlow<Int> = _asked
    private var turns = 0

    private val gone = session.gone()

    init {
        // The next vault opened may be the decoy: how this one was searched goes with the lock,
        // and so does the text model.
        viewModelScope.launch {
            gone.collect { gone ->
                if (gone) {
                    query.value = ""
                    kinds.value = null
                    order.value = LookLogic.Order.MATCH
                    top.value = null
                    _asked.value = 0
                    withContext(Dispatchers.Default) { releaseModel() }
                }
            }
        }
    }

    // Looked for again after an undo too: a search made since the shred never saw those files.
    private val found = combine(query.debounce(350), session.state, scanStep, options, shredder.undone) { q, s, step, o, _ -> Asked(q, s, step.first, o) }
        .mapLatest { (q, s, reading, o) ->
            val vault = (s as? VaultState.Unlocked)?.vault
            val words = q.trim()
            if (vault == null) releaseModel()
            if (vault == null || words.length < MIN_LENGTH) {
                _asked.value = 0
                PhotoMatches(q)
            } else {
                val turn = ++turns
                _asked.value = turn
                search(vault, q, words, o).copy(turn = turn, duringScan = reading)
            }
        }

    /** What was found, less anything shredded since; an undo brings it back in its place. */
    val matches: StateFlow<PhotoMatches> = found
        .flatMapLatest { m ->
            val vault = session.openVault
            if (m.files.isEmpty()) {
                flowOf(m)
            } else if (vault == null) {
                flowOf(PhotoMatches(m.query))
            } else {
                // Never more than CANDIDATES, so one query holds them all.
                vault.database.files().observePresent(m.files.map { it.id })
                    .map { ids -> ids.toHashSet() }
                    .distinctUntilChanged()
                    .map { present -> m.copy(files = m.files.filter { it.id in present }) }
                    .whileOpen(PhotoMatches(m.query, searched = true, failed = true, turn = m.turn))
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, forgottenOn(gone), PhotoMatches())

    private suspend fun search(vault: OpenVault, query: String, words: String, options: Options): PhotoMatches = try {
        val dao = vault.database.embeddings()
        val (vector, prompts) = modelLock.withLock {
            val m = model ?: ClipText(context).also { model = it }
            val q = if (options.order == LookLogic.Order.LOOKS) {
                quality ?: (blend(m, GOOD_PHOTO) to blend(m, BAD_PHOTO)).also { quality = it }
            } else {
                null
            }
            m.embed(words) to q
        }
        PhotoMatches(
            query = query,
            files = arrange(vault, vector, options, prompts),
            searched = true,
            read = dao.clipCount(TextSearchLogic.VERSION_HEX),
            media = dao.mediaCount(),
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        // The vault locked mid-search, or the model couldn't load: search by name still works.
        PhotoMatches(query, searched = true, failed = true)
    }

    /**
     * Starts reading the photos the search model hasn't seen yet, unless that's already
     * happening or there are none. Called once a search is typed, not on opening the screen.
     */
    fun readMissing() {
        val vault = session.openVault ?: return
        viewModelScope.launch {
            val missing = try {
                withContext(Dispatchers.IO) {
                    val dao = vault.database.embeddings()
                    dao.clipCount(TextSearchLogic.VERSION_HEX) < dao.mediaCount()
                }
            } catch (e: Exception) {
                false
            }
            if (missing && !indexer.progress.value.running) indexer.start(vault)
        }
    }

    fun stop() = indexer.stop()

    suspend fun thumbnail(file: VaultFile) = session.openVault?.thumbnails?.thumbnail(file)

    /**
     * The matches for [words] of the kinds asked for, in the order asked for, as many as asked
     * for. Kinds are applied before the count, so "Videos, top 10" is ten videos.
     */
    private suspend fun arrange(vault: OpenVault, words: FloatArray, options: Options, prompts: Pair<FloatArray, FloatArray>?): List<VaultFile> {
        // Kinds are applied while matching, not after: a few videos among thousands of photos
        // would otherwise never make the cut.
        val allowed = options.kinds?.let { kinds -> vault.database.files().idsOfKinds(kinds.map { it.name }).toHashSet() }
        val scored = candidates(vault, words, allowed)
        val byId = scored.map { it.id }.chunked(com.shahaabapps.obscura.vault.BULK_CHUNK)
            .flatMap { vault.database.files().getAll(it) }.associateBy { it.id }
        val wanted = TextSearchLogic.window(scored.filter { m -> byId[m.id]?.let { options.kinds == null || it.kind in options.kinds } == true })
        val signals = wanted.map { m ->
            val file = byId.getValue(m.id)
            if (prompts == null) {
                LookLogic.Signals(m.id, m.score)
            } else {
                kotlin.coroutines.coroutineContext.ensureActive()
                val stored = vault.database.embeddings().clipVector(m.id)
                val model = stored?.let { s ->
                    val good = TextSearchLogic.score(prompts.first, s)
                    val bad = TextSearchLogic.score(prompts.second, s)
                    if (good != null && bad != null) good - bad else null
                }
                val pixels = pixelLook(vault, file)
                LookLogic.Signals(
                    m.id, m.score, model,
                    sharpness = pixels?.first, exposure = pixels?.second,
                    pixels = file.width?.let { w -> file.height?.let { h -> w.toLong() * h } },
                )
            }
        }
        return LookLogic.arrange(signals, options.order, options.top).mapNotNull { byId[it] }
    }

    /** Sharpness and exposure from the file's encrypted thumbnail, read once and remembered. */
    private suspend fun pixelLook(vault: OpenVault, file: VaultFile): Pair<Float, Float>? = try {
        pixelLooks[file.id] ?: vault.thumbnails.thumbnail(file)?.let { measure(file.id, it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // One odd picture is judged without these, rather than failing the whole search.
        null
    }

    private fun measure(id: String, bitmap: android.graphics.Bitmap): Pair<Float, Float> {
        val side = 128
        val small = android.graphics.Bitmap.createScaledBitmap(bitmap, side, (side * bitmap.height / bitmap.width.coerceAtLeast(1)).coerceAtLeast(1), true)
        val w = small.width
        val h = small.height
        val argb = IntArray(w * h)
        small.getPixels(argb, 0, w, 0, 0, w, h)
        if (small !== bitmap) small.recycle()
        val luma = IntArray(argb.size) { i ->
            val p = argb[i]
            ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        }
        return (LookLogic.sharpness(luma, w, h) to LookLogic.exposure(luma)).also { pixelLooks[id] = it }
    }

    /** Locking lets go of the text model too, so nothing about past searches stays loaded. */
    private suspend fun releaseModel() = modelLock.withLock {
        model?.close()
        model = null
        quality = null
        pixelLooks.clear()
    }

    override fun onCleared() {
        // The model may be mid-search on another thread; close it once that's done.
        kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch {
            releaseModel()
        }
    }

    companion object {
        const val MIN_LENGTH = 2
        private const val PAGE = 400
        private const val REFRESH_EVERY = 40
        private const val CANDIDATES = 500

        // Asked of the search model alongside the typed words, for "Best looking".
        private val GOOD_PHOTO = listOf("a sharp, well lit, high quality photo", "a beautiful, professional photograph")
        private val BAD_PHOTO = listOf("a blurry, dark, low quality photo", "a noisy, out of focus, badly lit photo")

        /** The text model's vector for several phrasings of one idea, each counted equally. */
        private fun blend(model: ClipText, phrases: List<String>): FloatArray {
            val vectors = phrases.map { v ->
                val e = model.embed(v)
                val n = kotlin.math.sqrt(e.sumOf { (it * it).toDouble() }).toFloat().takeIf { it > 0f } ?: 1f
                FloatArray(e.size) { e[it] / n }
            }
            return FloatArray(vectors[0].size) { i -> vectors.sumOf { it[i].toDouble() }.toFloat() / vectors.size }
        }

        /** Every file whose picture matches [words] well enough, best first. */
        suspend fun candidates(vault: OpenVault, words: FloatArray, allowed: Set<String>? = null): List<SimilarLogic.Scored> {
            val dao = vault.database.embeddings()
            // More than are ever shown at once, so filtering to one kind still leaves plenty.
            val picker = TextSearchLogic.Picker(words, limit = CANDIDATES)
            var after = ""
            while (true) {
                kotlin.coroutines.coroutineContext.ensureActive()
                val page = dao.clipPageAfter(after, PAGE)
                if (page.isEmpty()) break
                page.forEach { if (allowed == null || it.id in allowed) picker.offer(it.id, it.vector) }
                after = page.last().id
            }
            return picker.all()
        }

        /** The files whose pictures best match [words] (the text model's vector), best first. */
        suspend fun rankByWords(vault: OpenVault, words: FloatArray): List<VaultFile> {
            val ranked = TextSearchLogic.window(candidates(vault, words))
            val byId = vault.database.files().getAll(ranked.map { it.id }).associateBy { it.id }
            return ranked.mapNotNull { byId[it.id] }
        }
    }
}
