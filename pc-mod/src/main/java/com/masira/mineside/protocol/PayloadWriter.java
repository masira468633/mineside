package com.masira.mineside.protocol;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Écriture de payload binaire (gros-boutiste, varint LEB128 non signé). */
public final class PayloadWriter {
	private final ByteArrayOutputStream out;

	public PayloadWriter() {
		this(64);
	}

	public PayloadWriter(int initialCapacity) {
		this.out = new ByteArrayOutputStream(initialCapacity);
	}

	public PayloadWriter writeU8(int value) {
		out.write(value & 0xFF);
		return this;
	}

	public PayloadWriter writeBool(boolean value) {
		return writeU8(value ? 1 : 0);
	}

	public PayloadWriter writeI16(int value) {
		out.write((value >>> 8) & 0xFF);
		out.write(value & 0xFF);
		return this;
	}

	public PayloadWriter writeU16(int value) {
		return writeI16(value);
	}

	public PayloadWriter writeI32(int value) {
		out.write((value >>> 24) & 0xFF);
		out.write((value >>> 16) & 0xFF);
		out.write((value >>> 8) & 0xFF);
		out.write(value & 0xFF);
		return this;
	}

	public PayloadWriter writeI64(long value) {
		writeI32((int) (value >>> 32));
		writeI32((int) value);
		return this;
	}

	public PayloadWriter writeF32(float value) {
		return writeI32(Float.floatToRawIntBits(value));
	}

	public PayloadWriter writeF64(double value) {
		return writeI64(Double.doubleToRawLongBits(value));
	}

	public PayloadWriter writeVarInt(int value) {
		if (value < 0) {
			throw new IllegalArgumentException("varint négatif interdit: " + value);
		}
		int v = value;
		while ((v & ~0x7F) != 0) {
			out.write((v & 0x7F) | 0x80);
			v >>>= 7;
		}
		out.write(v);
		return this;
	}

	public PayloadWriter writeString(String value) {
		byte[] bytes = (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
		if (bytes.length > 0xFFFF) {
			throw new ProtocolException("Chaîne trop longue: " + bytes.length);
		}
		writeU16(bytes.length);
		out.write(bytes, 0, bytes.length);
		return this;
	}

	public PayloadWriter writeBytes(byte[] value) {
		byte[] bytes = value == null ? new byte[0] : value;
		writeI32(bytes.length);
		out.write(bytes, 0, bytes.length);
		return this;
	}

	/** Écrit des octets bruts sans préfixe de longueur (champs fixes, colonnes de chunk). */
	public PayloadWriter writeRaw(byte[] value) {
		if (value != null && value.length > 0) {
			out.write(value, 0, value.length);
		}
		return this;
	}

	public byte[] toByteArray() {
		return out.toByteArray();
	}
}
