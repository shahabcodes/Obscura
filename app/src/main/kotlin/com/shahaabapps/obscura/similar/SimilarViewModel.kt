package com.shahaabapps.obscura.similar

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.shahaabapps.obscura.vault.VaultFile
import com.shahaabapps.obscura.vault.VaultSession
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SimilarMatch(val file: VaultFile, val score: Float)

sealed interface SimilarUi {
    /** The model is looking at files it hasn't seen yet (only ever once per file). */
    data class Looking(val done: Int, val total: Int) : SimilarUi
    /**
     * Matches found so far. While [scanning] is set the model is still looking at files it
     * hasn't seen, and better matches may still arrive.
     */
    data class Results(
        val target: VaultFile,
        val matches: List<SimilarMatch>,
        val scanning: Progress? = null,
        /** Set when the scan ended before reading every file, and why. */
        val stopped: Stopped? = null,
    ) : SimilarUi

    data class Stopped(val reason: SimilarIndexer.Stop, val done: Int, val total: Int)

    data class Progress(val done: Int, val total: Int)
    /** The model couldn't read the file asked about (a damaged video, say). */
    data class Unreadable(val target: VaultFile?) : SimilarUi
    data class Failed(val message: String) : SimilarUi
}

@HiltViewModel
class SimilarViewModel @Inject constructor(
    private val session: VaultSession,
    private val indexer: SimilarIndexer,
    @ApplicationContext private val context: Context,
    saved: SavedStateHandle,
) : ViewModel() {

    private val targetId: String = saved.get<String>("id").orEmpty()
    private val _ui = MutableStateFlow<SimilarUi>(SimilarUi.Looking(0, 0))
    val ui: StateFlow<SimilarUi> = _ui.asStateFlow()
    private var job: Job? = null

    init {
        search()
    }

    fun search() {
        job?.cancel()
        _ui.value = SimilarUi.Looking(0, 0)
        job = viewModelScope.launch {
            val vault = session.openVault ?: return@launch
            try {
                val dao = vault.database.files()
                val target = dao.get(targetId)
                if (target == null) {
                    _ui.value = SimilarUi.Unreadable(null)
                    return@launch
                }
                SimilarScanner.follow(context, vault, target, indexer, stillOpen = { session.openVault === vault }) { live ->
                    if (session.openVault !== vault) return@follow
                    // Looked up afresh each time, so a match shredded meanwhile drops out.
                    val files = live.matches.map { it.id }.chunked(com.shahaabapps.obscura.vault.BULK_CHUNK)
                        .flatMap { dao.getAll(it) }.associateBy { it.id }
                    val matches = live.matches.mapNotNull { s -> files[s.id]?.let { SimilarMatch(it, s.score) } }.distinctBy { it.file.id }
                    val scanning = if (live.running) SimilarUi.Progress(live.done, live.total) else null
                    val stopped = live.stopped?.takeIf { !live.running && it != SimilarIndexer.Stop.LOCKED }
                        ?.let { SimilarUi.Stopped(it, live.done, live.total) }
                    // Checked again: the vault may have locked during the lookup above.
                    if (session.openVault === vault) _ui.value = SimilarUi.Results(target, matches, scanning, stopped)
                }
            } catch (e: SimilarScanner.TargetUnreadable) {
                if (session.openVault === vault) _ui.value = SimilarUi.Unreadable(runCatching { vault.database.files().get(targetId) }.getOrNull())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The vault locking mid-search lands here too; the lock screen is on its way.
                if (session.openVault === vault) _ui.value = SimilarUi.Failed("The search stopped. Try again.")
            }
        }
    }

    /** Stops the scan for the whole app; matches found so far stay on screen. */
    fun stop() = indexer.stop()

    /** Drops matches shredded since the results were shown, e.g. from the viewer they opened. */
    fun forgetGone() {
        val results = _ui.value as? SimilarUi.Results ?: return
        viewModelScope.launch {
            val vault = session.openVault ?: return@launch
            try {
                val dao = vault.database.files()
                val ids = results.matches.map { it.file.id } + results.target.id
                val present = ids.chunked(com.shahaabapps.obscura.vault.BULK_CHUNK).flatMap { dao.getAll(it) }.map { it.id }.toSet()
                if (results.target.id !in present) {
                    _ui.value = SimilarUi.Unreadable(null)
                    return@launch
                }
                val current = _ui.value as? SimilarUi.Results ?: return@launch
                _ui.value = current.copy(matches = current.matches.filter { it.file.id in present })
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            }
        }
    }

    suspend fun thumbnail(file: VaultFile): Bitmap? = session.openVault?.thumbnails?.thumbnail(file)
}
