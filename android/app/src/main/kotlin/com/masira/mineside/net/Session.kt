package com.masira.mineside.net

import com.masira.mineside.protocol.FrameCodec
import com.masira.mineside.protocol.FrameCodec.Frame
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** Session applicative : trames MineSide sur un flux TLS. Lecture bloquante (à appeler sur Dispatchers.IO). */
class Session(private val conn: Tls.TlsConnection) : Closeable {
    private val input = BufferedInputStream(conn.socket.inputStream, 16 * 1024)
    private val output = BufferedOutputStream(conn.socket.outputStream, 16 * 1024)
    private val seq = AtomicInteger(0)
    private val writeLock = Any()

    @Volatile
    private var closed = false

    fun setReadTimeout(ms: Int) {
        runCatching { conn.socket.soTimeout = ms }
    }

    fun send(type: Int, payload: ByteArray = ByteArray(0)) {
        if (closed) throw IOException("Session fermée")
        val frame = FrameCodec.compressIfUseful(type, seq.getAndIncrement(), payload, COMPRESS_THRESHOLD)
        synchronized(writeLock) {
            output.write(FrameCodec.encode(frame))
            output.flush()
        }
    }

    /** Renvoie null si le pair ferme proprement. */
    @Throws(IOException::class)
    fun read(): Frame? {
        val frame = FrameCodec.read(input)
        if (frame == null) closed = true
        return frame
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { conn.close() }
    }

    companion object {
        private const val COMPRESS_THRESHOLD = 256
    }
}
