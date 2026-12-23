package com.watchbridge.classic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ClassicTest {

    @Test
    fun parsesPhonebookCards() {
        val vcf = """
            BEGIN:VCARD
            VERSION:3.0
            FN:Main Gate Villa 52
            N:;Main Gate Villa 52;;;
            TEL;TYPE=CELL:+971 50 123 4567
            item1.EMAIL;type=INTERNET:gate@example.com
            END:VCARD
            BEGIN:VCARD
            VERSION:2.1
            N;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:=D8=A3=D8=AD=D9=85=D8=AF;;;;
            TEL;CELL:050 765 4321
            END:VCARD
        """.trimIndent().replace("\n", "\r\n")
        val cards = VCard.parseAll(vcf)
        assertEquals(2, cards.size)
        assertEquals("Main Gate Villa 52", cards[0].name)
        assertEquals(listOf("+971 50 123 4567"), cards[0].phones)
        assertEquals(listOf("gate@example.com"), cards[0].emails)
        assertEquals("أحمد", cards[1].name)
    }

    @Test
    fun parsesCallHistory() {
        val vcf = "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:\r\nTEL:+97150\r\n 1234567\r\n" +
            "X-IRMC-CALL-DATETIME;TYPE=MISSED:20261213T101500\r\nEND:VCARD\r\n"
        val card = VCard.parseAll(vcf).single()
        assertEquals("MISSED", card.callType)
        assertEquals("20261213T101500", card.callTime)
        assertEquals(listOf("+971501234567"), card.phones)
        assertEquals("", card.name)
    }

    @Test
    fun matchesNumbersAcrossFormats() {
        assertEquals(Phonebook.numberKey("+971 50 123 4567"), Phonebook.numberKey("050-123-4567"))
        assertNull(Phonebook.numberKey("123"))
    }

    @Test
    fun obexHeadersRoundTrip() {
        val out = ByteArrayOutputStream()
        ObexSession.encode(ObexSession.Header(ObexSession.NAME, "outbox"), out)
        ObexSession.encode(ObexSession.Header(ObexSession.TYPE, "x-bt/message"), out)
        ObexSession.encode(ObexSession.Header(ObexSession.CONNECTION_ID, 7L), out)
        val headers = ObexSession.decode(out.toByteArray())
        assertEquals("outbox", headers[0].value)
        assertArrayEquals("x-bt/message\u0000".toByteArray(), headers[1].value as ByteArray)
        assertEquals(7L, headers[2].value)
    }

    @Test
    fun getFollowsContinueResponses() {
        // Two response packets: Continue with a body, then Success with the end of the body
        fun packet(code: Int, id: Int, data: String): ByteArray {
            val h = ByteArrayOutputStream()
            ObexSession.encode(ObexSession.Header(id, data.toByteArray()), h)
            val len = 3 + h.size()
            return byteArrayOf(code.toByte(), (len shr 8).toByte(), len.toByte()) + h.toByteArray()
        }
        val input = ByteArrayInputStream(
            packet(ObexSession.CONTINUE, ObexSession.BODY, "BEGIN:") + packet(ObexSession.SUCCESS, ObexSession.END_OF_BODY, "VCARD")
        )
        val sent = ByteArrayOutputStream()
        val body = ObexSession(input, sent).get("telecom/pb.vcf", "x-bt/phonebook")
        assertEquals("BEGIN:VCARD", String(body))
        assertEquals(0x83, sent.toByteArray()[0].toInt() and 0xFF)
    }

    @Test
    fun messageEnvelopeCountsBodyBytes() {
        val message = MessageSender.bMessage("+971501234567", "Ali", "Hi 👋")
        val body = "BEGIN:MSG\r\nHi 👋\r\nEND:MSG\r\n"
        assert(message.contains("LENGTH:${body.toByteArray().size}\r\n"))
        assert(message.contains("TEL:+971501234567\r\n"))
    }
}
