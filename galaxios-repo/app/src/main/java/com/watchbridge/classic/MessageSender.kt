package com.watchbridge.classic

import android.content.Context
import android.util.Log

/**
 * Sends a text through the iPhone's Messages app over Message Access (MAP), the way a car
 * sends one: the iPhone decides between iMessage and SMS and the message shows up in its
 * conversation. The iPhone asks once whether to allow it ("Show Notifications" under the
 * watch in Settings > Bluetooth).
 */
object MessageSender {

    private const val TAG = "MessageSender"

    /** [to] is a phone number or an email address. */
    suspend fun send(context: Context, to: String, name: String, text: String) {
        val message = bMessage(to, name, text).toByteArray(Charsets.UTF_8)
        ClassicLink.session(context, ClassicLink.MESSAGE_SERVICE, ClassicLink.MESSAGE_TARGET, timeoutMillis = 30_000) {
            it.setPath("telecom")
            it.setPath("msg")
            // Charset 0x14: 1 = UTF-8
            it.put("outbox", "x-bt/message", ObexSession.parameters(0x14 to ObexSession.u8(1)), message)
        }
        Log.i(TAG, "Sent ${text.length} characters")
    }

    /** The message envelope of the MAP spec. */
    fun bMessage(to: String, name: String, text: String): String {
        val body = text.replace("\r\n", "\n").replace("\n", "\r\n")
        val msg = "BEGIN:MSG\r\n$body\r\nEND:MSG\r\n"
        val address = if ('@' in to) "EMAIL:$to" else "TEL:$to"
        return buildString {
            append("BEGIN:BMSG\r\n")
            append("VERSION:1.0\r\n")
            append("STATUS:READ\r\n")
            append("TYPE:SMS_GSM\r\n")
            append("FOLDER:telecom/msg/outbox\r\n")
            append("BEGIN:BENV\r\n")
            append("BEGIN:VCARD\r\n")
            append("VERSION:2.1\r\n")
            append("FN:${name.replace("\r", "").replace("\n", " ")}\r\n")
            append("N:${name.replace("\r", "").replace("\n", " ")}\r\n")
            append("$address\r\n")
            append("END:VCARD\r\n")
            append("BEGIN:BBODY\r\n")
            append("CHARSET:UTF-8\r\n")
            append("LENGTH:${msg.toByteArray(Charsets.UTF_8).size}\r\n")
            append(msg)
            append("END:BBODY\r\n")
            append("END:BENV\r\n")
            append("END:BMSG\r\n")
        }
    }

    /** Checks the iPhone lets the watch in, without sending anything: lists its message folders. */
    suspend fun check(context: Context): String =
        ClassicLink.session(context, ClassicLink.MESSAGE_SERVICE, ClassicLink.MESSAGE_TARGET, timeoutMillis = 30_000) {
            it.setPath("telecom")
            it.setPath("msg")
            String(it.get(null, "x-obex/folder-listing"), Charsets.UTF_8)
        }
}
