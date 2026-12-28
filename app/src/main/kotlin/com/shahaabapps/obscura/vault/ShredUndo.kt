package com.shahaabapps.obscura.vault

import androidx.room.withTransaction
import com.shahaabapps.obscura.export.ShareGrants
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shredding with a few seconds to change your mind.
 *
 * The files leave the lists at once, so no screen or export has them, but their keys and contents
 * are only destroyed [WINDOW_MS] later. A backup copies the index and contents as they are on
 * disk, so it has them destroyed first ([settled]). Locking ends the wait early: while files are
 * waiting the vault is held open behind the lock screen just long enough to destroy them. A lock
 * that can't wait (panic lock) or the app being killed leaves them set aside in the encrypted
 * index, and the next unlock destroys them before anything else can bring them back.
 */
@Singleton
class ShredUndo @Inject constructor(
    private val session: VaultSession,
    private val autoLock: AutoLock,
    private val shares: ShareGrants,
) {
    /** What can still be undone. [id] tells one shred from the next. */
    data class Pending(val id: Long, val count: Int)

    private class Batch(val id: Long, val vault: OpenVault) {
        var timer: Job? = null

        /** What this shred asked for: undoing it brings back these and nothing else. */
        val ids = mutableListOf<String>()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One shred, undo or clean-up at a time. */
    private val turn = Mutex()
    private var batch: Batch? = null
    private var lastId = 0L

    /** Shreds asked for and not yet destroyed or undone, [pending] or not: each holds the vault. */
    private val outstanding = AtomicInteger()

    /** Shreds still taking files out of the lists. Each is seen through before the lock button locks. */
    private val taking = MutableStateFlow(0)

    /** The vault the lock button is waiting to close. */
    @Volatile private var locking: OpenVault? = null

    /** The vault already cleared of anything set aside before it was opened. */
    private var cleared: OpenVault? = null

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending.asStateFlow()

    /** The last shred taken back, by [Pending.id]. */
    private val _undone = MutableStateFlow<Long?>(null)
    val undone: StateFlow<Long?> = _undone.asStateFlow()

    /** How long there is to undo. Only tests change it. */
    @Volatile internal var windowMs = WINDOW_MS

    /** How long the lock button waits for contents to be destroyed. Only tests change it. */
    @Volatile internal var lockWaitMs = LOCK_WAIT_MS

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
     * asked when the vault was locked first, or when some were already gone. Asking again for files
     * that have all gone takes nothing, and leaves an earlier shred its time to be undone.
     */
    suspend fun shred(files: List<VaultFile>, onProgress: (done: Int) -> Unit = {}): Int {
        val vault = session.openVault ?: return 0
        if (files.isEmpty()) return 0
        // In place before anything runs, and given back by [finish] or [undo].
        outstanding.incrementAndGet()
        taking.update { it + 1 }
        val counted = AtomicBoolean(true)
        val doneTaking = { if (counted.getAndSet(false)) taking.update { it - 1 } }
        autoLock.hold()
        // In the app's own scope: the screen that asked may be closed by the shred itself.
        return scope.async {
            try {
                take(vault, files, onProgress, doneTaking)
            } finally {
                doneTaking()
            }
        }.await()
    }

    /** [shred], once in the app's own scope. Calls [doneTaking] when only destroying is left. */
    private suspend fun take(vault: OpenVault, files: List<VaultFile>, onProgress: (done: Int) -> Unit, doneTaking: () -> Unit): Int =
        turn.withLock {
            val anyLeft = try {
                files.chunked(BULK_CHUNK).any { some -> vault.database.files().getAll(some.map { it.id }).isNotEmpty() }
            } catch (_: Exception) {
                // Locked already, or a real failure: the steps below tell which.
                true
            }
            if (!anyLeft) {
                // Anything a failed clean-up left behind gets another try.
                doneTaking()
                if (batch == null) clearLeftovers(vault)
                letGo()
                return@withLock 0
            }
            batch?.let { finish(it) }
            clearLeftovers(vault)
            val mine = Batch(++lastId, vault)
            batch = mine
            var taken = 0
            try {
                for (chunk in files.chunked(Shredder.BATCH)) {
                    val ids = chunk.map { it.id }
                    val moved = vault.whileOpen { vault.database.shredding().setAside(ids) } ?: break
                    mine.ids += ids
                    taken += moved
                    runCatching { onProgress(taken) }
                }
            } catch (e: Exception) {
                // The vault closed under it (panic lock, a wipe), or a real failure. What was
                // taken is destroyed either way: that is what the user asked for.
                doneTaking()
                finish(mine)
                if (session.openVault === vault) throw e
                return@withLock taken
            }
            doneTaking()
            if (taken == 0 || session.covered.value || session.openVault !== vault) {
                finish(mine)
            } else {
                offer(mine, taken)
            }
            taken
        }

    /** Lets [mine] be undone until the time runs out. Call holding [turn]. */
    private fun offer(mine: Batch, count: Int) {
        _pending.value = Pending(mine.id, count)
        mine.timer = scope.launch {
            delay(windowMs)
            // On its own, so that finishing doesn't cancel the job it runs in.
            scope.launch { turn.withLock { if (batch === mine) finish(mine) } }
        }
    }

    /** Puts everything from the last shred back where it was. */
    fun undo(id: Long) {
        scope.launch {
            turn.withLock {
                val mine = batch?.takeIf { it.id == id } ?: return@withLock
                // Asked for too late: the lock screen is up, and what's under it is being destroyed.
                if (session.covered.value) return@withLock
                val count = _pending.value?.count ?: return@withLock
                mine.timer?.cancel()
                _pending.value = null
                val back = runCatching {
                    mine.vault.whileOpen {
                        val db = mine.vault.database
                        // All of it or none of it.
                        db.withTransaction {
                            mine.ids.chunked(Shredder.BATCH).forEach { ids ->
                                val rows = db.shredding().byIds(ids)
                                if (rows.isNotEmpty()) db.shredding().putBack(rows)
                            }
                        }
                        true
                    }
                }.getOrNull() == true
                when {
                    back -> {
                        batch = null
                        _undone.value = id
                        // An earlier shred the lock button cut short, if the vault was opened again.
                        clearLeftovers(mine.vault)
                        letGo()
                    }
                    // It failed with the vault still open (a full disk, say): offer it again
                    // rather than take the bar away as if the files were back.
                    session.openVault === mine.vault && !session.covered.value -> offer(mine, count)
                    // Locked part way: still set aside, so destroyed now or at the next unlock.
                    else -> finish(mine)
                }
            }
        }
    }

    /**
     * Destroys anything waiting, then runs [block] before another shred can begin. For a backup:
     * it must not carry off files the user has shredded, or the keys to them. Throws if they
     * can't be destroyed.
     */
    suspend fun <T> settled(vault: OpenVault, block: () -> T): T = turn.withLock {
        batch?.let { finish(it) }
        check(destroySetAside(vault)) { "The vault was locked" }
        block()
    }

    /**
     * The lock button. The lock screen goes up and shared files are cut off at once. Files still being taken out of the lists
     * are seen through, so everything asked for is shredded; destroying their contents is then
     * given [LOCK_WAIT_MS] before the vault closes with or without it. What is left is set aside
     * as after a panic lock: out of reach, and destroyed at the next unlock.
     */
    fun lockNow() {
        shares.revokeAll()
        val vault = session.openVault
        // Not [pending], which is empty while files are still being taken or destroyed.
        if (vault == null || outstanding.get() == 0) {
            session.lock()
            return
        }
        session.cover()
        locking = vault
        scope.launch {
            taking.first { it == 0 }
            val ending = scope.launch { turn.withLock { batch?.let { finish(it) } } }
            withTimeoutOrNull(lockWaitMs) { ending.join() }
            // Unless it locked and was opened again meanwhile, or the user unlocked the cover.
            session.lockCovered(vault)
            if (locking === vault) locking = null
        }
    }

    /** Destroys what [mine] set aside and lets go of the vault. Call holding [turn]. */
    private suspend fun finish(mine: Batch) {
        mine.timer?.cancel()
        _pending.value = null
        batch = null
        try {
            if (!destroySetAside(mine.vault)) cleared = null
        } catch (_: Exception) {
            // Locked part way through, or it failed: the next shred or unlock finishes it.
            cleared = null
        } finally {
            letGo()
        }
    }

    private fun letGo() {
        outstanding.decrementAndGet()
        autoLock.release()
    }

    /** Destroys what a panic lock, or the app being killed, left set aside. Once per unlock. */
    private suspend fun clearLeftovers(vault: OpenVault) {
        if (cleared === vault) return
        if (runCatching { destroySetAside(vault) }.getOrDefault(false)) cleared = vault
    }

    /**
     * False when it stopped before everything was destroyed: the vault closed, or the lock button
     * is waiting for files still to be taken, which come first. Their own clean-up does the rest.
     */
    private suspend fun destroySetAside(vault: OpenVault): Boolean {
        while (true) {
            if (locking === vault && session.covered.value && taking.value > 0) return false
            // Index first and the contents after it commits, as one step a lock waits for: never
            // a file without contents, or contents without a file.
            val left = vault.whileOpen {
                val rows = vault.database.shredding().next(Shredder.BATCH).map { it.file }
                vault.database.withTransaction { rows.forEach { vault.files.deleteRecords(it) } }
                rows.forEach { vault.dropContents(it) }
                rows.size
            } ?: return false
            if (left < Shredder.BATCH) return true
        }
    }

    companion object {
        const val WINDOW_MS = 10_000L
        const val LOCK_WAIT_MS = 5_000L
    }
}
