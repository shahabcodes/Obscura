package com.shahaabapps.obscura.ui.gallery

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shahaabapps.obscura.ui.components.DecryptingIndicator
import com.shahaabapps.obscura.ui.components.EmptyState
import com.shahaabapps.obscura.ui.components.PillButton
import com.shahaabapps.obscura.ui.components.RoundIconButton
import com.shahaabapps.obscura.ui.components.SecretField
import com.shahaabapps.obscura.ui.components.SensitiveWindow
import com.shahaabapps.obscura.ui.components.prismBlock
import com.shahaabapps.obscura.ui.screens.formatBytes
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.theme.PrismType
import com.shahaabapps.obscura.vault.FileKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(
    viewModel: GalleryViewModel,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onPlay: (String) -> Unit,
    onReel: (String) -> Unit,
    onImport: () -> Unit,
    onDuplicates: () -> Unit,
    onSplit: (List<String>) -> Unit = {},
    onBest: (com.shahaabapps.obscura.similar.BestPeriod) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var sheetOpen by remember { mutableStateOf(false) }
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val months by remember(state.entries) { derivedStateOf { GalleryLogic.months(state.entries) } }
    var jumpOpen by remember { mutableStateOf(false) }
    var lengthOpen by remember { mutableStateOf(false) }
    val selecting by viewModel.selecting.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val export by viewModel.export.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirm by remember { mutableStateOf<BulkAction?>(null) }
    var pickingAlbum by remember { mutableStateOf(false) }
    val exportFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        viewModel.exportTo(tree, viewModel.selectedFiles())
    }
    BackHandler(enabled = selecting) { viewModel.endSelecting() }
    val ids = remember(state.flat) { state.flat.map { it.id } }
    // How many of the selected files are on screen. Every bulk action works on exactly these, so
    // this is what the header and the confirmations must count: narrow the filter after selecting
    // and a count of the raw selection would ask to shred two files and shred one.
    val chosen = remember(state.flat, selection) { state.flat.count { it.id in selection } }

    // Floating month label while scrolling, standing in for sticky headers.
    val currentMonth by remember(state.entries, settings.groupByMonth) {
        derivedStateOf {
            val first = gridState.firstVisibleItemIndex
            if (!settings.groupByMonth || first == 0) null
            else state.entries.take(first + 1).lastOrNull { it is GalleryEntry.Header } as? GalleryEntry.Header
        }
    }

    // Very large text on a narrow screen: the title gets a line of its own, and names that would
    // break letter by letter give way to icons, so there is room left for the photos.
    val config = LocalConfiguration.current
    val cramped = config.screenWidthDp / config.fontScale < CRAMPED_WIDTH

    Column(Modifier.fillMaxSize().background(Prism.Ink).safeDrawingPadding()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(if (cramped) 8.dp else 12.dp)) {
            if (selecting) {
                SelectionHeader(
                    count = chosen,
                    allSelected = state.flat.isNotEmpty() && selection.containsAll(state.flat.map { it.id }),
                    onClose = viewModel::endSelecting,
                    onSelectAll = viewModel::selectAll,
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RoundIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onBack)
                    Spacer(Modifier.width(10.dp))
                    if (cramped) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        Column(Modifier.weight(1f)) { GalleryTitle(state.totalMedia) }
                    }
                    if (months.size > 1) {
                        RoundIconButton(Icons.Outlined.CalendarMonth, "Jump to a month", { jumpOpen = true })
                        Spacer(Modifier.width(8.dp))
                    }
                    RoundIconButton(Icons.Outlined.CheckCircle, "Select", viewModel::startSelecting)
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        onClick = { sheetOpen = true },
                        shape = CircleShape,
                        color = Prism.Paper,
                        contentColor = Prism.Ink,
                        modifier = Modifier.height(44.dp),
                    ) {
                        val sort = "${settings.sortBy.label} ${if (settings.descending) "↓" else "↑"}"
                        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = if (cramped) "Sort, $sort" else null, modifier = Modifier.size(18.dp))
                            if (!cramped) {
                                Spacer(Modifier.width(6.dp))
                                Text(sort, style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight))
                            }
                        }
                    }
                }
                if (cramped && config.screenHeightDp >= 600) Column { GalleryTitle(state.totalMedia) }
            }
            if (state.flat.isNotEmpty()) {
                // Side by side in equal halves, or as wide as their names and scrolling.
                Row(if (cramped) Modifier.horizontalScroll(rememberScrollState()) else Modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val half = if (cramped) Modifier else Modifier.weight(1f)
                    ShortcutTile("Reel mode", "SWIPE THROUGH".takeUnless { cramped }, Prism.Pink, half, { onReel(state.flat.first().id) }) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Prism.Pink, modifier = Modifier.size(18.dp))
                    }
                    ShortcutTile("Duplicates", "FIND & FREE SPACE".takeUnless { cramped }, Prism.Orange, half, onDuplicates) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, tint = Prism.Orange, modifier = Modifier.size(16.dp))
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GalleryFilter.entries.forEach { filter ->
                    val on = settings.filter == filter
                    Text(
                        filter.label,
                        style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
                        color = if (on) Prism.Ink else Prism.Paper.copy(alpha = 0.85f),
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (on) Prism.Paper else Prism.Surface)
                            .selectable(selected = on, role = Role.Tab) { viewModel.update { it.copy(filter = filter) } }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
            // Length only means something for videos, so it is offered where it applies -- on a
            // line of its own, since the filters above it scroll and this must not scroll away.
            if (settings.filter == GalleryFilter.VIDEOS) {
                val set = settings.duration != null
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("LENGTH", style = PrismType.label, color = Prism.Muted)
                    Text(
                        settings.duration?.label ?: "Any length",
                        style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
                        color = if (set) Prism.Ink else Prism.Paper.copy(alpha = 0.85f),
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (set) Prism.Sun else Prism.Surface)
                            .clickable { lengthOpen = true }
                            .padding(horizontal = 14.dp, vertical = 9.dp)
                            .testTag("Video length"),
                    )
                }
            }
        }

        if (lengthOpen) {
            VideoLengthSheet(
                current = settings.duration,
                onPick = { limit -> viewModel.update { it.copy(duration = limit) } },
                onClose = { lengthOpen = false },
            )
        }

        if (jumpOpen) {
            JumpToMonthSheet(
                months = months,
                onPick = { mark ->
                    jumpOpen = false
                    scope.launch { gridState.scrollToItem(mark.entryIndex) }
                },
                onClose = { jumpOpen = false },
            )
        }

        Box(Modifier.weight(1f)) {
            if (state.loading) {
                DecryptingIndicator(Modifier.fillMaxSize())
            } else if (state.flat.isEmpty()) {
                EmptyGallery(if (state.totalMedia == 0) "No photos or videos yet." else "Nothing matches this filter.", onImport, showImport = state.totalMedia == 0)
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    modifier = Modifier.fillMaxSize()
                        .pinchToChangeColumns(settings.columns) { n -> viewModel.update { it.copy(columns = n) } }
                        .dragToSelect(gridState, selecting, ids, selection, viewModel::setSelection),
                    columns = GridCells.Fixed(settings.columns),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(
                        items = state.entries,
                        key = { it.key },
                        span = { if (it is GalleryEntry.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                        contentType = { if (it is GalleryEntry.Header) 0 else 1 },
                    ) { entry ->
                        when (entry) {
                            is GalleryEntry.Header -> MonthHeader(
                                entry,
                                onBest = { onBest(com.shahaabapps.obscura.similar.BestPeriod(entry.year.toInt(), entry.monthNumber)) }.takeIf { !selecting && entry.monthNumber > 0 },
                            )
                            is GalleryEntry.Item -> MediaTile(
                                file = entry.file,
                                load = viewModel::thumbnail,
                                badge = when (settings.sortBy) {
                                    SortBy.SIZE -> formatBytes(entry.file.sizeBytes)
                                    SortBy.TYPE -> GalleryLogic.typeLabel(entry.file)
                                    SortBy.DATE -> if (settings.columns == 3) dayOf(entry.file.takenAt) else null
                                },
                                radius = if (settings.columns >= 5) 4 else 8,
                                selected = if (selecting) entry.file.id in selection else null,
                                modifier = Modifier
                                    .aspectRatio(1f)
                                    .animateItem()
                                    .semantics {
                                        contentDescription = "${GalleryLogic.typeLabel(entry.file)}, ${entry.file.name}" + if (entry.file.favorite) ", favourite" else ""
                                        if (selecting) this.selected = entry.file.id in selection
                                    }
                                    .clickable(
                                        role = if (selecting) Role.Checkbox else Role.Button,
                                        onClickLabel = when {
                                            selecting -> if (entry.file.id in selection) "Deselect" else "Select"
                                            entry.file.kind == FileKind.VIDEO -> "Play"
                                            else -> "Open"
                                        },
                                    ) {
                                        when {
                                            selecting -> viewModel.toggle(entry.file.id)
                                            entry.file.kind == FileKind.VIDEO -> onPlay(entry.file.id)
                                            else -> onOpen(entry.file.id)
                                        }
                                    },
                            )
                        }
                    }
                }
                MonthPill(currentMonth, Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
            }
            ExportStatus(export, viewModel::cancelExport, viewModel::dismissExport, Modifier.align(Alignment.BottomCenter).padding(12.dp))
        }
        if (selecting) {
            SelectionActions(
                enabled = selection.isNotEmpty(),
                allFavourite = viewModel.selectedFiles().let { it.isNotEmpty() && it.all { f -> f.favorite } },
                onShare = { confirm = BulkAction.SHARE },
                onExport = { confirm = BulkAction.EXPORT },
                onAlbum = { pickingAlbum = true },
                onFavourite = viewModel::favoriteSelected,
                onShred = { confirm = BulkAction.SHRED },
                canSplit = remember(state.flat, selection) {
                    selection.size in com.shahaabapps.obscura.media.SplitLogic.MIN_ITEMS..com.shahaabapps.obscura.media.SplitLogic.MAX_ITEMS &&
                        com.shahaabapps.obscura.media.SplitLogic.canShow(state.flat.filter { it.id in selection }.map { it.kind })
                },
                onSplit = {
                    val ids = viewModel.selectedFiles().map { it.id }
                    viewModel.endSelecting()
                    onSplit(ids)
                },
            )
        }
    }

    confirm?.let { action ->
        val count = chosen
        BulkConfirm(
            action = action,
            count = count,
            onConfirm = {
                confirm = null
                when (action) {
                    BulkAction.SHARE -> context.startActivity(viewModel.share(viewModel.selectedFiles()))
                    BulkAction.EXPORT -> {
                        viewModel.beginPicking()
                        exportFolder.launch(null)
                    }
                    BulkAction.SHRED -> viewModel.shredSelected()
                }
            },
            onDismiss = { confirm = null },
        )
    }

    if (pickingAlbum) {
        ModalBottomSheet(
            onDismissRequest = { pickingAlbum = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Prism.Surface,
        ) {
            SensitiveWindow()
            val files = viewModel.selectedFiles()
            com.shahaabapps.obscura.ui.organize.AlbumPicker(
                fileIds = files.map { it.id },
                currentAlbumId = files.map { it.albumId }.distinct().singleOrNull(),
                onDone = {
                    pickingAlbum = false
                    viewModel.endSelecting()
                },
            )
        }
    }

    if (sheetOpen) {
        ModalBottomSheet(
            onDismissRequest = { sheetOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Prism.Surface,
        ) {
            SensitiveWindow()
            SortSheet(settings, viewModel::update, onDone = { sheetOpen = false }, visible = state.flat.size)
        }
    }
}

/** Below this many dp of width per step of text size, the header is laid out for a cramped screen. */
private const val CRAMPED_WIDTH = 175f

@Composable
private fun GalleryTitle(total: Int) {
    Text("Gallery", style = PrismType.title, color = Prism.Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text("%,d ITEMS · SEALED".format(total), style = PrismType.label, color = Prism.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun ShortcutTile(title: String, tag: String?, color: Color, modifier: Modifier, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(20.dp), color = color, contentColor = Prism.Ink, modifier = modifier.height(56.dp)) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(Prism.Ink), contentAlignment = Alignment.Center) { icon() }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight))
                if (tag != null) Text(tag, style = PrismType.label.copy(fontSize = PrismType.label.fontSize * 0.85f))
            }
        }
    }
}

