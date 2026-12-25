package com.atvremote.app.adb

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * One open ADB stream (a logical channel over the connection), e.g. an
 * interactive `shell:` stream or a one-shot `exec:` stream.
 *
 * Incoming payloads are queued by the connection's reader thread; consumers
 * simply poll the queue. [eofMarker] is enqueued when the remote closes the
 * stream so readers can tell "no data right now" apart from "stream ended".
 */
class AdbStream(val localId: Int) {
    @Volatile var remoteId: Int = 0
    @Volatile var closed: Boolean = false

    val incoming = LinkedBlockingQueue<ByteArray>()
    val eofMarker: ByteArray = ByteArray(0)
    val openLatch = java.util.concurrent.CountDownLatch(1)

    fun finish() {
        closed = true
        incoming.offer(eofMarker)
        openLatch.countDown()
    }

    /** Reads until the remote closes the stream (or the deadline passes). */
    fun readAll(maxBytes: Int = 8 * 1024 * 1024, timeoutMs: Long = 10_000): ByteArray {
        val out = ByteArrayOutputStream()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val remainingMs = deadline - System.currentTimeMillis()
            if (remainingMs <= 0) break
            val item = incoming.poll(minOf(150L, remainingMs), TimeUnit.MILLISECONDS) ?: continue
            if (item === eofMarker) break
            out.write(item)
            if (out.size() >= maxBytes) break
        }
        return out.toByteArray()
    }
}

/**
 * A single ADB-over-TCP connection to a TV box: handshake + auth, stream
 * multiplexing, and a reader thread that demultiplexes packets to streams.
 *
 * Threading: [connect] is blocking and must be called from a background
 * thread. After it returns, a daemon reader thread owns socket reads; writes
 * from any thread are serialised through an internal lock so packets can
 * never interleave byte-wise.
 */
class AdbConnection(private val key: AndroidKey, private val userName: String = "atvremote") {

    private var socket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    private val writeLock = Any()
    private val nextLocalId = AtomicInteger(1000)
    private val streams = ConcurrentHashMap<Int, AdbStream>()

    @Volatile
    var remoteMaxData: Int = 4096
        private set

    @Volatile
    var isConnected: Boolean = false
        private set

    /**
     * True when this session upgraded to TLS (Android 11+ Wireless debugging)
     * instead of plain ADB. Set during [connect]; read by the UI layer after
     * a successful connection.
     */
    @Volatile
    var isTls: Boolean = false
        private set

    /** Invoked (on the reader thread) when the connection drops for any reason. */
    var onDisconnected: ((cause: Throwable?) -> Unit)? = null

    private val isSocketOpen: Boolean
        get() = socket?.isConnected == true && socket?.isClosed == false

    /**
     * Connects and authenticates. [onAuthPromptShown] is called when the box
     * is waiting for the user to accept the pairing prompt on the TV screen.
     *
     * Some vendor adbd builds are picky about the initial CNXN payload or the
     * advertised buffer size and answer with a FAIL packet (or close the
     * connection). If that happens before any AUTH exchange we transparently
     * retry with a different CNXN shape on a fresh socket, which covers the
     * wide variety of Android TV box firmwares. Failures are reported with
     * the offending packet's details so problems are diagnosable.
     */
    fun connect(host: String, port: Int, connectTimeoutMs: Int = 6000, onAuthPromptShown: () -> Unit = {}) {
        val attempts = cnxAttempts()
        var lastFailure: Exception? = null
        for ((index, attempt) in attempts.withIndex()) {
            try {
                connectOnce(host, port, connectTimeoutMs, attempt, onAuthPromptShown)
                return
            } catch (e: Exception) {
                lastFailure = e
                disconnectQuietly()
                val retryable = (e as? HandshakeException)?.retryable == true
                if (!retryable || index == attempts.lastIndex) throw e
                // else: try the next CNXN shape on a fresh socket
            }
        }
        throw lastFailure ?: IOException("Could not connect to the TV")
    }

