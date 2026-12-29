package com.shahaabapps.obscura.ui.organize

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shahaabapps.obscura.similar.PhotoMatches
import com.shahaabapps.obscura.similar.PhotoSearchViewModel
import com.shahaabapps.obscura.similar.SimilarIndexer
import com.shahaabapps.obscura.ui.components.EmptyState
import com.shahaabapps.obscura.ui.components.SecretField
import com.shahaabapps.obscura.ui.gallery.FileSelectionBar
import com.shahaabapps.obscura.ui.gallery.FileSelectionViewModel
import com.shahaabapps.obscura.ui.gallery.MediaTile
import com.shahaabapps.obscura.ui.gallery.SelectionHeader
import com.shahaabapps.obscura.ui.gallery.selectFile
import com.shahaabapps.obscura.ui.screens.formatBytes
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.theme.PrismType
import com.shahaabapps.obscura.vault.FileKind
import com.shahaabapps.obscura.vault.VaultFile
import java.text.DateFormat
import java.util.Date

@Composable
fun SearchScreen(
    onOpen: (VaultFile, List<VaultFile>?) -> Unit,
    onSplit: (List<String>) -> Unit = {},
    viewModel: SearchViewModel = hiltViewModel(),
    photos: PhotoSearchViewModel = hiltViewModel(),
    selection: FileSelectionViewModel = hiltViewModel(),
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val kind by viewModel.kind.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val looks by photos.matches.collectAsStateWithLifecycle()
    val scan by photos.progress.collectAsStateWithLifecycle()
    val asked by photos.asked.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(query) { photos.query.value = query }
    LaunchedEffect(kind) { photos.kinds.value = kind.kinds }
    val order by photos.order.collectAsStateWithLifecycle()
    val top by photos.top.collectAsStateWithLifecycle()
    // The first search typed reads any photos the model hasn't seen yet, in the background.
    val typing = query.trim().length >= PhotoSearchViewModel.MIN_LENGTH
    LaunchedEffect(typing) {
        if (!typing) return@LaunchedEffect
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        photos.readMissing()
    }
    val pictures = kind.kinds == null || FileKind.PHOTO in kind.kinds!! || FileKind.VIDEO in kind.kinds!!
    val shownLooks = if (!pictures || looks.query != query) emptyList() else looks.files.filter { kind.kinds == null || it.kind in kind.kinds!! }
    // Until the answer to the last search is in, counting the one that follows the end of a scan.
    val searching = looks.turn != asked || (looks.duringScan && !scan.running)
    val looking = pictures && typing && (searching || scan.running || looks.query != query)
    val unread = pictures && typing && looks.searched && looks.read < looks.media
    val picked by selection.ids.collectAsStateWithLifecycle()
    // Everything on screen a pick could be among: photo matches first, then names.
    val onScreen = remember(shownLooks, results.files) { (shownLooks + results.files).distinctBy { it.id } }
    // Picks the filter or a new search has taken off the screen don't count and are never acted
    // on; with none left in view, a tap opens a file again.
    val chosen = remember(onScreen, picked) { onScreen.count { it.id in picked } }
    val selecting = chosen > 0
    // The keyboard would leave no room for the results being picked from.
    val focus = LocalFocusManager.current
    LaunchedEffect(selecting) { if (selecting) focus.clearFocus() }

    Box(Modifier.fillMaxSize()) {
    // On a phone held sideways, the search box and the select bar together would hide the very
    // files being picked, so the box and the options step aside until picking is done.
    val short = LocalConfiguration.current.screenHeightDp < 480
    val onlyFiles = selecting && short
    val cramped = short || LocalConfiguration.current.fontScale >= 1.5f
    // More to a row where the screen is wide, or one row would fill the height of a short one.
    val perRow = if (LocalConfiguration.current.screenWidthDp >= 600) 8 else 4
    Column(Modifier.fillMaxSize().background(Prism.Ink).safeDrawingPadding().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(if (short) 8.dp else 16.dp))
        if (selecting) {
            val ids = onScreen.map { it.id }.toSet()
            SelectionHeader(
                count = chosen,
                allSelected = ids.isNotEmpty() && picked.containsAll(ids),
                onClose = selection::clear,
                onSelectAll = { selection.set(if (picked.containsAll(ids)) emptySet() else ids) },
                hint = "TAP MORE TO ADD THEM",
            )
        } else {
            if (!short) Text("Search", style = PrismType.title, color = Prism.Paper)
        }
        if (selecting || !short) Spacer(Modifier.height(12.dp))
        if (!onlyFiles) {
            if (short) {
                // Beside the box rather than under it, so the first results show above the tab bar.
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) { SearchBox(query) { viewModel.query.value = it } }
                    Box(Modifier.weight(1f).height(56.dp), contentAlignment = Alignment.CenterStart) {
                        KindChips(kind, { viewModel.kind.value = it }) { if (pictures && typing) LooksOptionChips(order, top, photos) }
                    }
                }
                Spacer(Modifier.height(4.dp))
            } else {
                SearchBox(query) { viewModel.query.value = it }
                Spacer(Modifier.height(12.dp))
                KindChips(kind, { viewModel.kind.value = it })
                Spacer(Modifier.height(12.dp))
            }
        }
        when {
            query.isBlank() -> Hint("Search runs inside the encrypted index on this phone. Type a name, or describe what's in a photo or video. Nothing is sent anywhere.")
            results.searched && results.files.isEmpty() && shownLooks.isEmpty() && !looking && !unread ->
                EmptyState("No matches.", Modifier.verticalScroll(rememberScrollState()).padding(top = if (short) 0.dp else 12.dp, bottom = 100.dp), text = "Nothing sealed matches \"${query.trim()}\".", picture = !short)
            else -> LazyColumn(contentPadding = PaddingValues(bottom = if (selecting) 200.dp else 120.dp)) {
                if (pictures && typing) {
                    if (!onlyFiles) {
                        item(key = "looks-header") {
                            Column {
                                // With large text, or sideways, there is only room for it above the rest. In the
                                // same item, or the list would keep its place and leave it scrolled out of sight.
                                if (cramped && looking && shownLooks.isEmpty()) Loading(if (scan.running) "Reading your photos…" else "Looking…", true)
                                LooksHeader(looks, shownLooks.size, scan, searching, query, photos)
                            }
                        }
                        if (!short) item(key = "looks-options") { LooksOptions(order, top, photos) }
                    }
                    if (!cramped && looking && shownLooks.isEmpty()) {
                        item(key = "looks-loading") {
                            Loading(if (scan.running) "Reading your photos and videos. Matches show here as they're found." else "Looking through your photos and videos…", short)
                        }
                    }
                    items(shownLooks.chunked(perRow), key = { row -> "looks-" + row.first().id }) { row ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { file ->
                                Box(
                                    Modifier.weight(1f).selectFile(file, selection, selecting) { onOpen(file, shownLooks) }
                                        .semantics {
                                            contentDescription = "${file.kind.name.lowercase()}, ${file.name}"
                                            if (selecting) selected = file.id in picked
                                        },
                                ) {
                                    MediaTile(
                                        file, photos::thumbnail, badge = badgeFor(file), radius = 12, modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                        selected = if (selecting) file.id in picked else null,
                                    )
                                }
                            }
                            repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                if (!(pictures && typing) && (!results.searched || results.query != query)) {
                    item(key = "names-loading") { Loading("Searching…", short) }
                }
                if (results.files.isNotEmpty()) {
                    item(key = "names-header") {
                        Text(
                            "NAMES · %,d".format(results.files.size),
                            style = PrismType.label,
                            color = Prism.Muted,
                            modifier = Modifier.padding(top = 14.dp, bottom = 2.dp),
                        )
                    }
                    items(results.files, key = { it.id }) { file -> ResultRow(file, viewModel, selection, if (selecting) file.id in picked else null) { onOpen(file, null) } }
                }
            }
        }
    }
    // Above the tab bar.
    FileSelectionBar(selection, onScreen, onSplit, Modifier.align(Alignment.BottomCenter)
        // Above the tab bar, or right above the keyboard while that is up.
        .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.navigationBars.add(WindowInsets(bottom = 88.dp)))))
    }
}

