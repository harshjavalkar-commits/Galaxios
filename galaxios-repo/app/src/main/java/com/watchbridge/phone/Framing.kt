package com.watchbridge.phone

import java.io.ByteArrayOutputStream

/**
 * Cuts a message into pieces that fit one Bluetooth packet, and joins them again. The first byte
 * of a piece says whether the message starts or ends with it. Must match Framing.swift.
 */
object Framing {
    private const val FIRST = 1
    private const val LAST = 2

    fun split(message: ByteArray, packetSize: Int): List<ByteArray> {
        val room = (packetSize - 1).coerceAtLeast(1)
        val count = ((message.size + room - 1) / room).coerceAtLeast(1)
        return List(count) { index ->
            var flags = 0
            if (index == 0) flags = flags or FIRST
            if (index == count - 1) flags = flags or LAST
            val from = index * room
            byteArrayOf(flags.toByte()) + message.copyOfRange(from, minOf(from + room, message.size))
        }
    }

    /** Not thread-safe: the caller feeds it pieces in order. */
    class Joiner(private val maxSize: Int) {
        private var buffer: ByteArrayOutputStream? = null

        /** The whole message once its last piece is in. */
        fun add(piece: ByteArray): ByteArray? {
            if (piece.isEmpty()) return null
            val flags = piece[0].toInt()
            if (flags and FIRST != 0) buffer = ByteArrayOutputStream()
            // Joined in the middle, or far too long: wait for the next message
            val current = buffer ?: return null
            if (current.size() + piece.size > maxSize) {
                buffer = null
                return null
            }
            current.write(piece, 1, piece.size - 1)
            if (flags and LAST == 0) return null
            buffer = null
            return current.toByteArray()
        }

        fun reset() {
            buffer = null
        }
    }
}
