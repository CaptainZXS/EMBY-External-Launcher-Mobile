package com.mediaremote.app.server

/** RFC 4648 Base64 helper compatible with API 24 and JVM unit tests. */
internal object ServerBase64 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun encode(input: ByteArray): String {
        val sb = StringBuilder((input.size + 2) / 3 * 4)
        var i = 0
        while (i + 2 < input.size) {
            val n = ((input[i].toInt() and 0xFF) shl 16) or
                ((input[i + 1].toInt() and 0xFF) shl 8) or (input[i + 2].toInt() and 0xFF)
            sb.append(ALPHABET[(n shr 18) and 0x3F])
            sb.append(ALPHABET[(n shr 12) and 0x3F])
            sb.append(ALPHABET[(n shr 6) and 0x3F])
            sb.append(ALPHABET[n and 0x3F])
            i += 3
        }
        val remaining = input.size - i
        if (remaining == 1) {
            val n = (input[i].toInt() and 0xFF) shl 16
            sb.append(ALPHABET[(n shr 18) and 0x3F])
            sb.append(ALPHABET[(n shr 12) and 0x3F]).append("==")
        } else if (remaining == 2) {
            val n = ((input[i].toInt() and 0xFF) shl 16) or ((input[i + 1].toInt() and 0xFF) shl 8)
            sb.append(ALPHABET[(n shr 18) and 0x3F])
            sb.append(ALPHABET[(n shr 12) and 0x3F])
            sb.append(ALPHABET[(n shr 6) and 0x3F]).append('=')
        }
        return sb.toString()
    }

    fun decode(input: String): ByteArray {
        val clean = input.trim().replace("\r", "").replace("\n", "")
        require(clean.length % 4 == 0) { "Invalid Base64 length" }
        val out = ByteArrayOutputStreamCompat(clean.length / 4 * 3)
        var i = 0
        while (i < clean.length) {
            val c0 = sextet(clean[i])
            val c1 = sextet(clean[i + 1])
            val c2 = if (clean[i + 2] == '=') -1 else sextet(clean[i + 2])
            val c3 = if (clean[i + 3] == '=') -1 else sextet(clean[i + 3])
            out.write((c0 shl 2) or (c1 shr 4))
            if (c2 >= 0) out.write(((c1 and 0x0F) shl 4) or (c2 shr 2))
            if (c3 >= 0) out.write(((c2 and 0x03) shl 6) or c3)
            i += 4
        }
        return out.toByteArray()
    }

    private fun sextet(c: Char): Int {
        val idx = ALPHABET.indexOf(c)
        require(idx >= 0) { "Invalid Base64 character" }
        return idx
    }

    private class ByteArrayOutputStreamCompat(initial: Int) {
        private val bytes = ByteArray(initial)
        private var size = 0
        fun write(b: Int) {
            if (size >= bytes.size) throw IndexOutOfBoundsException()
            bytes[size++] = (b and 0xFF).toByte()
        }
        fun toByteArray(): ByteArray = bytes.copyOf(size)
    }
}
