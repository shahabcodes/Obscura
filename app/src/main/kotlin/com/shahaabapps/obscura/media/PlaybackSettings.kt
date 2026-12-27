package com.shahaabapps.obscura.media

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.shahaabapps.obscura.vault.VaultEntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The app's own volume, on top of the phone's. Android lets an app play quieter than the phone's
 * media volume but never louder, so this only turns the vault down: at 0 it's silent however loud
 * the phone is, and music or calls elsewhere keep their volume.
 */
@Singleton
class PlaybackSettings @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("obscura.playback", Context.MODE_PRIVATE)

    private val _volume = MutableStateFlow(VolumeCurve.level(runCatching { prefs.getFloat("volume", 1f) }.getOrDefault(1f)))

    /** Where the slider sits, from 0 to 1. */
    val volume: StateFlow<Float> = _volume.asStateFlow()

    fun setVolume(level: Float) {
        val next = VolumeCurve.level(level)
        _volume.value = next
        prefs.edit().putFloat("volume", next).apply()
    }

    /** Silences the app, or brings back the volume it had before it was silenced. */
    fun toggleMute() {
        val now = _volume.value
        if (now > 0f) {
            prefs.edit().putFloat("beforeMute", now).apply()
            setVolume(0f)
        } else {
            setVolume(VolumeCurve.level(prefs.getFloat("beforeMute", 1f)).takeIf { it > 0f } ?: 1f)
        }
    }
}

object VolumeCurve {
    /** A slider position, kept between 0 and 1; anything unreadable counts as full. */
    fun level(raw: Float): Float = if (raw.isNaN()) 1f else raw.coerceIn(0f, 1f)

    /**
     * What a player is set to for a slider position. Loudness follows the square of a player's
     * volume far more closely than the volume itself, so halfway on the slider sounds about half
     * as loud instead of barely quieter.
     */
    fun gain(level: Float): Float = level(level).let { it * it }

    fun percent(level: Float): Int = Math.round(level(level) * 100)
}

@Composable
fun rememberPlaybackSettings(): PlaybackSettings {
    val context = LocalContext.current
    return remember(context) {
        EntryPointAccessors.fromApplication(context.applicationContext, VaultEntryPoint::class.java).playbackSettings()
    }
}

/** The gain every player should apply, following the setting as it changes. */
@Composable
fun rememberAppGain(): State<Float> {
    val settings = rememberPlaybackSettings()
    val level = settings.volume.collectAsState()
    return remember(level) { androidx.compose.runtime.derivedStateOf { VolumeCurve.gain(level.value) } }
}
