package com.atvremote.app.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A service found via mDNS. [kind] is one of [TvDiscovery.KIND_*] and tells
 * which flavor of ADB the TV is offering on [port]:
 * - legacy: plain ADB over TCP (`_adb._tcp`), port usually 5555.
 * - tls-connect: wireless-debugging TLS connect port (`_adb-tls-connect._tcp`),
 *   random each time adbd restarts — only usable after pairing.
 * - tls-pairing: wireless-debugging pairing port (`_adb-tls-pairing._tcp`),
 *   used to pair with the 6-digit code.
 */
data class DiscoveredDevice(
    val name: String,
    val host: String,
    val port: Int,
    val kind: String = TvDiscovery.KIND_LEGACY
)

/**
 * Finds Android TV boxes on the local Wi-Fi via mDNS. Boxes advertise up to
 * three ADB services (legacy, TLS connect, TLS pairing); we listen for all of
 * them so both old "Network debugging" boxes and newer "Wireless debugging"
 * TVs show up. Manual IP entry is always available as a fallback.
 */
class TvDiscovery(context: Context) {

    private val appContext = context.applicationContext
    private var nsdManager: NsdManager? = null
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private var multicastLock: WifiManager.MulticastLock? = null

    var isDiscovering: Boolean = false
        private set

    fun start(onFound: (DiscoveredDevice) -> Unit, onError: (String) -> Unit = {}) {
        stop()
        multicastLock = acquireMulticastLock(MAIN_LOCK_TAG)

        val manager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (manager == null) {
            onError("Discovery is not available on this device.")
            return
        }
        nsdManager = manager

        var startedCount = 0
        for (type in ALL_SERVICE_TYPES) {
            val listener = makeListener(manager, type, onFound) {
                // One failed service type is fine as long as another started.
                if (startedCount == 0) {
                    onError("Wi-Fi discovery could not start here — you can add the TV manually by its IP address.")
                }
            }
            listeners.add(listener)
            try {
                manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
                startedCount++
            } catch (_: Throwable) {
                // Try the next service type.
            }
        }
        isDiscovering = startedCount > 0
        if (!isDiscovering) {
            onError("Wi-Fi discovery failed. Add the TV manually by IP.")
        }
    }

    fun stop() {
        val manager = nsdManager
        for (listener in listeners) {
            try {
                manager?.stopServiceDiscovery(listener)
            } catch (_: Exception) {
            }
        }
        listeners.clear()
        nsdManager = null
        isDiscovering = false
        releaseMulticastLock(multicastLock)
        multicastLock = null
    }

