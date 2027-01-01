package com.watchbridge.health

import org.junit.Assert.assertEquals
import org.junit.Test

class ConcernTest {
    @Test fun aMissedBeatIsNotVariability() {
        val heard = Sensors.heard(listOf(800, 820, 1500, 900, 880), listOf(0, 0, -1, 0, 0))
        assertEquals(listOf(800, 820, 0, 900, 880), heard)
        // 820 and 900 aren't neighbours: only the two steps of 20 count
        assertEquals(20f, Sensors.rmssd(heard), 0.01f)
        assertEquals(listOf(800, 820, 900, 880), Sensors.steady(heard))
        // A beat that was skipped, without the watch noticing
        assertEquals(20f, Sensors.rmssd(listOf(800, 820, 1640, 820, 800)), 0.01f)
        assertEquals(0f, Sensors.rmssd(emptyList()), 0f)
    }

    @Test fun watch4HasNoThermometer() {
        for (model in listOf("SM-R870", "SM-R865F", "SM-R890")) assertEquals(false, Sensors.hasThermometer(model))
        for (model in listOf("SM-R900", "SM-R960", "SM-L310")) assertEquals(true, Sensors.hasThermometer(model))
    }

    private val usual = List(20) { 30f }
    private val none = emptySet<Concern>()

    @Test
    fun ordinaryReadingsRaiseNothing() {
        assertEquals(none, Concern.of(72, 28f, usual, 97, night = false))
        assertEquals(none, Concern.of(null, null, usual, null, night = false))
        assertEquals(none, Concern.of(119, 30f, usual, 90, night = false))
        assertEquals(none, Concern.of(40, 30f, usual, 100, night = false))
    }

    @Test
    fun flagsPulseAndOxygenOutsideTheLimits() {
        assertEquals(setOf(Concern.HIGH_HEART), Concern.of(120, null, usual, null, night = false))
        assertEquals(setOf(Concern.LOW_HEART), Concern.of(39, null, usual, null, night = true))
        assertEquals(setOf(Concern.LOW_OXYGEN), Concern.of(60, null, usual, 89, night = true))
    }

    @Test
    fun stressIsJudgedAgainstTheWearersOwnUsual() {
        assertEquals(setOf(Concern.STRESS), Concern.of(80, 15f, usual, null, night = false))
        // Always low: that's how this heart beats
        assertEquals(none, Concern.of(80, 15f, List(20) { 16f }, null, night = false))
        // Well below usual, but still not high stress
        assertEquals(none, Concern.of(80, 35f, List(20) { 80f }, null, night = false))
        // Still learning, and asleep
        assertEquals(none, Concern.of(80, 15f, List(9) { 30f }, null, night = false))
        assertEquals(none, Concern.of(80, 15f, usual, null, night = true))
    }

    @Test
    fun alertsOnlyWhenTheSecondCheckAgrees() {
        val high = setOf(Concern.HIGH_HEART)
        val ten = 10 * 60_000L
        assertEquals(high, Concern.confirmed(high, high, ten, steps = 12))
        assertEquals(none, Concern.confirmed(high, none, ten, steps = 12))
        assertEquals(none, Concern.confirmed(none, high, ten, steps = 12))
        // Hours apart, or the clock went back
        assertEquals(none, Concern.confirmed(high, high, 60 * 60_000L, steps = 12))
        assertEquals(none, Concern.confirmed(high, high, -1, steps = 12))
    }

    @Test
    fun walkingExplainsAFastPulseButNotLowOxygen() {
        val both = setOf(Concern.HIGH_HEART, Concern.LOW_OXYGEN)
        val low = setOf(Concern.LOW_OXYGEN)
        assertEquals(low, Concern.confirmed(both, both, 600_000, steps = 800))
        assertEquals(low, Concern.confirmed(both, both, 600_000, steps = null))
        // The counter starts over when the watch restarts
        assertEquals(low, Concern.confirmed(both, both, 600_000, steps = -5000))
    }
}
