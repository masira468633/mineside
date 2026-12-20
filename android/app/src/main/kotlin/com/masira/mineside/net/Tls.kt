package com.masira.mineside.net

import com.masira.mineside.protocol.FrameCodec
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Locale
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** TLS 1.3 avec épinglage SPKI (clé publique du certificat auto-signé du PC). */
object Tls {
    fun pairingCodeFromSpki(spkiSha256: ByteArray): String {
        require(spkiSha256.size >= 3) { "empreinte trop courte" }
        val value = ((spkiSha256[0].toInt() and 0xFF) shl 16) or
            ((spkiSha256[1].toInt() and 0xFF) shl 8) or
            (spkiSha256[2].toInt() and 0xFF)
        return String.format(Locale.ROOT, "%06d", value % 1_000_000)
    }

    fun spkiSha256(cert: X509Certificate): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)

    /**
     * Ouvre une connexion TCP puis effectue la poignée de main TLS 1.3.
     * [expectedSpkiHex] null = premier contact (TOFU) : la clé capturée est renvoyée à l'appelant pour épinglage.
     */
    fun connect(host: String, port: Int, expectedSpkiHex: String?, connectTimeoutMs: Int = 5000, handshakeTimeoutMs: Int = 6000): TlsConnection {
        val raw = Socket()
        try {
            raw.tcpNoDelay = true
            raw.connect(InetSocketAddress(host, port), connectTimeoutMs)
            raw.soTimeout = handshakeTimeoutMs
            val tm = PinningTrustManager(expectedSpkiHex)
            val ctx = SSLContext.getInstance("TLSv1.3")
            ctx.init(null, arrayOf<X509TrustManager>(tm), SecureRandom())
            val ssl = ctx.socketFactory.createSocket(raw, host, port, true) as SSLSocket
            ssl.enabledProtocols = arrayOf("TLSv1.3")
            ssl.soTimeout = handshakeTimeoutMs
            ssl.startHandshake()
            val spkiHex = tm.observedSpkiHex ?: throw CertificateException("Certificat du PC introuvable")
            ssl.soTimeout = 0
            return TlsConnection(ssl, spkiHex)
        } catch (e: Exception) {
            runCatching { raw.close() }
            throw e
        }
    }

    class TlsConnection(val socket: SSLSocket, val spkiHex: String) {
        fun close() {
            runCatching { socket.close() }
        }
    }

    private class PinningTrustManager(private val expectedSpkiHex: String?) : X509TrustManager {
        @Volatile
        var observedSpkiHex: String? = null
            private set

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("Chaîne de certificats vide")
            val spkiHex = FrameCodec.hex(spkiSha256(leaf))
            if (expectedSpkiHex != null) {
                if (!MessageDigest.isEqual(
                        expectedSpkiHex.lowercase(Locale.ROOT).toByteArray(),
                        spkiHex.toByteArray(),
                    )
                ) {
                    throw CertificateException("Empreinte du PC différente : appareil non reconnu")
                }
                observedSpkiHex = expectedSpkiHex.lowercase(Locale.ROOT)
            } else {
                observedSpkiHex = spkiHex
            }
        }

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("Client non authentifié par certificat")
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
