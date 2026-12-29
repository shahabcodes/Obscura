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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shahaabapps.obscura.similar.BestKind
import com.shahaabapps.obscura.similar.BestLogic
import com.shahaabapps.obscura.similar.BestOfViewModel
import com.shahaabapps.obscura.similar.BestPeriod
import com.shahaabapps.obscura.similar.BestUi
import com.shahaabapps.obscura.ui.components.EmptyState
import com.shahaabapps.obscura.ui.components.GhostButton
import com.shahaabapps.obscura.ui.components.RoundIconButton
import com.shahaabapps.obscura.ui.gallery.FileSelectionBar
import com.shahaabapps.obscura.ui.gallery.FileSelectionViewModel
import com.shahaabapps.obscura.ui.gallery.MediaTile
import com.shahaabapps.obscura.ui.gallery.SelectionHeader
import com.shahaabapps.obscura.ui.gallery.selectFile
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.theme.PrismType
import com.shahaabapps.obscura.vault.VaultFile
import kotlinx.coroutines.delay

/** The best photos, videos and GIFs of a month or a year, chosen on this phone. */
@Composable
fun BestOfScreen(
    onBack: () -> Unit,
    onOpen: (VaultFile, List<VaultFile>) -> Unit,
    onSplit: (List<String>) -> Unit,
    viewModel: BestOfViewModel = hiltViewModel(),
    selection: FileSelectionViewModel = hiltViewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val scan by viewModel.progress.collectAsStateWithLifecycle()
    val picked by selection.ids.collectAsStateWithLifecycle()
    val chosen = remember(ui.files, picked) { ui.files.count { it.id in picked } }
    val selecting = chosen > 0
    val context = LocalContext.current
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    // Files the models haven't seen are read in the background, as a first search does. Asked for
    // once for each time the screen is opened: a Stop is not argued with.
    val unread = !ui.working && ui.read < ui.total
    LaunchedEffect(unread) {
        if (!unread || !viewModel.firstAsk()) return@LaunchedEffect
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        viewModel.readMissing()
    }
    val screen = LocalConfiguration.current
    val short = screen.screenHeightDp < 480
    val columns = if (screen.screenWidthDp >= 600) 6 else 3

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(Prism.Ink).safeDrawingPadding()) {
            if (selecting) {
                val ids = ui.files.map { it.id }.toSet()
                Box(Modifier.padding(horizontal = 16.dp, vertical = if (short) 4.dp else 12.dp)) {
                    SelectionHeader(
                        count = chosen,
                        allSelected = picked.containsAll(ids),
                        onClose = selection::clear,
                        onSelectAll = { selection.set(if (picked.containsAll(ids)) emptySet() else ids) },
                        hint = "TAP MORE TO ADD THEM",
                    )
                }
            } else {
                Row(Modifier.padding(horizontal = 16.dp, vertical = if (short) 4.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onBack)
                    Spacer(Modifier.width(12.dp))
                    Text("Best of", style = PrismType.title, color = Prism.Paper, maxLines = 1, modifier = Modifier.weight(1f))
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = if (selecting) 140.dp else 24.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Scrolls with the picks, so nothing is squeezed out on a small screen.
                item(key = "choices", span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (ui.months.isNotEmpty() && !selecting) Choices(ui, viewModel)
                        ui.period?.let { Summary(ui, it, scan.running, scan.done, scan.total, viewModel) { selection.set(ui.files.map { f -> f.id }.toSet()) } }
                    }
                }
                if (ui.files.isEmpty()) {
                    item(key = "nothing", span = { GridItemSpan(maxLineSpan) }) {
                        val label = ui.period?.label().orEmpty()
                        when {
                            ui.working || (scan.running && ui.read < ui.total) ->
                                Loading(if (scan.running) "Reading your photos and videos. The best show here as they're found." else "Choosing the best…", short)
                            ui.failed -> Column {
                                Text("The best couldn't be chosen just now.", style = PrismType.body, color = Prism.Orange)
                                Spacer(Modifier.height(12.dp))
                                GhostButton("Try again", onClick = viewModel::tryAgain)
                            }
                            ui.months.isEmpty() -> EmptyState("Nothing to choose from yet.", text = "Import photos, videos or GIFs, and the best of each month and year show here.", picture = !short)
                            ui.read < ui.total -> After(700) { EmptyState("Not looked at yet.", text = "Read the rest, and the best of $label show here.", picture = !short) }
                            else -> EmptyState("Nothing here.", text = "There are no ${if (ui.kind == BestKind.ALL) "photos, videos or GIFs" else ui.kind.label.replaceFirstChar { if (ui.kind == BestKind.GIFS) it else it.lowercaseChar() }} to choose from in $label.", picture = !short)
                        }
                    }
                }
                itemsIndexed(
                    ui.files,
                    key = { _, file -> file.id },
                    // The very best one is given room, where there is any.
                    span = { i, _ -> GridItemSpan(if (i == 0 && !short) maxLineSpan else 1) },
                ) { i, file ->
                    Box(
                        Modifier.animateItem().selectFile(file, selection, selecting) { onOpen(file, ui.files) }
                            .semantics {
                                contentDescription = "Number ${i + 1}, ${file.kind.name.lowercase()}, ${file.name}" + if (file.favorite) ", favourite" else ""
                                if (selecting) selected = file.id in picked
                            },
                    ) {
                        MediaTile(
                            file, viewModel::thumbnail, badge = badgeFor(file), radius = if (i == 0 && !short) 24 else 12,
                            modifier = Modifier.fillMaxWidth().aspectRatio(if (i == 0 && !short) 4f / 3f else 1f),
                            selected = if (selecting) file.id in picked else null,
                        )
                    }
                }
            }
        }
        FileSelectionBar(selection, ui.files, onSplit, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp))
    }
}

