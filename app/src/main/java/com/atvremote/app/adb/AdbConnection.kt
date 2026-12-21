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

    /** Invoked (on the reader thread) when the connection drops for any reason. */
    var onDisconnected: ((cause: Throwable?) -> Unit)? = null

    private val isSocketOpen: Boolean
        get() = socket?.isConnected == true && socket?.isClosed == false

    /**
     * Connects and authenticates. [onAuthPromptShown] is called when the box
     * is waiting for the user to accept the pairing prompt on the TV screen.
     */
    fun connect(host: String, port: Int, connectTimeoutMs: Int = 6000, onAuthPromptShown: () -> Unit = {}) {
        disconnectQuietly()
        val newSocket = Socket()
        newSocket.tcpNoDelay = true
        newSocket.keepAlive = true
        newSocket.connect(InetSocketAddress(host, port), connectTimeoutMs)
        socket = newSocket
        input = newSocket.getInputStream()
        output = newSocket.getOutputStream()

        // 1) Open with our version / buffer size and a simple identity payload.
        //    We deliberately do not advertise shell_v2, which keeps the classic
        //    byte-stream shell protocol (much simpler and universally supported).
        val cnxnPayload = (
            "host::$userName;" +
                "ro.product.name=$userName;" +
                "ro.product.model=$userName;" +
                "device=$userName\u0000"
            ).toByteArray(Charsets.UTF_8)
        sendPacket(AdbCommands.CNXN, A_VERSION, A_MAX_DATA, cnxnPayload)

        // 2) Authenticate: the box sends a token; we answer with a signature.
        //    If it does not recognise our key yet, it sends a fresh token and
        //    expects our public key instead (which triggers the on-TV prompt).
        //    After the key is accepted it sends one more token, answered with
        //    a signature again. The alternating loop below mirrors adbd's
        //    state machine and handles all of these orderings.
        val streamIn = input ?: throw IOException("No input stream")
        var authStep = 0
        var authenticated = false
        while (!authenticated) {
            val packet = AdbPacketCodec.readPacket(streamIn)
                ?: throw IOException("Connection closed during ADB handshake")
            when (packet.command) {
                AdbCommands.CNXN -> {
                    if (packet.arg1 > 0) remoteMaxData = packet.arg1
                    authenticated = true
                }
                AdbCommands.AUTH -> {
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
                else -> throw IOException("Unexpected packet during handshake: ${packet.command}")
            }
        }

        isConnected = true
        val reader = Thread({ readerLoop() }, "adb-reader").apply { isDaemon = true }
        reader.start()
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
        const val A_MAX_DATA: Int = 1024 * 1024
    }
}
