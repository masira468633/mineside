package com.masira.mineside.protocol

/** Lecture de payload binaire avec contrôles de bornes. Miroir de PayloadReader.java. */
class PayloadReader(private val data: ByteArray) {
    private var pos = 0

    fun remaining(): Int = data.size - pos

    private fun need(count: Int) {
        if (count < 0 || pos + count > data.size) {
            throw ProtocolException("Payload tronqué (besoin $count octets, reste ${remaining()})")
        }
    }

    fun readU8(): Int {
        need(1)
        return data[pos++].toInt() and 0xFF
    }

    fun readBool(): Boolean {
        val v = readU8()
        if (v > 1) throw ProtocolException("Booléen invalide: $v")
        return v == 1
    }

    fun readI16(): Int {
        need(2)
        val hi = data[pos++].toInt() and 0xFF
        val lo = data[pos++].toInt() and 0xFF
        return ((hi shl 8) or lo).toShort().toInt()
    }

    fun readU16(): Int {
        need(2)
        val hi = data[pos++].toInt() and 0xFF
        val lo = data[pos++].toInt() and 0xFF
        return (hi shl 8) or lo
    }

    fun readI32(): Int {
        need(4)
        val v = ((data[pos].toInt() and 0xFF) shl 24) or
            ((data[pos + 1].toInt() and 0xFF) shl 16) or
            ((data[pos + 2].toInt() and 0xFF) shl 8) or
            (data[pos + 3].toInt() and 0xFF)
        pos += 4
        return v
    }

    fun readI64(): Long {
        val hi = readI32().toLong() and 0xFFFFFFFFL
        val lo = readI32().toLong() and 0xFFFFFFFFL
        return (hi shl 32) or lo
    }

    fun readF32(): Float = java.lang.Float.intBitsToFloat(readI32())

    fun readF64(): Double = java.lang.Double.longBitsToDouble(readI64())

    fun readVarInt(): Int {
        var result = 0
        var shift = 0
        while (true) {
            if (shift > 28) throw ProtocolException("varint trop long")
            val b = readU8()
            if (shift == 28 && (b and 0xF8) != 0) {
                throw ProtocolException("varint invalide (depassement 32 bits)")
            }
            result = result or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
        }
    }

    fun readString(): String {
        val len = readU16()
        need(len)
        val s = String(data, pos, len, Charsets.UTF_8)
        pos += len
        return s
    }

    /** Lit des octets bruts sans préfixe de longueur. */
    fun readRaw(len: Int): ByteArray {
        if (len < 0 || len > Protocol.MAX_DECOMPRESSED) throw ProtocolException("Longueur brute invalide: $len")
        need(len)
        val out = data.copyOfRange(pos, pos + len)
        pos += len
        return out
    }

    fun readBytes(): ByteArray {
        val len = readI32()
        if (len < 0 || len > Protocol.MAX_DECOMPRESSED) throw ProtocolException("Longueur de bytes invalide: $len")
        need(len)
        val out = data.copyOfRange(pos, pos + len)
        pos += len
        return out
    }
}
