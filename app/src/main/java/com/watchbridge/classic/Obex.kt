package com.watchbridge.classic

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.UUID

/**
 * A small OBEX client: the file exchange protocol the iPhone's phonebook (PBAP) and messages
 * (MAP) speak to car kits over classic Bluetooth. Written from the IrDA OBEX 1.5 spec; only
 * what those two profiles use: Connect, Get, Put, SetPath and Disconnect.
 */
class ObexSession(private val input: InputStream, private val output: OutputStream) {

    class Header(val id: Int, val value: Any)

    class Response(val code: Int, val headers: List<Header>) {
        val isSuccess get() = code == SUCCESS
        fun bytes(id: Int): ByteArray? = headers.firstOrNull { it.id == id }?.value as? ByteArray
        fun int(id: Int): Long? = headers.firstOrNull { it.id == id }?.value as? Long
    }

    class ObexException(message: String, val code: Int = 0) : IOException(message) {
        /** Unauthorized or Forbidden: the iPhone hasn't allowed the watch this yet. */
        val isRefused get() = code == 0xC1 || code == 0xC3
    }

    /** What the iPhone accepts per packet; the Connect response may lower it. */
    private var maxPacket = 0xFFFF - 1
    private var connectionId: Long? = null

    fun connect(target: UUID) {
        val body = ByteBuffer.allocate(4).put(0x10).put(0).putShort(MAX_PACKET.toShort()).array()
        val response = request(CONNECT, listOf(Header(TARGET, target.toBytes())), prefix = body, connect = true)
        if (!response.isSuccess) throw ObexException("Connect refused: 0x%02x".format(response.code), response.code)
        connectionId = response.int(CONNECTION_ID)
    }

    /** Into [name], or up to the parent with an empty name, or to the root with null. */
    fun setPath(name: String?) {
        val flags = if (name == "") 0x03 else 0x02 // up (with "don't create"), or don't create
        val headers = if (name.isNullOrEmpty()) {
            if (name == null) listOf(Header(NAME, "")) else emptyList()
        } else listOf(Header(NAME, name))
        val response = request(SETPATH, withConnection(headers), prefix = byteArrayOf(flags.toByte(), 0))
        if (!response.isSuccess) throw ObexException("SetPath $name refused: 0x%02x".format(response.code))
    }

    fun get(name: String?, type: String?, parameters: ByteArray? = null): ByteArray {
        val headers = buildList {
            if (name != null) add(Header(NAME, name))
            if (type != null) add(Header(TYPE, type))
            if (parameters != null) add(Header(APP_PARAMETERS, parameters))
        }
        val body = ByteArrayOutputStream()
        var response = request(GET or FINAL, withConnection(headers))
        while (true) {
            response.bytes(BODY)?.let(body::write)
            response.bytes(END_OF_BODY)?.let(body::write)
            if (response.code != CONTINUE) break
            response = request(GET or FINAL, withConnection(emptyList()))
        }
        if (!response.isSuccess) throw ObexException("Get $name refused: 0x%02x".format(response.code))
        return body.toByteArray()
    }

    /** Returns the response, whose headers may carry what the server named the object. */
    fun put(name: String?, type: String?, parameters: ByteArray?, content: ByteArray): Response {
        val first = buildList {
            if (name != null) add(Header(NAME, name))
            if (type != null) add(Header(TYPE, type))
            add(Header(LENGTH, content.size.toLong()))
            if (parameters != null) add(Header(APP_PARAMETERS, parameters))
        }
        var headers = withConnection(first)
        var offset = 0
        // Room for the body in each packet: 3 for the packet head, 3 for the body header
        while (true) {
            val used = 3 + headers.sumOf { encodedSize(it) } + 3
            val chunk = minOf(maxPacket - used, content.size - offset).coerceAtLeast(0)
            val last = offset + chunk >= content.size
            val bodyHeader = Header(if (last) END_OF_BODY else BODY, content.copyOfRange(offset, offset + chunk))
            val response = request(if (last) PUT or FINAL else PUT, headers + bodyHeader)
            offset += chunk
            if (last) {
                if (!response.isSuccess) throw ObexException("Put $name refused: 0x%02x".format(response.code))
                return response
            }
            if (response.code != CONTINUE) throw ObexException("Put $name stopped: 0x%02x".format(response.code))
            headers = withConnection(emptyList())
        }
    }

    fun disconnect() {
        runCatching { request(DISCONNECT, withConnection(emptyList())) }
    }

    private fun withConnection(headers: List<Header>) =
        connectionId?.let { listOf(Header(CONNECTION_ID, it)) + headers } ?: headers

    private fun request(opcode: Int, headers: List<Header>, prefix: ByteArray = ByteArray(0), connect: Boolean = false): Response {
        val packet = ByteArrayOutputStream()
        headers.forEach { encode(it, packet) }
        val length = 3 + prefix.size + packet.size()
        if (length > maxPacket) throw ObexException("Packet too large: $length")
        output.write(byteArrayOf(opcode.toByte(), (length shr 8).toByte(), length.toByte()))
        output.write(prefix)
        packet.writeTo(output)
        output.flush()
        return read(connect)
    }

