package com.watchbridge.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneBatteryTest {
    @Test
    fun `the level's direction says whether it is charging`() {
        val first = PhoneBattery(50)
        assertNull(first.charging)
        assertNull(first.at(50).charging)
        assertEquals(PhoneBattery(51, true), first.at(51))
        assertEquals(PhoneBattery(49, false), first.at(49))
        assertEquals(PhoneBattery(50, false), PhoneBattery(51, true).at(50))
    }

    @Test
    fun `the same level again keeps what the iPhone app said`() {
        assertEquals(PhoneBattery(50, true), PhoneBattery(50, true).at(50))
        assertEquals(PhoneBattery(50, false), PhoneBattery(50, false).at(50))
    }

    @Test
    fun `a low battery is fine while it charges`() {
        assertTrue(PhoneBattery(20).isLow)
        assertTrue(PhoneBattery(20, false).isLow)
        assertFalse(PhoneBattery(20, true).isLow)
        assertFalse(PhoneBattery(21).isLow)
    }

    @Test
    fun words() {
        assertNull(PhoneBattery(60).status)
        assertNull(PhoneBattery(100, false).status)
        assertEquals("Charging", PhoneBattery(60, true).status)
        assertEquals("Charged", PhoneBattery(100, true).status)
        assertEquals("iPhone battery 60 percent, charging", PhoneBattery(60, true).description)
        assertEquals("iPhone battery 60 percent", PhoneBattery(60).description)
    }
}