/**
 * Every month in the gallery, newest first and gathered under its year, so a photo from years
 * back is two taps away instead of a long scroll.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun JumpToMonthSheet(months: List<MonthMark>, onPick: (MonthMark) -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Prism.Surface,
    ) {
        SensitiveWindow()
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Jump to a month", style = PrismType.heading, color = Prism.Paper)
            Text(
                "%,d months in this view".format(months.size),
                style = PrismType.label,
                color = Prism.Muted,
            )
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                months.groupBy { it.year }.forEach { (year, inYear) ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(year, style = PrismType.label, color = Prism.Muted)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            inYear.forEach { mark -> MonthChoice(mark, onPick) }
                        }
                    }
                }
            }
        }
    }
}

/** Lengths worth offering outright; anything else is typed. */
private val LENGTH_PRESETS = listOf(10, 30, 60, 120, 300, 600)

/**
 * Keep only the videos shorter -- or longer -- than a length. Both the number and which side of
 * it to keep are the user's: a preset, or any number of seconds they type.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun VideoLengthSheet(current: DurationLimit?, onPick: (DurationLimit?) -> Unit, onClose: () -> Unit) {
    var longer by remember { mutableStateOf(current?.longer ?: false) }
    var typed by remember { mutableStateOf(current?.seconds?.toString() ?: "") }
    val wanted = typed.toIntOrNull()?.takeIf { it in 1..DurationLimit.MAX_SECONDS }
    // The number on screen when it is usable, otherwise the one already in force: switching
    // sides must not apply a length other than the one being read.
    val sideOf = { side: Boolean -> DurationLimit(wanted ?: current?.seconds ?: 0, side) }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Prism.Surface,
    ) {
        SensitiveWindow()
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Video length", style = PrismType.heading, color = Prism.Paper)
            Text(
                "Show only the videos on one side of a length. Videos whose length the vault " +
                    "could not read are always shown.",
                style = PrismType.body,
                color = Prism.Muted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(false to "Under", true to "Over").forEach { (side, label) ->
                    val on = longer == side
                    Text(
                        label,
                        style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
                        color = if (on) Prism.Ink else Prism.Paper,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (on) Prism.Paper else Prism.SurfaceHigh)
                            .selectable(selected = on, role = Role.Tab) {
                                longer = side
                                // A limit already in force switches sides there and then.
                                if (current != null) onPick(sideOf(side))
                            }
                            .padding(horizontal = 18.dp, vertical = 10.dp)
                            .testTag(label),
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LENGTH_PRESETS.forEach { seconds ->
                    val on = current?.seconds == seconds
                    Text(
                        DurationLimit.spell(seconds),
                        style = PrismType.body,
                        color = if (on) Prism.Ink else Prism.Paper,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (on) Prism.Sun else Prism.SurfaceHigh)
                            .clickable {
                                onPick(DurationLimit(seconds, longer))
                                onClose()
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("Length ${DurationLimit.spell(seconds)}"),
                    )
                }
            }
            SecretField(
                "Seconds",
                typed,
                { next ->
                    // Held to a day's worth of seconds as it is typed, so the button never sits
                    // there refusing a number with nothing to say about why.
                    val digits = next.filter { it.isDigit() }.take(5)
                    if ((digits.toIntOrNull() ?: 0) <= DurationLimit.MAX_SECONDS) typed = digits
                },
                placeholder = "50",
                revealable = false,
                keyboardType = KeyboardType.Number,
                onImeAction = { wanted?.let { onPick(DurationLimit(it, longer)); onClose() } },
            )
            PillButton(
                if (wanted == null) "Enter a length" else DurationLimit(wanted, longer).label,
                onClick = { wanted?.let { onPick(DurationLimit(it, longer)); onClose() } },
                container = if (wanted == null) Prism.SurfaceHigh else Prism.Mint,
                content = if (wanted == null) Prism.Muted else Prism.Ink,
            )
            if (current != null) {
                PillButton(
                    "Any length",
                    onClick = {
                        onPick(null)
                        onClose()
                    },
                    container = Prism.SurfaceHigh,
                    content = Prism.Paper,
                )
            }
        }
    }
}

/** One month to jump to, with how many items are in it. */
@Composable
private fun MonthChoice(mark: MonthMark, onPick: (MonthMark) -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Prism.SurfaceHigh)
            .clickable { onPick(mark) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(mark.month, style = PrismType.body, color = Prism.Paper)
        Text("%,d".format(mark.count), style = PrismType.label, color = Prism.Muted)
    }
}

