package com.watchbridge.phone

import org.junit.Assert.assertEquals
import org.junit.Test

class SharingTest {
    @Test
    fun fileMessageLayout() {
        val message = Sharing.fileMessage("b.jpg", "image/jpeg", byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        val length = (message[1].toInt() and 0xFF) or ((message[2].toInt() and 0xFF) shl 8)
        val header = org.json.JSONObject(String(message, 3, length))
        assertEquals('F'.code.toByte(), message[0])
        assertEquals("b.jpg", header.getString("name"))
        assertEquals("image/jpeg", header.getString("type"))
        assertEquals(3 + length + 2, message.size)
        assertEquals(0xD8.toByte(), message.last())
    }
}
