package com.watchbridge.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class PhoneTimeTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun readsTheIPhonesClockAndZone() {
        // 2026-12-17 14:32:05 and a half, Thursday; UTC+4 with no daylight saving
        val time = bytes(0xEA, 0x07, 12, 17, 14, 32, 5, 4, 128, 0)
        val local = bytes(16, 0)
        val phone = PhoneTime.parse(time, local, readAt = 0)!!
        val expected = LocalDateTime.of(2026, 12, 17, 14, 32, 5).toInstant(ZoneOffset.UTC).toEpochMilli() + 500
        assertEquals(expected, phone.wall)
        assertEquals(240, phone.offsetMinutes)
    }

    @Test
    fun addsDaylightSavingAndHalfHourZones() {
        assertEquals(-5 * 60 + 60, PhoneTime.offset(bytes(-20, 4)))
        assertEquals(5 * 60 + 30, PhoneTime.offset(bytes(22, 0)))
        assertEquals(-3 * 60 - 30 + 60, PhoneTime.offset(bytes(-14, 4)))
    }

    @Test
    fun leavesOutWhatTheIPhoneDoesNotKnow() {
        assertNull(PhoneTime.offset(bytes(-128, 0)))
        assertNull(PhoneTime.offset(bytes(16, 255)))
        assertNull(PhoneTime.offset(null))
        assertNull(PhoneTime.parse(bytes(0, 0, 0, 0, 0, 0, 0, 0, 0, 0), null, readAt = 0))
        assertNull(PhoneTime.parse(bytes(0xEA, 0x07, 13, 1, 0, 0, 0), null, readAt = 0))
        assertNull(PhoneTime.parse(bytes(1, 2, 3), null, readAt = 0))
    }

    @Test
    fun worksWithoutTheZone() {
        val phone = PhoneTime.parse(bytes(0xEA, 0x07, 1, 2, 3, 4, 5), null, readAt = 7)!!
        assertNull(phone.offsetMinutes)
        assertEquals(7, phone.readAt)
    }
}
