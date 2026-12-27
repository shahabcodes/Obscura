package com.shahaabapps.obscura.media

import org.junit.Assert.assertEquals
import org.junit.Test

class VolumeCurveTest {
    @Test
    fun zeroIsSilentAndFullIsFull() {
        assertEquals(0f, VolumeCurve.gain(0f), 0f)
        assertEquals(1f, VolumeCurve.gain(1f), 0f)
    }

    @Test
    fun halfwayIsAQuarterOfTheSignal() {
        assertEquals(0.25f, VolumeCurve.gain(0.5f), 1e-6f)
    }

    @Test
    fun outOfRangeOrUnreadableLevelsAreKeptSafe() {
        assertEquals(1f, VolumeCurve.level(Float.NaN), 0f)
        assertEquals(0f, VolumeCurve.level(-3f), 0f)
        assertEquals(1f, VolumeCurve.level(7f), 0f)
        assertEquals(1f, VolumeCurve.gain(2f), 0f)
    }

    @Test
    fun percentRounds() {
        assertEquals(0, VolumeCurve.percent(0f))
        assertEquals(35, VolumeCurve.percent(0.35f))
        assertEquals(100, VolumeCurve.percent(1f))
    }
}
