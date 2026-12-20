package com.masira.mineside.client;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/**
 * Identité TLS du PC : clé ECDSA P-256 + certificat X.509 auto-signé généré localement (encodeur DER minimal,
 * zéro dépendance). Le certificat est stable entre les lancements pour que le téléphone puisse l'épingler.
 */
final class Identity {
	private static final String KEY_FILE = "identity.key";
	private static final String CRT_FILE = "identity.crt";
	private static final char[] STORE_PASS = "mineside-local".toCharArray();
	private static final DateTimeFormatter UTC_TIME =
			DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'").withZone(ZoneOffset.UTC);

	final PrivateKey privateKey;
	final X509Certificate certificate;
	final byte[] spkiSha256;
	final String pairingCode;

	private Identity(PrivateKey privateKey, X509Certificate certificate) {
		this.privateKey = privateKey;
		this.certificate = certificate;
		try {
			this.spkiSha256 = MessageDigest.getInstance("SHA-256").digest(certificate.getPublicKey().getEncoded());
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
		this.pairingCode = computePairingCode(spkiSha256);
	}

	static String computePairingCode(byte[] spkiSha256) {
		int value = ((spkiSha256[0] & 0xFF) << 16) | ((spkiSha256[1] & 0xFF) << 8) | (spkiSha256[2] & 0xFF);
		return String.format(Locale.ROOT, "%06d", value % 1_000_000);
	}

	static Identity loadOrCreate(Path dir) throws Exception {
		Path keyPath = dir.resolve(KEY_FILE);
		Path crtPath = dir.resolve(CRT_FILE);
		if (Files.isRegularFile(keyPath) && Files.isRegularFile(crtPath)) {
			try {
				KeyFactory kf = KeyFactory.getInstance("EC");
				PrivateKey key = kf.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(keyPath)));
				CertificateFactory cf = CertificateFactory.getInstance("X.509");
				X509Certificate cert = (X509Certificate) cf.generateCertificate(new ByteArrayInputStream(Files.readAllBytes(crtPath)));
				cert.checkValidity();
				return new Identity(key, cert);
			} catch (Exception e) {
				// Identité illisible ou expirée : on en régénère une (le téléphone devra se ré-appairer).
			}
		}
		Files.createDirectories(dir);
		KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
		kpg.initialize(new ECGenParameterSpec("secp256r1"), new SecureRandom());
		KeyPair pair = kpg.generateKeyPair();
		byte[] certDer = buildSelfSignedCertificate(pair, Instant.now());
		CertificateFactory cf = CertificateFactory.getInstance("X.509");
		X509Certificate cert = (X509Certificate) cf.generateCertificate(new ByteArrayInputStream(certDer));
		cert.verify(pair.getPublic());
		Files.write(keyPath, pair.getPrivate().getEncoded());
		Files.write(crtPath, certDer);
		return new Identity(pair.getPrivate(), cert);
	}

	SSLContext createSslContext() throws Exception {
		KeyStore ks = KeyStore.getInstance("PKCS12");
		ks.load(null, null);
		ks.setKeyEntry("mineside", privateKey, STORE_PASS, new Certificate[] {certificate});
		KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
		kmf.init(ks, STORE_PASS);
		SSLContext ctx = SSLContext.getInstance("TLSv1.3");
		ctx.init(kmf.getKeyManagers(), null, new SecureRandom());
		return ctx;
	}

	// ------------------------------------------------------------ certificat X.509 maison

	static byte[] buildSelfSignedCertificate(KeyPair pair, Instant now) throws Exception {
		byte[] algId = seq(oid("1.2.840.10045.4.3.2")); // ecdsa-with-SHA256
		byte[] name = seq(set(seq(oid("2.5.4.3"), utf8("MineSide"))));
		byte[] validity = seq(utcTime(now.minusSeconds(86400)), utcTime(now.plusSeconds(86400L * 3650)));
		byte[] spki = pair.getPublic().getEncoded();
		byte[] extensions = extensionWrapper(
				extension("2.5.29.19", true, seq()), // basicConstraints CA=false
				extension("2.5.29.15", true, bitString(new byte[] {(byte) 0x80}, 7)), // keyUsage digitalSignature
				extension("2.5.29.17", false, seq(
						contextPrimitive(2, "mineside.local".getBytes(StandardCharsets.US_ASCII)),
						contextPrimitive(7, new byte[] {127, 0, 0, 1})))); // subjectAltName
		BigInteger serial = new BigInteger(63, new SecureRandom()).add(BigInteger.ONE);
		byte[] tbs = seq(
				contextConstructed(0, integer(BigInteger.valueOf(2))), // v3
				integer(serial),
				algId,
				name,
				validity,
				name,
				spki,
				extensions);
		Signature signer = Signature.getInstance("SHA256withECDSA");
		signer.initSign(pair.getPrivate());
		signer.update(tbs);
		byte[] signature = signer.sign();
		return seq(tbs, algId, bitString(signature, 0));
	}

	static PublicKey publicKeyOf(KeyPair pair) {
		return pair.getPublic();
	}

	private static byte[] extensionWrapper(byte[]... extensions) {
		return contextConstructed(3, seq(extensions));
	}

	private static byte[] extension(String oid, boolean critical, byte[] value) {
		byte[] oidBytes = oid(oid);
		byte[] octet = der(0x04, value);
		if (critical) {
			return seq(oidBytes, der(0x01, new byte[] {(byte) 0xFF}), octet);
		}
		return seq(oidBytes, octet);
	}

	private static byte[] contextConstructed(int number, byte[] content) {
		return der(0xA0 | number, content);
	}

	private static byte[] contextPrimitive(int number, byte[] content) {
		return der(0x80 | number, content);
	}

	static byte[] seq(byte[]... parts) {
		return der(0x30, concat(parts));
	}

	static byte[] set(byte[]... parts) {
		return der(0x31, concat(parts));
	}

	private static byte[] integer(BigInteger value) {
		return der(0x02, value.toByteArray());
	}

	private static byte[] utcTime(Instant instant) {
		return der(0x17, UTC_TIME.format(instant).getBytes(StandardCharsets.US_ASCII));
	}

	private static byte[] utf8(String value) {
		return der(0x0C, value.getBytes(StandardCharsets.UTF_8));
	}

	private static byte[] bitString(byte[] content, int unusedBits) {
		byte[] out = new byte[content.length + 1];
		out[0] = (byte) unusedBits;
		System.arraycopy(content, 0, out, 1, content.length);
		return der(0x03, out);
	}

	private static byte[] oid(String dotted) {
		String[] parts = dotted.split("\\.");
		byte[] out = new byte[parts.length + 4];
		int pos = 0;
		out[pos++] = (byte) (Integer.parseInt(parts[0]) * 40 + Integer.parseInt(parts[1]));
		for (int i = 2; i < parts.length; i++) {
			long v = Long.parseLong(parts[i]);
			if (v < 128) {
				out[pos++] = (byte) v;
			} else {
				byte[] tmp = new byte[10];
				int n = 0;
				tmp[n++] = (byte) (v & 0x7F);
				v >>>= 7;
				while (v > 0) {
					tmp[n++] = (byte) ((v & 0x7F) | 0x80);
					v >>>= 7;
				}
				while (n > 0) {
					out[pos++] = tmp[--n];
				}
			}
		}
		byte[] result = new byte[pos];
		System.arraycopy(out, 0, result, 0, pos);
		return der(0x06, result);
	}

	private static byte[] der(int tag, byte[] content) {
		byte[] len = derLength(content.length);
		byte[] out = new byte[1 + len.length + content.length];
		out[0] = (byte) tag;
		System.arraycopy(len, 0, out, 1, len.length);
		System.arraycopy(content, 0, out, 1 + len.length, content.length);
		return out;
	}

	private static byte[] derLength(int length) {
		if (length < 0x80) {
			return new byte[] {(byte) length};
		}
		int bytes = 0;
		int v = length;
		while (v > 0) {
			bytes++;
			v >>>= 8;
		}
		byte[] out = new byte[1 + bytes];
		out[0] = (byte) (0x80 | bytes);
		for (int i = 0; i < bytes; i++) {
			out[1 + i] = (byte) (length >>> (8 * (bytes - 1 - i)));
		}
		return out;
	}

	private static byte[] concat(byte[]... arrays) {
		int total = 0;
		for (byte[] a : arrays) {
			total += a.length;
		}
		byte[] out = new byte[total];
		int pos = 0;
		for (byte[] a : arrays) {
			System.arraycopy(a, 0, out, pos, a.length);
			pos += a.length;
		}
		return out;
	}

	static void save(Path dir, Identity identity) throws IOException {
		try {
			Files.createDirectories(dir);
			Files.write(dir.resolve(KEY_FILE), identity.privateKey.getEncoded());
			Files.write(dir.resolve(CRT_FILE), identity.certificate.getEncoded());
		} catch (java.security.cert.CertificateEncodingException e) {
			throw new IOException("Certificat non encodable", e);
		}
	}
}
