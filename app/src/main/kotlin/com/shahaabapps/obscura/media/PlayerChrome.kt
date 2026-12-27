package com.shahaabapps.obscura.media

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.theme.PrismType
import kotlinx.coroutines.delay

/** What the full-screen player's touches and controls do, apart from drawing them. */
object PlayerChrome {
    const val SKIP_MS = 10_000L

    /** How long the controls stay over a playing video. Null keeps them up, for tests. */
    @Volatile internal var hideAfterMs: Long? = 4_000L

    /** What a double-tap does: -1 skips back, 1 skips forward, 0 (the middle) zooms. */
    fun skipSide(x: Float, width: Int): Int = when {
        width <= 0 -> 0
        x < width / 3f -> -1
        x > width * 2 / 3f -> 1
        else -> 0
    }

    /** Where a skip lands: never before the start, nor so far that it runs into the next video. */
    fun skipTo(positionMs: Long, byMs: Long, durationMs: Long): Long {
        val last = if (durationMs > 0) (durationMs - 500).coerceAtLeast(0) else Long.MAX_VALUE
        return (positionMs + byMs).coerceIn(0, maxOf(last, positionMs.coerceAtLeast(0)))
    }
}

/** The app's volume, dragged up and down beside the picture; the speaker under it mutes. */
@Composable
fun VolumeBar(height: Dp, modifier: Modifier = Modifier, onTouched: () -> Unit = {}) {
    val settings = rememberPlaybackSettings()
    val level by settings.volume.collectAsState()
    val touched by rememberUpdatedState(onTouched)
    val percent = VolumeCurve.percent(level)
    Box(
        modifier.width(44.dp).height(height).clip(CircleShape).background(Prism.Ink.copy(alpha = 0.75f)),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            Modifier.fillMaxSize()
                .semantics {
                    contentDescription = "App volume"
                    stateDescription = "$percent percent"
                    progressBarRangeInfo = ProgressBarRangeInfo(level, 0f..1f, 19)
                    setProgress { settings.setVolume(it); true }
                }
                .pointerInput(settings) {
                    detectTapGestures { settings.setVolume(1f - it.y / size.height); touched() }
                }
                .pointerInput(settings) {
                    detectVerticalDragGestures { change, _ ->
                        change.consume()
                        settings.setVolume(1f - change.position.y / size.height)
                        touched()
                    }
                },
            contentAlignment = Alignment.BottomCenter,
        ) { Box(Modifier.fillMaxWidth().fillMaxHeight(level).background(Prism.Sun)) }
        Box(
            Modifier.padding(2.dp).size(40.dp).clip(CircleShape).background(Prism.Ink)
                .clickable(role = Role.Button) { settings.toggleMute(); touched() }
                .semantics { contentDescription = if (percent == 0) "Unmute" else "Mute" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (percent == 0) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                contentDescription = null,
                tint = if (percent == 0) Prism.Orange else Prism.Paper,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** Says which way a double-tap skipped, on the side that was tapped, and then goes. */
@Composable
fun SkipFlash(side: Int, times: Int, modifier: Modifier = Modifier, onGone: () -> Unit) {
    val gone by rememberUpdatedState(onGone)
    LaunchedEffect(times) {
        delay(700)
        gone()
    }
    Box(modifier.fillMaxSize().padding(horizontal = 28.dp), contentAlignment = if (side < 0) Alignment.CenterStart else Alignment.CenterEnd) {
        Text(
            if (side < 0) "−10 s" else "+10 s",
            style = PrismType.heading,
            color = Prism.Paper,
            modifier = Modifier.clip(CircleShape).background(Prism.Ink.copy(alpha = 0.75f)).padding(horizontal = 18.dp, vertical = 12.dp),
        )
    }
}

/** Shown when a video starts where the user left it. */
@Composable
fun ResumedNote(onStartOver: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(CircleShape).background(Prism.Ink.copy(alpha = 0.85f)).padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Picked up where you stopped", style = PrismType.body, color = Prism.Paper)
        Text(
            "Start over",
            style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
            color = Prism.Ink,
            modifier = Modifier.padding(start = 12.dp).clip(CircleShape).background(Prism.Sun)
                .clickable(role = Role.Button, onClick = onStartOver).padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}
