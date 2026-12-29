package com.shahaabapps.obscura.vault

import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import com.shahaabapps.obscura.crypto.DeviceBinding
import com.shahaabapps.obscura.crypto.DeviceKeyLostException
import com.shahaabapps.obscura.crypto.KdfParams
import com.shahaabapps.obscura.crypto.KeystoreBinding
import com.shahaabapps.obscura.crypto.KeystoreGate
import com.shahaabapps.obscura.crypto.QuickUnlock
import com.shahaabapps.obscura.crypto.RecoveryKey
import com.shahaabapps.obscura.crypto.Vault
import com.shahaabapps.obscura.crypto.VaultKeys
import com.shahaabapps.obscura.crypto.WrongSecretException
import com.shahaabapps.obscura.crypto.wipe
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** The unlocked vault: keys, encrypted index and file store. Closed together on lock. */
class OpenVault internal constructor(
    val keys: VaultKeys,
    val database: IndexDatabase,
    val files: FileStore,
    val thumbnails: ThumbnailStore,
    /** SQLCipher keeps using this array to open extra connections, so it lives until close. */
    private val databaseKey: ByteArray,
    internal val store: VaultStore,
    /** True when the decoy vault is open. The UI never shows this; it only hides decoy settings. */
    val isDecoy: Boolean,
) {
    /** Removes a file for good: its index row (with its key), its blob and its thumbnail. */
    suspend fun shred(file: VaultFile) {
        files.delete(file)
        thumbnails.delete(file.id)
    }

    /** The sealed contents and thumbnail of a file already removed from the index. */
    internal fun dropContents(file: VaultFile) {
        files.deleteBlob(file.id)
        thumbnails.delete(file.id)
    }

    private val gate = Object()
    private var closed = false
    private var busy = 0

    /**
     * Runs [block] with the guarantee that the vault won't close part way through it; returns
     * null without running it if the vault is already closed. For short steps that must finish
     * whole, like one batch of a shred: closing waits for them (briefly) instead of pulling the
     * index out from under a commit.
     *
     * Always off the main thread, whoever asks: a lock on the main thread waits there, so a step
     * that needed that thread to finish would keep it waiting, with the vault still on screen.
     */
    internal suspend fun <T> whileOpen(block: suspend () -> T): T? = withContext(Dispatchers.IO) {
        synchronized(gate) {
            if (closed) return@withContext null
            busy++
        }
        try {
            block()
        } finally {
            synchronized(gate) {
                busy--
                gate.notifyAll()
            }
        }
    }

    internal fun close() {
        synchronized(gate) {
            closed = true
            // Let a step already under way finish; never wait long, so a panic lock stays instant.
            val until = System.currentTimeMillis() + CLOSE_WAIT_MS
            while (busy > 0) {
                val left = until - System.currentTimeMillis()
                if (left <= 0) break
                gate.wait(left)
            }
        }
        thumbnails.clear()
        // Key first: a read racing the lock (a share link) can make Room reopen the index on
        // demand, and with the key already gone that reopen fails instead of quietly succeeding.
        databaseKey.wipe()
        database.close()
        keys.close()
    }

    private companion object {
        const val CLOSE_WAIT_MS = 2_000L
    }
}

sealed interface VaultState {
    data object NoVault : VaultState
    data object Locked : VaultState
    class Unlocked(val vault: OpenVault) : VaultState
}

sealed interface UnlockResult {
    data object Success : UnlockResult
    /**
     * Wrong secret; [freeAttemptsLeft] more tries before delays start, and, when wipe-after-10 is
     * on, [attemptsBeforeWipe] more before everything is destroyed.
     */
    data class Wrong(val freeAttemptsLeft: Int, val attemptsBeforeWipe: Int? = null) : UnlockResult
    data class LockedOut(val remainingMs: Long, val attemptsBeforeWipe: Int? = null) : UnlockResult
    data class Failed(val message: String) : UnlockResult
    /** Too many wrong attempts with wipe-after-10 on: the vault no longer exists. */
    data object Wiped : UnlockResult
}

