package com.masira.mineside.protocol;

import java.nio.charset.StandardCharsets;

/** Lecture de payload binaire avec contrôles de bornes. */
public final class PayloadReader {
	private final byte[] data;
	private int pos;

	public PayloadReader(byte[] data) {
		this.data = data;
		this.pos = 0;
	}

	public int remaining() {
		return data.length - pos;
	}

	private void need(int count) {
		if (count < 0 || pos + count > data.length) {
			throw new ProtocolException("Payload tronqué (besoin " + count + " octets, reste " + remaining() + ")");
		}
	}

	public int readU8() {
		need(1);
		return data[pos++] & 0xFF;
	}

	public boolean readBool() {
		int v = readU8();
		if (v > 1) {
			throw new ProtocolException("Booléen invalide: " + v);
		}
		return v == 1;
	}

	public int readI16() {
		need(2);
		int hi = data[pos++] & 0xFF;
		int lo = data[pos++] & 0xFF;
		return (short) ((hi << 8) | lo);
	}

	public int readU16() {
		need(2);
		int hi = data[pos++] & 0xFF;
		int lo = data[pos++] & 0xFF;
		return (hi << 8) | lo;
	}

	public int readI32() {
		need(4);
		int v = ((data[pos] & 0xFF) << 24)
				| ((data[pos + 1] & 0xFF) << 16)
				| ((data[pos + 2] & 0xFF) << 8)
				| (data[pos + 3] & 0xFF);
		pos += 4;
		return v;
	}

	public long readI64() {
		long hi = readI32() & 0xFFFFFFFFL;
		long lo = readI32() & 0xFFFFFFFFL;
		return (hi << 32) | lo;
	}

	public float readF32() {
		return Float.intBitsToFloat(readI32());
	}

	public double readF64() {
		return Double.longBitsToDouble(readI64());
	}

	public int readVarInt() {
		int result = 0;
		int shift = 0;
		while (true) {
			if (shift > 28) {
				throw new ProtocolException("varint trop long");
			}
			int b = readU8();
			if (shift == 28 && (b & 0xF8) != 0) {
				throw new ProtocolException("varint invalide (depassement 32 bits)");
			}
			result |= (b & 0x7F) << shift;
			if ((b & 0x80) == 0) {
				return result;
			}
			shift += 7;
		}
	}

	public String readString() {
		int len = readU16();
		need(len);
		String s = new String(data, pos, len, StandardCharsets.UTF_8);
		pos += len;
		return s;
	}

	/** Lit des octets bruts sans préfixe de longueur. */
	public byte[] readRaw(int len) {
		if (len < 0 || len > Protocol.MAX_DECOMPRESSED) {
			throw new ProtocolException("Longueur brute invalide: " + len);
		}
		need(len);
		byte[] out = new byte[len];
		System.arraycopy(data, pos, out, 0, len);
		pos += len;
		return out;
	}

	public byte[] readBytes() {
		int len = readI32();
		if (len < 0 || len > Protocol.MAX_DECOMPRESSED) {
			throw new ProtocolException("Longueur de bytes invalide: " + len);
		}
		need(len);
		byte[] out = new byte[len];
		System.arraycopy(data, pos, out, 0, len);
		pos += len;
		return out;
	}
}
