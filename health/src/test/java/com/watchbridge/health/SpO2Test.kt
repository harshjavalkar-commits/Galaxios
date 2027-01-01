package com.watchbridge.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpO2Test {

    @Test
    fun spo2ZonesAndGaugePositionsAlignWithClinicalThresholds() {
        assertEquals(SpO2Zone.NORMAL, spo2ZoneOf(98))
        assertEquals(SpO2Zone.NORMAL, spo2ZoneOf(95))
        assertEquals(SpO2Zone.BORDERLINE, spo2ZoneOf(94))
        assertEquals(SpO2Zone.BORDERLINE, spo2ZoneOf(90))
        assertEquals(SpO2Zone.LOW, spo2ZoneOf(88))

        assertTrue(spo2BarPosition(85) < 1f / 3f)
        assertTrue(spo2BarPosition(92) in (1f / 3f)..(2f / 3f))
        assertTrue(spo2BarPosition(98) > 2f / 3f)
    }
}
