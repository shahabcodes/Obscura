package com.shahaabapps.obscura.similar

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.shahaabapps.obscura.backup.BackupManager
import com.shahaabapps.obscura.vault.AutoLock
import com.shahaabapps.obscura.vault.OpenVault
import com.shahaabapps.obscura.vault.VaultSession
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What a search follows: a vault-wide scan's progress, and each file as it's stored. */
interface IndexFeed {
    val progress: StateFlow<SimilarIndexer.Progress>
    val looked: SharedFlow<SimilarIndexer.Looked>

    /** Starts reading what [vault]'s index is missing, unless that is already happening. */
    fun start(vault: OpenVault)
}

/**
 * Reads every photo, GIF and video the similarity index is missing, for the whole app rather
 * than for one screen: once started it carries on when the Similar screen is left or Obscura
 * goes to the background, until it is done or the user stops it. Like an import, it keeps the
 * vault open while it runs, screen off included (a notification says so, with a Stop button).
 * Locking by hand and panic lock still lock at once, and end it.
 */
@Singleton
class SimilarIndexer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: VaultSession,
    private val autoLock: AutoLock,
    private val backups: BackupManager,
) : IndexFeed {
    enum class Stop { BY_USER, FOR_BACKUP, LOCKED, FAILED }

    data class Progress(
        val running: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        /** Why the last run ended early; null while running or after finishing. */
        val stopped: Stop? = null,
    )

    /** One file just stored, and what was stored for it. */
    class Looked(val vault: OpenVault, val id: String, val stored: ByteArray)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var jobVault: OpenVault? = null
    private var run = 0

    private val _progress = MutableStateFlow(Progress())
    override val progress: StateFlow<Progress> = _progress.asStateFlow()

    // Followers copy each file into an unlimited channel at once, so this rarely fills; when it
    // does, the scan waits for them rather than dropping a file from the ranking.
    private val _looked = MutableSharedFlow<Looked>(extraBufferCapacity = 64)
    override val looked: SharedFlow<Looked> = _looked.asSharedFlow()

    override fun start(vault: OpenVault) = start(vault, startService = true)

    /** Lets go of the current run's hold on the vault, once, however many paths ask. */
    private var releaseHold: (() -> Unit)? = null

    init {
        // A lock (by hand, panic, a wipe) ends the scan and lets go of the vault at once, even if
        // the file being read right now takes a while to give up.
        scope.launch {
            session.state.collect { state ->
                if (state !is com.shahaabapps.obscura.vault.VaultState.Unlocked || state.vault !== jobVault) {
                    synchronized(this@SimilarIndexer) {
                        val vault = jobVault
                        if (vault != null && session.openVault !== vault) {
                            job?.cancel()
                            releaseHold?.invoke()
                            releaseHold = null
                            jobVault = null
                            // Over as far as anyone is told. The file it was on may take a while to
                            // give up, and the next vault opened may be the other one: no counts
                            // of this one are left for it, and nothing it reports is listened to.
                            run++
                            _progress.value = Progress(stopped = Stop.LOCKED)
                        }
                    }
                }
            }
        }
    }

    /**
     * Starts reading whatever [vault]'s index is missing, unless that is already happening.
     * Files taken in the time [first] covers are read before the others.
     * [startService] is off only in tests, which have no notification to show.
     */
    @Synchronized
    fun start(vault: OpenVault, startService: Boolean, first: LongRange? = null) {
        if (job?.isActive == true && jobVault === vault) return
        job?.cancel()
        releaseHold?.invoke()
        if (session.openVault !== vault) return
        // The notification comes first. Android refuses it while Obscura is in the background,
        // and then the scan must not start: the vault is never held open with nothing to say
        // so and nothing to stop it from.
        if (startService) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, SimilarService::class.java))
            } catch (e: Exception) {
                _progress.value = Progress(stopped = Stop.FAILED)
                return
            }
        }
        jobVault = vault
        val thisRun = ++run
        _progress.value = Progress(running = true)
        autoLock.hold()
        val released = java.util.concurrent.atomic.AtomicBoolean(false)
        val release = { if (released.compareAndSet(false, true)) autoLock.release() }
        releaseHold = release
        // ATOMIC: a Stop that lands before the scan's first step still runs the finally below,
        // which is what lets go of the vault and says the scan has ended.
        job = scope.launch(start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
            var stopped: Stop? = null
            try {
                SimilarScanner.index(
                    context, vault,
                    stillOpen = { session.openVault === vault },
                    backingUp = { backups.state.value.running != null },
                    onLooked = { id, stored -> _looked.emit(Looked(vault, id, stored)) },
                    first = first,
                ) { done, total ->
                    synchronized(this@SimilarIndexer) {
                        if (run == thisRun) _progress.update { it.copy(done = done, total = total) }
                    }
                }
                if (session.openVault !== vault) stopped = Stop.LOCKED
            } catch (e: SimilarScanner.PausedForBackup) {
                stopped = Stop.FOR_BACKUP
            } catch (e: CancellationException) {
                stopped = if (session.openVault === vault) Stop.BY_USER else Stop.LOCKED
            } catch (e: Throwable) {
                // Out of memory loading the model, say: the scan ends, the app carries on.
                stopped = if (session.openVault === vault) Stop.FAILED else Stop.LOCKED
            } finally {
                // Said before letting go: letting go may be what a waiting lock is for, and that must
                // not find a finished scan still going and call it stopped.
                // A newer run may already have taken over; only the current one reports.
                synchronized(this@SimilarIndexer) {
                    if (run == thisRun) {
                        _progress.update { it.copy(running = false, stopped = stopped) }
                        releaseHold = null
                        jobVault = null
                    }
                }
                release()
            }
        }
    }

    /** Stops the scan; what was read so far is kept, and the next search carries on from there. */
    fun stop() {
        job?.cancel()
    }
}
