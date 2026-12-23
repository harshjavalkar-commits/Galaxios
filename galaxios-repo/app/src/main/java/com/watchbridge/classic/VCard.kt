package com.watchbridge.classic

import java.io.ByteArrayOutputStream
import java.util.Base64

/** The parts of a vCard (2.1 or 3.0) that the phonebook and call history need. */
data class VCard(
    val name: String,
    val phones: List<String>,
    val emails: List<String>,
    val photo: ByteArray?,
    /** Call history only: "MISSED", "RECEIVED" or "DIALED", and when, as yyyyMMddTHHmmss. */
    val callType: String?,
    val callTime: String?
) {
    companion object {
        fun parseAll(text: String): List<VCard> {
            // Unfold: a line starting with a space or tab continues the one before
            val lines = text.replace("\r\n", "\n").replace(Regex("\n[ \t]"), "").split("\n")
            val cards = mutableListOf<VCard>()
            var props: MutableList<Pair<String, String>>? = null
            var i = 0
            while (i < lines.size) {
                var line = lines[i++]
                // vCard 2.1 quoted-printable lines end in "=" when they continue
                if (line.contains("QUOTED-PRINTABLE", ignoreCase = true)) {
                    while (line.endsWith("=") && i < lines.size) line = line.dropLast(1) + lines[i++]
                }
                // vCard 2.1 base64 photos continue on lines without a property name, until a blank one
                if (line.startsWith("PHOTO", ignoreCase = true) && !line.contains("VALUE=URI", ignoreCase = true)) {
                    while (i < lines.size && lines[i].isNotBlank() && !lines[i].contains(':')) line += lines[i++].trim()
                }
                when {
                    line.equals("BEGIN:VCARD", ignoreCase = true) -> props = mutableListOf()
                    line.equals("END:VCARD", ignoreCase = true) -> {
                        props?.let { cards += build(it) }
                        props = null
                    }
                    else -> {
                        val colon = line.indexOf(':')
                        if (colon > 0) props?.add(line.substring(0, colon) to line.substring(colon + 1))
                    }
                }
            }
            return cards
        }

        private fun build(props: List<Pair<String, String>>): VCard {
            var fn = ""
            var n = ""
            val phones = mutableListOf<String>()
            val emails = mutableListOf<String>()
            var photo: ByteArray? = null
            var callType: String? = null
            var callTime: String? = null
            for ((head, raw) in props) {
                val parts = head.split(';')
                // Grouped properties ("item1.TEL") keep the name after the dot
                val key = parts[0].substringAfterLast('.').uppercase()
                val params = parts.drop(1)
                val value = decode(raw, params)
                when (key) {
                    "FN" -> fn = unescape(value)
                    "N" -> n = value.split(';').let { p ->
                        listOfNotNull(p.getOrNull(1), p.getOrNull(2), p.getOrNull(0))
                            .map(::unescape).filter { it.isNotBlank() }.joinToString(" ")
                    }
                    "TEL" -> value.trim().takeIf { it.isNotEmpty() }?.let { phones += it }
                    "EMAIL" -> value.trim().takeIf { it.isNotEmpty() }?.let { emails += it }
                    "PHOTO" -> if (params.none { it.contains("URI", ignoreCase = true) }) {
                        photo = runCatching { Base64.getMimeDecoder().decode(raw.trim()) }.getOrNull()
                    }
                    "X-IRMC-CALL-DATETIME" -> {
                        callType = params.map { it.substringAfter('=').uppercase() }
                            .firstOrNull { it in setOf("MISSED", "RECEIVED", "DIALED") }
                        callTime = value.trim()
                    }
                }
            }
            return VCard(fn.ifBlank { n }, phones, emails, photo, callType, callTime)
        }

        private fun decode(value: String, params: List<String>): String {
            if (params.none { it.contains("QUOTED-PRINTABLE", ignoreCase = true) }) return value
            val out = ByteArrayOutputStream()
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '=' && i + 2 < value.length) {
                    val hex = value.substring(i + 1, i + 3).toIntOrNull(16)
                    if (hex != null) {
                        out.write(hex)
                        i += 3
                        continue
                    }
                }
                out.write(c.code)
                i++
            }
            return out.toString(Charsets.UTF_8.name())
        }

        private fun unescape(value: String) = value
            .replace("\\n", " ").replace("\\N", " ")
            .replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\")
            .trim()
    }

    override fun equals(other: Any?) = other is VCard && name == other.name && phones == other.phones &&
        callType == other.callType && callTime == other.callTime
    override fun hashCode() = name.hashCode() * 31 + phones.hashCode()
}
