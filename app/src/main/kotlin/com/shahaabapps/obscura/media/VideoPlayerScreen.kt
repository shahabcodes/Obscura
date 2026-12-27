package com.shahaabapps.obscura.media

import androidx.compose.ui.graphics.Brush
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.Gif
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.shahaabapps.obscura.ui.components.ImmersiveMode
import com.shahaabapps.obscura.ui.components.PillButton
import com.shahaabapps.obscura.ui.components.RoundIconButton
import com.shahaabapps.obscura.ui.components.SensitiveWindow
import com.shahaabapps.obscura.ui.gallery.ShredDialog
import com.shahaabapps.obscura.ui.gallery.formatDuration
import com.shahaabapps.obscura.ui.gallery.rememberThumbnail
import com.shahaabapps.obscura.ui.screens.formatBytes
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.theme.PrismType
import com.shahaabapps.obscura.vault.VaultFile
import kotlinx.coroutines.ensureActive
import java.text.DateFormat
import java.util.Date

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun VideoPlayerScreen(
    viewModel: LibraryViewModel,
    startId: String,
    onBack: () -> Unit,
    onSimilar: (String) -> Unit = {},
    // Opened from Find similar or an album: the videos in that list, in its order.
    within: List<String>? = null,
) {
    val library by viewModel.library.collectAsStateWithLifecycle()
    if (!library.loaded) return
    // Swiping and "Up next" follow the gallery the video was opened from -- its order, its
    // filter, its length -- so the next video is the next one on that screen. Opened from
    // somewhere the gallery is not showing it, a search or an album, every video is in reach.
    // Settled once: the list under a playing video must not change shape beneath it.
    val fromGallery = remember { library.galleryVideos.any { it.id == startId } }
    val videos = when {
        within != null -> remember(library.videos, within) { com.shahaabapps.obscura.ui.navigation.Lineup.order(within, library.videos) { it.id } }
        fromGallery -> library.galleryVideos
        else -> library.videos
    }
    val factory = remember { viewModel.dataSourceFactory() } ?: return
    val player = rememberVaultPlayer(factory)
    val positions = rememberPlaybackPositions()
    // Where each video was left, read once and then kept up to date here.
    val stoppedAt = remember { mutableMapOf<String, Long>() }
    var resumedId by remember { mutableStateOf<String?>(null) }
    var started by remember { mutableStateOf(false) }
    val known = remember(library.videos) { library.videos.associateBy { it.id } }
    // The player's queue by file id, and where in it the user has got to. The queue is set once
    // and the vault's list moves on beneath it -- an import lands, a file is shredded -- so
    // positions in one are never positions in the other: Up next and the name are read from
    // this. Kept across a turn of the phone, which rebuilds the screen and the player with it,
    // so the user is put back on the video they had swiped to, at the moment they left it.
    var queue by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    var atId by rememberSaveable { mutableStateOf(startId) }
    var atMs by rememberSaveable { mutableStateOf(0L) }
    var atPlaying by rememberSaveable { mutableStateOf(true) }
    var atSpeed by rememberSaveable { mutableStateOf(1f) }
    LaunchedEffect(known.isNotEmpty()) {
        if (started || known.isEmpty()) return@LaunchedEffect
        val restoring = queue != null
        val ids = queue?.filter { it in known } ?: videos.map { it.id }
        val at = ids.indexOf(atId)
        // Asked for a video that is no longer here — shredded while the vault was locked, say.
        // Playing whatever happens to be first instead would be answering a different question.
        if (at < 0) {
            onBack()
            return@LaunchedEffect
        }
        val left = positions.all()
        // The player may only be touched from the main thread, and reading the index leaves it.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
            stoppedAt.putAll(left)
            val resume = if (restoring) null else stoppedAt[atId]
            if (resume != null) resumedId = atId
            started = true
            queue = ArrayList(ids)
            player.setMediaItems(ids.map { mediaItem(known.getValue(it)) }, at, if (restoring) atMs else resume ?: 0)
            player.setPlaybackSpeed(atSpeed)
            player.prepare()
            if (!restoring || atPlaying) player.play()
        }
    }
    val playback = rememberPlaybackState(player)
    LaunchedEffect(playback.index, playback.positionMs, playback.isPlaying, playback.speed) {
        if (!started) return@LaunchedEffect
        player.currentMediaItem?.mediaId?.let { atId = it }
        atMs = player.currentPosition.coerceAtLeast(0)
        atPlaying = player.playWhenReady
        atSpeed = player.playbackParameters.speed
    }
    // Where the user is, written down every few seconds, on every jump and pause, and on leaving.
    val writeDown = {
        val id = player.currentMediaItem?.mediaId
        val length = player.duration
        if (started && id != null && length > 0) {
            val at = if (player.playbackState == Player.STATE_ENDED) length else player.currentPosition
            val keep = ResumeLogic.keep(at, length)
            if (stoppedAt[id] != keep) {
                if (keep == null) stoppedAt.remove(id) else stoppedAt[id] = keep
                positions.save(id, keep)
            }
        }
    }
    LaunchedEffect(playback.mediaId, playback.isPlaying) {
        writeDown()
        while (playback.isPlaying) {
            kotlinx.coroutines.delay(5_000)
            writeDown()
        }
    }
    androidx.compose.runtime.DisposableEffect(player) {
        // Moving on, by a swipe or by itself, leaves the old video where it was. A jump is
        // written down at once, as a lock soon after it would lose it.
        val listener = object : Player.Listener {
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                val id = old.mediaItem?.mediaId ?: return
                val next = new.mediaItem?.mediaId
                if (id == next && reason != Player.DISCONTINUITY_REASON_SEEK) return
                val byItself = reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION
                known[id]?.durationMs?.let { length ->
                    val keep = when {
                        id == next -> ResumeLogic.keep(new.positionMs, length)
                        byItself -> null
                        else -> ResumeLogic.keep(old.positionMs, length)
                    }
                    if (stoppedAt[id] != keep) {
                        if (keep == null) stoppedAt.remove(id) else stoppedAt[id] = keep
                        positions.save(id, keep)
                    }
                }
                // The next video starts where it was left too, however it came to be playing.
                if (byItself && next != null) {
                    val from = stoppedAt[next]
                    resumedId = next.takeIf { from != null }
                    if (from != null) player.seekTo(new.mediaItemIndex, from)
                }
            }
        }
        player.addListener(listener)
        onDispose {
            // Runs before the player itself is let go of, which was remembered first.
            writeDown()
            player.removeListener(listener)
        }
    }
    /** Moves to another video in the queue, where it was left. */
    val goTo = { index: Int ->
        val id = player.getMediaItemAt(index).mediaId
        val from = stoppedAt[id]
        resumedId = id.takeIf { from != null }
        player.seekTo(index, from ?: 0)
        player.play()
    }
    val current = (playback.mediaId ?: queue?.getOrNull(playback.index))?.let(known::get)
        ?: known[atId] ?: videos.firstOrNull() ?: return
    var scrubbing by remember { mutableStateOf<Float?>(null) }
    // Tap the picture to get everything else out of the way; tap again to bring it back.
    var chrome by rememberSaveable { mutableStateOf(true) }
    // Counts every touch of a control, so the controls stay while they are being used.
    var touches by remember { mutableStateOf(0) }
    var more by rememberSaveable { mutableStateOf(false) }
    var skipped by remember { mutableStateOf(0 to 0) }
    var confirmShred by remember { mutableStateOf<VaultFile?>(null) }
    var albumForId by rememberSaveable { mutableStateOf<String?>(null) }
    var sharingId by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    // Kept across a turn of the phone, which rebuilds the screen: losing the sheet mid-GIF
    // would leave the work running with no progress and no word of where it went.
    var makingGif by rememberSaveable { mutableStateOf(false) }
    var gifFromId by rememberSaveable { mutableStateOf<String?>(null) }
    var gifFromMs by rememberSaveable { mutableStateOf(0L) }
    val gif by viewModel.gif.collectAsStateWithLifecycle()

    ImmersiveMode(!chrome)
    // The player reports the true shape once it has read the file; until then, and if it never
    // does, the dimensions recorded when the file was sealed keep the picture from being squeezed.
    val storedAspect = current.width?.let { w -> current.height?.takeIf { it > 0 }?.let { h -> w.toFloat() / h } }
    val aspect = playback.videoSize.aspectOrNull() ?: storedAspect

    // Sideways to the next video or back to the last, the way photos turn: the next one slides
    // in under the finger, its still showing until it plays. One page per video in the player's
    // queue, and the pages and the queue are kept on the same video both ways -- a swipe moves
    // the player, and the player moving on by itself (the end of a clip, Up next) turns the page.
    // The pages are there from the first frame, before the player's queue is set, as the queue
    // it is about to be: with none at first, the pages would start on the first video and
    // settling there would read as a swipe to it.
    val firstIds = remember { videos.map { it.id } }
    val pageIds = queue ?: firstIds
    val pager = rememberPagerState(initialPage = pageIds.indexOf(atId).coerceAtLeast(0)) { pageIds.size }
    var zoomed by remember { mutableStateOf(false) }
    // One place decides, each time the pages come to rest, who moved: the user, by turning to a
    // different page, or the player, by moving on while the pages stood still or were only
    // springing back. Checked again whenever the player's place changes as well, so a move the
    // player makes mid-drag is caught once the finger lifts rather than lost -- the page shown
    // and the video playing (and Shred) must never be two different files.
    val playerIndex by rememberUpdatedState(playback.index)
    LaunchedEffect(pager) {
        var rested = -1
        snapshotFlow { Triple(started && !pager.isScrollInProgress, pager.settledPage, playerIndex) }
            .collect { (still, page, _) ->
                if (!still || player.mediaItemCount == 0) return@collect
                // The player's own index, not the screen's copy of it, which lags a moment behind.
                val at = player.currentMediaItemIndex
                when {
                    rested < 0 -> rested = page
                    page != rested -> {
                        // The user turned the page: the player follows.
                        rested = page
                        if (page != at && page < player.mediaItemCount) {
                            goTo(page)
                        }
                    }
                    at != page && at < pager.pageCount -> {
                        // The player moved on: the pages follow. A finger landing mid-turn
                        // interrupts the turn, and where it then settles is the user's choice.
                        rested = at
                        try {
                            pager.animateScrollToPage(at)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            coroutineContext.ensureActive()
                        }
                    }
                }
            }
    }
    val stage: @Composable (Modifier, () -> Unit) -> Unit = { modifier, onTap ->
        HorizontalPager(
            state = pager,
            key = { pageIds[it] },
            userScrollEnabled = !zoomed,
            modifier = modifier.background(Color.Black),
        ) { page ->
            val file = known[pageIds[page]]
            if (page == playback.index && file != null) {
                VideoStage(
                    player, playback, aspect, file, viewModel, Modifier.fillMaxSize(),
                    onZoomChanged = { zoomed = it },
                    onSkip = { side ->
                        player.seekTo(PlayerChrome.skipTo(player.currentPosition, side * PlayerChrome.SKIP_MS, player.duration))
                        skipped = side to skipped.second + 1
                    },
                    onTap = onTap,
                )
            } else if (file != null) {
                Still(file, viewModel, Modifier.fillMaxSize())
            }
        }
    }

    // Out of the way by themselves while a video plays, unless something is being done with them.
    // People who need longer to reach a control can ask Android for it, and it is honoured here.
    val busy = scrubbing != null || more || makingGif || albumForId != null || sharingId != null || confirmShred != null
    val timeouts = androidx.compose.ui.platform.LocalAccessibilityManager.current
    LaunchedEffect(chrome, playback.isPlaying, busy, touches) {
        val after = PlayerChrome.hideAfterMs ?: return@LaunchedEffect
        if (!chrome || !playback.isPlaying || busy) return@LaunchedEffect
        kotlinx.coroutines.delay(timeouts?.calculateRecommendedTimeoutMillis(after, containsIcons = true, containsText = true, containsControls = true) ?: after)
        chrome = false
    }
    LaunchedEffect(resumedId) {
        if (resumedId == null) return@LaunchedEffect
        kotlinx.coroutines.delay(8_000)
        resumedId = null
    }

    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val wide = maxWidth > maxHeight
        // One stage whether the controls are up or not, so showing them never disturbs the picture.
        stage(Modifier.fillMaxSize()) { chrome = !chrome }
        if (skipped.first != 0) SkipFlash(skipped.first, skipped.second) { skipped = 0 to skipped.second }
        playback.error?.let {
            Text(
                it, style = PrismType.body, color = Prism.Orange,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 32.dp).padding(top = 120.dp),
            )
        }

        if (chrome) {
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Prism.Ink.copy(alpha = 0.85f), Color.Transparent)))
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onBack, container = Prism.Ink.copy(alpha = 0.6f))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(current.name, style = PrismType.button, color = Prism.Paper, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(
                        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(current.takenAt)),
                        style = PrismType.label,
                        color = Prism.Paper.copy(alpha = 0.8f),
                    )
                }
            }

            // Kept above the middle, where a sideways swipe to the next video usually starts.
            VolumeBar(
                height = minOf(150.dp, maxHeight / 2 - 90.dp).coerceAtLeast(88.dp),
                modifier = Modifier.align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End))
                    .padding(top = if (wide) 8.dp else 72.dp, end = 12.dp),
                onTouched = { touches++ },
            )

            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Prism.Ink.copy(alpha = 0.9f))))
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(if (wide) 2.dp else 10.dp),
            ) {
                if (resumedId == current.id) {
                    ResumedNote(onStartOver = {
                        resumedId = null
                        player.seekTo(0)
                    })
                }
                val duration = playback.durationMs.coerceAtLeast(1)
                Slider(
                    value = scrubbing ?: (playback.positionMs.toFloat() / duration),
                    onValueChange = { scrubbing = it },
                    onValueChangeFinished = {
                        scrubbing?.let { player.seekTo((it * duration).toLong()) }
                        scrubbing = null
                    },
                    colors = SliderDefaults.colors(thumbColor = Prism.Paper, activeTrackColor = Prism.Sun, inactiveTrackColor = Prism.Paper.copy(alpha = 0.3f)),
                    modifier = Modifier.semantics { contentDescription = "Seek" },
                )
                Row {
                    Text(formatDuration(scrubbing?.let { (it * duration).toLong() } ?: playback.positionMs), style = PrismType.label, color = Prism.Paper)
                    Spacer(Modifier.weight(1f))
                    Text(formatDuration(playback.durationMs), style = PrismType.label, color = Prism.Paper)
                }
                val transport: @Composable () -> Unit = {
                    PlayerButton("Back 10 seconds", {
                        touches++
                        player.seekTo(PlayerChrome.skipTo(player.currentPosition, -PlayerChrome.SKIP_MS, player.duration))
                    }) { Icon(Icons.Outlined.Replay10, null, tint = Prism.Paper) }
                    Box(
                        Modifier.size(64.dp).clip(CircleShape).background(Prism.Sun)
                            .semantics { contentDescription = if (playback.wantsToPlay) "Pause" else "Play" },
                        contentAlignment = Alignment.Center,
                    ) {
                        IconButton(onClick = { player.togglePlayback() }) {
                            Icon(if (playback.wantsToPlay) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, tint = Prism.Ink, modifier = Modifier.size(32.dp))
                        }
                    }
                    PlayerButton("Forward 10 seconds", {
                        touches++
                        player.seekTo(PlayerChrome.skipTo(player.currentPosition, PlayerChrome.SKIP_MS, player.duration))
                    }) { Icon(Icons.Outlined.Forward10, null, tint = Prism.Paper) }
                }
                val over = Prism.Ink.copy(alpha = 0.6f)
                // Given a share of the width where seven don't fit side by side, so none is squeezed out.
                val actions: @Composable (Modifier) -> Unit = { share ->
                    // The clip on screen, which leads the one playing while a page is still sliding in:
                    // a heart, an album or a share tapped mid-slide is meant for the clip arriving. Read
                    // again at the tap itself, since the page can turn before the screen is next drawn.
                    val onPageNow = { pageIds.getOrNull(pager.currentPage)?.let(known::get) ?: current }
                    val onPage = onPageNow()
                    RoundIconButton(
                        if (onPage.favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                        if (onPage.favorite) "Remove from favourites" else "Add to favourites",
                        { onPageNow().let { viewModel.setFavorite(it, !it.favorite) } },
                        modifier = share, container = over, content = if (onPage.favorite) Prism.Pink else Prism.Paper,
                    )
                    // Pinned like the GIF below: the player may move on while the sheet is open.
                    RoundIconButton(Icons.Outlined.Folder, "Album", { albumForId = onPageNow().id }, modifier = share, container = over, content = if (onPage.albumId != null) Prism.Sun else Prism.Paper)
                    RoundIconButton(Icons.Outlined.Share, "Share", { sharingId = onPageNow().id }, modifier = share, container = over)
                    RoundIconButton(Icons.Outlined.ImageSearch, "Find similar", {
                        player.pause()
                        onSimilar(onPageNow().id)
                    }, modifier = share, container = over)
                    RoundIconButton(Icons.Outlined.Gif, "Make a GIF", {
                        viewModel.dismissGif()
                        // Pinned here: the player moves on by itself, and the GIF must come from the clip
                        // and the moment the user was actually looking at. The playhead is read from the
                        // player rather than from the screen's state, which is a snapshot up to a quarter
                        // of a second old, so the GIF starts where the picture really stopped.
                        player.pause()
                        gifFromId = current.id
                        gifFromMs = player.currentPosition.coerceAtLeast(0)
                        makingGif = true
                    }, modifier = share, container = over)
                    RoundIconButton(Icons.Outlined.DeleteForever, "Shred", { confirmShred = onPageNow() }, modifier = share, container = over, content = Prism.Orange)
                    RoundIconButton(Icons.Outlined.MoreHoriz, "More", { more = true }, modifier = share, container = over)
                }
                if (wide) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        transport()
                        Spacer(Modifier.weight(1f))
                        actions(Modifier)
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally)) { transport() }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) { actions(Modifier.weight(1f, fill = false)) }
                }
            }
        }
    }

    if (more) {
        ModalBottomSheet(onDismissRequest = { more = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Prism.Surface) {
            SensitiveWindow()
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column {
                    Text("Details", style = PrismType.heading, color = Prism.Paper)
                    Text(
                        listOfNotNull(current.durationMs?.let(::formatDuration), formatBytes(current.sizeBytes), current.width?.let { "${it}×${current.height}" }).joinToString(" · "),
                        style = PrismType.body,
                        color = Prism.Muted,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Speed", style = PrismType.heading, color = Prism.Paper)
                    SpeedChips(playback.speed) { player.setPlaybackSpeed(it) }
                }
                val upNext = queue.orEmpty().drop(playback.index + 1).mapNotNull(known::get).take(3)
                if (upNext.isNotEmpty()) {
                    Text("Up next", style = PrismType.heading, color = Prism.Paper)
                    upNext.forEach { file ->
                        UpNextRow(file, viewModel) {
                            more = false
                            (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == file.id }?.let(goTo)
                        }
                    }
                }
            }
        }
    }

    // Still shown after a turn of the phone while there is something to say, since the work
    // itself lives in the view model and carries on regardless.
    if (makingGif || gif.running || gif.saved != null) {
        // Read inside the refusal below, so it sees how things stand now rather than how they
        // stood when the sheet opened.
        val running by rememberUpdatedState(gif.running)
        ModalBottomSheet(
            onDismissRequest = { if (!running) makingGif = false },
            // Swiping down settles the sheet out of sight whether the request is honoured or not,
            // which would leave the GIF being made with no way back to its progress. While it is
            // running the sheet simply refuses to go.
            sheetState = rememberModalBottomSheetState(
                skipPartiallyExpanded = true,
                confirmValueChange = { it != SheetValue.Hidden || !running },
            ),
            containerColor = Prism.Surface,
        ) {
            SensitiveWindow()
            val source = gifFromId?.let(known::get) ?: current
            val from = if (gifFromId != null) gifFromMs else playback.positionMs
            MakeGifSheet(
                state = gif,
                name = source.name,
                fromMs = from,
                onCreate = { length -> viewModel.makeGif(source, from, length) },
                onClose = {
                    makingGif = false
                    gifFromId = null
                    viewModel.dismissGif()
                },
            )
        }
    }

    albumForId?.let(known::get)?.let { file ->
        ModalBottomSheet(onDismissRequest = { albumForId = null }, containerColor = Prism.Surface) {
            SensitiveWindow()
            // Named, so it is plain which clip is being filed.
            Text(file.name, style = PrismType.label, color = Prism.Muted, maxLines = 1, modifier = Modifier.padding(horizontal = 18.dp).padding(bottom = 6.dp))
            com.shahaabapps.obscura.ui.organize.AlbumPicker(listOf(file.id), file.albumId, onDone = { albumForId = null })
        }
    }

    sharingId?.let(known::get)?.let { file ->
        // The same warning as the photo viewer's: the app picked gets a copy Obscura can't take back.
        com.shahaabapps.obscura.ui.gallery.BulkConfirm(
            action = com.shahaabapps.obscura.ui.gallery.BulkAction.SHARE,
            count = 1,
            onConfirm = {
                sharingId = null
                player.pause()
                context.startActivity(viewModel.share(file))
            },
            onDismiss = { sharingId = null },
        )
    }

    confirmShred?.let { file ->
        ShredDialog(file, onDismiss = { confirmShred = null }) {
            confirmShred = null
            player.pause()
            viewModel.shred(file) {
                // Out of the player's queue as well as the vault, so the two stay in step and
                // neither a swipe nor Up next can land on a file that is gone.
                (0 until player.mediaItemCount)
                    .firstOrNull { player.getMediaItemAt(it).mediaId == file.id }
                    ?.let(player::removeMediaItem)
                queue = queue?.let { ArrayList(it - file.id) }
                if (player.mediaItemCount == 0) onBack()
            }
        }
    }
}