/** Floating "October 2026" label shown while scrolled past a month's header. */
@Composable
private fun MonthPill(header: GalleryEntry.Header?, modifier: Modifier) {
    AnimatedVisibility(header != null, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        header?.let {
            Text(
                "${it.month} ${it.year}",
                style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
                color = Prism.Ink,
                modifier = Modifier.clip(CircleShape).background(Prism.Sun).padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun MonthHeader(header: GalleryEntry.Header, onBest: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
        Text(header.month, style = PrismType.heading.copy(fontSize = PrismType.title.fontSize * 0.7f), color = Prism.Paper)
        Spacer(Modifier.width(8.dp))
        Text(header.year, style = PrismType.label, color = Prism.Muted, modifier = Modifier.padding(bottom = 3.dp))
        Spacer(Modifier.weight(1f))
        Text("%,d · %s".format(header.count, formatBytes(header.bytes)), style = PrismType.label, color = Prism.Muted, modifier = Modifier.padding(bottom = 3.dp))
        if (onBest != null) {
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.Outlined.AutoAwesome,
                contentDescription = "Best of ${header.month} ${header.year}",
                tint = Prism.Sun,
                modifier = Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onBest).padding(6.dp).size(20.dp),
            )
        }
    }
}

@Composable
private fun EmptyGallery(text: String, onImport: () -> Unit, showImport: Boolean) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        EmptyState(
            title = text,
            action = if (showImport) ({ PillButton("Import photos & videos", onClick = onImport) }) else null,
        )
    }
}

