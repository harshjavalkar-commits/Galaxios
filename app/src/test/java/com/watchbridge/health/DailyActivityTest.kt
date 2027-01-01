package com.watchbridge.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The same day is in GalaxiosTests.swift: change it on both sides only. */
class DailyActivityTest {
    private val midnight = 1_765_324_800L

    private fun record(type: HealthType, minute: Int, value: Double, seconds: Int = 300) =
        HealthRecord(type, midnight + minute * 60, midnight + minute * 60 + seconds, value)

    private fun day(rate: Double?) = DailyActivity.of(
        midnight, midnight + 86_400,
        listOf(-5 to 50.0, 0 to 6.0, 480 to 26.0, 600 to 16.0).map { record(HealthType.CALORIES, it.first, it.second) },
        listOf(
            record(HealthType.STEPS, -5, 600.0),
            record(HealthType.STEPS, 480, 550.0),
            record(HealthType.STEPS, 600, 200.0),
            record(HealthType.STEPS, 660, 30.0),
            record(HealthType.STEPS, 720, 40.0, seconds = 20)
        ),
        listOf(midnight + 483 * 60 to 3600, midnight - 7200 to 1800), rate
    )

    @Test
    fun aDay() {
        val day = day(0.02)
        assertEquals(30.0, day.move!!, 0.001)
        assertEquals(63, day.exercise)
        assertEquals(3, day.stand)
    }

    @Test
    fun nothingToGoBy() {
        assertNull(day(null).move)
        assertEquals(63, day(null).exercise)
        assertEquals(
            DailyActivity(null, 0, 0),
            DailyActivity.of(midnight, midnight + 86_400, emptyList(), emptyList(), emptyList(), null)
        )
    }

    @Test
    fun theDayClocksGoBack() {
        val long = DailyActivity.of(
            midnight, midnight + 90_000, emptyList(), listOf(record(HealthType.STEPS, 24 * 60 + 30, 550.0)), emptyList(), null
        )
        assertEquals(DailyActivity(null, 5, 1), long)
    }

    @Test
    fun rest() {
        assertEquals(1648.75, DailyActivity.restingPerDay(175.0, 70.0, true, 30), 0.01)
        assertNull(DailyActivity.restingRate(null, null))
        assertEquals(0.02, DailyActivity.restingRate(0.01, 1728.0)!!, 1e-9)
        assertEquals(0.022, DailyActivity.restingRate(0.022, 1728.0)!!, 1e-9)
        assertEquals(0.026, DailyActivity.restingRate(0.1, 1728.0)!!, 1e-9)
    }
}