/** Shows [content] only if it is still called for a moment later: reading is usually about to start. */
@Composable
private fun After(ms: Long, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(ms)
        shown = true
    }
    if (shown) content()
}

/** Which year, then the whole of it or one month, then what kind and how many. */
@Composable
private fun Choices(ui: BestUi, viewModel: BestOfViewModel) {
    val period = ui.period ?: return
    val years = remember(ui.months, period.year) { (ui.months.map { it.first.year } + period.year).distinct().sortedDescending() }
    ChipRow {
        years.forEach { year ->
            OptionChip("$year", on = year == period.year) {
                // The same month of another year if it has anything, or else the whole year.
                val month = period.month?.takeIf { m -> ui.months.any { it.first.year == year && it.first.monthValue == m } }
                if (year != period.year) viewModel.choose(BestPeriod(year, month))
            }
        }
    }
    ChipRow {
        OptionChip("Whole year", on = period.month == null) { viewModel.choose(BestPeriod(period.year)) }
        ui.months.filter { it.first.year == period.year }.sortedBy { it.first }.forEach { (month, _) ->
            OptionChip(BestPeriod.monthName(month.monthValue), on = month.monthValue == period.month) {
                viewModel.choose(BestPeriod(month.year, month.monthValue))
            }
        }
    }
    ChipRow {
        BestKind.entries.forEach { k -> OptionChip(k.label, on = k == ui.kind) { viewModel.choose(k) } }
        Spacer(Modifier.width(6.dp))
        BestLogic.TOPS.forEach { n -> OptionChip("Top $n", on = n == ui.top) { viewModel.choose(n) } }
    }
}

@Composable
private fun ChipRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically,
    content = content,
)

/** What is being shown and out of how many, with how far the reading has got. */
@Composable
private fun Summary(ui: BestUi, period: BestPeriod, reading: Boolean, done: Int, total: Int, viewModel: BestOfViewModel, onSelectAll: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(period.label(), style = PrismType.heading, color = Prism.Paper)
                Text(
                    if (ui.files.isEmpty()) "CHOSEN ON THIS PHONE" else "BEST %,d OF %,d · CHOSEN ON THIS PHONE".format(ui.files.size, ui.total),
                    style = PrismType.label,
                    color = Prism.Muted,
                )
            }
            if (ui.files.isNotEmpty()) Pill("Select all", "Select all of these", onSelectAll)
        }
        val unread = !ui.working && ui.read < ui.total
        if (unread || (reading && ui.read < ui.total)) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (reading && total > 0) "Reading photos · %,d / %,d · carries on if you leave".format(done, total)
                    else if (reading) "Reading photos…"
                    else "%,d of %,d read, so better ones may be missing".format(ui.read, ui.total),
                    style = PrismType.label,
                    color = Prism.Paper,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                if (reading) Pill("Stop", "Stop reading photos", viewModel::stop) else Pill("Read the rest", "Read the rest of the photos", viewModel::readMissing)
            }
        }
        if (ui.files.isNotEmpty() && (ui.working || (reading && ui.read < ui.total))) {
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).semantics { contentDescription = "Updating the best" },
                color = Prism.Sun,
                trackColor = Prism.Surface,
            )
        }
    }
}

@Composable
private fun Pill(text: String, description: String, onClick: () -> Unit) = Text(
    text,
    style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
    color = Prism.Ink,
    modifier = Modifier.clip(CircleShape).background(Prism.Paper)
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = description }
        .padding(horizontal = 12.dp, vertical = 6.dp),
)
