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
    data class Results(val target: VaultFile, val matches: List<SimilarMatch>) : SimilarUi
    /** The model couldn't read the file asked about (a damaged video, say). */
    data class Unreadable(val target: VaultFile?) : SimilarUi
    data class Failed(val message: String) : SimilarUi
}

@HiltViewModel
class SimilarViewModel @Inject constructor(
    private val session: VaultSession,
    private val backups: com.shahaabapps.obscura.backup.BackupManager,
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
                SimilarScanner.index(
                    context, vault,
                    stillOpen = { session.openVault === vault },
                    backingUp = { backups.state.value.running != null },
                ) { done, total ->
                    _ui.value = SimilarUi.Looking(done, total)
                }
                val dao = vault.database.files()
                val target = dao.get(targetId)
                val scored = SimilarScanner.rank(vault, targetId)
                if (session.openVault !== vault) return@launch
                if (target == null || scored == null) {
                    _ui.value = SimilarUi.Unreadable(target)
                    return@launch
                }
                val files = scored.map { it.id }.chunked(com.shahaabapps.obscura.vault.BULK_CHUNK).flatMap { dao.getAll(it) }.associateBy { it.id }
                _ui.value = SimilarUi.Results(target, scored.mapNotNull { s -> files[s.id]?.let { SimilarMatch(it, s.score) } })
            } catch (e: CancellationException) {
                throw e
            } catch (e: SimilarScanner.PausedForBackup) {
                _ui.value = SimilarUi.Failed("A backup is running. Try again once it has finished.")
            } catch (e: Exception) {
                // The vault locking mid-search lands here too; the lock screen is on its way.
                if (session.openVault === vault) _ui.value = SimilarUi.Failed("The search stopped. Try again.")
            }
        }
    }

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