@Composable
private fun SortSheet(settings: GallerySettings, update: ((GallerySettings) -> GallerySettings) -> Unit, onDone: () -> Unit, visible: Int) {
    Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Sort & group", style = PrismType.heading, color = Prism.Paper, modifier = Modifier.weight(1f))
            Surface(onClick = { update { it.copy(descending = !it.descending) } }, shape = CircleShape, color = Color.Transparent, contentColor = Prism.Paper,
                border = androidx.compose.foundation.BorderStroke(1.5.dp, Prism.Line)) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(directionLabel(settings), style = PrismType.body)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SortBy.entries.forEach { sort ->
                val on = settings.sortBy == sort
                Column(
                    Modifier
                        .weight(1f)
                        .height(92.dp)
                        .prismBlock(if (on) Prism.Sun else Prism.Ink, 22)
                        .selectable(selected = on, role = Role.RadioButton) { update { it.copy(sortBy = sort, descending = true) } }
                        .padding(12.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(when (sort) { SortBy.DATE -> "◷"; SortBy.SIZE -> "⇅"; SortBy.TYPE -> "◧" }, style = PrismType.heading, color = if (on) Prism.Ink else Prism.Paper)
                    Column {
                        Text(sort.label, style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight), color = if (on) Prism.Ink else Prism.Paper)
                        Text(when (sort) { SortBy.DATE -> "When taken"; SortBy.SIZE -> "Biggest files"; SortBy.TYPE -> "Photo, video…" }, style = PrismType.label, color = if (on) Prism.Ink else Prism.Muted)
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().prismBlock(Prism.Ink, 20)
                .toggleable(value = settings.groupByMonth, role = Role.Switch) { v -> update { it.copy(groupByMonth = v) } }
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Group by month", style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight), color = Prism.Paper)
                Text("Month headers with counts and sizes", style = PrismType.label, color = Prism.Muted)
            }
            Switch(
                checked = settings.groupByMonth,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(checkedThumbColor = Prism.Ink, checkedTrackColor = Prism.Sun, uncheckedTrackColor = Prism.SurfaceHigh),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Grid density", style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight), color = Prism.Paper, modifier = Modifier.weight(1f))
            Row(Modifier.clip(CircleShape).background(Prism.Ink).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ColumnRange.choices.forEach { n ->
                    val on = settings.columns == n
                    Box(
                        Modifier.size(width = 46.dp, height = 38.dp).clip(CircleShape).background(if (on) Prism.Paper else Color.Transparent)
                            .selectable(selected = on, role = Role.RadioButton) { update { it.copy(columns = n) } },
                        contentAlignment = Alignment.Center,
                    ) { Text("$n", style = PrismType.label, color = if (on) Prism.Ink else Prism.Paper) }
                }
            }
        }
        PillButton("Show %,d items".format(visible), onClick = onDone)
    }
}

private fun directionLabel(settings: GallerySettings) = when (settings.sortBy) {
    SortBy.DATE -> if (settings.descending) "Newest first" else "Oldest first"
    SortBy.SIZE -> if (settings.descending) "Largest first" else "Smallest first"
    SortBy.TYPE -> if (settings.descending) "A → Z" else "Z → A"
}

private val dayFormat = SimpleDateFormat("d", Locale.getDefault())

private fun dayOf(millis: Long): String = dayFormat.format(Date(millis))

enum class BulkAction { SHARE, EXPORT, SHRED }

@Composable
internal fun SelectionHeader(count: Int, allSelected: Boolean, onClose: () -> Unit, onSelectAll: () -> Unit, hint: String = "TAP, OR DRAG ACROSS TILES") {
    // Wrapped word by word, the words would push the files being picked off a narrow screen.
    val config = LocalConfiguration.current
    val compact = config.screenWidthDp / config.fontScale < 340f
    Row(verticalAlignment = Alignment.CenterVertically) {
        RoundIconButton(Icons.Outlined.Close, "Stop selecting", onClose)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            val label = if (count == 0) "Select items" else "%,d selected".format(count)
            if (compact) {
                Text("%,d".format(count), Modifier.semantics { contentDescription = label }, style = PrismType.title, color = Prism.Paper, maxLines = 1)
            } else {
                Text(label, style = PrismType.title, color = Prism.Paper)
                Text(hint, style = PrismType.label, color = Prism.Muted)
            }
        }
        Surface(onClick = onSelectAll, shape = CircleShape, color = Prism.Paper, contentColor = Prism.Ink, modifier = Modifier.height(44.dp)) {
            Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                val label = if (allSelected) "Deselect all" else "Select all"
                Text(if (!compact) label else if (allSelected) "None" else "All", Modifier.semantics { contentDescription = label }, style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight))
            }
        }
    }
}

