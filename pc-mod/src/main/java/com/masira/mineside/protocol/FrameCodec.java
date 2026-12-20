package com.masira.mineside.protocol;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** Trame MineSide v1 : en-tête de 14 octets + payload (compressé zlib si flags bit0). */
public final class FrameCodec {
	private FrameCodec() {
	}

	public record Frame(int type, int flags, int seq, byte[] payload) {
		public boolean compressed() {
			return (flags & Protocol.FLAG_COMPRESSED) != 0;
		}
	}

	public static byte[] encode(Frame frame) {
		byte[] payload = frame.payload() == null ? new byte[0] : frame.payload();
		if (payload.length > Protocol.MAX_PAYLOAD) {
			throw new ProtocolException("Payload trop grand: " + payload.length);
		}
		if ((frame.flags() & ~Protocol.FLAG_COMPRESSED) != 0) {
			throw new ProtocolException("Flags réservés utilisés: " + frame.flags());
		}
		byte[] out = new byte[Protocol.HEADER_SIZE + payload.length];
		out[0] = 'C';
		out[1] = 'S';
		out[2] = (byte) Protocol.VERSION;
		out[3] = (byte) frame.type();
		out[4] = (byte) frame.flags();
		out[5] = 0;
		putI32(out, 6, frame.seq());
		putI32(out, 10, payload.length);
		System.arraycopy(payload, 0, out, Protocol.HEADER_SIZE, payload.length);
		return out;
	}

	public static void write(OutputStream out, Frame frame) throws IOException {
		out.write(encode(frame));
		out.flush();
	}

	/** Lit une trame. Renvoie null si le flux est proprement terminé avant l'en-tête. */
	public static Frame read(InputStream in) throws IOException {
		byte[] header = new byte[Protocol.HEADER_SIZE];
		int n = readUpTo(in, header, 0, header.length);
		if (n == 0) {
			return null;
		}
		if (n < header.length) {
			throw new EOFException("Trame tronquée (en-tête " + n + "/" + header.length + ")");
		}
		if ((header[0] & 0xFF) != 'C' || (header[1] & 0xFF) != 'S') {
			throw new ProtocolException("Magic invalide");
		}
		int version = header[2] & 0xFF;
		if (version != Protocol.VERSION) {
			throw new ProtocolException("Version de protocole non supportée: " + version);
		}
		int type = header[3] & 0xFF;
		int flags = header[4] & 0xFF;
		if ((flags & ~Protocol.FLAG_COMPRESSED) != 0) {
			throw new ProtocolException("Flags réservés utilisés: " + flags);
		}
		int seq = getI32(header, 6);
		int length = getI32(header, 10);
		if (length < 0 || length > Protocol.MAX_PAYLOAD) {
			throw new ProtocolException("Taille de trame invalide: " + length);
		}
		byte[] payload = new byte[length];
		int got = readUpTo(in, payload, 0, length);
		if (got < length) {
			throw new EOFException("Trame tronquée (payload " + got + "/" + length + ")");
		}
		if ((flags & Protocol.FLAG_COMPRESSED) != 0) {
			payload = inflate(payload);
		}
		return new Frame(type, flags, seq, payload);
	}

	/** Compresse si utile (payload > threshold) et renvoie un Frame prêt à envoyer. */
	public static Frame compressIfUseful(int type, int seq, byte[] payload, int threshold) {
		if (payload.length > threshold) {
			byte[] compressed = deflate(payload);
			if (compressed.length < payload.length) {
				return new Frame(type, Protocol.FLAG_COMPRESSED, seq, compressed);
			}
		}
		return new Frame(type, 0, seq, payload);
	}

	public static byte[] deflate(byte[] data) {
		Deflater deflater = new Deflater(Deflater.BEST_SPEED);
		try {
			deflater.setInput(data);
			deflater.finish();
			ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(data.length, 8192));
			byte[] buf = new byte[4096];
			while (!deflater.finished()) {
				int n = deflater.deflate(buf);
				out.write(buf, 0, n);
			}
			return out.toByteArray();
		} finally {
			deflater.end();
		}
	}

	public static byte[] inflate(byte[] compressed) {
		Inflater inflater = new Inflater();
		try {
			inflater.setInput(compressed);
			ByteArrayOutputStream out = new ByteArrayOutputStream(1024);
			byte[] buf = new byte[4096];
			while (!inflater.finished()) {
				int n;
				try {
					n = inflater.inflate(buf);
				} catch (DataFormatException e) {
					throw new ProtocolException("Payload zlib invalide", e);
				}
				if (n == 0) {
					if (inflater.needsInput() || inflater.needsDictionary()) {
						throw new ProtocolException("Payload zlib incomplet");
					}
				}
				if (out.size() + n > Protocol.MAX_DECOMPRESSED) {
					throw new ProtocolException("Payload décompressé trop grand");
				}
				out.write(buf, 0, n);
			}
			return out.toByteArray();
		} finally {
			inflater.end();
		}
	}

	private static int readUpTo(InputStream in, byte[] buf, int off, int len) throws IOException {
		int total = 0;
		while (total < len) {
			int n = in.read(buf, off + total, len - total);
			if (n < 0) {
				break;
			}
			total += n;
		}
		return total;
	}

	private static void putI32(byte[] out, int offset, int value) {
		out[offset] = (byte) (value >>> 24);
		out[offset + 1] = (byte) (value >>> 16);
		out[offset + 2] = (byte) (value >>> 8);
		out[offset + 3] = (byte) value;
	}

	private static int getI32(byte[] in, int offset) {
		return ((in[offset] & 0xFF) << 24)
				| ((in[offset + 1] & 0xFF) << 16)
				| ((in[offset + 2] & 0xFF) << 8)
				| (in[offset + 3] & 0xFF);
	}

	/** Utilitaire de test/debug : hexadécimal minuscule. */
	public static String hex(byte[] bytes) {
		StringBuilder sb = new StringBuilder(bytes.length * 2);
		for (byte b : bytes) {
			sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
			sb.append(Character.forDigit(b & 0xF, 16));
		}
		return sb.toString();
	}

	public static byte[] unhex(String hex) {
		byte[] out = new byte[hex.length() / 2];
		for (int i = 0; i < out.length; i++) {
			out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
		}
		return out;
	}

	/** Magic ASCII utile aux tests. */
	public static byte[] magicBytes() {
		return "CS".getBytes(StandardCharsets.US_ASCII);
	}
}
