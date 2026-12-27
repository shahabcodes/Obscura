package com.shahaabapps.obscura.ui.security

import com.shahaabapps.obscura.ui.security.SecurityState.NextStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityStateTest {
    private val good = SecurityState(pinOn = true, autoLockMs = 30_000, panicAvailable = true, panicLock = true, daysSinceBackup = 3)

    @Test
    fun nothingToDoIsAFullScore() {
        assertNull(good.nextStep)
        assertEquals(100, good.score)
        assertEquals("no sensor is not the user's fault", 100, good.copy(panicAvailable = false, panicLock = false).score)
    }

    @Test
    fun eachStepIsAskedForInOrderAndCosts() {
        val worst = good.copy(pinOn = false, autoLockMs = 300_000, panicLock = false, daysSinceBackup = null)
        assertEquals(NextStep.BACK_UP, worst.nextStep)
        assertEquals(NextStep.LOCK_SOONER, worst.copy(daysSinceBackup = 0).nextStep)
        assertEquals(NextStep.PANIC_LOCK, worst.copy(daysSinceBackup = 0, autoLockMs = 0).nextStep)
        assertEquals(NextStep.QUICK_UNLOCK, worst.copy(daysSinceBackup = 0, autoLockMs = 0, panicLock = true).nextStep)
        assertEquals(60, worst.score)
        listOf(good.copy(pinOn = false), good.copy(autoLockMs = 60_000), good.copy(panicLock = false), good.copy(daysSinceBackup = 31))
            .forEach { assertTrue("$it", it.score < 100 && it.nextStep != null) }
    }
}
