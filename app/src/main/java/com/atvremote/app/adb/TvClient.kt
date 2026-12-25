package com.atvremote.app.adb

import com.atvremote.app.data.ShellQuote
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

enum class ConnState {
    DISCONNECTED,
    CONNECTING,
    /** The box is showing the pairing prompt on the TV screen. */
    WAITING_AUTH,
    CONNECTED,
    ERROR
}

/**
 * High-level remote-control client on top of [AdbConnection].
 *
 * Design notes:
 *  - All commands run on a single background executor, so key sequences,
 *    typed text and pointer moves always arrive at the TV in the exact order
 *    the user produced them.
 *  - Commands are sent through one long-lived interactive `shell:` stream
 *    (`input keyevent …\n`), which avoids the cost of a fresh stream per
 *    press. If that stream ever dies we transparently fall back to one-shot
 *    `exec:` streams.
 *  - Mouse/trackpad moves are coalesced: only the newest pending segment is
 *    sent, so a fast drag never builds up an unbounded backlog of stale
 *    swipes that would make the cursor lag behind the finger.
 *  - Reconnection uses capped exponential backoff and is fully cancellable.
 */
class TvClient(private val keyDir: File) {

    private val key: AndroidKey by lazy { AndroidKey.loadOrCreate(keyDir) }

