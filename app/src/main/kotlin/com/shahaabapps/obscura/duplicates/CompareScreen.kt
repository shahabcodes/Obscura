package com.shahaabapps.obscura.duplicates

import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.shahaabapps.obscura.media.FitVideo
import com.shahaabapps.obscura.media.aspectOrNull
import com.shahaabapps.obscura.media.mediaItem
import com.shahaabapps.obscura.media.rememberPlaybackState
import com.shahaabapps.obscura.media.rememberVaultPlayer
import com.shahaabapps.obscura.ui.components.RoundIconButton
import com.shahaabapps.obscura.ui.components.SensitiveWindow
import com.shahaabapps.obscura.ui.gallery.formatDuration
import com.shahaabapps.obscura.ui.screens.formatBytes
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.theme.PrismType
import com.shahaabapps.obscura.vault.VaultFile
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Two copies of a video playing together, one above the other or side by side, so the user can
 * see which is the better one before shredding. One set of controls drives both; the second
 * copy is kept in step with the first. Sound comes from one copy at a time.
 */
@Composable
fun CompareScreen(
    group: DuplicateGroup,
    marked: Set<String>,
    canMark: Boolean,
    viewModel: DuplicatesViewModel,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    SensitiveWindow()
    val videos = remember(group) { CompareLogic.videos(group) }
    if (videos.size < 2) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val factory = remember(group) { viewModel.dataSourceFactory(videos) }
    if (factory == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val landscape = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    // Null until the user picks: then it follows the phone, stacked when upright, side by side turned.
    var sideBySideChoice by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val sideBySide = sideBySideChoice ?: landscape
    var first by rememberSaveable { mutableStateOf(0) }
    var second by rememberSaveable { mutableStateOf(1) }
    var heard by rememberSaveable { mutableStateOf(0) }
    var atMs by rememberSaveable { mutableStateOf(0L) }
    var wasPlaying by rememberSaveable { mutableStateOf(true) }
    first = first.coerceIn(videos.indices)
    second = second.coerceIn(videos.indices)

    val lead = rememberVaultPlayer(factory, com.shahaabapps.obscura.media.SHARED_BUFFER_BYTES * 2, ownVolume = true)
    val follow = rememberVaultPlayer(factory, com.shahaabapps.obscura.media.SHARED_BUFFER_BYTES * 2, ownVolume = true)
    val gain by com.shahaabapps.obscura.media.rememberAppGain()
    val leadState = rememberPlaybackState(lead)
    val followState = rememberPlaybackState(follow)

    fun load(player: ExoPlayer, file: VaultFile, at: Long, play: Boolean) {
        player.setMediaItem(mediaItem(file), at)
        player.repeatMode = Player.REPEAT_MODE_OFF
        player.prepare()
        player.playWhenReady = play
    }
    LaunchedEffect(lead, videos[first].id) { load(lead, videos[first], atMs, wasPlaying) }
    LaunchedEffect(follow, videos[second].id) { load(follow, videos[second], lead.currentPosition.coerceAtLeast(atMs), lead.playWhenReady) }
    LaunchedEffect(heard, gain) {
        lead.volume = if (heard == 0) gain else 0f
        follow.volume = if (heard == 1) gain else 0f
    }
    // Keeps the second copy on the first: the same play or pause, and the same moment.
    LaunchedEffect(lead, follow) {
        while (isActive) {
            if (follow.playWhenReady != lead.playWhenReady && lead.playbackState != Player.STATE_ENDED) {
                follow.playWhenReady = lead.playWhenReady
            }
            if (lead.isPlaying && follow.playbackState == Player.STATE_READY &&
                CompareLogic.drifted(lead.currentPosition, follow.currentPosition, follow.duration.coerceAtLeast(0))
            ) {
                follow.seekTo(lead.currentPosition)
            }
            if (lead.playbackState == Player.STATE_ENDED) follow.pause()
            atMs = lead.currentPosition.coerceAtLeast(0)
            wasPlaying = lead.playWhenReady
            delay(200)
        }
    }

    fun seekBoth(ms: Long) {
        lead.seekTo(ms)
        follow.seekTo(ms)
    }
    fun togglePlay() {
        when {
            lead.isPlaying -> { lead.pause(); follow.pause() }
            lead.playbackState == Player.STATE_ENDED -> { seekBoth(0); lead.play(); follow.play() }
            else -> { lead.play(); follow.play() }
        }
    }

    Column(Modifier.fillMaxSize().background(Prism.Ink).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIconButton(Icons.Outlined.Close, "Close compare", onClose)
            Spacer(Modifier.width(12.dp))
            Text("Compare", style = PrismType.title, color = Prism.Paper, modifier = Modifier.weight(1f))
            RoundIconButton(
                if (sideBySide) Icons.Outlined.ViewAgenda else Icons.Outlined.ViewColumn,
                if (sideBySide) "Show one above the other" else "Show side by side",
                { sideBySideChoice = !sideBySide },
            )
        }
        val pane: @Composable (Modifier, Int, Int, ExoPlayer, Int) -> Unit = { modifier, side, index, player, otherIndex ->
            Pane(
                file = videos[index],
                isBest = videos[index].id == group.best.id,
                isMarked = videos[index].id in marked,
                canMark = canMark,
                heard = heard == side,
                player = player,
                failed = (if (side == 0) leadState else followState).error != null,
                aspect = (if (side == 0) leadState else followState).videoSize.aspectOrNull()
                    ?: videos[index].let { f -> f.width?.let { w -> f.height?.takeIf { it > 0 }?.let { h -> w.toFloat() / h } } },
                onHear = { heard = side },
                onMark = { viewModel.toggle(videos[index]) },
                onNext = if (videos.size > 2) {
                    { val n = CompareLogic.nextCopy(videos.size, index, otherIndex); if (side == 0) first = n else second = n }
                } else {
                    null
                },
                modifier = modifier,
            )
        }
        if (sideBySide) {
            Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pane(Modifier.weight(1f).fillMaxSize(), 0, first, lead, second)
                pane(Modifier.weight(1f).fillMaxSize(), 1, second, follow, first)
            }
        } else {
            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                pane(Modifier.weight(1f).fillMaxSize(), 0, first, lead, second)
                pane(Modifier.weight(1f).fillMaxSize(), 1, second, follow, first)
            }
        }
        Controls(
            playing = leadState.isPlaying,
            positionMs = leadState.positionMs,
            durationMs = leadState.durationMs.takeIf { it > 0 } ?: videos[first].durationMs ?: 0,
            onToggle = ::togglePlay,
            onSeek = ::seekBoth,
        )
    }
}

