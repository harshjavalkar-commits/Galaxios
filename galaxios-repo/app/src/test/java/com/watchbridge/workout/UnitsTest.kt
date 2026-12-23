package com.watchbridge.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.Locale

class UnitsTest {
    @Before
    fun fixedNumbers() = Locale.setDefault(Locale.US)

    @Test
    fun `distances and heights`() {
        assertEquals("5.00", Units.KILOMETRES.distance(5000.0))
        assertEquals("3.11", Units.MILES.distance(5000.0))
        assertEquals(100, Units.KILOMETRES.height(100.0))
        assertEquals(328, Units.MILES.height(100.0))
    }

    @Test
    fun `pace on foot and speed on a bike`() {
        // 10 km/h
        val speed = 10_000.0 / 3600
        assertEquals("6'00\"", Units.KILOMETRES.rate(speed, Sport.RUN))
        assertEquals("9'39\"", Units.MILES.rate(speed, Sport.RUN))
        assertEquals("10.0", Units.KILOMETRES.rate(speed, Sport.RIDE))
        assertEquals("6.2", Units.MILES.rate(speed, Sport.RIDE))
        assertEquals("--'--\"", Units.MILES.rate(null, Sport.RUN))
        assertEquals("/mi", Units.MILES.rateUnit(Sport.RUN))
        assertEquals("km/h", Units.KILOMETRES.rateUnit(Sport.RIDE))
    }

    @Test
    fun `a split per mile`() {
        // 3.5 km in steady 1 m/s
        val points = (0..3500).map { WorkoutPoint(time = it, distance = it.toFloat()) }
        assertEquals(3, splitsOf(points, Units.KILOMETRES.metres).size)
        val miles = splitsOf(points, Units.MILES.metres)
        assertEquals(2, miles.size)
        miles.forEach { assertEquals(1609.0, it.toDouble(), 2.0) }
    }

    @Test
    fun `from the iPhone or the region`() {
        assertEquals(Units.MILES, Units.of("mi"))
        assertNull(Units.of(""))
        assertEquals(Units.MILES, Units.ofRegion(Locale.US))
        assertEquals(Units.KILOMETRES, Units.ofRegion(Locale.GERMANY))
    }
}
