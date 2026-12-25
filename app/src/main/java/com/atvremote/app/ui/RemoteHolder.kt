package com.atvremote.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.atvremote.app.adb.ConnState
import com.atvremote.app.adb.TvClient
import com.atvremote.app.data.CustomApp
import com.atvremote.app.data.DeviceStore
import com.atvremote.app.data.KeyCodes
import com.atvremote.app.data.RemoteSettings
import com.atvremote.app.data.ShellQuote
import com.atvremote.app.data.TvDevice
import com.atvremote.app.data.charToKeyCode
import com.atvremote.app.net.DiscoveredDevice
import com.atvremote.app.net.TvDiscovery
import com.atvremote.app.net.WakeOnLan
import java.util.concurrent.Executors

enum class Screen { Devices, Remote }

enum class RemoteMode { DPad, Trackpad, Keyboard, Apps }

/** A tile in the Apps tab. [startAction] is used instead of a package when non-null (e.g. Settings). */
data class QuickApp(
    val label: String,
    val packageName: String,
    val startAction: String? = null,
    val custom: Boolean = false
)

/** Pre-installed quick-launch targets. Packages are the standard Android TV ones. */
val PredefinedApps: List<QuickApp> = listOf(
    QuickApp("YouTube", "com.google.android.youtube.tv"),
    QuickApp("Netflix", "com.netflix.ninja"),
    QuickApp("Disney+", "com.disney.disneyplus"),
    QuickApp("Prime Video", "com.amazon.amazonvideoLetv"),
    QuickApp("Spotify", "com.spotify.tv.android"),
    QuickApp("Kodi", "org.xbmc.kodi"),
    QuickApp("Plex", "tv.plex"),
    QuickApp("Twitch", "tv.twitch.android.app"),
    QuickApp("Settings", "", startAction = "android.intent.action.SETTINGS")
)

/**
 * Owns all UI state and the [TvClient]. Created once in MainActivity and
 * passed down the compose tree — deliberately framework-free (no ViewModel)
 * so there is exactly one place where state lives.
 *
 * State writes arrive from background threads (connection callbacks, query
 * results); Compose snapshot state is thread-safe, so this is safe.
 */
class RemoteHolder(context: Context) {

    private val appContext = context.applicationContext
    private val store = DeviceStore(appContext)

    val client: TvClient = TvClient(appContext.filesDir)
    val discovery: TvDiscovery = TvDiscovery(appContext)