    private fun connectOnce(
        host: String,
        port: Int,
        connectTimeoutMs: Int,
        attempt: CnxAttempt,
        onAuthPromptShown: () -> Unit
    ) {
        disconnectQuietly()
        isTls = false
        val newSocket = Socket()
        newSocket.tcpNoDelay = true
        newSocket.keepAlive = true
        newSocket.connect(InetSocketAddress(host, port), connectTimeoutMs)
        socket = newSocket
        val bufferedInput = java.io.BufferedInputStream(newSocket.getInputStream())
        input = bufferedInput
        output = newSocket.getOutputStream()

        // Open with our version / buffer size and identity payload. We
        // deliberately do not advertise shell_v2, which keeps the classic
        // byte-stream shell protocol (simpler, universally supported).
        sendPacket(AdbCommands.CNXN, A_VERSION, attempt.maxData, attempt.payload)

        // Authenticate: the box sends a token; we answer with a signature.
        // If it does not recognise our key yet, it sends a fresh token and
        // expects our public key instead (which triggers the on-TV prompt).
        // After the key is accepted it sends one more token, answered with
        // a signature again. The alternating loop mirrors adbd's state
        // machine and handles all of these orderings.
        val streamIn = bufferedInput
        newSocket.soTimeout = HANDSHAKE_READ_TIMEOUT_MS
        // Peek at the first bytes the box sends back (without consuming them)
        // so failures can say exactly what answered on this port — e.g. a
        // TLS handshake record (16 03 ...) from Wireless debugging.
        val firstBytes = try {
            peekFirstBytes(streamIn)
        } catch (e: java.net.SocketTimeoutException) {
            throw HandshakeException("The TV didn't reply during handshake (timed out)", retryable = true)
        }
        var authStep = 0
        var sawAuth = false
        var authenticated = false
        while (!authenticated) {
            val packet = try {
                AdbPacketCodec.readPacket(streamIn)
            } catch (e: IllegalArgumentException) {
                // Bytes that are not a valid ADB packet at all: whatever is
                // listening on that port is not speaking plain ADB (for
                // example it is the Android 11+ wireless-debugging TLS port).
                val hex = firstBytes.joinToString(" ") { "%02x".format(it) }
                val looksLikeTls = firstBytes.size >= 2 &&
                    firstBytes[0] == 0x16.toByte() && firstBytes[1] == 0x03.toByte()
                val hint = if (looksLikeTls) {
                    " Those first bytes are a TLS handshake — this port belongs to Android's" +
                        " Wireless debugging. Pair this phone with the 6-digit code from the TV" +
                        " (Devices screen → Pair with code), or use port 5555 for Network debugging."
                } else {
                    ""
                }
                throw HandshakeException(
                    "Unexpected data from the TV during handshake (${e.message}; first bytes: $hex).$hint " +
                        "Is that the TV's plain ADB port (usually 5555)?",
                    retryable = false
                )
            } catch (e: java.net.SocketTimeoutException) {
                throw HandshakeException(
                    "The TV didn't reply during handshake (timed out)",
                    retryable = !sawAuth
                )
            } ?: throw IOException("Connection closed during ADB handshake")
            when (packet.command) {
                AdbCommands.CNXN -> {
                    if (packet.arg1 > 0) remoteMaxData = packet.arg1
                    authenticated = true
                }
                AdbCommands.FAIL -> {
                    throw HandshakeException(
                        "The TV rejected the connection (FAIL): ${payloadPreview(packet.payload)}",
                        retryable = !sawAuth
                    )
                }
                AdbCommands.AUTH -> {
                    sawAuth = true
                    if (packet.arg0 != AdbCommands.AUTH_TOKEN) {
                        throw IOException("Unexpected AUTH packet (arg0=${packet.arg0})")
                    }
                    authStep++
                    if (authStep > 8) {
                        throw IOException("Authentication failed — accept the pairing prompt on the TV")
                    }
                    if (authStep % 2 == 1) {
                        val signature = key.sign(packet.payload)
                        sendPacket(AdbCommands.AUTH, AdbCommands.AUTH_SIGNATURE, 0, signature)
                    } else {
                        onAuthPromptShown()
                        sendPacket(AdbCommands.AUTH, AdbCommands.AUTH_RSA_PUBLIC, 0, key.publicKeyPayload(userName))
                    }
                }
                AdbCommands.STLS -> {
                    // Wireless debugging (Android 11+): the TV asks us to switch
                    // this connection to TLS. Reply STLS, upgrade the socket to
                    // TLS 1.3 with mutual certificate auth (our certificate is
                    // only accepted because we paired), then the TV sends its
                    // CNXN *inside* TLS and the session continues encrypted.
                    // No token AUTH exchange happens in TLS mode.
                    sendPacket(AdbCommands.STLS, A_STLS_VERSION, 0)
                    upgradeToTls(newSocket, host, port)
                    val tlsIn = input ?: throw IOException("TLS stream unavailable")
                    val afterTls = try {
                        AdbPacketCodec.readPacket(tlsIn)
                    } catch (e: Exception) {
                        throw HandshakeException(
                            "The TV didn't finish the secure (TLS) handshake (${e.message}). " +
                                "If this TV uses Wireless debugging, pair this phone first with " +
                                "the 6-digit code from the TV screen.",
                            retryable = false
                        )
                    } ?: throw IOException("TV closed the connection during TLS handshake")
                    if (afterTls.command != AdbCommands.CNXN) {
                        throw HandshakeException(
                            "Unexpected packet after TLS handshake: ${describePacket(afterTls)}",
                            retryable = false
                        )
                    }
                    if (afterTls.arg1 > 0) remoteMaxData = afterTls.arg1
                    isTls = true
                    authenticated = true
                }
                else -> {
                    throw HandshakeException(
                        "Unexpected packet during handshake: ${describePacket(packet)}",
                        retryable = !sawAuth
                    )
                }
            }
        }

        newSocket.soTimeout = 0
        isConnected = true
        val reader = Thread({ readerLoop() }, "adb-reader").apply { isDaemon = true }
        reader.start()
    }

