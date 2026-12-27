package com.shahaabapps.obscura.duplicates

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shahaabapps.obscura.ui.components.EmptyState
import com.shahaabapps.obscura.ui.components.GhostButton
import com.shahaabapps.obscura.ui.components.Motion
import com.shahaabapps.obscura.ui.components.MotionArt
import com.shahaabapps.obscura.ui.components.PillButton
import com.shahaabapps.obscura.ui.components.RoundIconButton
import com.shahaabapps.obscura.ui.components.SensitiveWindow
import com.shahaabapps.obscura.ui.components.prismBlock
import com.shahaabapps.obscura.ui.gallery.MediaTile

import com.shahaabapps.obscura.ui.screens.formatBytes
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.theme.PrismType
import com.shahaabapps.obscura.vault.FileKind
import com.shahaabapps.obscura.vault.VaultFile
import java.text.DateFormat
import java.util.Date

@Composable
fun DuplicatesScreen(onBack: () -> Unit, viewModel: DuplicatesViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf(false) }
    // The set being played side by side, by key so it survives a turn of the phone.
    var comparing by rememberSaveable { mutableStateOf<String?>(null) }

    val shown = ui as? DuplicatesUi.Results
    val compared = comparing?.let { key ->
        shown?.groups?.firstOrNull { it.key == key }?.let { it to true } ?: shown?.kept?.firstOrNull { it.key == key }?.let { it to false }
    }
    // In place of the list, not over it: nothing of the list can be tapped or read out unseen.
    if (compared != null && shown != null) {
        CompareScreen(compared.first, shown.marked, canMark = compared.second, viewModel = viewModel, onClose = { comparing = null })
    } else {
        if (comparing != null && ui !is DuplicatesUi.Scanning) {
            // The set is gone (shredded, rescanned away): nothing left to compare.
            LaunchedEffect(Unit) { comparing = null }
        }
        Column(Modifier.fillMaxSize().background(Prism.Ink).safeDrawingPadding()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onBack)
                Spacer(Modifier.width(12.dp))
                Text("Duplicates", style = PrismType.title, color = Prism.Paper, modifier = Modifier.weight(1f))
                if (ui is DuplicatesUi.Results || ui is DuplicatesUi.Done) {
                    TextButton(onClick = viewModel::scan) { Text("Rescan", color = Prism.Paper, style = PrismType.body) }
                }
            }
            when (val state = ui) {
                is DuplicatesUi.Scanning -> if (state.videos) {
                    Scanning(state, title = "Checking videos that might be copies…", unit = "VIDEOS")
                } else {
                    Scanning(state)
                }
                is DuplicatesUi.Results -> Results(state, viewModel, onShred = { confirm = true }, onCompare = { comparing = it.key })
                is DuplicatesUi.Shredding -> Scanning(DuplicatesUi.Scanning(state.done, state.total), title = "Shredding copies…")
                is DuplicatesUi.Done -> Done(state, onBack)
                is DuplicatesUi.Failed -> Text(state.message, style = PrismType.body, color = Prism.Orange, modifier = Modifier.padding(24.dp))
            }
        }
    }

    val results = ui as? DuplicatesUi.Results
    if (confirm && results != null) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            containerColor = Prism.Surface,
            title = {
                SensitiveWindow()
                Text("Shred ${results.markedFiles.size} copies?", style = PrismType.heading, color = Prism.Paper)
            },
            text = {
                val losing = results.losingEveryCopy
                val warning = if (losing > 0) {
                    " Every copy is marked in $losing ${if (losing == 1) "set" else "sets"}, so nothing of ${if (losing == 1) "it" else "them"} will be left."
                } else {
                    ""
                }
                Text("Frees ${formatBytes(results.markedBytes)}. You have 10 seconds to undo. Then their keys are destroyed and they can't be recovered. The copy marked BEST in each set is kept unless you marked it too.$warning", style = PrismType.body, color = if (losing > 0) Prism.Orange else Prism.Muted)
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    viewModel.shredMarked()
                }) { Text("Shred", color = Prism.Orange, style = PrismType.button) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel", color = Prism.Paper, style = PrismType.button) } },
        )
    }
}

