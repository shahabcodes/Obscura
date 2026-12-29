package com.shahaabapps.obscura.vault

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingCommand
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** True while no vault can be seen: locked, or open behind the lock screen. */
fun VaultSession.gone(): Flow<Boolean> =
    combine(state, covered) { state, covered -> covered || state !is VaultState.Unlocked }.distinctUntilChanged()

/**
 * Kept for five seconds after the last screen looks away, like the rest of the app, but dropped
 * from memory the moment [gone] says the vault can't be seen, looked at or not.
 */
fun forgottenOn(gone: Flow<Boolean>): SharingStarted = SharingStarted { subscriptions ->
    combine(SharingStarted.WhileSubscribed(5_000).command(subscriptions), gone) { command, hidden ->
        if (hidden) SharingCommand.STOP_AND_RESET_REPLAY_CACHE else command
    }
}