/**
 * Owns the vault lifecycle: creation, every unlock path, quick-unlock enrolment, the decoy vault,
 * wipe-after-10 and locking. All secrets passed in as CharArray are wiped once used.
 *
 * A decoy vault is a complete second vault in its own folder with its own passphrase and PIN.
 * Unlock attempts try the real vault first and the decoy second; only when both reject a secret
 * does it count as a wrong attempt. Fingerprint and recovery key always mean the real vault.
 */
@Singleton
class VaultSession @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: VaultStore,
    private val lockout: LockoutPolicy,
    private val pinBinding: DeviceBinding,
    private val biometricGate: KeystoreGate,
    private val kdfParams: KdfParams,
    @Named("decoy") private val decoyStore: VaultStore = VaultStore(File(store.root.path + "-decoy")),
    @Named("decoy") private val decoyPinBinding: DeviceBinding = KeystoreBinding("obscura.decoy.pin.v1"),
    private val settings: VaultSettings = MemoryVaultSettings(),
) {
    private val _state = MutableStateFlow<VaultState>(if (store.exists()) VaultState.Locked else VaultState.NoVault)
    val state: StateFlow<VaultState> = _state.asStateFlow()

    val openVault: OpenVault? get() = (_state.value as? VaultState.Unlocked)?.vault

    private val _covered = MutableStateFlow(false)

    /**
     * True while the lock screen is up over a vault that background work (an import, a scan)
     * still holds open. The keys stay in memory for that work, but nothing of the vault is shown
     * until the user unlocks again; when the work lets go first, the vault really locks.
     */
    val covered: StateFlow<Boolean> = _covered.asStateFlow()

    /** Called (on any thread) when unlocking takes the lock screen away from a [covered] vault. */
    @Volatile var onUncovered: (() -> Unit)? = null

    /** Called (on any thread) when a vault has been opened, rather than only shown again. */
    @Volatile var onOpened: ((OpenVault) -> Unit)? = null

    /**
     * How many times locking was asked for, open vault or not. An unlock takes about a second, and
     * one that was asked for before the last lock (the screen went off meanwhile) must not open.
     */
    private var lockAsks = 0

    private fun lockAsksNow(): Int = synchronized(changing) { lockAsks }

    /** Locking was asked for while this vault was being opened. */
    private class LockedMeanwhile : Exception("Obscura was locked before the vault had opened. Try again.")

    /** Puts the lock screen up over the open vault without closing it. */
    fun cover() {
        synchronized(changing) {
            lockAsks++
            if (openVault != null) _covered.value = true
        }
    }

    /** The store of whichever vault is open, or the real one while locked. */
    private val currentStore: VaultStore get() = openVault?.store ?: store

    /** Creates a new vault, leaves it unlocked and returns the recovery key to show once. */
    suspend fun create(passphrase: CharArray): RecoveryKey = withContext(Dispatchers.Default) {
        check(!store.exists()) { "A vault already exists" }
        try {
            val created = Vault.create(passphrase, kdfParams)
            store.writeHeader(created.header)
            lockout.recordSuccess()
            open(created.keys, store, isDecoy = false)
            created.recoveryKey
        } finally {
            passphrase.wipe()
        }
    }

    suspend fun unlockWithPassphrase(passphrase: CharArray): UnlockResult = attempt(passphrase::wipe) {
        try {
            Vault.unlock(store.readHeader(), passphrase) to false
        } catch (e: WrongSecretException) {
            if (!decoyStore.exists()) throw e
            Vault.unlock(decoyStore.readHeader(), passphrase) to true
        }
    }

    suspend fun unlockWithPin(pin: CharArray): UnlockResult {
        val lock = store.readPin() ?: return UnlockResult.Failed("PIN unlock is not set up")
        return attempt(pin::wipe) {
            val real = try {
                QuickUnlock.unlockWithPin(lock, store.readHeader().vaultId, pin, pinBinding)
            } catch (e: WrongSecretException) {
                null
            } catch (e: DeviceKeyLostException) {
                // The PIN can never work again on this phone: forget it, then still try the decoy.
                store.deletePin()
                null
            }
            if (real != null) return@attempt real to false
            val decoyLock = decoyStore.readPin()
            val decoy = decoyLock?.let {
                try {
                    QuickUnlock.unlockWithPin(it, decoyStore.readHeader().vaultId, pin, decoyPinBinding)
                } catch (e: WrongSecretException) {
                    null
                } catch (e: DeviceKeyLostException) {
                    decoyStore.deletePin()
                    null
                }
            }
            when {
                decoy != null -> decoy to true
                store.readPin() == null -> throw DeviceKeyLostException("PIN reset")
                else -> throw WrongSecretException()
            }
        }
    }

    suspend fun unlockWithRecoveryKey(text: String): UnlockResult {
        val key = try {
            RecoveryKey.parse(text)
        } catch (e: IllegalArgumentException) {
            // A typo caught by the checksum is not a guess, so it does not count as an attempt.
            return UnlockResult.Failed("That recovery key has a typo. Check each group of 4.")
        }
        return attempt(key::wipe) { Vault.unlock(store.readHeader(), key) to false }
    }

    /**
     * Replaces the passphrase of the open vault. [current] must be right, and wrong guesses count
     * against the same lockout as unlocking. The master key is only re-wrapped: no file is
     * re-encrypted, and the recovery key, PIN and fingerprint keep working.
     */
    suspend fun changePassphrase(current: CharArray, replacement: CharArray): UnlockResult = withContext(Dispatchers.Default) {
        try {
            val vault = openVault ?: return@withContext UnlockResult.Failed("Unlock the vault first")
            val remaining = lockout.remainingMs()
            if (remaining > 0) return@withContext UnlockResult.LockedOut(remaining)
            val header = vault.store.readHeader()
            try {
                Vault.unlock(header, current).close()
            } catch (e: WrongSecretException) {
                return@withContext failure()
            }
            lockout.recordSuccess()
            vault.store.writeHeader(Vault.changePassphrase(header, vault.keys, replacement, kdfParams))
            UnlockResult.Success
        } catch (e: Exception) {
            UnlockResult.Failed("The passphrase could not be changed: ${e.message}")
        } finally {
            current.wipe()
            replacement.wipe()
        }
    }

    /**
     * Issues a new recovery key for the open vault, after checking [passphrase] (wrong guesses
     * count against the lockout). The old recovery key stops working. Returns the new key to
     * show once, or null with the reason.
     */
    suspend fun newRecoveryKey(passphrase: CharArray): Pair<UnlockResult, RecoveryKey?> = withContext(Dispatchers.Default) {
        try {
            val vault = openVault ?: return@withContext UnlockResult.Failed("Unlock the vault first") to null
            val remaining = lockout.remainingMs()
            if (remaining > 0) return@withContext UnlockResult.LockedOut(remaining) to null
            val header = vault.store.readHeader()
            try {
                Vault.unlock(header, passphrase).close()
            } catch (e: WrongSecretException) {
                return@withContext failure() to null
            }
            lockout.recordSuccess()
            val (updated, key) = Vault.newRecoveryKey(header, vault.keys)
            vault.store.writeHeader(updated)
            UnlockResult.Success to key
        } catch (e: Exception) {
            UnlockResult.Failed("A new recovery key could not be made: ${e.message}") to null
        } finally {
            passphrase.wipe()
        }
    }

    /**
     * Whether [candidate] is the open vault's passphrase. Only answers while unlocked, so it
     * can't be used to guess; used to stop the passphrase being reused as a PDF password.
     */
    suspend fun isVaultPassphrase(candidate: CharArray): Boolean = withContext(Dispatchers.Default) {
        try {
            val vault = openVault ?: return@withContext false
            opens { Vault.unlock(vault.store.readHeader(), candidate) }
        } finally {
            candidate.wipe()
        }
    }

    /** The open vault's id (not secret), for labelling a recovery-key PDF. */
    fun openVaultId(): ByteArray? = openVault?.keys?.vaultId?.copyOf()

    /** Whether the open vault (or, while locked, the real vault) has a PIN. */
    fun hasPin(): Boolean = currentStore.readPin() != null

    suspend fun setPin(pin: CharArray) = withContext(Dispatchers.Default) {
        val vault = requireNotNull(openVault) { "Unlock the vault first" }
        try {
            vault.store.writePin(QuickUnlock.createPin(vault.keys, pin, bindingFor(vault), kdfParams))
        } finally {
            pin.wipe()
        }
    }

    fun removePin() {
        currentStore.deletePin()
    }

    // ---- Decoy vault ----

    fun hasDecoy(): Boolean = decoyStore.exists()

    /**
     * Creates the decoy vault from inside the real one. Its passphrase (and PIN, if given) must
     * differ from the real vault's, otherwise the real vault would always win.
     */
    suspend fun createDecoy(passphrase: CharArray, pin: CharArray?): UnlockResult = withContext(Dispatchers.Default) {
        try {
            val vault = openVault ?: return@withContext UnlockResult.Failed("Unlock the vault first")
            if (vault.isDecoy) return@withContext UnlockResult.Failed("Not available here")
            if (decoyStore.exists()) return@withContext UnlockResult.Failed("A decoy vault already exists")
            if (opens { Vault.unlock(store.readHeader(), passphrase) }) {
                return@withContext UnlockResult.Failed("The decoy passphrase must be different from your real one.")
            }
            val realPin = store.readPin()
            if (pin != null && realPin != null &&
                opens { QuickUnlock.unlockWithPin(realPin, store.readHeader().vaultId, pin, pinBinding) }
            ) {
                return@withContext UnlockResult.Failed("The decoy PIN must be different from your real PIN.")
            }
            val created = Vault.create(passphrase, kdfParams)
            decoyStore.writeHeader(created.header)
            created.recoveryKey.wipe()
            created.keys.use { keys ->
                if (pin != null) decoyStore.writePin(QuickUnlock.createPin(keys, pin, decoyPinBinding, kdfParams))
            }
            UnlockResult.Success
        } catch (e: Exception) {
            decoyStore.destroy()
            UnlockResult.Failed("The decoy vault could not be created: ${e.message}")
        } finally {
            passphrase.wipe()
            pin?.wipe()
        }
    }

    /** Deletes the decoy vault and everything in it. Only possible from the real vault. */
    fun removeDecoy() {
        val vault = openVault ?: return
        if (vault.isDecoy) return
        decoyStore.destroy()
        (decoyPinBinding as? KeystoreBinding)?.delete()
    }

    private inline fun opens(block: () -> VaultKeys): Boolean = try {
        block().close()
        true
    } catch (e: WrongSecretException) {
        false
    }

    // ---- Fingerprint (real vault only) ----

    /** Fingerprint unlock always opens the real vault, so inside the decoy it reads as unavailable. */
    fun isBiometricEnrolled(): Boolean = openVault?.isDecoy != true && store.readBiometric() != null && biometricGate.hasKey()

    /** Cipher for BiometricPrompt during enrolment. */
    fun biometricEnrollCipher(): Cipher {
        if (!biometricGate.hasKey()) biometricGate.createKey()
        return try {
            biometricGate.encryptCipher()
        } catch (e: KeyPermanentlyInvalidatedException) {
            biometricGate.deleteKey()
            biometricGate.createKey()
            biometricGate.encryptCipher()
        }
    }

    fun completeBiometricEnroll(authorizedCipher: Cipher) {
        val vault = requireNotNull(openVault) { "Unlock the vault first" }
        check(!vault.isDecoy) { "Not available" }
        store.writeBiometric(QuickUnlock.sealForBiometric(vault.keys, authorizedCipher))
    }

    /**
     * Cipher for BiometricPrompt at unlock, or null when fingerprint unlock is unavailable,
     * for example after a new fingerprint was enrolled (Android invalidates the key then).
     */
    fun biometricUnlockCipher(): Cipher? {
        val sealed = store.readBiometric() ?: return null
        return try {
            biometricGate.decryptCipher(KeystoreGate.ivOf(sealed))
        } catch (e: KeyPermanentlyInvalidatedException) {
            disableBiometric()
            null
        } catch (e: IllegalStateException) {
            disableBiometric()
            null
        }
    }

    suspend fun unlockWithBiometric(authorizedCipher: Cipher): UnlockResult = withContext(Dispatchers.Default) {
        val asked = lockAsksNow()
        val sealed = store.readBiometric() ?: return@withContext UnlockResult.Failed("Fingerprint unlock is not set up")
        try {
            val keys = QuickUnlock.unlockWithBiometric(sealed, store.readHeader().vaultId, authorizedCipher)
            lockout.recordSuccess()
            openOrUncover(keys, store, isDecoy = false, asked)
            UnlockResult.Success
        } catch (e: LockedMeanwhile) {
            UnlockResult.Failed(e.message.orEmpty())
        } catch (e: Exception) {
            UnlockResult.Failed("Fingerprint unlock failed. Use your PIN or passphrase.")
        }
    }

    fun disableBiometric() {
        if (openVault?.isDecoy == true) return
        store.deleteBiometric()
        biometricGate.deleteKey()
    }

    // ---- Lockout, wipe, lock ----

    fun lockoutRemainingMs(): Long = lockout.remainingMs()

    /**
     * Destroys the vault, the decoy and every key that could open them, after checking
     * [passphrase]. There is no undo and no copy left behind: the files on disk become
     * meaningless without the master key, which only the deleted header held.
     */
    suspend fun deleteVault(passphrase: CharArray): UnlockResult = withContext(Dispatchers.Default) {
        try {
            val vault = openVault ?: return@withContext UnlockResult.Failed("Unlock the vault first")
            if (vault.isDecoy) return@withContext UnlockResult.Failed("Not available here")
            val remaining = lockout.remainingMs()
            if (remaining > 0) return@withContext UnlockResult.LockedOut(remaining)
            try {
                Vault.unlock(store.readHeader(), passphrase).close()
            } catch (e: WrongSecretException) {
                return@withContext failure()
            }
            lockout.recordSuccess()
            wipeEverything()
            UnlockResult.Success
        } catch (e: Exception) {
            UnlockResult.Failed("The vault could not be deleted. Try again, or lock and unlock first.")
        } finally {
            passphrase.wipe()
        }
    }

    /** Wipes keys from memory and closes the index. Safe to call at any time. */
    fun lock() {
        synchronized(changing) { lockAsks++ }
        lockIf { true }
    }

    /** Locks [vault], but not another one opened since. */
    internal fun lockOnly(vault: OpenVault) = lockIf { it === vault }

    /** Locks [vault] if it is still the open one and the lock screen still covers it. */
    internal fun lockCovered(vault: OpenVault) = lockIf { it === vault && _covered.value }

    private fun lockIf(test: (OpenVault) -> Boolean) {
        // Checked and changed as one step, so a vault opened meanwhile is never marked locked
        // with its keys still in memory.
        val closed = CountDownLatch(1)
        val vault = synchronized(changing) {
            openVault?.takeIf(test)?.also {
                closing = closed
                _state.value = VaultState.Locked
                _covered.value = false
            }
        }
        if (vault != null) {
            try {
                vault.close()
            } finally {
                closed.countDown()
            }
        }
    }

    /** Down to zero once the last vault to be locked has let go of its index. */
    @Volatile private var closing = CountDownLatch(0)

    /** Held for the moment the open vault changes. */
    private val changing = Any()

    /**
     * Locks, then re-reads whether a vault exists on disk. Needed after the vault folder is
     * replaced or removed outside this session (restoring a backup, deleting the vault).
     */
    fun reload() {
        lock()
        _state.value = if (store.exists()) VaultState.Locked else VaultState.NoVault
    }

    /**
     * Destroys both vaults and every key that could open them. The files on disk are useless
     * without the master keys, which existed only in the deleted headers and Keystore entries.
     */
    /**
     * Drops the remembered export folders and the standing permission to write to them. A
     * decrypted export is the one thing a wipe cannot destroy; it should at least not be left
     * named, with write access still granted.
     */
    private fun forgetExportDestinations() {
        val prefs = context.getSharedPreferences("obscura.export", Context.MODE_PRIVATE)
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        listOf("destination", "decoy.destination").forEach { key ->
            prefs.getString(key, null)?.let(android.net.Uri::parse)?.let { uri ->
                runCatching { context.contentResolver.releasePersistableUriPermission(uri, flags) }
            }
        }
        prefs.edit().clear().apply()
    }

    private fun wipeEverything() {
        lock()
        // The decrypted export is the one thing a wipe cannot reach. At least stop naming the
        // folder it is in, and let go of the standing permission to write there.
        runCatching { forgetExportDestinations() }
        store.destroy()
        decoyStore.destroy()
        (pinBinding as? KeystoreBinding)?.delete()
        (decoyPinBinding as? KeystoreBinding)?.delete()
        runCatching { biometricGate.deleteKey() }
        lockout.recordSuccess()
        _state.value = VaultState.NoVault
    }

    /** Records a wrong attempt and returns what the caller should show. */
    private fun failure(): UnlockResult {
        lockout.recordFailure()
        if (settings.wipeAfterTen && lockout.failures >= VaultSettings.WIPE_THRESHOLD) {
            wipeEverything()
            return UnlockResult.Wiped
        }
        val wait = lockout.remainingMs()
        val beforeWipe = if (settings.wipeAfterTen) VaultSettings.WIPE_THRESHOLD - lockout.failures else null
        return if (wait > 0) UnlockResult.LockedOut(wait, beforeWipe) else UnlockResult.Wrong(lockout.freeAttemptsLeft(), beforeWipe)
    }

    /** Wrong attempts left before wipe-after-10 destroys the vault, or null when it is off. */
    fun attemptsBeforeWipe(): Int? = if (settings.wipeAfterTen) VaultSettings.WIPE_THRESHOLD - lockout.failures else null

    private suspend fun attempt(wipeSecret: () -> Unit, unlock: () -> Pair<VaultKeys, Boolean>): UnlockResult =
        withContext(Dispatchers.Default) {
            val asked = lockAsksNow()
            try {
                val remaining = lockout.remainingMs()
                if (remaining > 0) return@withContext UnlockResult.LockedOut(remaining)
                val (keys, decoy) = try {
                    unlock()
                } catch (e: WrongSecretException) {
                    return@withContext failure()
                }
                lockout.recordSuccess()
                openOrUncover(keys, if (decoy) decoyStore else store, decoy, asked)
                UnlockResult.Success
            } catch (e: DeviceKeyLostException) {
                UnlockResult.Failed("PIN unlock was reset on this phone. Use your passphrase, then set a new PIN in Settings.")
            } catch (e: LockedMeanwhile) {
                UnlockResult.Failed(e.message.orEmpty())
            } catch (e: Exception) {
                UnlockResult.Failed("The vault could not be opened: ${e.message}")
            } finally {
                wipeSecret()
            }
        }

    private fun bindingFor(vault: OpenVault) = if (vault.isDecoy) decoyPinBinding else pinBinding

    /**
     * Opens the vault [keys] belong to. If the lock screen was only covering an open vault, the
     * same vault is simply shown again (its background work carries on); the other vault (the
     * decoy, or the real one from the decoy) closes the covered one first.
     */
    private fun openOrUncover(keys: VaultKeys, target: VaultStore, isDecoy: Boolean, asked: Int) {
        val uncovered = synchronized(changing) {
            if (lockAsks != asked) {
                keys.close()
                throw LockedMeanwhile()
            }
            (openVault?.store?.root == target.root).also { if (it) _covered.value = false }
        }
        if (uncovered) {
            keys.close()
            onUncovered?.invoke()
            return
        }
        // Closed to make way for the other one, which is not a lock being asked for.
        lockIf { true }
        open(keys, target, isDecoy, asked)
    }

    /** [asked] is [lockAsks] from when the unlock began; null opens whatever was asked meanwhile. */
    private fun open(keys: VaultKeys, target: VaultStore, isDecoy: Boolean, asked: Int? = null) {
        val dbKey = keys.deriveKey("index-db")
        val database = try {
            // Never two connections writing one index: a quick unlock waits for the lock to finish.
            closing.await(5, TimeUnit.SECONDS)
            IndexDatabase.open(context, target.databaseFile, dbKey).also {
                // Open now so a bad key or corrupt file fails here, not on first query.
                it.openHelper.writableDatabase
            }
        } catch (e: Exception) {
            dbKey.wipe()
            keys.close()
            throw e
        }
        target.clearTemp()
        val files = FileStore(target, keys.fileCipher, database.files())
        val vault = OpenVault(keys, database, files, ThumbnailStore(target, keys.fileCipher, files), dbKey, target, isDecoy)
        val closed = CountDownLatch(1)
        val refused = synchronized(changing) {
            val refuse = asked != null && lockAsks != asked
            if (refuse) closing = closed else _state.value = VaultState.Unlocked(vault)
            refuse
        }
        if (refused) {
            try {
                vault.close()
            } finally {
                closed.countDown()
            }
            throw LockedMeanwhile()
        }
        onOpened?.invoke(vault)
    }
}