/** Something is being looked for and there is nothing to show yet. Waits a moment, so a quick search never flickers. */
@Composable
internal fun Loading(text: String, short: Boolean) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(200)
        shown = true
    }
    // Its place is kept from the start: a list may not look again at a row that began with no height.
    Row(
        Modifier.alpha(if (shown) 1f else 0f).fillMaxWidth().padding(vertical = if (short) 8.dp else 32.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(if (short) 28.dp else 40.dp), color = Prism.Sun, trackColor = Prism.Surface, strokeWidth = 4.dp)
        Text(
            text,
            style = PrismType.body,
            color = Prism.Paper,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** What the photo search found, and how much of the vault it has read so far. */
@Composable
private fun LooksHeader(looks: PhotoMatches, count: Int, scan: SimilarIndexer.Progress, searching: Boolean, query: String, photos: PhotoSearchViewModel) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp)) {
        val current = looks.query == query && looks.searched
        Text(
            when {
                !current -> "IN YOUR PHOTOS · LOOKING…"
                looks.failed -> "IN YOUR PHOTOS · UNAVAILABLE"
                count == 0 && (scan.running || searching) -> "IN YOUR PHOTOS · LOOKING…"
                // Not ruled out until every photo has been looked at.
                count == 0 && looks.read < looks.media -> "IN YOUR PHOTOS · NOTHING YET"
                count == 0 -> "IN YOUR PHOTOS · NOTHING CLOSE"
                else -> "IN YOUR PHOTOS · %,d".format(count)
            },
            style = PrismType.label,
            color = Prism.Muted,
        )
        val unread = current && looks.read < looks.media
        if (scan.running || unread) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (scan.running && scan.total > 0) "Reading photos · %,d / %,d · carries on if you leave".format(scan.done, scan.total)
                    else if (scan.running) "Reading photos…"
                    else "%,d of %,d photos and videos read".format(looks.read, looks.media),
                    style = PrismType.label,
                    color = Prism.Paper,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (scan.running) "Stop" else "Read the rest",
                    style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
                    color = Prism.Ink,
                    modifier = Modifier.clip(CircleShape).background(Prism.Paper)
                        .clickable(role = Role.Button) { if (scan.running) photos.stop() else photos.readMissing() }
                        .semantics { contentDescription = if (scan.running) "Stop reading photos" else "Read the rest of the photos" }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            if (scan.running && scan.total > 0) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { scan.done.toFloat() / scan.total },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    color = Prism.Sun,
                    trackColor = Prism.Surface,
                    drawStopIndicator = {},
                )
            }
        }
        // Results from before a new word, filter or order stay up while the new ones are found.
        if (count > 0 && !scan.running && (searching || !current)) {
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).semantics { contentDescription = "Updating results" },
                color = Prism.Sun,
                trackColor = Prism.Surface,
            )
        }
    }
}

