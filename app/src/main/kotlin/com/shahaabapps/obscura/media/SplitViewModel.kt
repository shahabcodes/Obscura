package com.shahaabapps.obscura.media

import android.graphics.Bitmap
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import com.shahaabapps.obscura.vault.VaultFile
import com.shahaabapps.obscura.vault.VaultSession
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

/** The two to four photos and videos the split view shows, in the order the gallery shows them. */
@HiltViewModel
class SplitViewModel @Inject constructor(private val session: VaultSession) : ViewModel() {
    private val _files = MutableStateFlow<List<VaultFile>?>(null)
    /** Null until read; then the files still in the vault, in the order asked for. */
    val files: StateFlow<List<VaultFile>?> = _files.asStateFlow()

    fun load(ids: List<String>) {
        if (_files.value != null) return
        val vault = session.openVault ?: run { _files.value = emptyList(); return }
        viewModelScope.launch {
            val found = runCatching { vault.database.files().getAll(ids) }.getOrDefault(emptyList())
            _files.value = com.shahaabapps.obscura.ui.navigation.Lineup.order(ids, found) { it.id }
                .take(SplitLogic.MAX_ITEMS)
        }
    }

    /** Reads the videos shown, and only while this very vault is still open. */
    @OptIn(UnstableApi::class)
    fun dataSourceFactory(): DataSource.Factory? {
        val vault = session.openVault ?: return null
        return SealedDataSource.Factory(vault.keys.fileCipher, vault.files) { id ->
            if (session.openVault !== vault || session.covered.value) null else _files.value?.firstOrNull { it.id == id }
        }
    }

    // One large photo decoded at a time: four at once beside four videos can run out of memory.
    private val decoding = kotlinx.coroutines.sync.Mutex()

    suspend fun display(file: VaultFile, maxSide: Int): Bitmap? = decoding.withLock {
        if (session.covered.value) null else session.openVault?.thumbnails?.display(file, maxSide)
    }

    suspend fun thumbnail(file: VaultFile): Bitmap? = session.openVault?.thumbnails?.thumbnail(file)
}
