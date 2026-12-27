package com.shahaabapps.obscura.media

import com.shahaabapps.obscura.vault.VaultSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** Remembers where the user stopped in longer videos, inside the encrypted index only. */
@Singleton
class PlaybackPositions @Inject constructor(private val session: VaultSession) {
    // The app's own scope and one at a time, so the last save made on leaving the player is
    // neither cancelled with its screen nor overtaken by an earlier one.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val turn = Mutex()

    suspend fun all(): Map<String, Long> = runCatching {
        val vault = session.openVault ?: return emptyMap()
        vault.whileOpen { vault.database.positions().all().associate { it.id to it.positionMs } }
    }.getOrNull().orEmpty()

    /** Keeps [keep] for the video, or forgets it when null. */
    fun save(id: String, keep: Long?) {
        val vault = session.openVault ?: return
        scope.launch {
            turn.withLock {
                runCatching {
                    vault.whileOpen { vault.database.positions().let { if (keep == null) it.forget(id) else it.put(id, keep) } }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
fun rememberPlaybackPositions(): PlaybackPositions {
    val context = androidx.compose.ui.platform.LocalContext.current
    return androidx.compose.runtime.remember(context) {
        dagger.hilt.android.EntryPointAccessors.fromApplication(
            context.applicationContext, com.shahaabapps.obscura.vault.VaultEntryPoint::class.java,
        ).playbackPositions()
    }
}

object ResumeLogic {
    /** Shorter clips always start at the beginning. */
    const val MIN_LENGTH_MS = 60_000L
    private const val HEAD_MS = 5_000L
    private const val TAIL_MS = 10_000L

    /** The place worth remembering, or null at the very start, near the end, or in a short clip. */
    fun keep(positionMs: Long, durationMs: Long): Long? =
        positionMs.takeIf { durationMs >= MIN_LENGTH_MS && it >= HEAD_MS && it <= durationMs - TAIL_MS }
}
