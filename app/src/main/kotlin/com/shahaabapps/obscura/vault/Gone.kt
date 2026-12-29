package com.shahaabapps.obscura.vault

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingCommand
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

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

/**
 * What background work reports, for the vault it was done in: [other] is shown instead while the
 * real vault's work is looked at from the decoy, or the decoy's from the real one.
 */
fun <T> VaultSession.onlyOwn(work: StateFlow<T>, scope: CoroutineScope, other: T, inDecoy: (T) -> Boolean): StateFlow<T> {
    fun shown(value: T, state: VaultState) =
        if (state is VaultState.Unlocked && state.vault.isDecoy != inDecoy(value)) other else value
    return combine(work, state) { value, state -> shown(value, state) }
        .stateIn(scope, SharingStarted.Eagerly, shown(work.value, state.value))
}
