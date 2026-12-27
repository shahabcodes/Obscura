package com.shahaabapps.obscura.media

import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.shahaabapps.obscura.vault.VaultEntryPoint
import com.shahaabapps.obscura.vault.VaultFile
import com.shahaabapps.obscura.vault.VaultState
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * An ExoPlayer that reads sealed files. It pauses whenever the app leaves the screen
 * (media never keeps playing in the background with the vault open) and is released when
 * the screen goes away, including when the vault locks. It plays at the app's own volume, unless
 * [ownVolume] says the screen sets the volume itself (scaled by [rememberAppGain]).
 */
@OptIn(UnstableApi::class)
@Composable
fun rememberVaultPlayer(factory: DataSource.Factory, bufferBytes: Int = BUFFER_BYTES, ownVolume: Boolean = false): ExoPlayer {
    val context = LocalContext.current
    val player = remember(factory) {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(factory))
            .setLoadControl(loadControl(bufferBytes))
            .build()
    }
    if (!ownVolume) {
        val gain by rememberAppGain()
        LaunchedEffect(player, gain) { player.volume = gain }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val session = remember(context) {
        EntryPointAccessors.fromApplication(context.applicationContext, VaultEntryPoint::class.java).session()
    }
    DisposableEffect(lifecycle, player) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.pause() }
        lifecycle.addObserver(observer)
        // The moment the vault locks, let go of everything it opened: decoders, decoded frames,
        // and the open sealed file with its key. Not left to the screen going away, which waits
        // for a frame to be drawn, and a phone with its screen off draws none until it wakes.
        // Covered counts as locked: the lock screen is up while an import or scan keeps the vault
        // open underneath. So does a different vault being open: a lock and an unlock in quick
        // succession can reach here as one change.
        val opened = session.openVault
        val watch = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        watch.launch {
            combine(session.state, session.covered) { state, covered ->
                covered || (state as? VaultState.Unlocked)?.vault !== opened || opened == null
            }.collect { gone -> if (gone) stopForLock(player) }
        }
        onDispose {
            watch.cancel()
            lifecycle.removeObserver(observer)
            player.release()
        }
    }
    return player
}

/**
 * How much decrypted video a player may hold ahead of where it's playing. Left to itself,
 * ExoPlayer holds about 130 MB of a high-bitrate video, and four players at once in split view
 * ran the app out of memory. Reading from the phone itself never stalls the way a network does,
 * so a few seconds ahead is plenty.
 */
const val BUFFER_BYTES = 32 * 1024 * 1024

/**
 * For screens playing several videos at once: each gets this much. Measured with four 40 Mbit/s
 * videos in split view: 4 MB each grew the heap by about 54 MB in all, 12 MB each by 110 MB.
 */
const val SHARED_BUFFER_BYTES = 4 * 1024 * 1024

@OptIn(UnstableApi::class)
private fun loadControl(bytes: Int): androidx.media3.exoplayer.LoadControl =
    androidx.media3.exoplayer.DefaultLoadControl.Builder()
        .setTargetBufferBytes(bytes)
        // The byte budget wins over the time targets: a 4K clip stops reading ahead at it.
        .setPrioritizeTimeOverSizeThresholds(false)
        .setBufferDurationsMs(2_000, 15_000, 500, 1_000)
        .build()

/** Drops what [player] holds from the vault, keeping the player itself for its screen to dispose. */
fun stopForLock(player: Player) {
    player.playWhenReady = false
    player.stop()
    player.clearMediaItems()
    player.clearVideoSurface()
}

fun mediaItem(file: VaultFile): MediaItem =
    MediaItem.Builder().setUri(SealedDataSource.uriFor(file)).setMediaId(file.id).build()

/** Snapshot of the player for the UI, refreshed a few times a second while playing. */
data class PlaybackState(
    val isPlaying: Boolean = false,
    /** Playing, or about to: a seek stops the picture for a moment without the user pausing. */
    val wantsToPlay: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val index: Int = 0,
    /** The id of the item playing, so the screen never has to ask the player while drawing. */
    val mediaId: String? = null,
    val videoSize: VideoSize = VideoSize.UNKNOWN,
    val speed: Float = 1f,
    val repeat: Boolean = false,
    val error: String? = null,
    /** The item played through to its end and is waiting there. */
    val ended: Boolean = false,
)

/** Told to play, and only waiting for the file to be read. */
val Player.isAboutToPlay: Boolean get() = playWhenReady && playbackState == Player.STATE_BUFFERING

@Composable
fun rememberPlaybackState(player: Player): PlaybackState {
    var state by remember(player) { mutableStateOf(PlaybackState()) }
    fun snapshot() = PlaybackState(
        isPlaying = player.isPlaying,
        wantsToPlay = player.isPlaying || player.isAboutToPlay,
        positionMs = player.currentPosition.coerceAtLeast(0),
        durationMs = player.duration.takeIf { it > 0 } ?: 0,
        index = player.currentMediaItemIndex,
        mediaId = player.currentMediaItem?.mediaId,
        videoSize = player.videoSize,
        speed = player.playbackParameters.speed,
        repeat = player.repeatMode != Player.REPEAT_MODE_OFF,
        ended = player.playbackState == Player.STATE_ENDED,
        error = player.playerError?.let { "This file couldn't be played (${it.errorCodeName})." },
    )
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                state = snapshot()
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player, state.isPlaying) {
        while (isActive && state.isPlaying) {
            state = snapshot()
            delay(250)
        }
    }
    return state
}
