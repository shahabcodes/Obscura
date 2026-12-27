package com.shahaabapps.obscura.vault

import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shredding with a few seconds to change your mind.
 *
 * The files leave the index at once, so no screen, export or backup lists them, but their keys
 * and contents are only destroyed [WINDOW_MS] later. Locking ends the wait early: while files are
 * waiting the vault is held open behind the lock screen just long enough to destroy them. A lock
 * that can't wait (panic lock) or the app being killed leaves them set aside in the encrypted
 * index, and the next unlock destroys them before anything else can bring them back.
 */
@Singleton
class ShredUndo @Inject constructor(
    private val session: VaultSession,
    private val autoLock: AutoLock,
) {
    /** What can still be undone. [id] tells one shred from the next. */
    data class Pending(val id: Long, val count: Int)

    private class Batch(val id: Long, val vault: OpenVault) {
        var timer: Job? = null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One shred, undo or clean-up at a time. */
    private val turn = Mutex()
    private var batch: Batch? = null
    private var lastId = 0L

    /** The vault already cleared of anything set aside before it was opened. */
    private var cleared: OpenVault? = null

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending.asStateFlow()

    /** How long there is to undo. Only tests change it. */
    @Volatile internal var windowMs = WINDOW_MS

    fun start() {
        scope.launch {
            combine(session.state, session.covered) { state, covered -> (state as? VaultState.Unlocked)?.vault to covered }
                .collect { (vault, covered) ->
                    turn.withLock {
                        batch?.let { if (covered || it.vault !== vault) finish(it) }
                        if (vault != null) clearLeftovers(vault) else cleared = null
                    }
                }
        }
    }

    /**
     * Takes [files] out of the vault, to be destroyed when the time to undo runs out. Whatever
     * was waiting from an earlier shred is destroyed now. Returns how many were taken; fewer than
     * asked when the vault was locked first.
     */
    suspend fun shred(files: List<VaultFile>, onProgress: (done: Int) -> Unit = {}): Int {
        val vault = session.openVault ?: return 0
        if (files.isEmpty()) return 0
        // In place before anything runs, and given back by [finish] or [undo].
        autoLock.hold()
        // In the app's own scope: the screen that asked may be closed by the shred itself.
        return scope.async {
            turn.withLock {
                batch?.let { finish(it) }
                clearLeftovers(vault)
                val mine = Batch(++lastId, vault)
                batch = mine
                var taken = 0
                try {
                    for (chunk in files.chunked(Shredder.BATCH)) {
                        val moved = vault.whileOpen { vault.database.shredding().setAside(chunk.map { it.id }) } ?: break
                        taken += moved
                        runCatching { onProgress(taken) }
                    }
                } catch (e: Exception) {
                    // The vault closed under it (panic lock, a wipe), or a real failure. What was
                    // taken is destroyed either way: that is what the user asked for.
                    finish(mine)
                    if (session.openVault === vault) throw e
                    return@withLock taken
                }
                if (taken == 0 || session.covered.value || session.openVault !== vault) {
                    finish(mine)
                } else {
                    _pending.value = Pending(mine.id, taken)
                    mine.timer = scope.launch {
                        delay(windowMs)
                        // On its own, so that finishing doesn't cancel the job it runs in.
                        scope.launch { turn.withLock { if (batch === mine) finish(mine) } }
                    }
                }
                taken
            }
        }.await()
    }

    /** Puts everything from the last shred back where it was. */
    fun undo(id: Long) {
        scope.launch {
            turn.withLock {
                val mine = batch?.takeIf { it.id == id } ?: return@withLock
                // Asked for too late: the lock screen is up, and what's under it is being destroyed.
                if (session.covered.value) return@withLock
                mine.timer?.cancel()
                _pending.value = null
                try {
                    mine.vault.whileOpen {
                        val db = mine.vault.database
                        // All of it or none of it.
                        db.withTransaction {
                            while (true) {
                                val rows = db.shredding().next(Shredder.BATCH)
                                if (rows.isEmpty()) break
                                db.shredding().putBack(rows)
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Locked part way: still set aside, and the next unlock destroys them.
                } finally {
                    batch = null
                    autoLock.release()
                }
            }
        }
    }

    /**
     * The lock buttons. Files still waiting are destroyed first, behind the lock screen, so
     * nothing the user shredded outlives the lock.
     */
    fun lockNow() {
        if (_pending.value == null) {
            session.lock()
            return
        }
        val vault = session.openVault
        session.cover()
        scope.launch {
            turn.withLock { batch?.let { finish(it) } }
            // Unless it locked and was opened again meanwhile, or the user unlocked the cover.
            if (session.openVault === vault && session.covered.value) session.lock()
        }
    }

    /** Destroys what [mine] set aside and lets go of the vault. Call holding [turn]. */
    private suspend fun finish(mine: Batch) {
        mine.timer?.cancel()
        _pending.value = null
        batch = null
        try {
            destroySetAside(mine.vault)
        } catch (_: Exception) {
            // Locked part way through: the next unlock finishes it.
        } finally {
            autoLock.release()
        }
    }

    /** Destroys what a panic lock, or the app being killed, left set aside. Once per unlock. */
    private suspend fun clearLeftovers(vault: OpenVault) {
        if (cleared === vault) return
        cleared = vault
        runCatching { destroySetAside(vault) }
    }

    private suspend fun destroySetAside(vault: OpenVault) {
        while (true) {
            // Index first and the contents after it commits, as one step a lock waits for: never
            // a file without contents, or contents without a file.
            val left = vault.whileOpen {
                val rows = vault.database.shredding().next(Shredder.BATCH).map { it.file }
                vault.database.withTransaction { rows.forEach { vault.files.deleteRecords(it) } }
                rows.forEach { vault.dropContents(it) }
                rows.size
            } ?: return
            if (left < Shredder.BATCH) return
        }
    }

    companion object {
        const val WINDOW_MS = 10_000L
    }
}
