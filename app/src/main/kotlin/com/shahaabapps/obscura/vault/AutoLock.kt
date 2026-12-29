package com.shahaabapps.obscura.vault

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Locks the vault when the app has been in the background for the configured delay,
 * and immediately when the screen turns off.
 *
 * Long-running work that needs the keys (an import of thousands of files) can [hold] the
 * vault open; a lock requested meanwhile happens as soon as the last hold is released. A
 * [holdBriefly] (a share, giving the receiving app time to read) only puts off the background
 * timer: the screen turning off still locks at once, and so does coming back to Obscura after
 * the delay has run out, rather than later in the user's face.
 * All methods run on the main thread.
 */
@Singleton
class AutoLock @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: VaultSession,
) : DefaultLifecycleObserver {

    private val handler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("obscura.settings", Context.MODE_PRIVATE)
    private var holds = 0
    private var briefHolds = 0

    /** Holds for a system picker or permission question Obscura itself put on screen. */
    private var pickerHolds = 0

    /** The app left the screen for one of Obscura's own pickers, not for somewhere else. */
    private var awayInPicker = false
    private var lockPending = false

    /**
     * The vault the pending lock is for. If the other one (the decoy, or the real one after it)
     * is unlocked meanwhile, the lock is settled: it must not close what the user just opened.
     */
    private var owedBy: OpenVault? = null

    /** The lock owed is one brief holds don't delay (screen off, or back after the delay). */
    private var pendingFromScreen = false
    private val lockNow = Runnable { requestLock() }

    /** When the app last left the screen, on the clock that keeps running in deep sleep. */
    private var awaySince = 0L

    /** The same moment on the clock that stops in deep sleep, so sleep can be told apart. */
    private var awaySinceAwake = 0L

    /** Set when the screen turned off while the app was away, even if the lock had to wait. */
    private var screenWentOff = false

    /** Background delay before locking; 0 locks as soon as the app leaves the screen. */
    var delayMs: Long
        get() = prefs.getLong("autoLockMs", DEFAULT_DELAY_MS)
        set(value) = prefs.edit().putLong("autoLockMs", value).apply()

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenWentOff = true
            requestLock(screen = true)
        }
    }

    fun start() {
        // Unlocked again over work still holding the vault: the user is back, the lock is settled.
        session.onUncovered = {
            onMain {
                // Covered again before this ran: that lock is owed, not settled.
                if (session.covered.value) return@onMain
                forgetPending()
                screenWentOff = false
                awaySince = 0L
            }
        }
        // Another vault opened in place of a covered one: the screen going off was settled by the
        // lock screen it was opened from. Left standing, it would lock the new vault the next time
        // the user came back from a picker. When the app left the screen is not touched, since that
        // can only be a stint away still going on.
        session.onOpened = { vault ->
            onMain {
                // Closed or covered again before this ran: that is a lock of its own.
                if (session.openVault !== vault || session.covered.value) return@onMain
                if (owedBy !== vault) forgetPending()
                screenWentOff = false
            }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        ContextCompat.registerReceiver(
            context,
            screenOff,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** Keeps the vault unlocked until [release]. */
    fun hold() = onMain { holds++ }

    fun release() = onMain {
        holds = (holds - 1).coerceAtLeast(0)
        lockIfFree()
    }

    /**
     * Keeps the vault unlocked while a system picker Obscura opened is on screen, until
     * [releasePicker]. Choosing files or a folder is still using Obscura, so the usual delay
     * doesn't run out behind the picker: only [PICKER_GRACE_MS] does, in case it was left open.
     * The screen going off still locks. Work started from the picker's answer takes its own
     * [hold] before this one is released.
     */
    fun holdForPicker() = onMain {
        holds++
        pickerHolds++
    }

    fun releasePicker() = onMain {
        pickerHolds = (pickerHolds - 1).coerceAtLeast(0)
        holds = (holds - 1).coerceAtLeast(0)
        lockIfFree()
    }

    /** Keeps the vault unlocked in the background until [releaseBriefly], but not with the screen off. */
    fun holdBriefly() = onMain { briefHolds++ }

    fun releaseBriefly() = onMain {
        briefHolds = (briefHolds - 1).coerceAtLeast(0)
        lockIfFree()
    }

    private fun forgetPending() {
        lockPending = false
        pendingFromScreen = false
        owedBy = null
    }

    private fun lockIfFree() {
        val vault = owedBy
        if (lockPending && vault != null && session.openVault !== vault) forgetPending()
        // Only a picker left holding counts as nothing running, just as in [requestLock]: work that
        // finished while the picker was up must not leave the keys in memory behind it.
        if (lockPending && holds == pickerHolds && (briefHolds == 0 || pendingFromScreen)) lockAndClear(only = vault)
    }

    /** True while a lock was requested but is waiting for work to finish. */
    val isLockDeferred: Boolean get() = lockPending

    override fun onStart(owner: LifecycleOwner) {
        handler.removeCallbacks(lockNow)
        val away = if (awaySince == 0L) 0L else SystemClock.elapsedRealtime() - awaySince
        val awake = if (awaySince == 0L) 0L else SystemClock.uptimeMillis() - awaySinceAwake
        // The phone only sleeps with its screen off, so time that passed while it slept means
        // the screen went off even if the broadcast never reached a frozen process.
        val slept = away - awake > SLEEP_SLACK_MS
        awaySince = 0L
        // Away in one of Obscura's own pickers: only the picker's longer limit counts.
        val limit = if (awayInPicker) maxOf(delayMs, PICKER_GRACE_MS) else delayMs
        awayInPicker = false
        // Coming back must not cancel a lock that was already due. While another app is on top
        // (a system picker, say) Android can freeze this process, so neither the timer above nor
        // the screen-off broadcast is guaranteed to have run: check the clock on the way back.
        // A lock that is only waiting for work to finish (lockPending) is left alone.
        // A share's brief hold only covers the time away: back on screen, a lock that is due
        // happens now, not when the hold runs out while the user is in the middle of something.
        if (screenWentOff || slept || away >= limit || (lockPending && holds == 0)) {
            screenWentOff = false
            requestLock(screen = true)
        }
        // Back on screen, so any picker is gone: the holds taken for pickers become ordinary
        // ones (the work started from the picker's answer still needs the vault) and no longer
        // earn the picker's longer limit or give way to a full lock. A picker hold that is never
        // released, say because a rotation dropped the screen waiting on it, can't lengthen
        // later trips away.
        pickerHolds = 0
    }

    override fun onStop(owner: LifecycleOwner) {
        awaySince = SystemClock.elapsedRealtime()
        awaySinceAwake = SystemClock.uptimeMillis()
        handler.removeCallbacks(lockNow)
        awayInPicker = pickerHolds > 0
        handler.postDelayed(lockNow, if (awayInPicker) maxOf(delayMs, PICKER_GRACE_MS) else delayMs)
    }

    private fun requestLock(screen: Boolean = false) {
        // Nothing open to owe a lock for, whatever a closed vault's work still holds. One being
        // opened this moment is refused; one opened later is not to be closed by this.
        if (session.openVault == null) {
            lockAndClear()
            return
        }
        // Only a picker is holding the vault: nothing is running that a lock would cut short,
        // so lock fully (keys gone) rather than only cover. Whatever is picked afterwards finds
        // the vault locked and is dropped, which is right: the user went away.
        if (holds > 0 && holds == pickerHolds && (briefHolds == 0 || screen)) {
            lockAndClear()
            return
        }
        if (holds > 0 || (briefHolds > 0 && !screen)) {
            lockPending = true
            owedBy = session.openVault
            pendingFromScreen = pendingFromScreen || screen
            // Work holding the vault keeps its keys, but the vault itself is hidden now: the
            // lock screen goes up as it would have, and the real lock follows when the work ends.
            if (holds > 0) session.cover()
        } else {
            lockAndClear()
        }
    }

    /** Locks whatever is open, or just [only] when the lock was owed by that vault. */
    private fun lockAndClear(only: OpenVault? = null) {
        forgetPending()
        awayInPicker = false
        screenWentOff = false
        // That stint away is settled: a vault opened later must not inherit it and lock on arrival.
        awaySince = 0L
        handler.removeCallbacks(lockNow)
        if (only == null) session.lock() else session.lockOnly(only)
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else handler.post(block)
    }

    companion object {
        const val DEFAULT_DELAY_MS = 30_000L

        /** How long one of Obscura's own pickers may stay open before the vault locks anyway. */
        const val PICKER_GRACE_MS = 5 * 60_000L

        /** Below this, the gap between the two clocks is noise rather than real sleep. */
        private const val SLEEP_SLACK_MS = 1_000L
    }
}
