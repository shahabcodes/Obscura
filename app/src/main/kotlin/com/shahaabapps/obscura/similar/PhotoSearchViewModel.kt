package com.shahaabapps.obscura.similar

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.shahaabapps.obscura.vault.OpenVault
import com.shahaabapps.obscura.vault.VaultFile
import com.shahaabapps.obscura.vault.VaultSession
import com.shahaabapps.obscura.vault.VaultState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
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
) : ViewModel() {
    val query = MutableStateFlow("")
    val progress: StateFlow<SimilarIndexer.Progress> = indexer.progress

    private val modelLock = Mutex()
    private var model: ClipText? = null

    // Results are refreshed every so often while the scan reads more files, and when it ends.
    private val scanStep = indexer.progress.map { it.running to it.done / REFRESH_EVERY }.distinctUntilChanged()

    val matches: StateFlow<PhotoMatches> = combine(query.debounce(350), session.state, scanStep) { q, s, _ -> q to s }
        .mapLatest { (q, s) ->
            val vault = (s as? VaultState.Unlocked)?.vault
            val words = q.trim()
            if (vault == null) releaseModel()
            if (vault == null || words.length < MIN_LENGTH) PhotoMatches(q) else search(vault, q, words)
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PhotoMatches())

    private suspend fun search(vault: OpenVault, query: String, words: String): PhotoMatches = try {
        val dao = vault.database.embeddings()
        val vector = modelLock.withLock {
            val m = model ?: ClipText(context).also { model = it }
            m.embed(words)
        }
        PhotoMatches(
            query = query,
            files = rankByWords(vault, vector),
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

    /** Locking lets go of the text model too, so nothing about past searches stays loaded. */
    private suspend fun releaseModel() = modelLock.withLock {
        model?.close()
        model = null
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

        /** The files whose pictures best match [words] (the text model's vector), best first. */
        suspend fun rankByWords(vault: OpenVault, words: FloatArray): List<VaultFile> {
            val dao = vault.database.embeddings()
            val picker = TextSearchLogic.Picker(words)
            var after = ""
            while (true) {
                kotlin.coroutines.coroutineContext.ensureActive()
                val page = dao.clipPageAfter(after, PAGE)
                if (page.isEmpty()) break
                page.forEach { picker.offer(it.id, it.vector) }
                after = page.last().id
            }
            val ranked = picker.results()
            val byId = vault.database.files().getAll(ranked.map { it.id }).associateBy { it.id }
            return ranked.mapNotNull { byId[it.id] }
        }
    }
}