@Composable
private fun Scanning(state: DuplicatesUi.Scanning, title: String = "Comparing photos and videos on this phone…", unit: String = "PHOTOS & VIDEOS") {
    val pct = if (state.total == 0) 0 else state.done * 100 / state.total
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(260.dp).prismBlock(Prism.Orange, 36).semantics { contentDescription = "Scanning, $pct percent" },
            contentAlignment = Alignment.Center,
        ) {
            MotionArt(Motion.SCAN, Modifier.size(236.dp))
        }
        Spacer(Modifier.height(24.dp))
        Text("$pct%", style = PrismType.stat, color = Prism.Paper)
        Text(if (state.total > 0) "%,d / %,d $unit".format(state.done, state.total) else "READING THE INDEX", style = PrismType.label, color = Prism.Muted)
        Spacer(Modifier.height(16.dp))
        Text(title, style = PrismType.body, color = Prism.Muted)
    }
}

@Composable
private fun Results(state: DuplicatesUi.Results, viewModel: DuplicatesViewModel, onShred: () -> Unit, onCompare: (DuplicateGroup) -> Unit) {
    if (state.groups.isEmpty()) {
        EmptyState("No duplicates found.", Modifier.padding(24.dp), text = "Every file in your vault is unique.")
        return
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth().prismBlock(Prism.Orange, 26).padding(18.dp)) {
                Text("YOU CAN FREE", style = PrismType.label, color = Prism.Ink)
                Text(formatBytes(state.markedBytes), style = PrismType.stat, color = Prism.Ink)
                Text("${state.markedFiles.size} marked across ${state.groups.size} sets · best copy kept", style = PrismType.label, color = Prism.Ink)
            }
            Text(
                "Tap a copy to keep it or mark it. Keep all if a set isn't really duplicates; it won't be suggested again.",
                style = PrismType.body,
                color = Prism.Muted,
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (listOf<DuplicateKind?>(null) + DuplicateKind.entries).forEach { kind ->
                    val on = !state.showKept && state.filter == kind
                    val count = if (kind == null) state.groups.size else state.groups.count { it.kind == kind }
                    Text(
                        "${kind?.label ?: "All"} · $count",
                        style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
                        color = if (on) Prism.Ink else Prism.Paper,
                        modifier = Modifier.clip(CircleShape).background(if (on) Prism.Paper else Prism.Surface)
                            .selectable(selected = on, role = Role.Tab) { viewModel.filter(kind) }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
                if (state.kept.isNotEmpty()) {
                    Text(
                        "Kept · ${state.kept.size}",
                        style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
                        color = if (state.showKept) Prism.Ink else Prism.Paper,
                        modifier = Modifier.clip(CircleShape).background(if (state.showKept) Prism.Paper else Prism.Surface)
                            .selectable(selected = state.showKept, role = Role.Tab) { viewModel.showKept() }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(state.visible, key = { g -> g.key }) { group -> GroupCard(group, state.marked, viewModel, kept = state.showKept, onCompare = onCompare) }
        }
        Box(Modifier.padding(16.dp)) {
            PillButton(
                "Shred ${state.markedFiles.size} · ${formatBytes(state.markedBytes)}",
                onClick = onShred,
                container = if (state.markedFiles.isEmpty()) Prism.SurfaceHigh else Prism.Sun,
                content = if (state.markedFiles.isEmpty()) Prism.Muted else Prism.Ink,
            )
        }
    }
}

@Composable
private fun GroupCard(group: DuplicateGroup, marked: Set<String>, viewModel: DuplicatesViewModel, kept: Boolean = false, onCompare: (DuplicateGroup) -> Unit = {}) {
    val kindColor = when (group.kind) {
        DuplicateKind.EXACT -> Prism.Orange
        DuplicateKind.LOOK_ALIKE -> Prism.Cobalt
        DuplicateKind.BURST -> Prism.Pink
    }
    Column(Modifier.fillMaxWidth().prismBlock(Prism.Surface, 22).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(group.kind.label.uppercase(), style = PrismType.label, color = Prism.Ink, modifier = Modifier.clip(CircleShape).background(kindColor).padding(horizontal = 8.dp, vertical = 4.dp))
            Spacer(Modifier.width(8.dp))
            Text(group.best.name, style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight), color = Prism.Paper, maxLines = 1, modifier = Modifier.weight(1f))
            Text("${group.files.size} COPIES", style = PrismType.label, color = Prism.Muted)
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (kept) "Suggest again" else "Keep all",
                style = PrismType.button,
                color = Prism.Mint,
                modifier = Modifier.clip(CircleShape).background(Prism.SurfaceHigh)
                    .clickable(role = Role.Button) { if (kept) viewModel.suggestAgain(group) else viewModel.keepAll(group) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
            if (CompareLogic.canCompare(group)) {
                Text(
                    "Compare",
                    style = PrismType.button,
                    color = Prism.Sun,
                    modifier = Modifier.clip(CircleShape).background(Prism.SurfaceHigh)
                        .clickable(role = Role.Button, onClickLabel = "Play copies side by side") { onCompare(group) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            group.files.forEach { file -> CopyTile(file, isBest = file.id == group.best.id, isMarked = !kept && file.id in marked, viewModel, enabled = !kept) }
        }
    }
}

@Composable
private fun CopyTile(file: VaultFile, isBest: Boolean, isMarked: Boolean, viewModel: DuplicatesViewModel, enabled: Boolean = true) {
    val ring = when {
        isMarked -> Prism.Orange
        isBest -> Prism.Mint
        else -> Prism.Line
    }
    Column(
        Modifier.width(96.dp)
            .toggleable(value = isMarked, enabled = enabled, role = Role.Checkbox) { viewModel.toggle(file) }
            .semantics { contentDescription = "${file.name}, ${formatBytes(file.sizeBytes)}${if (isBest) ", best copy" else ""}${if (isMarked) ", marked to shred" else ", kept"}" },
    ) {
        Box(Modifier.size(96.dp).clip(RoundedCornerShape(14.dp)).border(2.5.dp, ring, RoundedCornerShape(14.dp))) {
            if (file.kind == FileKind.PHOTO || file.kind == FileKind.VIDEO) {
                MediaTile(file, viewModel::thumbnail, badge = null, radius = 14, modifier = Modifier.fillMaxSize())
            } else {
                Box(Modifier.fillMaxSize().background(Prism.SurfaceHigh), contentAlignment = Alignment.Center) {
                    Text(file.name.substringAfterLast('.', "FILE").uppercase().take(4), style = PrismType.label, color = Prism.Paper)
                }
            }
            if (isBest) Text("BEST", style = PrismType.label, color = Prism.Ink, modifier = Modifier.padding(4.dp).clip(CircleShape).background(Prism.Mint).padding(horizontal = 6.dp, vertical = 2.dp))
            if (isMarked) Box(Modifier.align(Alignment.BottomEnd).padding(4.dp).size(22.dp).clip(CircleShape).background(Prism.Orange), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Close, null, tint = Prism.Ink, modifier = Modifier.size(14.dp))
            }
        }
        Text(formatBytes(file.sizeBytes), style = PrismType.label, color = Prism.Muted)
        CompareLogic.dimensions(file)?.let { Text(it, style = PrismType.label, color = Prism.Muted, maxLines = 1) }
        Text(DateFormat.getDateInstance(DateFormat.SHORT).format(Date(file.takenAt)), style = PrismType.label, color = Prism.Muted)
    }
}

@Composable
private fun Done(state: DuplicatesUi.Done, onBack: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        MotionArt(Motion.SUCCESS, Modifier.size(170.dp))
        Spacer(Modifier.height(22.dp))
        val copies = "${state.count} ${if (state.count == 1) "copy" else "copies"} shredded"
        val size = formatBytes(state.bytes)
        Text(if (state.undoable) copies else "$size freed", style = PrismType.title, color = Prism.Paper)
        Spacer(Modifier.height(6.dp))
        Text(
            if (state.undoable) "You have 10 seconds to undo. Then their keys are destroyed and $size is freed."
            else "$copies. Their keys are destroyed, so they can't come back.",
            style = PrismType.body,
            color = Prism.Muted,
        )
        Spacer(Modifier.height(24.dp))
        GhostButton("Back to gallery", onClick = onBack)
    }
}