    /**
     * Wraps the live plaintext socket in TLS 1.3 and performs the handshake.
     * At this point the buffered plaintext reader has consumed exactly the
     * STLS packet and the TV is waiting for our ClientHello, so no plaintext
     * bytes can be stranded in the old buffer when we discard it.
     */
    private fun upgradeToTls(plainSocket: Socket, host: String, port: Int) {
        val sslSocket = try {
            val factory = AdbTls.sslSocketFactory(key)
            val ssl = factory.createSocket(plainSocket, host, port, true) as javax.net.ssl.SSLSocket
            AdbTls.requireTls13(ssl)
            ssl.soTimeout = HANDSHAKE_READ_TIMEOUT_MS
            ssl
        } catch (t: Throwable) {
            throw HandshakeException(
                "Could not set up the secure (TLS) connection (${AdbTls.describeFailure(t)}). " +
                    "This TV uses Wireless debugging, which requires pairing first — " +
                    "on the Devices screen use “Pair with code” with the 6-digit code shown on the TV.",
                retryable = false
            )
        }
        try {
            sslSocket.startHandshake()
        } catch (t: Throwable) {
            try {
                sslSocket.close()
            } catch (_: Throwable) {
            }
            throw HandshakeException(
                "Secure (TLS) handshake with the TV failed (${AdbTls.describeFailure(t)}). " +
                    "This TV uses Wireless debugging, which requires pairing first — " +
                    "on the Devices screen use “Pair with code” with the 6-digit code shown on the TV.",
                retryable = false
            )
        }
        socket = sslSocket
        input = java.io.BufferedInputStream(sslSocket.inputStream)
        output = sslSocket.outputStream
    }

    private class CnxAttempt(val maxData: Int, val payload: ByteArray)

    private class HandshakeException(message: String, val retryable: Boolean) : IOException(message)

    private fun cnxAttempts(): List<CnxAttempt> {
        val kv = "ro.product.name=$userName;ro.product.model=$userName;device=$userName"
        fun bytes(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)
        return listOf(
            // Mirrors the official ADB client: "host:<serial>:features=<list>".
            CnxAttempt(4096, bytes("host:$userName:features=\u0000")),
            // Same with an empty serial.
            CnxAttempt(4096, bytes("host::features=\u0000")),
            // Clean key=value shape with a conservative buffer size.
            CnxAttempt(4096, bytes("host::$kv;features=\u0000")),
            // Original shape (bare name token, 1 MiB buffer).
            CnxAttempt(A_MAX_DATA, bytes("host::$userName;$kv\u0000"))
        )
    }

    private fun describePacket(packet: AdbPacket): String {
        val name = when (packet.command) {
            AdbCommands.AUTH -> "AUTH"
            AdbCommands.CLSE -> "CLSE"
            AdbCommands.CNXN -> "CNXN"
            AdbCommands.FAIL -> "FAIL"
            AdbCommands.OKAY -> "OKAY"
            AdbCommands.OPEN -> "OPEN"
            AdbCommands.STLS -> "STLS"
            AdbCommands.WRTE -> "WRTE"
            else -> "0x${packet.command.toUInt().toString(16)}"
        }
        return "$name arg0=${packet.arg0} arg1=${packet.arg1} payload=\"${payloadPreview(packet.payload)}\""
    }

    /** Reads up to [count] bytes without consuming them (buffered peek). */
    private fun peekFirstBytes(stream: java.io.BufferedInputStream, count: Int = 4): ByteArray {
        val buf = ByteArray(count)
        var read = 0
        try {
            stream.mark(count)
            while (read < count) {
                val n = stream.read(buf, read, count - read)
                if (n == -1) break
                read += n
            }
            stream.reset()
        } catch (e: java.net.SocketTimeoutException) {
            throw e
        } catch (_: Exception) {
        }
        return if (read == count) buf else buf.copyOf(read.coerceAtLeast(0))
    }

