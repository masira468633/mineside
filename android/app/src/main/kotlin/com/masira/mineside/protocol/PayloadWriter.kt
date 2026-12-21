package com.masira.mineside.protocol

import java.io.ByteArrayOutputStream

/** Écriture de payload binaire (gros-boutiste, varint LEB128 non signé). Miroir de PayloadWriter.java. */
class PayloadWriter(initialCapacity: Int = 64) {
    private val out = ByteArrayOutputStream(initialCapacity)

    fun writeU8(value: Int): PayloadWriter {
        out.write(value and 0xFF)
        return this
    }

    fun writeBool(value: Boolean): PayloadWriter = writeU8(if (value) 1 else 0)

    fun writeI16(value: Int): PayloadWriter {
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
        return this
    }

    fun writeU16(value: Int): PayloadWriter = writeI16(value)

    fun writeI32(value: Int): PayloadWriter {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
        return this
    }

    fun writeI64(value: Long): PayloadWriter {
        writeI32((value ushr 32).toInt())
        writeI32(value.toInt())
        return this
    }

    fun writeF32(value: Float): PayloadWriter = writeI32(java.lang.Float.floatToRawIntBits(value))

    fun writeF64(value: Double): PayloadWriter = writeI64(java.lang.Double.doubleToRawLongBits(value))

    fun writeVarInt(value: Int): PayloadWriter {
        require(value >= 0) { "varint négatif interdit: $value" }
        var v = value
        while ((v and 0x7F.inv()) != 0) {
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        out.write(v)
        return this
    }

    fun writeString(value: String?): PayloadWriter {
        val bytes = (value ?: "").toByteArray(Charsets.UTF_8)
        if (bytes.size > 0xFFFF) throw ProtocolException("Chaîne trop longue: ${bytes.size}")
        writeU16(bytes.size)
        out.write(bytes)
        return this
    }

    fun writeBytes(value: ByteArray?): PayloadWriter {
        val bytes = value ?: ByteArray(0)
        writeI32(bytes.size)
        out.write(bytes)
        return this
    }

    /** Écrit des octets bruts sans préfixe de longueur (champs fixes, colonnes de chunk). */
    fun writeRaw(value: ByteArray): PayloadWriter {
        out.write(value)
        return this
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}
