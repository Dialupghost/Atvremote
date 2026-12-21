package com.atvremote.app.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** A TV box found via mDNS (network ADB advertises as `_adb._tcp`). */
data class DiscoveredDevice(
    val name: String,
    val host: String,
    val port: Int
)

/**
 * Finds Android TV boxes on the local Wi-Fi that have network debugging
 * enabled. These boxes advertise an `_adb._tcp` mDNS service, which is
 * exactly what we need. Manual IP entry is always available as a fallback.
 */
class TvDiscovery(context: Context) {

    private val appContext = context.applicationContext
    private var nsdManager: NsdManager? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    var isDiscovering: Boolean = false
        private set

    fun start(onFound: (DiscoveredDevice) -> Unit, onError: (String) -> Unit = {}) {
        stop()
        try {
            @Suppress("DEPRECATION")
            val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifiManager?.createMulticastLock("atvremote-mdns")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
            // Multicast lock is a nice-to-have; discovery often works without it.
        }

        val manager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (manager == null) {
            onError("Discovery is not available on this device.")
            return
        }
        nsdManager = manager

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String?) {
                isDiscovering = true
            }

            override fun onDiscoveryStopped(serviceType: String?) {
                isDiscovering = false
            }

            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                isDiscovering = false
                try {
                    manager.stopServiceDiscovery(this)
                } catch (_: Exception) {
                }
                onError("Wi-Fi discovery could not start here — you can add the TV manually by its IP address.")
            }

            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {
                isDiscovering = false
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                try {
                    @Suppress("DEPRECATION")
                    manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        @Suppress("DEPRECATION")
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
                                        port = if (resolved.port > 0) resolved.port else 5555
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

            override fun onServiceLost(serviceInfo: NsdServiceInfo?) {
                // The UI reconciles its list by host; nothing to do here.
            }
        }
        discoveryListener = listener
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            isDiscovering = true
        } catch (e: Exception) {
            isDiscovering = false
            onError("Wi-Fi discovery failed (${e.message}). Add the TV manually by IP.")
        }
    }

    fun stop() {
        val manager = nsdManager
        val listener = discoveryListener
        if (manager != null && listener != null) {
            try {
                manager.stopServiceDiscovery(listener)
            } catch (_: Exception) {
            }
        }
        discoveryListener = null
        nsdManager = null
        isDiscovering = false
        try {
            multicastLock?.release()
        } catch (_: Exception) {
        }
        multicastLock = null
    }

    private companion object {
        const val SERVICE_TYPE = "_adb._tcp"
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