/** Best match or best looking first, and how many to show. */
@Composable
private fun LooksOptions(order: com.shahaabapps.obscura.similar.LookLogic.Order, top: Int?, photos: PhotoSearchViewModel) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LooksOptionChips(order, top, photos)
    }
}

@Composable
private fun RowScope.LooksOptionChips(order: com.shahaabapps.obscura.similar.LookLogic.Order, top: Int?, photos: PhotoSearchViewModel) {
    com.shahaabapps.obscura.similar.LookLogic.Order.entries.forEach { o ->
        OptionChip(o.label, on = o == order) { photos.order.value = o }
    }
    Spacer(Modifier.width(6.dp))
    com.shahaabapps.obscura.similar.LookLogic.TOPS.forEach { n ->
        OptionChip(n?.let { "Top $it" } ?: "All", on = n == top) { photos.top.value = n }
    }
}

@Composable
private fun SearchBox(query: String, onQuery: (String) -> Unit) {
    SecretField(
        label = "Search the vault",
        value = query,
        onValueChange = onQuery,
        placeholder = "Names, or what's in a photo, like \"beach\"",
        revealable = false,
        monospace = false,
        keyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
        accent = Prism.Sun,
        trailing = {
            if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Outlined.Close, "Clear search", tint = Prism.Paper) }
            else Icon(Icons.Outlined.Search, null, tint = Prism.Muted, modifier = Modifier.padding(12.dp))
        },
    )
}

/** All, Photos, Videos and so on; [more] goes on the same line, after them. */
@Composable
private fun KindChips(kind: SearchKind, onKind: (SearchKind) -> Unit, more: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SearchKind.entries.forEach { k ->
            val on = k == kind
            Text(
                k.label,
                style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
                color = if (on) Prism.Ink else Prism.Paper,
                modifier = Modifier.clip(CircleShape).background(if (on) Prism.Paper else Prism.Surface)
                    .selectable(selected = on, role = Role.Tab) { onKind(k) }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
        more()
    }
}

@Composable
internal fun OptionChip(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = PrismType.label,
        color = if (on) Prism.Ink else Prism.Paper,
        modifier = Modifier.clip(CircleShape).background(if (on) Prism.Sun else Prism.Surface)
            .selectable(selected = on, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

internal fun badgeFor(file: VaultFile): String? = when (file.kind) {
    FileKind.VIDEO -> "VIDEO"
    FileKind.GIF -> "GIF"
    else -> null
}

@Composable
private fun ResultRow(file: VaultFile, viewModel: SearchViewModel, selection: FileSelectionViewModel, picked: Boolean?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (picked == true) Prism.Surface else Color.Transparent)
            .selectFile(file, selection, selecting = picked != null, onOpen = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = "${file.kind.name.lowercase()}, ${file.name}"
                if (picked != null) selected = picked
            }
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (file.kind == FileKind.PHOTO || file.kind == FileKind.VIDEO) {
            MediaTile(file, viewModel::thumbnail, badge = null, radius = 12, modifier = Modifier.size(52.dp), selected = picked)
        } else {
            val color = if (file.kind == FileKind.AUDIO) Prism.Mint else Prism.Orange
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).background(color), contentAlignment = Alignment.Center) {
                Text(file.name.substringAfterLast('.', "file").uppercase().take(4), style = PrismType.label, color = Prism.Ink)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(file.name, style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight), color = Prism.Paper, maxLines = 1)
            Text("${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(file.takenAt))} · ${formatBytes(file.sizeBytes)}", style = PrismType.label, color = Prism.Muted)
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = PrismType.body, color = Prism.Muted, modifier = Modifier.padding(top = 24.dp, start = 4.dp, end = 4.dp))
}