    private val ioExecutor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "remote-io").apply { isDaemon = true }
    }

    // -- Navigation ------------------------------------------------------------
    var screen by mutableStateOf(Screen.Devices)
    var mode by mutableStateOf(RemoteMode.DPad)

    // -- Devices ---------------------------------------------------------------
    val devices = mutableStateListOf<TvDevice>().apply { addAll(store.loadDevices()) }
    val discovered = mutableStateListOf<DiscoveredDevice>()
    var isScanning by mutableStateOf(false)
    var activeDevice by mutableStateOf<TvDevice?>(null)

    // -- Connection ------------------------------------------------------------
    var connState by mutableStateOf(ConnState.DISCONNECTED)
    var connMessage by mutableStateOf<String?>(null)

    // -- Wireless pairing (6-digit code) ---------------------------------------
    var pairHost by mutableStateOf("")
    var pairPort by mutableStateOf("")
    var pairCode by mutableStateOf("")
    var pairName by mutableStateOf("")
    var pairingBusy by mutableStateOf(false)
    var pairingMessage by mutableStateOf<String?>(null)

    // -- TV info (filled in after connecting) ----------------------------------
    var tvWidth by mutableStateOf(1920)
    var tvHeight by mutableStateOf(1080)
    var tvModel by mutableStateOf<String?>(null)

    // -- Settings --------------------------------------------------------------
    var settings by mutableStateOf(store.loadSettings())
        private set

    // -- Trackpad cursor (fractions of the TV screen, 0..1) ---------------------
    var cursorX by mutableStateOf(0.5f)
    var cursorY by mutableStateOf(0.5f)

    // -- Keyboard ---------------------------------------------------------------
    var pendingText by mutableStateOf("")

    // -- Feedback ---------------------------------------------------------------
    var toast by mutableStateOf<String?>(null)
    var snapshotBitmap by mutableStateOf<Bitmap?>(null)
    var snapshotLoading by mutableStateOf(false)

    // -- Custom apps ------------------------------------------------------------
    val customApps = mutableStateListOf<CustomApp>().apply { addAll(store.loadCustomApps()) }

    init {
        client.onStateChanged = { state, message ->
            val previousMessage = connMessage
            connState = state
            connMessage = message
            // Toast each distinct error once (auto-reconnect retries would
            // otherwise repeat the same message every few seconds).
            if (state == ConnState.ERROR && !message.isNullOrBlank() && message != previousMessage) {
                toast = message
            }
        }
        client.onConnected = {
            // If the TV answered with a TLS (wireless debugging) handshake,
            // remember that mode for this TV so future connects go straight
            // to the right port-refresh logic.
            val current = activeDevice
            if (client.connectedViaTls && current != null && !current.isTls) {
                updateDevice(current.id) { it.copy(mode = TvDevice.MODE_TLS) }
            }
            probeTvInfo()
        }
    }

    fun shutdown() {
        try {
            discovery.stop()
        } catch (_: Exception) {
        }
        client.shutdown()
        ioExecutor.shutdownNow()
    }

    // -------------------------------------------------------------------------
    // Devices & connection
    // -------------------------------------------------------------------------

    fun addDevice(
        name: String,
        host: String,
        port: Int,
        macAddress: String?,
        mode: String = TvDevice.MODE_LEGACY,
        guid: String? = null
    ): TvDevice {
        val cleanHost = host.trim()
        val existingIndex = devices.indexOfFirst {
            it.host.equals(cleanHost, ignoreCase = true) && it.port == port
        }
        val device = TvDevice(
            id = if (existingIndex >= 0) devices[existingIndex].id else java.util.UUID.randomUUID().toString(),
            name = name.trim().ifBlank { cleanHost },
            host = cleanHost,
            port = port,
            macAddress = macAddress?.trim()?.ifBlank { null },
            mode = mode,
            guid = guid?.trim()?.ifBlank { null }
        )
        if (existingIndex >= 0) {
            devices[existingIndex] = device
        } else {
            devices.add(0, device)
        }
        store.saveDevices(devices)
        return device
    }

    /** Applies [transform] to the saved device with [id] and persists the list. */
    fun updateDevice(id: String, transform: (TvDevice) -> TvDevice) {
        val index = devices.indexOfFirst { it.id == id }
        if (index < 0) return
        val updated = transform(devices[index])
        devices[index] = updated
        store.saveDevices(devices)
        if (activeDevice?.id == id) {
            activeDevice = updated
        }
    }

    fun removeDevice(device: TvDevice) {
        devices.removeAll { it.id == device.id }
        store.saveDevices(devices)
        if (activeDevice?.id == device.id) {
            activeDevice = null
            client.disconnect()
        }
    }

    fun connectTo(device: TvDevice) {
        activeDevice = device
        screen = Screen.Remote
        if (device.isTls) {
            // Wireless-debugging connect ports change whenever adbd restarts,
            // so refresh the port over mDNS first (bounded wait), then connect.
            ioExecutor.execute {
                wakeIfNeeded(device)
                val resolved = resolveTlsConnectPortBlocking(device.host)
                val usePort = resolved ?: device.port
                if (resolved != null && resolved != device.port) {
                    updateDevice(device.id) { it.copy(port = resolved) }
                }
                client.connect(device.host, usePort, autoReconnect = settings.autoReconnect)
            }
        } else {
            val mac = device.macAddress
            if (!mac.isNullOrBlank()) {
                ioExecutor.execute {
                    wakeIfNeeded(device)
                    client.connect(device.host, device.port, autoReconnect = settings.autoReconnect)
                }
            } else {
                client.connect(device.host, device.port, autoReconnect = settings.autoReconnect)
            }
        }
    }

    /** Best-effort Wake-on-LAN plus a short settle delay. Call off the UI thread. */
    private fun wakeIfNeeded(device: TvDevice) {
        val mac = device.macAddress ?: return
        if (mac.isBlank()) return
        WakeOnLan.send(mac)
        try {
            Thread.sleep(600)
        } catch (_: InterruptedException) {
        }
    }

    /** Blocks (background thread only) while asking mDNS for a fresh TLS connect port. */
    private fun resolveTlsConnectPortBlocking(host: String): Int? {
        val latch = java.util.concurrent.CountDownLatch(1)
        var resolvedPort: Int? = null
        try {
            discovery.resolvePortOnce(TvDiscovery.TLS_CONNECT_TYPE, host, 4500) { port ->
                resolvedPort = port
                latch.countDown()
            }
            latch.await(6, java.util.concurrent.TimeUnit.SECONDS)
        } catch (_: Exception) {
            // Fall through with whatever we have (usually null -> saved port).
        }
        return resolvedPort
    }

    // -------------------------------------------------------------------------
    // Wireless-debugging pairing (6-digit code)
    // -------------------------------------------------------------------------

    /**
     * Runs the SPAKE2 pairing handshake against the TV's pairing port using
     * the holder's form fields. On success the TV is saved in wireless mode
     * and connected right away.
     */
    fun pairWithCode() {
        val host = pairHost.trim()
        val port = pairPort.toIntOrNull()
        val code = pairCode.trim()
        when {
            host.isBlank() -> {
                pairingMessage = "Enter the TV's IP address (shown on the TV's pairing screen)."
                return
            }
            port == null || port !in 1..65535 -> {
                pairingMessage = "Enter the pairing port shown on the TV (a 5-digit number)."
                return
            }
            code.length != 6 || !code.all { it.isDigit() } -> {
                pairingMessage = "Enter the 6-digit pairing code shown on the TV."
                return
            }
        }
        if (pairingBusy) return
        pairingBusy = true
        pairingMessage = "Pairing… if the TV shows a code, make sure it matches."
        val name = pairName.trim()
        ioExecutor.execute {
            var pairedDevice: TvDevice? = null
            try {
                val guid = client.pairWithCode(host, port, code)
                // Learn the current connect port so the TV can be used immediately.
                val connectPort = resolveTlsConnectPortBlocking(host)
                val device = addDevice(
                    name = name.ifBlank { "Android TV (wireless)" },
                    host = host,
                    port = connectPort ?: port,
                    macAddress = null,
                    mode = TvDevice.MODE_TLS,
                    guid = guid
                )
                pairedDevice = device
                pairingMessage = if (connectPort != null) {
                    "Paired with ${device.displayName}! Connecting…"
                } else {
                    "Paired with ${device.displayName}! If connecting fails, enter the IP and port " +
                        "from the TV's Wireless debugging screen using “Add a TV manually” " +
                        "(Wireless debugging)."
                }
                toast = "Paired with ${device.displayName}"
            } catch (t: Throwable) {
                // Catch Throwable (not just Exception): native/reflection
                // linkage problems surface as Errors and must never crash.
                android.util.Log.e("ATVRemote", "Pairing failed", t)
                pairingMessage = "Pairing failed (${com.atvremote.app.adb.AdbTls.describeFailure(t)}). " +
                    "Try again with a fresh code from the TV."
            } finally {
                pairingBusy = false
            }
            // Connect outside the pairing try/catch so a connection problem
            // can never be misreported as (or crash out of) pairing.
            val device = pairedDevice
            if (device != null) {
                try {
                    connectTo(device)
                } catch (t: Throwable) {
                    android.util.Log.e("ATVRemote", "Post-pairing connect failed", t)
                }
            }
        }
    }

    /** Fills the pairing form from a discovered pairing service (scan results). */
    fun fillPairingForm(host: String, port: Int) {
        pairHost = host
        pairPort = port.toString()
        pairingMessage = "IP and pairing port filled in — enter the 6-digit code shown on the TV."
    }

    fun disconnect() {
        client.disconnect()
    }

    private fun probeTvInfo() {
        ioExecutor.execute {
            try {
                val size = client.queryScreenSize()
                if (size != null) {
                    tvWidth = size.first
                    tvHeight = size.second
                }
                val model = client.queryModelName()
                if (!model.isNullOrBlank()) {
                    tvModel = model
                    // Give an unnamed device a friendly name for next time.
                    val current = activeDevice
                    if (current != null && (current.name.isBlank() || current.name == current.host)) {
                        val renamed = current.copy(name = model)
                        val index = devices.indexOfFirst { it.id == current.id }
                        if (index >= 0) {
                            devices[index] = renamed
                            store.saveDevices(devices)
                            activeDevice = renamed
                        }
                    }
                }
            } catch (_: Exception) {
                // Probing is best-effort; defaults (1920x1080) remain in effect.
            }
        }
    }

    // -------------------------------------------------------------------------
    // Discovery
    // -------------------------------------------------------------------------

    fun startDiscovery() {
        discovered.clear()
        isScanning = true
        discovery.start(
            onFound = { found ->
                if (discovered.none { it.host == found.host && it.port == found.port }) {
                    discovered.add(found)
                }
            },
            onError = { message ->
                isScanning = false
                toast = message
            }
        )
        // mDNS scans wind down on their own after a while; reflect a settled
        // state in the UI after a generous window without killing results.
        ioExecutor.execute {
            try {
                Thread.sleep(20_000)
            } catch (_: InterruptedException) {
            }
            if (isScanning) {
                isScanning = false
            }
        }
    }

    fun stopDiscovery() {
        discovery.stop()
        isScanning = false
    }

    // -------------------------------------------------------------------------
    // Settings
    // -------------------------------------------------------------------------

    fun updateSettings(newSettings: RemoteSettings) {
        settings = newSettings
        store.saveSettings(newSettings)
    }

    // -------------------------------------------------------------------------
    // Remote actions (called from composables)
    // -------------------------------------------------------------------------

    fun sendKey(keyCode: Int) {
        client.sendKeyEvent(keyCode)
    }

    fun queueText(text: String) {
        pendingText += text
    }

    fun flushPendingText() {
        val text = pendingText
        if (text.isEmpty()) return
        pendingText = ""
        typeText(text)
    }

    fun typeText(text: String) {
        if (text.isEmpty()) return
        if (settings.keyboardAsKeyevents) {
            for (ch in text) {
                val code = charToKeyCode(ch)
                if (code != null) {
                    client.sendKeyEvent(code)
                }
            }
        } else {
            client.sendText(text)
        }
    }

    fun cursorPx(): Pair<Int, Int> {
        val x = (cursorX.coerceIn(0f, 1f) * tvWidth).toInt()
        val y = (cursorY.coerceIn(0f, 1f) * tvHeight).toInt()
        return x to y
    }

    fun tapAtCursor() {
        val (x, y) = cursorPx()
        client.tap(x, y, mouse = settings.useMousePointer)
    }

    fun longPressAtCursor() {
        val (x, y) = cursorPx()
        client.longPress(x, y, mouse = settings.useMousePointer)
    }

    fun resetCursor() {
        cursorX = 0.5f
        cursorY = 0.5f
    }

    // -------------------------------------------------------------------------
    // Quick-launch apps
    // -------------------------------------------------------------------------

    fun addCustomApp(label: String, packageName: String) {
        val cleanPackage = ShellQuote.sanitizePackageName(packageName)
        if (!ShellQuote.isValidPackageName(cleanPackage)) {
            toast = "That doesn't look like an Android package name (e.g. com.example.app)."
            return
        }
        val app = CustomApp(
            label = label.trim().ifBlank { cleanPackage.substringAfterLast('.') },
            packageName = cleanPackage
        )
        customApps.removeAll { it.packageName.equals(cleanPackage, ignoreCase = true) }
        customApps.add(app)
        store.saveCustomApps(customApps)
        toast = "Added ${app.label}"
    }

    fun removeCustomApp(app: CustomApp) {
        customApps.removeAll { it.packageName == app.packageName }
        store.saveCustomApps(customApps)
    }

    fun launchApp(app: QuickApp) {
        ioExecutor.execute {
            if (connState != ConnState.CONNECTED) {
                toast = "Not connected to a TV."
                return@execute
            }
            if (app.startAction != null) {
                val ok = client.startIntent(app.startAction)
                toast = if (ok) "Opening ${app.label}…" else "Couldn't open ${app.label} on the TV."
                return@execute
            }
            // Verify first so the user gets honest feedback instead of silence.
            if (!client.isPackageInstalled(app.packageName)) {
                toast = "${app.label} \"${app.packageName}\" isn't installed on this TV."
                return@execute
            }
            val ok = client.launchPackage(app.packageName)
            toast = if (ok) "Launching ${app.label}…" else "Couldn't launch ${app.label} on the TV."
        }
    }

    // -------------------------------------------------------------------------
    // Screen capture
    // -------------------------------------------------------------------------

    fun captureSnapshot() {
        if (snapshotLoading) return
        if (connState != ConnState.CONNECTED) {
            toast = "Connect to a TV first."
            return
        }
        snapshotLoading = true
        ioExecutor.execute {
            try {
                val png = client.captureScreenPng()
                val bitmap = png?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                if (bitmap != null) {
                    snapshotBitmap = bitmap
                } else {
                    toast = "Screen capture isn't available on this TV (some boxes block it)."
                }
            } catch (_: Exception) {
                toast = "Screen capture failed on this TV."
            } finally {
                snapshotLoading = false
            }
        }
    }

    fun showToast(message: String) {
        toast = message
    }

    companion object {
        /** Common keys referenced by several screens. */
        val KEY_HOME: Int = KeyCodes.HOME
    }
}