    private val commandExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "tv-commands").apply { isDaemon = true }
    }
    private val connectExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "tv-connect").apply { isDaemon = true }
    }
    private val reconnectScheduler: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "tv-reconnect").apply { isDaemon = true }
        }

    @Volatile
    var state: ConnState = ConnState.DISCONNECTED
        private set

    /** Called on background threads whenever [state] changes. [message] carries detail for ERROR. */
    var onStateChanged: ((state: ConnState, message: String?) -> Unit)? = null

    /** Called on a background thread after a (re)connection succeeds. */
    var onConnected: (() -> Unit)? = null

    @Volatile
    private var connection: AdbConnection? = null

    /**
     * True after a successful connection that used TLS (Wireless debugging)
     * rather than plain ADB. Lets the UI remember the right mode per TV.
     */
    @Volatile
    var connectedViaTls: Boolean = false
        private set

    /** The interactive shell stream. Only touched from the command executor. */
    @Volatile
    private var shellStream: AdbStream? = null

    @Volatile
    private var targetHost: String? = null

    @Volatile
    private var targetPort: Int = 5555

    @Volatile
    private var wantConnected: Boolean = false

    @Volatile
    private var autoReconnect: Boolean = true

    private val sessionGeneration = AtomicInteger(0)
    private val backoffAttempt = AtomicInteger(0)

    // -- Mouse move coalescing -------------------------------------------------
    private data class MouseSegment(val x1: Int, val y1: Int, val x2: Int, val y2: Int, val durationMs: Int, val mouse: Boolean)

    private val pendingMouse = AtomicReference<MouseSegment?>(null)
    private val mouseQueued = AtomicBoolean(false)

    // -------------------------------------------------------------------------
    // Connection lifecycle
    // -------------------------------------------------------------------------

    fun connect(host: String, port: Int, autoReconnect: Boolean = true) {
        this.autoReconnect = autoReconnect
        targetHost = host
        targetPort = port
        wantConnected = true
        backoffAttempt.set(0)
        val generation = sessionGeneration.incrementAndGet()
        connectExecutor.execute { connectInternal(host, port, generation) }
    }

    fun disconnect() {
        wantConnected = false
        sessionGeneration.incrementAndGet()
        backoffAttempt.set(0)
        val conn = connection
        connection = null
        shellStream = null
        try {
            conn?.disconnect()
        } catch (_: Exception) {
        }
        setState(ConnState.DISCONNECTED, null)
    }

    fun shutdown() {
        disconnect()
        commandExecutor.shutdownNow()
        connectExecutor.shutdownNow()
        reconnectScheduler.shutdownNow()
    }

    private fun connectInternal(host: String, port: Int, generation: Int) {
        if (!wantConnected || generation != sessionGeneration.get()) return
        setState(ConnState.CONNECTING, null)

        // Tear down any previous connection first.
        try {
            connection?.disconnect()
        } catch (_: Exception) {
        }
        connection = null
        shellStream = null

        val conn = AdbConnection(key)
        conn.onDisconnected = { _ ->
            if (generation == sessionGeneration.get() && wantConnected) {
                setState(ConnState.DISCONNECTED, null)
                shellStream = null
                scheduleReconnect(generation)
            }
        }
        try {
            conn.connect(host, port, connectTimeoutMs = 6000) {
                if (generation == sessionGeneration.get()) setState(ConnState.WAITING_AUTH, null)
            }
        } catch (e: Exception) {
            try {
                conn.disconnect()
            } catch (_: Exception) {
            }
            if (generation == sessionGeneration.get() && wantConnected) {
                val message = friendlyError(e)
                setState(ConnState.ERROR, message)
                scheduleReconnect(generation)
            }
            return
        }

        if (generation != sessionGeneration.get() || !wantConnected) {
            try {
                conn.disconnect()
            } catch (_: Exception) {
            }
            return
        }
        connection = conn
        connectedViaTls = conn.isTls
        backoffAttempt.set(0)
        setState(ConnState.CONNECTED, null)
        try {
            onConnected?.invoke()
        } catch (_: Exception) {
        }
    }

    private fun scheduleReconnect(generation: Int) {
        if (!wantConnected || !autoReconnect) return
        val host = targetHost ?: return
        val attempt = backoffAttempt.incrementAndGet()
        // 1s, 2s, 4s, 8s, 15s, 15s, … (capped)
        val delaySeconds = minOf(15L, 1L shl minOf(attempt - 1, 4))
        try {
            reconnectScheduler.schedule({
                if (wantConnected && generation == sessionGeneration.get()) {
                    connectExecutor.execute { connectInternal(host, targetPort, generation) }
                }
            }, delaySeconds, TimeUnit.SECONDS)
        } catch (_: Exception) {
            // Scheduler shut down — nothing to do.
        }
    }

    private fun setState(newState: ConnState, message: String?) {
        state = newState
        try {
            onStateChanged?.invoke(newState, message)
        } catch (_: Exception) {
        }
    }

    /**
     * Pairs with a TV over wireless debugging using the 6-digit code shown on
     * the TV ([port] is the TV's *pairing* port). Blocking; returns the TV's
     * device GUID on success. Throws [PairingException] with a friendly message.
     */
    fun pairWithCode(host: String, port: Int, code: String): String {
        try {
            return AdbPairer(key).pair(host, port, code)
        } catch (e: PairingException) {
            throw e
        } catch (t: Throwable) {
            // Defense in depth: pairing must never crash the app (native or
            // reflection linkage failures arrive as Errors, not Exceptions).
            throw PairingException(
                "Pairing failed unexpectedly (${AdbTls.describeFailure(t)}). " +
                    "Please try again; if it repeats, this exact text helps diagnose it."
            )
        }
    }

    private fun friendlyError(e: Exception): String {
        val raw = e.message ?: e.javaClass.simpleName
        return when {
            // Already-phrased TLS/pairing guidance from the handshake layer:
            // show it verbatim instead of masking it as a generic timeout.
            raw.contains("TLS", ignoreCase = true) -> raw
            raw.contains("Authentication failed", ignoreCase = true) ->
                "Pairing was not accepted on the TV. Try again and press “Allow” on the TV screen."
            e is java.net.ConnectException || raw.contains("Connection refused", ignoreCase = true) ->
                "Could not reach the TV at $targetHost:$targetPort. Make sure network debugging (ADB) is on and the phone and TV are on the same Wi-Fi."
            e is java.net.SocketTimeoutException || raw.contains("timed out", ignoreCase = true) ->
                "The TV did not answer in time. Check the IP address and that the TV is awake."
            e is java.net.UnknownHostException ->
                "That address could not be found. Check the TV's IP address in Settings → Network."
            raw.contains("Unexpected data from the TV") ->
                // Keep the full detail (reason + first bytes + TLS hint).
                raw
            raw.contains("Unexpected packet during handshake") || raw.contains("rejected the connection") ->
                "The TV replied unexpectedly while connecting. Details: $raw"
            else -> "Connection failed: $raw"
        }
    }

    // -------------------------------------------------------------------------
    // Shell plumbing (command-executor thread only)
    // -------------------------------------------------------------------------

    private fun ensureConnection(): AdbConnection {
        val conn = connection ?: throw IOException("Not connected")
        if (!conn.isConnected) throw IOException("Not connected")
        return conn
    }

    private fun ensureShellStream(conn: AdbConnection): AdbStream {
        val existing = shellStream
        if (existing != null && !existing.closed) return existing
        val stream = conn.openStream("shell:")
        shellStream = stream
        // Drain whatever the shell prints (prompts, errors) so buffers never fill.
        Thread({
            try {
                while (!stream.closed) {
                    val item = stream.incoming.poll(250, TimeUnit.MILLISECONDS) ?: continue
                    if (item === stream.eofMarker) break
                    // discard
                }
            } catch (_: Exception) {
            }
        }, "shell-drain").apply { isDaemon = true }.start()
        return stream
    }

    /**
     * Runs one shell command line. Called only on the command executor, which
     * is what guarantees ordering. Falls back to a one-shot exec stream if the
     * interactive shell is unavailable.
     */
    private fun runShellCommand(command: String) {
        val conn = try {
            ensureConnection()
        } catch (e: Exception) {
            return
        }
        try {
            val shell = ensureShellStream(conn)
            conn.writeStream(shell, (command + "\n").toByteArray(Charsets.UTF_8))
            return
        } catch (_: Exception) {
            shellStream = null
        }
        // Fallback: one-shot exec stream.
        var stream: AdbStream? = null
        try {
            stream = conn.openStream("exec:$command", timeoutMs = 4000)
            stream.readAll(timeoutMs = 3000)
        } catch (_: Exception) {
            // Best-effort: remote presses are fire-and-forget.
        } finally {
            if (stream != null) {
                try {
                    conn.closeStream(stream)
                } catch (_: Exception) {
                }
            }
        }
    }

    /** Runs a command and returns its stdout. Blocking; call from a background thread. */
    fun execCommandBlocking(command: String, timeoutMs: Long = 8000): ByteArray {
        val conn = ensureConnection()
        val stream = conn.openStream("exec:$command", timeoutMs = 5000)
        try {
            return stream.readAll(timeoutMs = timeoutMs)
        } finally {
            try {
                conn.closeStream(stream)
            } catch (_: Exception) {
            }
        }
    }

    // -------------------------------------------------------------------------
    // Remote commands (safe to call from the UI thread; run async, in order)
    // -------------------------------------------------------------------------

    private fun submit(command: String) {
        commandExecutor.execute { runShellCommand(command) }
    }

    fun sendKeyEvent(keyCode: Int) {
        submit("input keyevent $keyCode")
    }

    fun sendText(text: String) {
        if (text.isEmpty()) return
        val flattened = text.replace('\n', ' ').replace('\r', ' ')
        submit("input text ${ShellQuote.singleQuote(flattened)}")
    }

    fun tap(x: Int, y: Int, mouse: Boolean = false) {
        val source = if (mouse) "mouse" else "touchscreen"
        submit("input $source tap ${x.coerceAtLeast(0)} ${y.coerceAtLeast(0)}")
    }

    fun longPress(x: Int, y: Int, mouse: Boolean = false) {
        val source = if (mouse) "mouse" else "touchscreen"
        submit("input $source swipe $x $y $x $y 550")
    }

    /** Sends a swipe immediately (also used for discrete scrolls). */
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int = 120, mouse: Boolean = false) {
        val source = if (mouse) "mouse" else "touchscreen"
        submit("input $source swipe $x1 $y1 $x2 $y2 ${durationMs.coerceIn(10, 2000)}")
    }

    /** Mouse-pointer mode: move the (emulated) pointer to an absolute position. */
    fun mouseMove(x: Int, y: Int) {
        submit("input mouse motionevent HOVER ${x.coerceAtLeast(0)} ${y.coerceAtLeast(0)}")
    }

    /**
     * Coalesced swipe for trackpad dragging: rapid calls collapse into the
     * newest segment only, so the TV never lags behind the finger.
     */
    fun sendMouseSwipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int = 24, mouse: Boolean = false) {
        pendingMouse.set(MouseSegment(x1, y1, x2, y2, durationMs, mouse))
        if (mouseQueued.compareAndSet(false, true)) {
            commandExecutor.execute {
                mouseQueued.set(false)
                val segment = pendingMouse.getAndSet(null) ?: return@execute
                if (segment.mouse) {
                    // Mouse pointers are positioned with hover motion events.
                    runShellCommand(
                        "input mouse motionevent HOVER ${segment.x2.coerceAtLeast(0)} ${segment.y2.coerceAtLeast(0)}"
                    )
                } else {
                    runShellCommand(
                        "input touchscreen swipe ${segment.x1} ${segment.y1} ${segment.x2} ${segment.y2} ${segment.durationMs.coerceIn(5, 500)}"
                    )
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Queries & app launching (blocking; call from a background thread)
    // -------------------------------------------------------------------------

    /** Parses `wm size` output, e.g. "Physical size: 1920x1080". */
    fun queryScreenSize(): Pair<Int, Int>? {
        return try {
            val output = execCommandBlocking("wm size", timeoutMs = 5000).toString(Charsets.UTF_8)
            val regex = Regex("""(\d{3,5})x(\d{3,5})""")
            val match = regex.find(output) ?: return null
            val w = match.groupValues[1].toIntOrNull() ?: return null
            val h = match.groupValues[2].toIntOrNull() ?: return null
            if (w > 0 && h > 0) Pair(w, h) else null
        } catch (_: Exception) {
            null
        }
    }

    fun queryModelName(): String? {
        return try {
            val output = execCommandBlocking("getprop ro.product.model", timeoutMs = 5000)
                .toString(Charsets.UTF_8).trim()
            output.ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }

    /** True if the package appears to be installed on the TV (`pm path` check). */
    fun isPackageInstalled(packageName: String): Boolean {
        if (!ShellQuote.isValidPackageName(packageName)) return false
        return try {
            val output = execCommandBlocking("pm path ${ShellQuote.singleQuote(packageName)}", timeoutMs = 5000)
                .toString(Charsets.UTF_8)
            output.contains("package:")
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Launches an app on the TV by package name. Blocking; call from a
     * background thread. Returns true when the launch command was accepted.
     */
    fun launchPackage(packageName: String): Boolean {
        if (!ShellQuote.isValidPackageName(packageName)) return false
        return try {
            val output = execCommandBlocking(
                "monkey -p ${ShellQuote.singleQuote(packageName)} -c android.intent.category.LAUNCHER 1",
                timeoutMs = 8000
            ).toString(Charsets.UTF_8)
            // monkey prints "Events injected: 1" on success.
            output.contains("Events injected")
        } catch (_: Exception) {
            false
        }
    }

    /** Starts a generic intent on the TV (used for Settings). Blocking. */
    fun startIntent(action: String): Boolean {
        return try {
            execCommandBlocking("am start -a $action", timeoutMs = 8000)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Captures the TV screen as PNG bytes (`screencap -p`). Blocking. */
    fun captureScreenPng(): ByteArray? {
        return try {
            val bytes = execCommandBlocking("screencap -p", timeoutMs = 15000)
            bytes.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }
}