@Composable
internal fun SelectionActions(
    enabled: Boolean,
    allFavourite: Boolean,
    onShare: () -> Unit,
    onExport: () -> Unit,
    onAlbum: () -> Unit,
    onFavourite: () -> Unit,
    onShred: () -> Unit,
    canSplit: Boolean = false,
    onSplit: () -> Unit = {},
) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).prismBlock(Prism.Paper, 30).padding(horizontal = 6.dp, vertical = 6.dp),
    ) {
        val favourite = if (allFavourite) "Unfavourite" else "Favourite"
        // Icons alone where the words don't all fit, or the last buttons would be off the screen.
        val measurer = rememberTextMeasurer()
        val style = actionLabelStyle()
        val needed = with(LocalDensity.current) {
            listOf("Share", "Save copy", "Album", favourite, "Split", "Shred")
                .sumOf { maxOf(measurer.measure(it, style, maxLines = 1).size.width, 22.dp.roundToPx()) + 16.dp.roundToPx() }
        }
        val words = needed <= constraints.maxWidth
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            val space = if (words) Modifier else Modifier.weight(1f)
            ActionButton(Icons.Outlined.Share, "Share", enabled, onShare, space, words)
            ActionButton(Icons.Outlined.Download, "Save copy", enabled, onExport, space, words)
            ActionButton(Icons.Outlined.CreateNewFolder, "Album", enabled, onAlbum, space, words)
            ActionButton(if (allFavourite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, favourite, enabled, onFavourite, space, words)
            ActionButton(Icons.Outlined.GridView, "Split", enabled && canSplit, onSplit, space, words)
            ActionButton(Icons.Outlined.DeleteForever, "Shred", enabled, onShred, space, words, tint = Prism.Orange)
        }
    }
}

