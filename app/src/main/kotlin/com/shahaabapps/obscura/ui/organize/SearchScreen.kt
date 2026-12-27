package com.shahaabapps.obscura.ui.organize

import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import com.shahaabapps.obscura.media.SplitPick
import com.shahaabapps.obscura.media.SplitPickBar
import com.shahaabapps.obscura.media.pickForSplit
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shahaabapps.obscura.similar.PhotoMatches
import com.shahaabapps.obscura.similar.PhotoSearchViewModel
import com.shahaabapps.obscura.similar.SimilarIndexer
import com.shahaabapps.obscura.ui.components.EmptyState
import com.shahaabapps.obscura.ui.components.SecretField
import com.shahaabapps.obscura.ui.gallery.MediaTile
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
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val kind by viewModel.kind.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val looks by photos.matches.collectAsStateWithLifecycle()
    val scan by photos.progress.collectAsStateWithLifecycle()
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
    val pick = com.shahaabapps.obscura.media.rememberSplitPick()
    // Everything on screen a pick could be among: photo matches first, then names.
    val onScreen = remember(shownLooks, results.files) { (shownLooks + results.files).distinctBy { it.id } }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().background(Prism.Ink).safeDrawingPadding().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(16.dp))
        Text("Search", style = PrismType.title, color = Prism.Paper)
        Spacer(Modifier.height(12.dp))
        SecretField(
            label = "Search the vault",
            value = query,
            onValueChange = { viewModel.query.value = it },
            placeholder = "Names, or what's in a photo, like \"beach\"",
            revealable = false,
            monospace = false,
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
            accent = Prism.Sun,
            trailing = {
                if (query.isNotEmpty()) IconButton(onClick = { viewModel.query.value = "" }) { Icon(Icons.Outlined.Close, "Clear search", tint = Prism.Paper) }
                else Icon(Icons.Outlined.Search, null, tint = Prism.Muted, modifier = Modifier.padding(12.dp))
            },
        )
        Spacer(Modifier.height(12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SearchKind.entries.forEach { k ->
                val on = k == kind
                Text(
                    k.label,
                    style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
                    color = if (on) Prism.Ink else Prism.Paper,
                    modifier = Modifier.clip(CircleShape).background(if (on) Prism.Paper else Prism.Surface)
                        .selectable(selected = on, role = Role.Tab) { viewModel.kind.value = k }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        when {
            query.isBlank() -> Hint("Search runs inside the encrypted index on this phone. Type a name, or describe what's in a photo or video. Nothing is sent anywhere.")
            results.searched && results.files.isEmpty() && shownLooks.isEmpty() && !(pictures && typing && (scan.running || looks.query != query)) ->
                EmptyState("No matches.", Modifier.padding(top = 12.dp), text = "Nothing sealed matches \"${query.trim()}\".")
            else -> LazyColumn(contentPadding = PaddingValues(bottom = 120.dp)) {
                if (pictures && typing) {
                    item(key = "looks-header") { LooksHeader(looks, shownLooks.size, scan, query, photos) }
                    item(key = "looks-options") { LooksOptions(order, top, photos) }
                    items(shownLooks.chunked(4), key = { row -> "looks-" + row.first().id }) { row ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { file ->
                                Box(
                                    Modifier.weight(1f).pickForSplit(file, pick) { onOpen(file, shownLooks) }
                                        .semantics {
                                            contentDescription = "${file.kind.name.lowercase()}, ${file.name}"
                                            if (pick.picking) selected = file.id in pick.ids
                                        },
                                ) {
                                    MediaTile(
                                        file, photos::thumbnail, badge = badgeFor(file), radius = 12, modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                        selected = if (pick.picking) file.id in pick.ids else null,
                                    )
                                }
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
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
                    items(results.files, key = { it.id }) { file -> ResultRow(file, viewModel, pick) { onOpen(file, null) } }
                }
            }
        }
    }
    // Above the tab bar.
    SplitPickBar(pick, onScreen, onSplit, Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp))
    }
}

/** What the photo search found, and how much of the vault it has read so far. */
@Composable
private fun LooksHeader(looks: PhotoMatches, count: Int, scan: SimilarIndexer.Progress, query: String, photos: PhotoSearchViewModel) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp)) {
        val current = looks.query == query && looks.searched
        Text(
            when {
                !current -> "IN YOUR PHOTOS · LOOKING…"
                looks.failed -> "IN YOUR PHOTOS · UNAVAILABLE"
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
        com.shahaabapps.obscura.similar.LookLogic.Order.entries.forEach { o ->
            OptionChip(o.label, on = o == order) { photos.order.value = o }
        }
        Spacer(Modifier.width(6.dp))
        com.shahaabapps.obscura.similar.LookLogic.TOPS.forEach { n ->
            OptionChip(n?.let { "Top $it" } ?: "All", on = n == top) { photos.top.value = n }
        }
    }
}

@Composable
private fun OptionChip(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = PrismType.label,
        color = if (on) Prism.Ink else Prism.Paper,
        modifier = Modifier.clip(CircleShape).background(if (on) Prism.Sun else Prism.Surface)
            .selectable(selected = on, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

private fun badgeFor(file: VaultFile): String? = when (file.kind) {
    FileKind.VIDEO -> "VIDEO"
    FileKind.GIF -> "GIF"
    else -> null
}

@Composable
private fun ResultRow(file: VaultFile, viewModel: SearchViewModel, pick: SplitPick, onClick: () -> Unit) {
    val picked = pick.picking && file.id in pick.ids
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (picked) Prism.Surface else Color.Transparent)
            .pickForSplit(file, pick, onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = "${file.kind.name.lowercase()}, ${file.name}"
                if (pick.picking && SplitPick.canPick(file)) selected = picked
            }
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (file.kind == FileKind.PHOTO || file.kind == FileKind.VIDEO) {
            MediaTile(file, viewModel::thumbnail, badge = null, radius = 12, modifier = Modifier.size(52.dp), selected = if (pick.picking && SplitPick.canPick(file)) picked else null)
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
