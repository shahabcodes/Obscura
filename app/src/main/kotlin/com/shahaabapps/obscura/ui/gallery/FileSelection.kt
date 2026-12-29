package com.shahaabapps.obscura.ui.gallery

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.shahaabapps.obscura.export.ExportManager
import com.shahaabapps.obscura.export.ExportProgress
import com.shahaabapps.obscura.export.ShareGrants
import com.shahaabapps.obscura.media.SplitLogic
import com.shahaabapps.obscura.ui.components.SensitiveWindow
import com.shahaabapps.obscura.ui.organize.AlbumPicker
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.vault.AutoLock
import com.shahaabapps.obscura.vault.BULK_CHUNK
import com.shahaabapps.obscura.vault.ShredUndo
import com.shahaabapps.obscura.vault.VaultFile
import com.shahaabapps.obscura.vault.VaultSession
import com.shahaabapps.obscura.vault.VaultState
import com.shahaabapps.obscura.vault.onlyOwn
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Selecting files on screens other than the gallery: an album, Favourites, search results. Held
 * in memory only, and dropped whenever the vault locks, so nothing picked in one vault is waiting
 * in the next one opened.
 */
@HiltViewModel
class FileSelectionViewModel @Inject constructor(
    private val session: VaultSession,
    private val exportManager: ExportManager,
    private val shareGrants: ShareGrants,
    private val autoLock: AutoLock,
    private val shredder: ShredUndo,
) : ViewModel() {
    private val _ids = MutableStateFlow<Set<String>>(emptySet())
    val ids: StateFlow<Set<String>> = _ids.asStateFlow()

    val export: StateFlow<ExportProgress> = session.onlyOwn(exportManager.progress, viewModelScope, ExportProgress()) { it.inDecoy }

    private var picking = false

    /** What the open picker is for, kept here since turning the phone rebuilds the screen. */
    private var exporting: List<VaultFile> = emptyList()

    init {
        viewModelScope.launch {
            combine(session.state, session.covered) { state, covered -> covered || state !is VaultState.Unlocked }
                .collect { gone -> if (gone) { clear(); exporting = emptyList() } }
        }
    }

    fun set(ids: Set<String>) { _ids.value = ids }

    fun toggle(id: String) { _ids.value = SelectionLogic.toggle(_ids.value, id) }

    fun clear() { _ids.value = emptySet() }

    /** Favourites them all, or un-favourites them when every one already is. */
    fun favourite(files: List<VaultFile>) {
        val favorite = !files.all { it.favorite }
        viewModelScope.launch {
            val vault = session.openVault ?: return@launch
            // Stops quietly if the vault locks part way.
            files.map { it.id }.chunked(BULK_CHUNK).forEach { ids ->
                vault.whileOpen { vault.database.files().setFavoriteAll(ids, favorite) } ?: return@launch
            }
        }
    }

    fun shred(files: List<VaultFile>) {
        clear()
        viewModelScope.launch { runCatching { shredder.shred(files) } }
    }

    fun share(files: List<VaultFile>): Intent = shareGrants.intent(files)

    /** Keeps the vault open while the system picker is on screen. */
    fun beginPicking(files: List<VaultFile>) {
        exporting = files
        if (!picking) {
            picking = true
            autoLock.holdForPicker()
        }
    }

    private fun endPicking() {
        if (picking) {
            picking = false
            autoLock.releasePicker()
        }
    }

    fun exportTo(tree: Uri?) {
        val files = exporting
        exporting = emptyList()
        // The export takes its own hold before the picker's goes back; see GalleryViewModel.
        try {
            if (tree != null && files.isNotEmpty() && exportManager.exportToFolder(tree, files)) clear()
        } finally {
            endPicking()
        }
    }

    fun cancelExport() = exportManager.cancel()

    fun dismissExport() = exportManager.reset()

    override fun onCleared() = endPicking()
}

/** Tap opens [file], or while selecting adds or removes it; holding starts selecting. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.selectFile(file: VaultFile, selection: FileSelectionViewModel, selecting: Boolean, onOpen: () -> Unit): Modifier {
    val haptics = LocalHapticFeedback.current
    return combinedClickable(
        role = if (selecting) Role.Checkbox else Role.Button,
        onLongClickLabel = "Select",
        onLongClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            selection.toggle(file.id)
        },
        onClick = { if (selecting) selection.toggle(file.id) else onOpen() },
    )
}

/**
 * The gallery's select bar, for any other list of files: share, save a copy, album, favourite,
 * split and shred, with the same confirmations. [among] is everything on screen that could be
 * picked, in the order it is shown; only files still in it are ever acted on. Back stops selecting.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileSelectionBar(selection: FileSelectionViewModel, among: List<VaultFile>, onSplit: (List<String>) -> Unit, modifier: Modifier = Modifier) {
    val ids by selection.ids.collectAsStateWithLifecycle()
    val export by selection.export.collectAsStateWithLifecycle()
    val files = remember(among, ids) { if (ids.isEmpty()) emptyList() else among.filter { it.id in ids } }
    val context = LocalContext.current
    var confirm by remember { mutableStateOf<BulkAction?>(null) }
    var pickingAlbum by remember { mutableStateOf(false) }
    val exportFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        selection.exportTo(tree)
    }
    BackHandler(enabled = files.isNotEmpty()) { selection.clear() }

    Column(modifier) {
        ExportStatus(export, selection::cancelExport, selection::dismissExport, Modifier.padding(horizontal = 12.dp))
        if (files.isNotEmpty()) {
            SelectionActions(
                enabled = true,
                allFavourite = files.all { it.favorite },
                onShare = { confirm = BulkAction.SHARE },
                onExport = { confirm = BulkAction.EXPORT },
                onAlbum = { pickingAlbum = true },
                onFavourite = { selection.favourite(files) },
                onShred = { confirm = BulkAction.SHRED },
                canSplit = files.size in SplitLogic.MIN_ITEMS..SplitLogic.MAX_ITEMS && SplitLogic.canShow(files.map { it.kind }),
                onSplit = {
                    val picked = files.map { it.id }
                    selection.clear()
                    onSplit(picked)
                },
            )
        }
    }

    confirm?.takeIf { files.isNotEmpty() }?.let { action ->
        BulkConfirm(
            action = action,
            count = files.size,
            onConfirm = {
                confirm = null
                when (action) {
                    BulkAction.SHARE -> context.startActivity(selection.share(files))
                    BulkAction.EXPORT -> {
                        selection.beginPicking(files)
                        exportFolder.launch(null)
                    }
                    BulkAction.SHRED -> selection.shred(files)
                }
            },
            onDismiss = { confirm = null },
        )
    }

    if (pickingAlbum && files.isNotEmpty()) {
        ModalBottomSheet(
            onDismissRequest = { pickingAlbum = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Prism.Surface,
        ) {
            SensitiveWindow()
            AlbumPicker(
                fileIds = files.map { it.id },
                currentAlbumId = files.map { it.albumId }.distinct().singleOrNull(),
                onDone = {
                    pickingAlbum = false
                    selection.clear()
                },
            )
        }
    }
}