@Composable
private fun ActionButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier, words: Boolean, tint: Color = Prism.Ink) {
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = if (words) 8.dp else 0.dp, vertical = if (words) 6.dp else 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val color = if (enabled) (if (tint == Prism.Orange) Color(0xFFD9541A) else tint) else Prism.Muted
        Icon(icon, contentDescription = if (words) null else label, tint = color, modifier = Modifier.size(if (words) 22.dp else 24.dp))
        if (words) {
            Spacer(Modifier.height(2.dp))
            Text(label, style = actionLabelStyle(), color = color, maxLines = 1)
        }
    }
}

@Composable
private fun actionLabelStyle() = PrismType.label.copy(fontSize = PrismType.label.fontSize * 0.9f, letterSpacing = PrismType.body.letterSpacing)

@Composable
internal fun BulkConfirm(action: BulkAction, count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val files = if (count == 1) "1 file" else "%,d files".format(count)
    val (title, text, button) = when (action) {
        BulkAction.SHARE -> Triple(
            "Share $files?",
            "The app you pick gets a readable copy, which Obscura can't protect or take back. The links stop working when Obscura locks.",
            "Share",
        )
        BulkAction.EXPORT -> Triple(
            "Save $files outside the vault?",
            "Decrypted copies are saved where you choose. They aren't protected: other apps, cloud backup and anyone using your phone can see them. The originals stay sealed.",
            "Choose folder",
        )
        BulkAction.SHRED -> Triple(
            "Shred $files?",
            "You have 10 seconds to undo. Then their keys are destroyed and they can't be recovered. Locking ends the 10 seconds early. Copies on a backup drive are removed at the next backup.",
            "Shred",
        )
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Prism.Surface,
        title = {
            SensitiveWindow()
            Text(title, style = PrismType.heading, color = Prism.Paper)
        },
        text = { Text(text, style = PrismType.body, color = Prism.Muted) },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onConfirm) {
                Text(button, color = if (action == BulkAction.SHARE) Prism.Sun else Prism.Orange, style = PrismType.button)
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel", color = Prism.Paper, style = PrismType.button) }
        },
    )
}

/** Progress of a running export, then a short summary. */
@Composable
fun ExportStatus(progress: com.shahaabapps.obscura.export.ExportProgress, onCancel: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    if (!progress.running && !progress.finished) return
    Row(
        modifier.fillMaxWidth().prismBlock(if (progress.running) Prism.Sun else Prism.Mint, 24).padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    progress.running -> "SAVING COPIES · ${(progress.fraction * 100).toInt()}%"
                    progress.cancelled -> "EXPORT STOPPED"
                    else -> "COPIES SAVED"
                },
                style = PrismType.label,
                color = Prism.Ink,
            )
            Text(
                if (progress.running) "%,d of %,d · %s of %s".format(progress.done, progress.total, formatBytes(progress.bytesDone), formatBytes(progress.bytesTotal))
                else "%,d saved".format(progress.exported) + if (progress.failed > 0) ", %,d failed".format(progress.failed) else "",
                style = PrismType.body,
                color = Prism.Ink,
            )
        }
        androidx.compose.material3.TextButton(onClick = if (progress.running) onCancel else onDismiss) {
            Text(if (progress.running) "Cancel" else "Done", style = PrismType.button, color = Prism.Ink)
        }
    }
}