/** Picks how much of the video to turn into a GIF, then shows how it is getting on. */
@Composable
private fun MakeGifSheet(state: GifMaking, name: String, fromMs: Long, onCreate: (Long) -> Unit, onClose: () -> Unit) {
    var length by remember { mutableStateOf(GifRequest.lengths[1]) }
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Make a GIF", style = PrismType.heading, color = Prism.Paper)
        when {
            state.saved != null -> {
                Text(
                    "Saved as \"${state.saved}\" in your vault, under GIFs. It is sealed like everything else.",
                    style = PrismType.body,
                    color = Prism.Mint,
                )
                PillButton("Done", onClick = onClose, container = Prism.Mint)
            }
            state.running -> {
                Text("Reading the frames and choosing colours…", style = PrismType.body, color = Prism.Muted)
                Box(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(Prism.SurfaceHigh)) {
                    Box(Modifier.fillMaxWidth(state.fraction.coerceIn(0f, 1f)).fillMaxHeight().background(Prism.Sun))
                }
                Text("${(state.fraction * 100).toInt()}%", style = PrismType.label, color = Prism.Muted)
            }
            else -> {
                Text(
                    "From \"$name\" at ${formatDuration(fromMs)}, where you paused it. The GIF is sealed into your vault; nothing leaves the phone.",
                    style = PrismType.body,
                    color = Prism.Muted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GifRequest.lengths.forEach { option ->
                        val on = length == option
                        Text(
                            "${option / 1000}s",
                            style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
                            color = if (on) Prism.Ink else Prism.Paper,
                            modifier = Modifier.clip(CircleShape).background(if (on) Prism.Paper else Prism.SurfaceHigh)
                                .selectable(selected = on, role = Role.RadioButton) { length = option }
                                .padding(horizontal = 18.dp, vertical = 10.dp),
                        )
                    }
                }
                state.error?.let { Text(it, style = PrismType.body, color = Prism.Orange) }
                PillButton("Make the GIF", onClick = { onCreate(length) })
            }
        }
    }
}