    /**
     * One-shot lookup: discovers [serviceType] and reports the port of the
     * first service whose resolved host equals [hostIp], or null on timeout
     * or failure. Used to refresh a wireless-debugging TV's connect port,
     * which changes whenever adbd restarts.
     */
    fun resolvePortOnce(serviceType: String, hostIp: String, timeoutMs: Long, callback: (Int?) -> Unit) {
        val manager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (manager == null) {
            callback(null)
            return
        }
        val lock = acquireMulticastLock(RESOLVE_LOCK_TAG)
        val done = AtomicBoolean(false)
        lateinit var listener: NsdManager.DiscoveryListener

        fun finish(port: Int?) {
            if (!done.compareAndSet(false, true)) return
            try {
                manager.stopServiceDiscovery(listener)
            } catch (_: Exception) {
            }
            releaseMulticastLock(lock)
            callback(port)
        }

        listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String?) {}
            override fun onDiscoveryStopped(serviceType: String?) {}
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = finish(null)
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo?) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                try {
                    manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            val hostAddress = resolved.host?.hostAddress
                            if (hostAddress == hostIp && resolved.port > 0) {
                                finish(resolved.port)
                            }
                        }

                        override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                            // Keep waiting for another candidate until timeout.
                        }
                    })
                } catch (_: Exception) {
                    // Keep waiting until timeout.
                }
            }
        }

        try {
            manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Throwable) {
            finish(null)
            return
        }
        Thread({
            try {
                Thread.sleep(timeoutMs)
            } catch (_: InterruptedException) {
            }
            finish(null)
        }, "mdns-resolve-timeout").apply { isDaemon = true }.start()
    }

    private fun makeListener(
        manager: NsdManager,
        serviceType: String,
        onFound: (DiscoveredDevice) -> Unit,
        onFailure: () -> Unit
    ): NsdManager.DiscoveryListener {
        return object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String?) {
                isDiscovering = true
            }

            override fun onDiscoveryStopped(serviceType: String?) {}

            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                try {
                    manager.stopServiceDiscovery(this)
                } catch (_: Exception) {
                }
                onFailure()
            }

            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}

            override fun onServiceLost(serviceInfo: NsdServiceInfo?) {
                // The UI reconciles its list by host; nothing to do here.
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                try {
                    manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            val hostAddress = resolved.host?.hostAddress
                            if (!hostAddress.isNullOrBlank()) {
                                val friendlyName = resolved.serviceName
                                    ?.trim('"', '\'')
                                    ?.replace(Regex("(?i)\\s*(adb|android).*$"), "")
                                    ?.trim()
                                    .orEmpty()
                                onFound(
                                    DiscoveredDevice(
                                        name = friendlyName.ifBlank { "Android TV box" },
                                        host = hostAddress,
                                        port = if (resolved.port > 0) resolved.port else 5555,
                                        kind = kindForType(serviceType)
                                    )
                                )
                            }
                        }

                        override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                            // Transient mDNS failures are common; ignore and keep scanning.
                        }
                    })
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun acquireMulticastLock(tag: String): WifiManager.MulticastLock? {
        return try {
            @Suppress("DEPRECATION")
            val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wifiManager?.createMulticastLock(tag)?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
            // Multicast lock is a nice-to-have; discovery often works without it.
            null
        }
    }

    private fun releaseMulticastLock(lock: WifiManager.MulticastLock?) {
        try {
            if (lock != null && lock.isHeld) lock.release()
        } catch (_: Exception) {
        }
    }

    companion object {
        const val LEGACY_TYPE = "_adb._tcp"
        const val TLS_CONNECT_TYPE = "_adb-tls-connect._tcp"
        const val TLS_PAIRING_TYPE = "_adb-tls-pairing._tcp"

        const val KIND_LEGACY = "legacy"
        const val KIND_TLS_CONNECT = "tls-connect"
        const val KIND_TLS_PAIRING = "tls-pairing"

        private val ALL_SERVICE_TYPES = listOf(LEGACY_TYPE, TLS_CONNECT_TYPE, TLS_PAIRING_TYPE)

        private const val MAIN_LOCK_TAG = "atvremote-mdns"
        private const val RESOLVE_LOCK_TAG = "atvremote-mdns-resolve"

        private fun kindForType(serviceType: String): String = when (serviceType) {
            TLS_CONNECT_TYPE -> KIND_TLS_CONNECT
            TLS_PAIRING_TYPE -> KIND_TLS_PAIRING
            else -> KIND_LEGACY
        }
    }
}

/** Sends a Wake-on-LAN magic packet so a sleeping TV box can wake and accept the connection. */
object WakeOnLan {
    fun send(macAddress: String): Boolean {
        val mac = parseMac(macAddress) ?: return false
        val packet = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) packet[i] = 0xFF.toByte()
        for (i in 0 until 16) {
            mac.copyInto(packet, 6 + i * 6)
        }
        return try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                val datagram = DatagramPacket(
                    packet, packet.size,
                    InetAddress.getByName("255.255.255.255"), 9
                )
                socket.send(datagram)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun parseMac(macAddress: String): ByteArray? {
        val cleaned = macAddress.trim().replace("-", ":").replace(".", "")
        val parts = cleaned.split(":").filter { it.isNotBlank() }
        if (parts.size != 6) return null
        val bytes = ByteArray(6)
        for (i in parts.indices) {
            val value = parts[i].toIntOrNull(16) ?: return null
            if (value !in 0..255) return null
            bytes[i] = value.toByte()
        }
        return bytes
    }

    fun isValidMac(macAddress: String): Boolean = parseMac(macAddress) != null
}
