package com.shahaabapps.obscura.vault

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shreds files from the open vault, safely against the vault locking part way through.
 *
 * The vault is held open while it works, so the screen going off or auto-lock only puts the lock
 * screen up until the shredding is done, and the index is never pulled out from under a delete.
 * A lock that can't wait (panic lock, a wipe) still closes the vault at once: shredding then stops
 * where it got to instead of crashing, and what's left is simply still in the vault.
 */
@Singleton
class Shredder @Inject constructor(
    private val session: VaultSession,
    private val autoLock: AutoLock,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Shreds [files] in batches of [BATCH] (one transaction each, so thousands stay quick),
     * reporting how many are done after each batch. Returns how many were shredded; fewer than
     * asked when the vault was locked first.
     */
    suspend fun shred(files: List<VaultFile>, onProgress: (done: Int) -> Unit = {}): Int {
        val vault = session.openVault ?: return 0
        if (files.isEmpty()) return 0
        // Runs in the app's own scope: the screen that asked can be closed (the lock screen
        // coming up pops every screen) without cutting the shred short. The caller just waits.
        // Taken here, on the caller's (main) thread, so it is in place before anything runs.
        autoLock.hold()
        return scope.async {
            var done = 0
            try {
                for (batch in files.chunked(BATCH)) {
                    if (session.openVault !== vault) break
                    // Index first, in one transaction; the sealed contents only once that has
                    // committed. The two together are never interrupted: not by the screen
                    // closing (NonCancellable) and not by a lock, which waits for the batch to
                    // finish (a few milliseconds) before closing the index. A batch is either
                    // untouched or fully gone, never a file without contents or contents
                    // without a file.
                    val finished = withContext(NonCancellable) {
                        vault.whileOpen {
                            vault.database.withTransaction { batch.forEach { vault.files.deleteRecords(it) } }
                            batch.forEach { vault.dropContents(it) }
                        }
                    }
                    if (finished == null) break // locked before this batch began
                    done += batch.size
                    runCatching { onProgress(done) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The vault closed mid-batch (panic lock, wipe): stop with what's done rather
                // than bring the app down. Anything else is a real failure.
                if (session.openVault === vault) throw e
            } finally {
                autoLock.release()
            }
            done
        }.await()
    }

    companion object {
        const val BATCH = 50
    }
}
