package com.masira.mineside.protocol

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/** Trame MineSide v1 : en-tête de 14 octets + payload (compressé zlib si flags bit0). */
object FrameCodec {
    data class Frame(val type: Int, val flags: Int, val seq: Int, val payload: ByteArray) {
        val compressed: Boolean get() = (flags and Protocol.FLAG_COMPRESSED) != 0

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Frame) return false
            return type == other.type && flags == other.flags && seq == other.seq && payload.contentEquals(other.payload)
        }

        override fun hashCode(): Int {
            var result = type
            result = 31 * result + flags
            result = 31 * result + seq
            result = 31 * result + payload.contentHashCode()
            return result
        }
    }

    fun encode(frame: Frame): ByteArray {
        val payload = frame.payload
        if (payload.size > Protocol.MAX_PAYLOAD) throw ProtocolException("Payload trop grand: ${payload.size}")
        if ((frame.flags and Protocol.FLAG_COMPRESSED.inv()) != 0) throw ProtocolException("Flags réservés utilisés: ${frame.flags}")
        val out = ByteArray(Protocol.HEADER_SIZE + payload.size)
        out[0] = 'C'.code.toByte()
        out[1] = 'S'.code.toByte()
        out[2] = Protocol.VERSION.toByte()
        out[3] = frame.type.toByte()
        out[4] = frame.flags.toByte()
        out[5] = 0
        putI32(out, 6, frame.seq)
        putI32(out, 10, payload.size)
        System.arraycopy(payload, 0, out, Protocol.HEADER_SIZE, payload.size)
        return out
    }

    @Throws(IOException::class)
    fun read(input: InputStream): Frame? {
        val header = ByteArray(Protocol.HEADER_SIZE)
        val n = readUpTo(input, header, 0, header.size)
        if (n == 0) return null
        if (n < header.size) throw EOFException("Trame tronquée (en-tête $n/${header.size})")
        if (header[0].toInt() != 'C'.code || header[1].toInt() != 'S'.code) throw ProtocolException("Magic invalide")
        val version = header[2].toInt() and 0xFF
        if (version != Protocol.VERSION) throw ProtocolException("Version de protocole non supportée: $version")
        val type = header[3].toInt() and 0xFF
        val flags = header[4].toInt() and 0xFF
        if ((flags and Protocol.FLAG_COMPRESSED.inv()) != 0) throw ProtocolException("Flags réservés utilisés: $flags")
        val seq = getI32(header, 6)
        val length = getI32(header, 10)
        if (length < 0 || length > Protocol.MAX_PAYLOAD) throw ProtocolException("Taille de trame invalide: $length")
        val raw = ByteArray(length)
        val got = readUpTo(input, raw, 0, length)
        if (got < length) throw EOFException("Trame tronquée (payload $got/$length)")
        val payload = if ((flags and Protocol.FLAG_COMPRESSED) != 0) inflate(raw) else raw
        return Frame(type, flags, seq, payload)
    }

    fun compressIfUseful(type: Int, seq: Int, payload: ByteArray, threshold: Int = 256): Frame {
        if (payload.size > threshold) {
            val compressed = deflate(payload)
            if (compressed.size < payload.size) return Frame(type, Protocol.FLAG_COMPRESSED, seq, compressed)
        }
        return Frame(type, 0, seq, payload)
    }

    fun deflate(data: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_SPEED)
        try {
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream(minOf(data.size, 8192))
            val buf = ByteArray(4096)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    fun inflate(compressed: ByteArray): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream(1024)
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val n: Int = try {
                    inflater.inflate(buf)
                } catch (e: DataFormatException) {
                    throw ProtocolException("Payload zlib invalide", e)
                }
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw ProtocolException("Payload zlib incomplet")
                }
                if (out.size() + n > Protocol.MAX_DECOMPRESSED) throw ProtocolException("Payload décompressé trop grand")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    @Throws(IOException::class)
    private fun readUpTo(input: InputStream, buf: ByteArray, off: Int, len: Int): Int {
        var total = 0
        while (total < len) {
            val n = input.read(buf, off + total, len - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun putI32(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value ushr 24).toByte()
        out[offset + 1] = (value ushr 16).toByte()
        out[offset + 2] = (value ushr 8).toByte()
        out[offset + 3] = value.toByte()
    }

    private fun getI32(input: ByteArray, offset: Int): Int =
        ((input[offset].toInt() and 0xFF) shl 24) or
            ((input[offset + 1].toInt() and 0xFF) shl 16) or
            ((input[offset + 2].toInt() and 0xFF) shl 8) or
            (input[offset + 3].toInt() and 0xFF)

    fun hex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(Character.forDigit((b.toInt() ushr 4) and 0xF, 16))
            sb.append(Character.forDigit(b.toInt() and 0xF, 16))
        }
        return sb.toString()
    }

    fun unhex(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        return out
    }
}