    private fun payloadPreview(payload: ByteArray): String {
        if (payload.isEmpty()) return ""
        val text = payload.toString(Charsets.UTF_8)
        val cleaned = text.map { ch -> if (ch.isISOControl()) '.' else ch }.joinToString("")
        return cleaned.take(80)
    }

    /** Opens a stream to [destination] (e.g. "shell:" or "exec:wm size") and waits for OKAY. */
    fun openStream(destination: String, timeoutMs: Long = 6000): AdbStream {
        if (!isConnected) throw IOException("Not connected")
        val localId = nextLocalId.incrementAndGet()
        val stream = AdbStream(localId)
        streams[localId] = stream
        try {
            sendPacket(AdbCommands.OPEN, localId, 0, "$destination\u0000".toByteArray(Charsets.UTF_8))
        } catch (e: Exception) {
            streams.remove(localId)
            stream.closed = true
            throw e
        }
        val opened = stream.openLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
        if (!opened || stream.closed || stream.remoteId == 0) {
            streams.remove(localId)
            stream.closed = true
            try {
                sendPacket(AdbCommands.CLSE, localId, stream.remoteId)
            } catch (_: Exception) {
            }
            throw IOException("Timed out opening stream '$destination' on the TV")
        }
        return stream
    }

    /** Writes [data] to [stream], chunked to the remote's advertised buffer size. */
    fun writeStream(stream: AdbStream, data: ByteArray) {
        if (stream.closed) throw IOException("Stream is closed")
        val chunkSize = minOf(maxOf(remoteMaxData, 4096), 64 * 1024)
        var offset = 0
        while (offset < data.size) {
            val length = minOf(chunkSize, data.size - offset)
            val chunk = data.copyOfRange(offset, offset + length)
            sendPacket(AdbCommands.WRTE, stream.localId, stream.remoteId, chunk)
            offset += length
        }
    }

    fun closeStream(stream: AdbStream) {
        streams.remove(stream.localId)
        if (!stream.closed) {
            stream.closed = true
            stream.incoming.offer(stream.eofMarker)
            try {
                sendPacket(AdbCommands.CLSE, stream.localId, stream.remoteId)
            } catch (_: Exception) {
            }
        }
    }

    fun disconnect() {
        disconnectQuietly()
    }

    private fun disconnectQuietly() {
        isConnected = false
        isTls = false
        val allStreams = streams.values.toList()
        streams.clear()
        allStreams.forEach { it.finish() }
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
        input = null
        output = null
    }

    private fun sendPacket(command: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0)) {
        val out = output ?: throw IOException("Connection is closed")
        val bytes = AdbPacketCodec.encode(command, arg0, arg1, payload)
        synchronized(writeLock) {
            out.write(bytes)
            out.flush()
        }
    }

    private fun readerLoop() {
        val streamIn = input
        var failure: Throwable? = null
        try {
            if (streamIn == null) throw IOException("No input stream")
            while (isSocketOpen) {
                val packet = try {
                    AdbPacketCodec.readPacket(streamIn)
                } catch (e: Exception) {
                    failure = e
                    break
                }
                if (packet == null) break
                dispatch(packet)
            }
        } catch (e: Exception) {
            failure = e
        } finally {
            val wasConnected = isConnected
            disconnectQuietly()
            if (wasConnected) {
                try {
                    onDisconnected?.invoke(failure)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun dispatch(packet: AdbPacket) {
        when (packet.command) {
            AdbCommands.OKAY -> {
                val stream = streams[packet.arg1] ?: return
                stream.remoteId = packet.arg0
                stream.openLatch.countDown()
            }
            AdbCommands.WRTE -> {
                val stream = streams[packet.arg1]
                if (stream == null) {
                    try {
                        sendPacket(AdbCommands.CLSE, packet.arg1, packet.arg0)
                    } catch (_: Exception) {
                    }
                } else {
                    stream.incoming.offer(packet.payload)
                    try {
                        sendPacket(AdbCommands.OKAY, stream.localId, stream.remoteId)
                    } catch (_: Exception) {
                    }
                }
            }
            AdbCommands.CLSE -> {
                val stream = streams.remove(packet.arg1)
                stream?.finish()
            }
            else -> {
                // AUTH/CNXN after the handshake, or unknown packets: ignore.
            }
        }
    }

    private companion object {
        const val A_VERSION: Int = 0x01000000
        const val A_STLS_VERSION: Int = 0x01000000
        const val A_MAX_DATA: Int = 1024 * 1024
        const val HANDSHAKE_READ_TIMEOUT_MS: Int = 10_000
    }
}
