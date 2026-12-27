package com.shahaabapps.obscura.media

import android.graphics.Bitmap
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.shahaabapps.obscura.ui.components.RoundIconButton
import com.shahaabapps.obscura.ui.components.SensitiveWindow
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.theme.PrismType
import com.shahaabapps.obscura.vault.FileKind
import com.shahaabapps.obscura.vault.VaultFile

private val LINE = 14.dp
// No pane is more than about three quarters of the screen, so this is plenty and keeps four in memory.
private const val PHOTO_SIDE = 1536

/**
 * Two to four photos and videos on screen at once. The lines between them can be dragged to
 * give any one more room or less, and double-tapping one makes it the main one (again evens
 * them out). Videos play together and loop; sound comes from one at a time.
 */
@Composable
fun SplitScreen(ids: List<String>, onBack: () -> Unit, viewModel: SplitViewModel = hiltViewModel()) {
    BackHandler(onBack = onBack)
    SensitiveWindow()
    LaunchedEffect(ids) { viewModel.load(ids) }
    val loaded by viewModel.files.collectAsStateWithLifecycle()
    val files = loaded ?: return
    if (files.size < SplitLogic.MIN_ITEMS) {
        // Shredded or gone since they were picked: nothing to split.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val factory = remember { viewModel.dataSourceFactory() }
    if (factory == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    var main by rememberSaveable { mutableFloatStateOf(0.5f) }
    var first by rememberSaveable { mutableFloatStateOf(0.5f) }
    var second by rememberSaveable { mutableFloatStateOf(0.5f) }
    var across by rememberSaveable { mutableStateOf(false) }
    var playing by rememberSaveable { mutableStateOf(true) }
    val firstVideo = files.indexOfFirst { it.kind == FileKind.VIDEO }
    // Where each video has got to, so turning the phone, which makes new players, carries on from there.
    var places by rememberSaveable { mutableStateOf(LongArray(files.size)) }
    var heard by rememberSaveable { mutableStateOf(firstVideo) }
    val shares = SplitLogic.Shares(main, first, second, across)
    fun apply(s: SplitLogic.Shares) {
        main = s.main; first = s.first; second = s.second; across = s.across
    }

    // Made once for the screen, not per pane, so turning the layout keeps every video playing.
    val players: List<ExoPlayer?> = files.map { f -> if (f.kind == FileKind.VIDEO) rememberVaultPlayer(factory, SHARED_BUFFER_BYTES, ownVolume = true) else null }
    // Each photo decoded for this screen alone, and let go of as soon as the screen goes: null
    // while decoding, then the picture, or [Unshowable] when it couldn't be decoded.
    val stills: List<Still?> = files.map { f ->
        if (f.kind == FileKind.VIDEO) {
            null
        } else {
            val still = produceState<Still>(Still.Decoding, f.id) {
                value = runCatching { viewModel.display(f, PHOTO_SIDE) }.getOrNull()?.let { Still.Shown(it) } ?: Still.Unshowable
            }.value
            DisposableEffect(still) { onDispose { (still as? Still.Shown)?.bitmap?.recycle() } }
            still
        }
    }
    files.forEachIndexed { i, f ->
        val player = players[i] ?: return@forEachIndexed
        LaunchedEffect(player) {
            player.setMediaItem(mediaItem(f), places.getOrElse(i) { 0L })
            player.repeatMode = Player.REPEAT_MODE_ONE
            player.prepare()
        }
    }
    LaunchedEffect(playing) { players.forEach { it?.playWhenReady = playing } }
    // Leaving the app pauses every player; the button says so on return rather than "Pause all".
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
                places = LongArray(players.size) { players[it]?.currentPosition?.coerceAtLeast(0) ?: 0 }
            }
            // Turning the phone stops the screen too, but the user is still watching.
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP && activity?.isChangingConfigurations != true) playing = false
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val gain by rememberAppGain()
    LaunchedEffect(heard, gain) { players.forEachIndexed { i, p -> p?.volume = if (i == heard) gain else 0f } }

    val pane: @Composable (Int, Modifier) -> Unit = { i, modifier ->
        Pane(
            file = files[i],
            still = stills[i],
            player = players[i],
            heard = heard == i,
            onHear = { heard = i },
            onFocus = { apply(SplitLogic.focus(shares, files.size, i)) },
            viewModel = viewModel,
            modifier = modifier,
        )
    }
    val (inFirst, _) = SplitLogic.halves(files.size)

    Column(Modifier.fillMaxSize().background(Prism.Ink).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIconButton(Icons.Outlined.Close, "Close split view", onBack)
            Spacer(Modifier.width(12.dp))
            Text("Split view", style = PrismType.title, color = Prism.Paper, modifier = Modifier.weight(1f))
            if (firstVideo >= 0) {
                RoundIconButton(
                    if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    if (playing) "Pause all" else "Play all",
                    { playing = !playing },
                )
                Spacer(Modifier.width(8.dp))
            }
            RoundIconButton(
                if (across) Icons.Outlined.ViewColumn else Icons.Outlined.ViewAgenda,
                if (across) "Split side by side" else "Split top and bottom",
                { across = !across },
            )
        }
        Split(
            down = !across,
            share = main,
            onShare = { main = it },
            label = "main",
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 6.dp),
            first = { m ->
                if (inFirst == 1) pane(0, m) else Split(across, first, { first = it }, "first half", m, { pane(0, it) }, { pane(1, it) })
            },
            second = { m ->
                val start = inFirst
                if (files.size - start == 1) pane(start, m) else Split(across, second, { second = it }, "second half", m, { pane(start, it) }, { pane(start + 1, it) })
            },
        )
        Text(
            "Drag the lines to resize · double-tap one to make it big",
            style = PrismType.label,
            color = Prism.Muted,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

/**
 * Two parts with a line between them that can be dragged. [down] means the line runs down the
 * screen (parts left and right); otherwise it runs across (parts top and bottom).
 */
@Composable
private fun Split(
    down: Boolean,
    share: Float,
    onShare: (Float) -> Unit,
    label: String,
    modifier: Modifier,
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val total = with(density) { (if (down) maxWidth else maxHeight).toPx() - LINE.toPx() }.coerceAtLeast(1f)
        val current by rememberUpdatedState(share)
        val drag = rememberDraggableState { delta -> onShare(SplitLogic.drag(current, delta / total)) }
        val line: @Composable (Modifier) -> Unit = { m ->
            Box(
                m.draggable(drag, if (down) Orientation.Horizontal else Orientation.Vertical)
                    .semantics { contentDescription = "Resize line, $label" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.clip(CircleShape).background(Prism.Muted)
                        .then(if (down) Modifier.size(width = 4.dp, height = 36.dp) else Modifier.size(width = 36.dp, height = 4.dp)),
                )
            }
        }
        if (down) {
            Row(Modifier.fillMaxSize()) {
                first(Modifier.weight(share).fillMaxHeight())
                line(Modifier.width(LINE).fillMaxHeight())
                second(Modifier.weight(1f - share).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                first(Modifier.weight(share).fillMaxWidth())
                line(Modifier.height(LINE).fillMaxWidth())
                second(Modifier.weight(1f - share).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Pane(
    file: VaultFile,
    still: Still?,
    player: ExoPlayer?,
    heard: Boolean,
    onHear: () -> Unit,
    onFocus: () -> Unit,
    viewModel: SplitViewModel,
    modifier: Modifier,
) {
    // The gesture below outlives recompositions; it must call today's focus, which knows where
    // the lines are now, not the one from when the pane first appeared.
    val focus by rememberUpdatedState(onFocus)
    var scale by remember(file.id) { mutableFloatStateOf(1f) }
    var offset by remember(file.id) { mutableStateOf(Offset.Zero) }
    val zoom = rememberTransformableState { z, pan, _ ->
        scale = (scale * z).coerceIn(1f, 6f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    Box(
        modifier.clip(RoundedCornerShape(14.dp)).background(Prism.Surface)
            .pointerInput(file.id) {
                detectTapGestures(onDoubleTap = {
                    scale = 1f
                    offset = Offset.Zero
                    focus()
                })
            }
            .transformable(zoom)
            .semantics { contentDescription = if (file.kind == FileKind.VIDEO) "Video, double-tap to make it big" else "Photo, double-tap to make it big" },
        contentAlignment = Alignment.Center,
    ) {
        val zoomed = Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationX = offset.x
            translationY = offset.y
        }
        if (player == null) {
            when (still) {
                is Still.Shown -> Image(still.bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = zoomed)
                Still.Unshowable -> Text("Can't show this one here", style = PrismType.label, color = Prism.Muted)
                else -> Text("Loading…", style = PrismType.label, color = Prism.Muted)
            }
        } else {
            VideoPane(file, player, viewModel, zoomed)
            Icon(
                if (heard) Icons.Outlined.VolumeUp else Icons.Outlined.VolumeOff,
                contentDescription = if (heard) "Sound from this video" else "Hear this video",
                tint = if (heard) Prism.Sun else Prism.Paper,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(34.dp).clip(CircleShape)
                    .background(Prism.Ink.copy(alpha = 0.7f)).clickable(role = Role.Button, onClick = onHear).padding(6.dp),
            )
        }
    }
}

/** A photo's state in its pane. */
private sealed interface Still {
    data object Decoding : Still
    data object Unshowable : Still
    class Shown(val bitmap: Bitmap) : Still
}

@Composable
private fun VideoPane(file: VaultFile, player: ExoPlayer, viewModel: SplitViewModel, modifier: Modifier) {
    val playback = rememberPlaybackState(player)
    var drawn by remember(player) { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { drawn = true }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val stored = file.width?.let { w -> file.height?.takeIf { it > 0 }?.let { h -> w.toFloat() / h } }
    Box(modifier, contentAlignment = Alignment.Center) {
        FitVideo(playback.videoSize.aspectOrNull() ?: stored, Modifier.fillMaxSize()) { fitted ->
            AndroidView(
                factory = { context ->
                    SurfaceView(context).apply {
                        setSecure(true) // keep decrypted frames out of screenshots and recordings
                        player.setVideoSurfaceView(this)
                    }
                },
                onRelease = { player.clearVideoSurfaceView(it) },
                modifier = fitted,
            )
        }
        // Over the picture until its first frame, and in its place if the phone can't play it
        // alongside the others (it runs out of video decoders): its still, and why.
        if (!drawn || playback.error != null) {
            val thumb by produceState<Bitmap?>(null, file.id) { value = runCatching { viewModel.thumbnail(file) }.getOrNull() }
            thumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
            if (playback.error != null) {
                Text(
                    "Can't play this one alongside the others",
                    style = PrismType.label,
                    color = Prism.Paper,
                    modifier = Modifier.clip(CircleShape).background(Prism.Ink.copy(alpha = 0.8f)).padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}
