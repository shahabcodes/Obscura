package com.shahaabapps.obscura

import android.content.Intent
import android.content.IntentSender
import android.util.Log
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shahaabapps.obscura.export.ShareGrants
import com.shahaabapps.obscura.vault.AutoLock
import com.shahaabapps.obscura.vault.UnlockResult
import com.shahaabapps.obscura.vault.VaultFile
import com.shahaabapps.obscura.vault.VaultState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 0.16.3 share holds, attacked: shares picked and cancelled back to back, a panic lock or a
 * rotation in the middle, a hard hold underneath, and the hold's own bookkeeping afterwards.
 * Each journey reads AutoLock's counters at the end so a hold that leaks (and would keep some
 * later background stint unlocked) shows up even when the lock itself happened on time.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ShareHoldHostileTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var scenario: ActivityScenario<MainActivity>? = null
    private val entry get() = VideoLengthFixture.entry
    private var rotated = false

    @Before
    fun setUp() {
        TestScreen.wake()
        // A previous run may have left the app remembering the viewer; start from Home.
        com.shahaabapps.obscura.ui.navigation.LastPlace.forget()
        VideoLengthFixture.wipe()
        entry.shareGrants().revokeAll()
        runBlocking { VideoLengthFixture.create() }
        launch()
        entry.autoLock().delayMs = 1_000
    }

    @After
    fun tearDown() {
        if (rotated) {
            TestScreen.shell("settings put system user_rotation 0")
            TestScreen.shell("settings put system accelerometer_rotation 1")
        }
        runCatching { entry.panicLock().acknowledge() }
        TestScreen.wake()
        scenario?.close()
        entry.autoLock().delayMs = AutoLock.DEFAULT_DELAY_MS
        entry.shareGrants().revokeAll()
        VideoLengthFixture.wipe()
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
    }

    private fun bringBack() {
        TestScreen.shell("am start -W -n com.shahaabapps.Obscura/com.shahaabapps.obscura.MainActivity")
        Thread.sleep(800)
    }

    private fun beach(): VaultFile = runBlocking {
        entry.session().openVault!!.database.files().observeAll().first().single { it.name == "beach.jpg" }
    }

    private fun locked() = entry.session().state.value is VaultState.Locked

    private fun waitForLock(timeoutMs: Long): Long? {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (locked()) return System.currentTimeMillis() - start
            Thread.sleep(100)
        }
        return null
    }

    private fun counter(name: String): Any {
        var v: Any? = null
        instrumentation.runOnMainSync {
            val f = AutoLock::class.java.getDeclaredField(name).apply { isAccessible = true }
            v = f.get(entry.autoLock())
        }
        return v!!
    }

    private fun counters() = "holds=${counter("holds")} brief=${counter("briefHolds")} pending=${counter("lockPending")} fromScreen=${counter("pendingFromScreen")}"

    private fun log(msg: String) = Log.i("ShareHostile", msg)

    private fun chooser(): Pair<Intent, IntentSender> {
        var intent: Intent? = null
        instrumentation.runOnMainSync { intent = entry.shareGrants().intent(listOf(beach())) }
        val sender = intent!!.getParcelableExtra("android.intent.extra.CHOOSER_RESULT_INTENT_SENDER", IntentSender::class.java)
            ?: intent!!.getParcelableExtra(Intent.EXTRA_CHOSEN_COMPONENT_INTENT_SENDER, IntentSender::class.java)!!
        return intent!! to sender
    }

    private fun pick(sender: IntentSender) {
        sender.sendIntent(instrumentation.targetContext, 0, null, null, null)
        Thread.sleep(500)
    }

    private fun openRealChooser(intent: Intent) {
        scenario!!.onActivity { it.startActivity(intent) }
    }

    private fun unlockAgain() = runBlocking {
        assertEquals(UnlockResult.Success, entry.session().unlockWithPassphrase(VideoLengthFixture.PASSPHRASE.toCharArray()))
    }

    /** Cancelled faster than ProcessLifecycleOwner's 700 ms pause debounce. */
    @Test
    fun aShareCancelledQuicklyStillLetsGo() {
        val (intent, _) = chooser()
        openRealChooser(intent)
        Thread.sleep(350)
        TestScreen.shell("input keyevent KEYCODE_BACK")
        Thread.sleep(1_500)
        log("quick cancel, back in Obscura: ${counters()}")
        TestScreen.shell("input keyevent KEYCODE_HOME")
        val took = waitForLock(8_000)
        log("quick cancel then home: lockedAfter=$took ${counters()}")
        assertTrue("a share cancelled within 0.7 s kept the vault open in the background (${counters()})", took != null)
    }

    /**
     * The chooser left open and the user goes Home from it, without picking or cancelling. No
     * app was picked, so by the release's rule the hold should not apply; this records whether
     * the vault outlives the auto-lock delay in the background.
     */
    @Test
    fun chooserLeftOpenThenHomeDoesNotHoldPastTheDelay() {
        val (intent, _) = chooser()
        openRealChooser(intent)
        Thread.sleep(2_500)
        TestScreen.shell("input keyevent KEYCODE_HOME")
        val took = waitForLock(10_000)
        log("chooser open then home: lockedAfter=$took ${counters()}")
        assertTrue("with no app picked the vault stayed open in the background past the 1 s delay (${counters()})", took != null)
    }

    /** Picked, cancelled, picked, cancelled: only picked shares may keep the vault open. */
    @Test
    fun severalSharesInARowPickedAndCancelled() {
        val (_, s1) = chooser(); pick(s1)
        val (i2, _) = chooser(); openRealChooser(i2); Thread.sleep(2_500); TestScreen.shell("input keyevent KEYCODE_BACK"); Thread.sleep(2_000)
        val (_, s3) = chooser(); pick(s3)
        val (i4, _) = chooser(); openRealChooser(i4); Thread.sleep(2_500); TestScreen.shell("input keyevent KEYCODE_BACK"); Thread.sleep(2_000)
        log("after 4 shares: ${counters()}")
        assertEquals("two picked shares should be the only brief holds", 2, counter("briefHolds"))
        TestScreen.shell("input keyevent KEYCODE_HOME")
        Thread.sleep(5_000)
        assertFalse("picked shares did not hold the vault", locked())
        TestScreen.sleep()
        val took = waitForLock(3_000)
        TestScreen.wake()
        log("screen off with 2 picked shares: lockedAfter=$took ${counters()}")
        assertTrue("screen off did not lock with picked shares outstanding", took != null)
        assertEquals(0, counter("briefHolds"))
        assertEquals(false, counter("lockPending"))
    }

    /** A cancelled share, then a share whose chooser is still up when the app is picked. */
    @Test
    fun cancelThenPickLeavesExactlyOneHold() {
        val (i1, _) = chooser(); openRealChooser(i1); Thread.sleep(2_500); TestScreen.shell("input keyevent KEYCODE_BACK"); Thread.sleep(2_000)
        assertEquals(0, counter("briefHolds"))
        val (_, s2) = chooser(); pick(s2)
        assertEquals(1, counter("briefHolds"))
    }

    /** Picked, then a panic lock: no brief hold may survive into the next unlock. */
    @Test
    fun panicLockAfterAPickedShareLeavesNoHoldBehind() {
        val (_, s) = chooser(); pick(s)
        TestScreen.shell("input keyevent KEYCODE_HOME")
        Thread.sleep(3_000) // background timer fires, lock becomes pending behind the brief hold
        log("before panic: ${counters()}")
        bringBack()
        // What the face-down flip does (the sensor itself is driven by hand from the host).
        entry.panicLock().trigger()
        val took = waitForLock(3_000)
        log("panic: lockedAfter=$took ${counters()}")
        assertTrue("panic lock did not lock", took != null)
        Thread.sleep(500)
        assertEquals("brief hold survived the lock", 0, counter("briefHolds"))
        entry.panicLock().acknowledge()
        unlockAgain()
        Thread.sleep(500)
        log("after re-unlock: ${counters()}")
        assertFalse("vault locked by itself right after re-unlock", locked())
        assertEquals("a stale pending lock survived into the new session", false, counter("lockPending"))
        TestScreen.shell("input keyevent KEYCODE_HOME")
        assertTrue("re-unlocked vault did not auto-lock in the background (${counters()})", waitForLock(6_000) != null)
    }

    /** Share, rotate with the chooser up, cancel: the hold ends and auto-lock is normal. */
    @Test
    fun shareRotateCancel() {
        val (intent, _) = chooser()
        openRealChooser(intent)
        Thread.sleep(2_000)
        rotated = true
        TestScreen.shell("settings put system accelerometer_rotation 0")
        TestScreen.shell("settings put system user_rotation 1")
        Thread.sleep(2_500)
        TestScreen.shell("input keyevent KEYCODE_BACK")
        Thread.sleep(2_000)
        TestScreen.shell("settings put system user_rotation 0")
        Thread.sleep(2_000)
        log("rotate+cancel: ${counters()} locked=${locked()}")
        val top = TestScreen.shell("dumpsys activity activities").lineSequence().filter { "ResumedActivity" in it }.joinToString(" | ")
        log("resumed: $top")
        assertFalse("rotation reopened the chooser: $top", top.contains("Chooser", ignoreCase = true))
        assertEquals(0, counter("briefHolds"))
        TestScreen.shell("input keyevent KEYCODE_HOME")
        assertTrue("held after rotate+cancel", waitForLock(6_000) != null)
    }

    /** Picked, out and back, out again: the hold ends by itself about a minute after the share. */
    @Test
    fun pickedReturnThenBackgroundEndsAtTheMinute() {
        // Back well inside the delay, so the return itself owes no lock.
        entry.autoLock().delayMs = 5_000
        val t0 = System.currentTimeMillis()
        val (_, s) = chooser(); pick(s)
        TestScreen.shell("input keyevent KEYCODE_HOME"); Thread.sleep(2_000)
        bringBack(); Thread.sleep(2_000)
        log("back in Obscura: ${counters()} locked=${locked()}")
        TestScreen.shell("input keyevent KEYCODE_HOME")
        val took = waitForLock(ShareGrants.HOLD_MS + 15_000)
        val sinceShare = System.currentTimeMillis() - t0
        log("picked/return/background: lockedAt=${sinceShare}ms since share ${counters()}")
        assertTrue("never locked", took != null)
        assertTrue("locked at $sinceShare ms, expected about ${ShareGrants.HOLD_MS}", sinceShare in (ShareGrants.HOLD_MS - 2_000)..(ShareGrants.HOLD_MS + 8_000))
        assertEquals(0, counter("briefHolds"))
    }

    /**
     * Picked, away past the auto-lock delay, then back in Obscura and using it: the lock owed
     * is still pending behind the brief hold, so it lands in front of the user at the minute.
     */
    @Test
    fun backInObscuraAfterTheDelayDoesNotLockInTheUsersFace() {
        val t0 = System.currentTimeMillis()
        val (_, s) = chooser(); pick(s)
        TestScreen.shell("input keyevent KEYCODE_HOME"); Thread.sleep(4_000)
        bringBack()
        val atReturn = "${counters()} locked=${locked()}"
        log("returned after delay: $atReturn")
        val took = waitForLock(ShareGrants.HOLD_MS + 5_000)
        val resumed = TestScreen.shell("dumpsys activity activities").lineSequence().filter { "ResumedActivity" in it }.joinToString(" | ")
        log("foreground lock: lockedAt=${System.currentTimeMillis() - t0}ms after share, resumed=$resumed")
        // The user was away 4 s with a 1 s delay, so the lock was due: it should either happen
        // on return or not at all; a lock a minute later while in the foreground is the bug.
        assertTrue("vault locked in the foreground ${System.currentTimeMillis() - t0}ms after the share, " +
            "with the user in Obscura (state at return: $atReturn)", took == null || took < 2_000)
    }

    /** An import-style hard hold keeps the vault open in the background, as before. */
    @Test
    fun hardHoldStillKeepsTheVaultOpenInTheBackground() {
        instrumentation.runOnMainSync { entry.autoLock().hold() }
        try {
            TestScreen.shell("input keyevent KEYCODE_HOME")
            Thread.sleep(5_000)
            assertFalse("hard hold did not keep the vault open in the background", locked())
            assertTrue(entry.autoLock().isLockDeferred)
        } finally {
            instrumentation.runOnMainSync { entry.autoLock().release() }
        }
        assertTrue("lock owed did not land when the hard hold ended", waitForLock(2_000) != null)
    }

    /** Hard hold and a picked share, screen off: hold wins; on release the screen lock lands at once. */
    @Test
    fun hardHoldPlusShareThenScreenOff() {
        instrumentation.runOnMainSync { entry.autoLock().hold() }
        val (_, s) = chooser(); pick(s)
        TestScreen.shell("input keyevent KEYCODE_HOME")
        TestScreen.sleep()
        Thread.sleep(2_000)
        val whileHeld = locked()
        log("screen off under hard hold: locked=$whileHeld ${counters()}")
        instrumentation.runOnMainSync { entry.autoLock().release() }
        val took = waitForLock(2_000)
        TestScreen.wake()
        log("after release: lockedAfter=$took ${counters()}")
        assertFalse("hard hold did not hold through screen off", whileHeld)
        assertTrue("screen-off lock did not land when the hard hold ended (brief hold still up)", took != null)
        assertEquals(0, counter("briefHolds"))
    }

    /** A picked share's link still reads in the background, and stops the moment the screen goes off. */
    @Test
    fun linkReadableInBackgroundButNotAfterScreenOff() {
        var intent: Intent? = null
        instrumentation.runOnMainSync { intent = entry.shareGrants().intent(listOf(beach())) }
        val sender = intent!!.getParcelableExtra("android.intent.extra.CHOOSER_RESULT_INTENT_SENDER", IntentSender::class.java)
            ?: intent!!.getParcelableExtra(Intent.EXTRA_CHOSEN_COMPONENT_INTENT_SENDER, IntentSender::class.java)!!
        val send = intent!!.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        val uri = send.clipData!!.getItemAt(0).uri
        pick(sender)
        TestScreen.shell("input keyevent KEYCODE_HOME")
        Thread.sleep(4_000)
        val cr = instrumentation.targetContext.contentResolver
        val bg = runCatching { cr.openInputStream(uri)!!.use { it.readBytes().size } }.getOrNull()
        log("background read: $bg")
        assertTrue("picked link unreadable in background", (bg ?: 0) > 0)
        TestScreen.sleep()
        Thread.sleep(1_000)
        val dark = runCatching { cr.openInputStream(uri)!!.use { it.readBytes().size } }.getOrNull()
        TestScreen.wake()
        log("read after screen off: $dark")
        assertEquals("link still readable with the screen off", null, dark)
    }
}
