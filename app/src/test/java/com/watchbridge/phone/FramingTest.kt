package com.watchbridge.phone

import com.watchbridge.health.HealthGattServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The same example is in FramingTests (Swift). */
class FramingTest {
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    @Test
    fun splitsAndJoins() {
        val pieces = Framing.split("hello".toByteArray(), packetSize = 3)
        assertEquals(listOf("016865", "006c6c", "026f"), pieces.map(::hex))
        assertEquals(listOf("036869"), Framing.split("hi".toByteArray(), 20).map(::hex))
        val joiner = Framing.Joiner(100)
        assertNull(joiner.add(pieces[0]))
        assertNull(joiner.add(pieces[1]))
        assertArrayEquals("hello".toByteArray(), joiner.add(pieces[2]))
    }

    @Test
    fun largestGattMtuStillFitsTheAttributeLimit() {
        assertEquals(20, HealthGattServer.notificationPayloadSize(23))
        assertEquals(182, HealthGattServer.notificationPayloadSize(185))

        val message = ByteArray(1024) { it.toByte() }
        val pieces = Framing.split(message, HealthGattServer.notificationPayloadSize(517))
        assertEquals(listOf(512, 512, 3), pieces.map { it.size })

        val joiner = Framing.Joiner(message.size + 1)
        pieces.dropLast(1).forEach { assertNull(joiner.add(it)) }
        assertArrayEquals(message, joiner.add(pieces.last()))
    }

    @Test
    fun ignoresBrokenMessages() {
        val pieces = Framing.split("hello".toByteArray(), 3)
        val joiner = Framing.Joiner(4)
        assertNull(joiner.add(pieces[1]))
        pieces.forEach { assertNull(joiner.add(it)) }
        assertArrayEquals("hi".toByteArray(), joiner.add(Framing.split("hi".toByteArray(), 20)[0]))
    }
}