    private fun read(connect: Boolean): Response {
        val head = readFully(3)
        val code = head[0].toInt() and 0xFF
        val length = ((head[1].toInt() and 0xFF) shl 8) or (head[2].toInt() and 0xFF)
        val rest = readFully(length - 3)
        var at = 0
        if (connect) {
            if (rest.size >= 4) {
                val theirMax = ((rest[2].toInt() and 0xFF) shl 8) or (rest[3].toInt() and 0xFF)
                if (theirMax in 255 until maxPacket) maxPacket = theirMax
            }
            at = 4
        }
        return Response(code, decode(rest, at))
    }

    private fun readFully(count: Int): ByteArray {
        val buffer = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(buffer, read, count - read)
            if (n < 0) throw ObexException("Connection closed")
            read += n
        }
        return buffer
    }

    companion object {
        const val CONNECT = 0x80
        const val DISCONNECT = 0x81
        const val PUT = 0x02
        const val GET = 0x03
        const val SETPATH = 0x85
        const val FINAL = 0x80

        const val CONTINUE = 0x90
        const val SUCCESS = 0xA0

        const val NAME = 0x01
        const val TYPE = 0x42
        const val LENGTH = 0xC3
        const val TARGET = 0x46
        const val BODY = 0x48
        const val END_OF_BODY = 0x49
        const val WHO = 0x4A
        const val APP_PARAMETERS = 0x4C
        const val CONNECTION_ID = 0xCB

        /** What the watch accepts per packet. */
        const val MAX_PACKET = 0x3FFE

        fun UUID.toBytes(): ByteArray =
            ByteBuffer.allocate(16).putLong(mostSignificantBits).putLong(leastSignificantBits).array()

        /** Header kinds, from the top two bits of the id. */
        fun encode(header: Header, out: ByteArrayOutputStream) {
            out.write(header.id)
            when (header.id and 0xC0) {
                0x00 -> { // Unicode text, ending in a 0 character
                    val text = header.value as String
                    val bytes = if (text.isEmpty() && header.id == NAME) ByteArray(0)
                    else (text + "\u0000").toByteArray(Charsets.UTF_16BE)
                    writeLength(out, 3 + bytes.size)
                    out.write(bytes)
                }
                0x40 -> {
                    val bytes = when (val v = header.value) {
                        is ByteArray -> v
                        // Type is ASCII ending in a 0 byte
                        is String -> (v + "\u0000").toByteArray(Charsets.US_ASCII)
                        else -> error("Bad header value")
                    }
                    writeLength(out, 3 + bytes.size)
                    out.write(bytes)
                }
                0x80 -> out.write((header.value as Number).toInt())
                else -> {
                    val v = (header.value as Number).toLong()
                    out.write(byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte()))
                }
            }
        }

        fun encodedSize(header: Header): Int {
            val out = ByteArrayOutputStream()
            encode(header, out)
            return out.size()
        }

        private fun writeLength(out: ByteArrayOutputStream, length: Int) {
            out.write(length shr 8)
            out.write(length and 0xFF)
        }

        fun decode(data: ByteArray, start: Int = 0): List<Header> {
            val headers = mutableListOf<Header>()
            var at = start
            while (at < data.size) {
                val id = data[at].toInt() and 0xFF
                when (id and 0xC0) {
                    0x00, 0x40 -> {
                        if (at + 3 > data.size) break
                        val length = ((data[at + 1].toInt() and 0xFF) shl 8) or (data[at + 2].toInt() and 0xFF)
                        if (length < 3 || at + length > data.size) break
                        val bytes = data.copyOfRange(at + 3, at + length)
                        headers += if (id and 0xC0 == 0) {
                            Header(id, String(bytes, Charsets.UTF_16BE).trimEnd('\u0000'))
                        } else Header(id, bytes)
                        at += length
                    }
                    0x80 -> {
                        if (at + 2 > data.size) break
                        headers += Header(id, (data[at + 1].toLong() and 0xFF))
                        at += 2
                    }
                    else -> {
                        if (at + 5 > data.size) break
                        var v = 0L
                        for (i in 1..4) v = (v shl 8) or (data[at + i].toLong() and 0xFF)
                        headers += Header(id, v)
                        at += 5
                    }
                }
            }
            return headers
        }

        /** Application parameters: tag, length, value. */
        fun parameters(vararg entries: Pair<Int, ByteArray>): ByteArray {
            val out = ByteArrayOutputStream()
            for ((tag, value) in entries) {
                out.write(tag)
                out.write(value.size)
                out.write(value)
            }
            return out.toByteArray()
        }

        fun u8(v: Int) = byteArrayOf(v.toByte())
        fun u16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
        fun u64(v: Long) = ByteBuffer.allocate(8).putLong(v).array()
    }
}