@Composable
private fun Pane(
    file: VaultFile,
    isBest: Boolean,
    isMarked: Boolean,
    canMark: Boolean,
    heard: Boolean,
    player: ExoPlayer,
    failed: Boolean,
    aspect: Float?,
    onHear: () -> Unit,
    onMark: () -> Unit,
    onNext: (() -> Unit)?,
    modifier: Modifier,
) {
    var drawn by remember(player, file.id) { mutableStateOf(false) }
    DisposableEffect(player, file.id) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { drawn = true }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Prism.Surface)) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (isBest) Chip("BEST", Prism.Mint)
            Text(
                listOfNotNull(CompareLogic.dimensions(file), file.durationMs?.let(::formatDuration), formatBytes(file.sizeBytes)).joinToString(" · "),
                style = PrismType.label,
                color = Prism.Paper,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            Icon(
                if (heard) Icons.Outlined.VolumeUp else Icons.Outlined.VolumeOff,
                contentDescription = if (heard) "Sound from this copy" else "Hear this copy",
                tint = if (heard) Prism.Sun else Prism.Muted,
                modifier = Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onHear).padding(5.dp),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(Prism.Ink), contentAlignment = Alignment.Center) {
            FitVideo(aspect, Modifier.fillMaxSize()) { fitted ->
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
            if (failed) {
                Text("This copy couldn't be played.", style = PrismType.label, color = Prism.Orange)
            } else if (!drawn) {
                Text("Loading…", style = PrismType.label, color = Prism.Muted)
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (canMark) {
                PaneButton(
                    if (isMarked) "Marked to shred" else "Kept",
                    if (isMarked) Prism.Orange else Prism.Mint,
                    Modifier.semantics { contentDescription = if (isMarked) "Marked to shred, tap to keep" else "Kept, tap to mark to shred" },
                    onMark,
                )
            }
            Spacer(Modifier.weight(1f))
            if (onNext != null) PaneButton("Other copy", Prism.Paper, Modifier, onNext)
        }
    }
}

@Composable
private fun RowScope.Chip(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(text, style = PrismType.label, color = Prism.Ink, modifier = Modifier.clip(CircleShape).background(color).padding(horizontal = 6.dp, vertical = 2.dp))
}

@Composable
private fun PaneButton(text: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier, onClick: () -> Unit) {
    Text(
        text,
        style = PrismType.button,
        color = color,
        modifier = modifier.clip(CircleShape).background(Prism.SurfaceHigh).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun Controls(playing: Boolean, positionMs: Long, durationMs: Long, onToggle: () -> Unit, onSeek: (Long) -> Unit) {
    var scrubbing by remember { mutableStateOf<Float?>(null) }
    val duration = durationMs.coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(Prism.Sun).clickable(role = Role.Button, onClick = onToggle)
                .semantics { contentDescription = if (playing) "Pause both" else "Play both" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = null, tint = Prism.Ink)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Slider(
                value = (scrubbing ?: (positionMs.toFloat() / duration)).coerceIn(0f, 1f),
                onValueChange = { scrubbing = it },
                onValueChangeFinished = {
                    scrubbing?.let { onSeek((it * duration).toLong()) }
                    scrubbing = null
                },
                colors = SliderDefaults.colors(thumbColor = Prism.Paper, activeTrackColor = Prism.Sun, inactiveTrackColor = Prism.SurfaceHigh),
                modifier = Modifier.semantics { contentDescription = "Seek both" },
            )
            Row {
                Text(formatDuration(scrubbing?.let { (it * duration).toLong() } ?: positionMs), style = PrismType.label, color = Prism.Muted)
                Spacer(Modifier.weight(1f))
                Text(formatDuration(durationMs), style = PrismType.label, color = Prism.Muted)
            }
        }
    }
}
