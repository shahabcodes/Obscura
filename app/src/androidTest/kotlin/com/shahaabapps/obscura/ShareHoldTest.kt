package com.shahaabapps.obscura

import android.content.Intent
import android.content.IntentSender
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shahaabapps.obscura.vault.AutoLock
import com.shahaabapps.obscura.vault.VaultFile
import com.shahaabapps.obscura.vault.VaultState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * How long a share keeps the vault open. A share an app was picked for holds it open in the
 * background for the receiving app, but never with the screen off; a share cancelled in the
 * chooser lets go as soon as the user is back in Obscura.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ShareHoldTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private val entry get() = VideoLengthFixture.entry

    @Before
    fun setUp() {
        VideoLengthFixture.wipe()
        runBlocking { VideoLengthFixture.create() }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntilAtLeastOneExists(hasText("SEALED ON THIS PHONE", substring = true), 30_000)
        // Short enough that a lock owed to the timer shows up well inside the share's minute.
        entry.autoLock().delayMs = 1_000
    }

    @After
    fun tearDown() {
        TestScreen.wake()
        scenario?.close()
        entry.autoLock().delayMs = AutoLock.DEFAULT_DELAY_MS
        VideoLengthFixture.wipe()
    }

    private fun beach(): VaultFile = runBlocking {
        entry.session().openVault!!.database.files().observeAll().first().single { it.name == "beach.jpg" }
    }

    private fun locked() = entry.session().state.value is VaultState.Locked

    private fun waitForLock(timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (locked()) return true
            Thread.sleep(100)
        }
        return false
    }

    /** The share sheet, as the viewers build it, and the sender it tells when an app is picked. */
    private fun chooser(): Pair<Intent, IntentSender> {
        val intent = entry.shareGrants().intent(listOf(beach()))
        // createChooser files the sender under the chooser's own result key.
        val sender = intent.getParcelableExtra("android.intent.extra.CHOOSER_RESULT_INTENT_SENDER", IntentSender::class.java)
            ?: intent.getParcelableExtra(Intent.EXTRA_CHOSEN_COMPONENT_INTENT_SENDER, IntentSender::class.java)!!
        return intent to sender
    }

    @Test
    fun aPickedShareHoldsTheVaultInTheBackgroundButNotWithTheScreenOff() {
        val (_, picked) = chooser()
        // What the chooser does when an app is picked.
        picked.sendIntent(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext, 0, null, null, null)
        Thread.sleep(500)
        entry.autoLock().delayMs = 3_000

        // Away and back, as from the receiving app: a share nobody was picked for would let go
        // here, so only the pick keeps the hold past this point.
        TestScreen.shell("input keyevent KEYCODE_HOME")
        Thread.sleep(1_500)
        TestScreen.shell("am start -W -n com.shahaabapps.Obscura/com.shahaabapps.obscura.MainActivity")
        Thread.sleep(1_500)
        assertFalse(locked())

        TestScreen.shell("input keyevent KEYCODE_HOME")
        Thread.sleep(6_000)
        assertFalse("the receiving app's minute was cut short by the background timer", locked())

        TestScreen.sleep()
        assertTrue("the screen went off and the vault stayed open for the share", waitForLock(3_000))
    }

    @Test
    fun aShareCancelledInTheChooserLetsGoOnceBackInObscura() {
        val (intent, _) = chooser()
        scenario!!.onActivity { it.startActivity(intent) }
        // Long enough for the app to count as out of sight behind the chooser.
        Thread.sleep(2_500)
        TestScreen.shell("input keyevent KEYCODE_BACK")
        Thread.sleep(2_500)
        assertFalse(locked())

        TestScreen.shell("input keyevent KEYCODE_HOME")
        assertTrue("a cancelled share still held the vault open in the background", waitForLock(5_000))
    }
}