/** A video that is not the one playing: its still, as the pages either side show it. */
@Composable
private fun Still(file: VaultFile, viewModel: LibraryViewModel, modifier: Modifier) {
    val thumb = rememberThumbnail(file, viewModel::thumbnail)
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        thumb?.let {
            // No description: a file's name must not reach accessibility services from a picture.
            androidx.compose.foundation.Image(it.asImageBitmap(), null, contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
    }
}

/**
 * The picture itself: pinch to zoom and drag to move once zoomed, tap to hide everything else.
 * At normal size a sideways drag is left alone, for the pages to turn. The surface is marked
 * secure, so frames never reach a screenshot or a recording.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun VideoStage(
    player: androidx.media3.exoplayer.ExoPlayer,
    playback: PlaybackState,
    aspect: Float?,
    file: VaultFile,
    viewModel: LibraryViewModel,
    modifier: Modifier,
    onZoomChanged: (Boolean) -> Unit,
    onSkip: (Int) -> Unit,
    onTap: () -> Unit,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    // Back to normal size whenever this page is left, so the pages can turn again.
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onZoomChanged(false) } }
    // Whether this page's surface has a frame on it yet.
    var drawn by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                drawn = true
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    Box(
        modifier
            .background(Color.Black)
            .testTag("Video stage")
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        val side = PlayerChrome.skipSide(it.x, size.width)
                        if (scale == 1f && side != 0) {
                            onSkip(side)
                        } else if (scale > 1f) {
                            // Double tap is the quick way back to a plain, unzoomed picture.
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2f
                        }
                        onZoomChanged(scale > 1f)
                    },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1 || scale > 1f) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 6f)
                            offset = if (scale == 1f) Offset.Zero else offset + event.calculatePan()
                            onZoomChanged(scale > 1f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        FitVideo(aspect, Modifier.fillMaxSize()) { fitted ->
            AndroidView(
                factory = { context ->
                    SurfaceView(context).apply {
                        setSecure(true) // keep decrypted frames out of screenshots and recordings
                        player.setVideoSurfaceView(this)
                    }
                },
                // Handed on to the next page's surface; this only lets go if it still has it.
                onRelease = { player.clearVideoSurfaceView(it) },
                modifier = fitted.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            )
        }
        // Over the picture until its first frame is drawn, so a page turned to shows its still
        // rather than black. Over, not under: a SurfaceView shows through a hole cut in the
        // window, which hides anything drawn beneath it.
        if (!drawn) Still(file, viewModel, Modifier.fillMaxSize())
        if (!playback.wantsToPlay) {
            Box(
                Modifier.size(68.dp).clip(CircleShape).background(Prism.Ink.copy(alpha = 0.8f))
                    .clickable(role = Role.Button, onClickLabel = "Play") { player.togglePlayback() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Prism.Sun, modifier = Modifier.size(34.dp))
            }
        }
    }
}

@Composable
private fun UpNextRow(file: VaultFile, viewModel: LibraryViewModel, onClick: () -> Unit) {
    val thumb = rememberThumbnail(file, viewModel::thumbnail)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 84.dp, height = 52.dp).clip(RoundedCornerShape(12.dp)).background(Prism.SurfaceHigh)) {
            thumb?.let {
                androidx.compose.foundation.Image(it.asImageBitmap(), null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(file.name, style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight), color = Prism.Paper, maxLines = 1)
            Text(listOfNotNull(file.durationMs?.let(::formatDuration), formatBytes(file.sizeBytes)).joinToString(" · "), style = PrismType.label, color = Prism.Muted)
        }
    }
}

@Composable
fun PlayerButton(label: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Box(Modifier.size(52.dp).clip(CircleShape).background(Prism.Surface).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        IconButton(onClick = onClick) { icon() }
    }
}

@Composable
fun SpeedChips(current: Float, onPick: (Float) -> Unit) {
    Row(Modifier.clip(CircleShape).background(Prism.Surface).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf(0.5f, 1f, 1.5f, 2f).forEach { speed ->
            val on = current == speed
            Text(
                if (speed == 1f) "1×" else "${speed}×",
                style = PrismType.label,
                color = if (on) Prism.Ink else Prism.Paper,
                modifier = Modifier.clip(CircleShape).background(if (on) Prism.Sun else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton) { onPick(speed) }
                    .padding(horizontal = 9.dp, vertical = 9.dp),
            )
        }
    }
}

/** Repeat toggle helper for the audio player. */
fun Player.toggleRepeat() {
    repeatMode = if (repeatMode == Player.REPEAT_MODE_OFF) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
}

/**
 * Play/pause that also works after the end: a finished player ignores play() until it is
 * rewound, which made the Play button look broken once a track or video had ended.
 */
fun Player.togglePlayback() {
    when {
        isPlaying || isAboutToPlay -> pause()
        playbackState == Player.STATE_ENDED -> {
            seekTo(currentMediaItemIndex, 0)
            play()
        }
        else -> play()
    }
}
