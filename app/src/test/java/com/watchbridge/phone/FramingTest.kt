package com.watchbridge.phone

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
    fun ignoresBrokenMessages() {
        val pieces = Framing.split("hello".toByteArray(), 3)
        val joiner = Framing.Joiner(4)
        assertNull(joiner.add(pieces[1]))
        pieces.forEach { assertNull(joiner.add(it)) }
        assertArrayEquals("hi".toByteArray(), joiner.add(Framing.split("hi".toByteArray(), 20)[0]))
    }
}
