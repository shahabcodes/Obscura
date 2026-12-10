package com.shahaabapps.obscura.similar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.shahaabapps.obscura.ui.components.RoundIconButton
import com.shahaabapps.obscura.ui.components.prismBlock
import com.shahaabapps.obscura.ui.gallery.MediaTile
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.theme.PrismType
import com.shahaabapps.obscura.vault.FileKind
import com.shahaabapps.obscura.vault.VaultFile

/** Photos, GIFs and videos in the vault that look like one file, found on this phone. */
@Composable
fun SimilarScreen(onBack: () -> Unit, onOpen: (VaultFile, List<VaultFile>) -> Unit, viewModel: SimilarViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    // The search keeps the vault open until it's done, and the notification is where it says
    // so (and can be stopped) once Obscura is out of sight: ask for it, as an import does.
    val context = androidx.compose.ui.platform.LocalContext.current
    val askNotifications = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    // Back from a match that was shredded meanwhile: it must not stay listed.
    androidx.compose.runtime.LaunchedEffect(Unit) { viewModel.forgetGone() }
    Column(Modifier.fillMaxSize().background(Prism.Ink).safeDrawingPadding()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onBack)
            Spacer(Modifier.width(12.dp))
            Text("Similar", style = PrismType.title, color = Prism.Paper, modifier = Modifier.weight(1f))
        }
        when (val state = ui) {
            is SimilarUi.Looking -> Looking(state)
            is SimilarUi.Results -> Results(state, viewModel, onOpen)
            is SimilarUi.Unreadable -> Column(Modifier.padding(24.dp)) {
                EmptyState("Can't compare this one.", text = "Obscura couldn't get a picture out of this file to compare with the others.")
                Spacer(Modifier.height(16.dp))
                GhostButton("Back", onClick = onBack)
            }
            is SimilarUi.Failed -> Column(Modifier.padding(24.dp)) {
                Text(state.message, style = PrismType.body, color = Prism.Orange)
                Spacer(Modifier.height(16.dp))
                GhostButton("Try again", onClick = viewModel::search)
            }
        }
    }
}

@Composable
private fun Looking(state: SimilarUi.Looking) {
    val pct = if (state.total == 0) 0 else state.done * 100 / state.total
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(240.dp).prismBlock(Prism.Cobalt, 36).semantics { contentDescription = "Looking, $pct percent" },
            contentAlignment = Alignment.Center,
        ) {
            MotionArt(Motion.SCAN, Modifier.size(216.dp))
        }
        Spacer(Modifier.height(24.dp))
        if (state.total > 0) {
            Text("$pct%", style = PrismType.stat, color = Prism.Paper)
            Text("%,d / %,d FILES".format(state.done, state.total), style = PrismType.label, color = Prism.Muted)
            Spacer(Modifier.height(16.dp))
            Text(
                "Getting to know your photos and videos. This happens on this phone, once for each file; later searches are instant.",
                style = PrismType.body,
                color = Prism.Muted,
            )
        } else {
            Text("Comparing…", style = PrismType.body, color = Prism.Muted)
        }
    }
}

@Composable
private fun Results(state: SimilarUi.Results, viewModel: SimilarViewModel, onOpen: (VaultFile, List<VaultFile>) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                Modifier.fillMaxWidth().prismBlock(Prism.Cobalt, 26).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MediaTile(state.target, viewModel::thumbnail, badge = badge(state.target), radius = 14, modifier = Modifier.size(84.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("LOOKS LIKE THIS", style = PrismType.label, color = Prism.Ink)
                    val count = when (state.matches.size) {
                        0 -> if (state.scanning != null) "No matches yet" else "No matches"
                        1 -> "1 match"
                        else -> "${state.matches.size} matches"
                    }
                    Text(if (state.scanning != null && state.matches.isNotEmpty()) "$count so far" else count, style = PrismType.heading, color = Prism.Ink)
                    val scanning = state.scanning
                    val stopped = state.stopped
                    if (scanning == null && stopped == null) {
                        Text("Most alike first · found on this phone", style = PrismType.label, color = Prism.Ink)
                    } else if (scanning == null && stopped != null) {
                        Text(
                            when (stopped.reason) {
                                SimilarIndexer.Stop.BY_USER -> "STOPPED · %,d / %,d LOOKED AT".format(stopped.done, stopped.total)
                                SimilarIndexer.Stop.FOR_BACKUP -> "PAUSED WHILE A BACKUP RUNS"
                                else -> "THE SEARCH STOPPED"
                            },
                            style = PrismType.label,
                            color = Prism.Ink,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Keep looking",
                            style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
                            color = Prism.Paper,
                            modifier = Modifier.clip(CircleShape).background(Prism.Ink)
                                .clickable(role = Role.Button, onClick = viewModel::search)
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    } else if (scanning != null) {
                        // Matches keep arriving while the model reads the files it hasn't seen.
                        val fraction = if (scanning.total == 0) 0f else scanning.done.toFloat() / scanning.total
                        Text(
                            "STILL LOOKING · %,d / %,d".format(scanning.done, scanning.total),
                            style = PrismType.label,
                            color = Prism.Ink,
                            modifier = Modifier.semantics { contentDescription = "Still looking, ${(fraction * 100).toInt()} percent" },
                        )
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                            color = Prism.Ink,
                            trackColor = Prism.Ink.copy(alpha = 0.2f),
                            drawStopIndicator = {},
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("Carries on if you leave Obscura · vault stays open until done", style = PrismType.label, color = Prism.Ink)
                        Spacer(Modifier.height(8.dp))
                        // Leaving the screen or the app doesn't stop the search; this does.
                        Text(
                            "Stop",
                            style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
                            color = Prism.Paper,
                            modifier = Modifier.clip(CircleShape).background(Prism.Ink)
                                .clickable(role = Role.Button, onClick = viewModel::stop)
                                .semantics { contentDescription = "Stop looking" }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }
        if (state.matches.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                if (state.scanning != null) {
                    EmptyState("Nothing yet.", Modifier.padding(top = 24.dp), text = "Still looking through your photos and videos. Matches appear here as they're found, and the search carries on if you leave Obscura.")
                } else if (state.stopped != null) {
                    EmptyState("Nothing yet.", Modifier.padding(top = 24.dp), text = "The search stopped before it had looked at every file. Keep looking to finish it.")
                } else {
                    EmptyState("Nothing else looks like it.", Modifier.padding(top = 24.dp), text = "No other photo or video in your vault is close enough to show.")
                }
            }
        }
        items(state.matches, key = { it.file.id }) { match ->
            Column(
                // Better matches arriving push tiles along; they glide rather than jump.
                Modifier.animateItem()
                    .clickable(role = Role.Button) { onOpen(match.file, state.matches.map { it.file }) }
                    .semantics(mergeDescendants = true) { contentDescription = "${match.file.name}, ${SimilarLogic.label(match.score)}" },
            ) {
                MediaTile(match.file, viewModel::thumbnail, badge = badge(match.file), radius = 14, modifier = Modifier.fillMaxWidth().aspectRatio(1f))
                Spacer(Modifier.height(4.dp))
                Text(SimilarLogic.label(match.score).uppercase(), style = PrismType.label, color = Prism.Muted, maxLines = 1)
            }
        }
    }
}

private fun badge(file: VaultFile): String? = when (file.kind) {
    FileKind.VIDEO -> "VIDEO"
    FileKind.GIF -> "GIF"
    else -> null
}
