package com.atvremote.app.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A saved TV box. [host] is an IP address (or hostname) reachable on the LAN. */
data class TvDevice(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val host: String,
    val port: Int = 5555,
    val macAddress: String? = null,
    /** [MODE_LEGACY] (plain ADB, usually port 5555) or [MODE_TLS] (wireless debugging). */
    val mode: String = MODE_LEGACY,
    /** The TV's device GUID, learned during wireless pairing (identifies the cert trust). */
    val guid: String? = null
) {
    val displayName: String get() = name.ifBlank { host }
    val addressLabel: String get() = "$host:$port"

    /** True for Android 11+ Wireless debugging (TLS) devices. */
    val isTls: Boolean get() = mode == MODE_TLS

    companion object {
        const val MODE_LEGACY = "legacy"
        const val MODE_TLS = "tls"
    }
}

/** A user-added quick-launch app (Android package name on the TV). */
data class CustomApp(
    val label: String,
    val packageName: String
)

/** Remote behaviour settings, persisted between launches. */
data class RemoteSettings(
    /** Trackpad pointer speed multiplier. */
    val sensitivity: Float = 1.6f,
    /** false = trackpad (touch swipe) mode, true = absolute mouse-pointer mode (experimental). */
    val useMousePointer: Boolean = false,
    /** Type by sending per-key keyevents instead of `input text`. Slower but works in stubbon apps. */
    val keyboardAsKeyevents: Boolean = false,
    val haptics: Boolean = true,
    /** Keep trying to reconnect (with backoff) if the connection drops. */
    val autoReconnect: Boolean = true
)

/**
 * Tiny persistence layer on SharedPreferences. Devices and custom apps are
 * stored as JSON arrays; settings as individual typed keys.
 */
class DeviceStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun loadDevices(): MutableList<TvDevice> {
        val raw = prefs.getString(KEY_DEVICES, null) ?: return mutableListOf()
        val result = mutableListOf<TvDevice>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                result.add(
                    TvDevice(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        name = obj.optString("name", ""),
                        host = obj.optString("host", ""),
                        port = obj.optInt("port", 5555),
                        macAddress = obj.optString("mac", "").ifBlank { null },
                        mode = obj.optString("mode", TvDevice.MODE_LEGACY)
                            .takeIf { it == TvDevice.MODE_TLS } ?: TvDevice.MODE_LEGACY,
                        guid = obj.optString("guid", "").ifBlank { null }
                    )
                )
            }
        } catch (_: Exception) {
            // Corrupted storage: start clean rather than crash.
            return mutableListOf()
        }
        return result.filter { it.host.isNotBlank() }.toMutableList()
    }

    @Synchronized
    fun saveDevices(devices: List<TvDevice>) {
        val array = JSONArray()
        devices.forEach { device ->
            val obj = JSONObject()
            obj.put("id", device.id)
            obj.put("name", device.name)
            obj.put("host", device.host)
            obj.put("port", device.port)
            obj.put("mac", device.macAddress ?: "")
            obj.put("mode", device.mode)
            obj.put("guid", device.guid ?: "")
            array.put(obj)
        }
        prefs.edit().putString(KEY_DEVICES, array.toString()).apply()
    }

    @Synchronized
    fun loadCustomApps(): MutableList<CustomApp> {
        val raw = prefs.getString(KEY_CUSTOM_APPS, null) ?: return mutableListOf()
        val result = mutableListOf<CustomApp>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val pkg = obj.optString("packageName", "")
                if (pkg.isNotBlank()) {
                    result.add(CustomApp(label = obj.optString("label", pkg), packageName = pkg))
                }
            }
        } catch (_: Exception) {
            return mutableListOf()
        }
        return result
    }

    @Synchronized
    fun saveCustomApps(apps: List<CustomApp>) {
        val array = JSONArray()
        apps.forEach { app ->
            val obj = JSONObject()
            obj.put("label", app.label)
            obj.put("packageName", app.packageName)
            array.put(obj)
        }
        prefs.edit().putString(KEY_CUSTOM_APPS, array.toString()).apply()
    }

    fun loadSettings(): RemoteSettings {
        return RemoteSettings(
            sensitivity = prefs.getFloat(KEY_SENSITIVITY, 1.6f),
            useMousePointer = prefs.getBoolean(KEY_USE_MOUSE, false),
            keyboardAsKeyevents = prefs.getBoolean(KEY_KB_KEYEVENTS, false),
            haptics = prefs.getBoolean(KEY_HAPTICS, true),
            autoReconnect = prefs.getBoolean(KEY_AUTO_RECONNECT, true)
        )
    }

    fun saveSettings(settings: RemoteSettings) {
        prefs.edit()
            .putFloat(KEY_SENSITIVITY, settings.sensitivity)
            .putBoolean(KEY_USE_MOUSE, settings.useMousePointer)
            .putBoolean(KEY_KB_KEYEVENTS, settings.keyboardAsKeyevents)
            .putBoolean(KEY_HAPTICS, settings.haptics)
            .putBoolean(KEY_AUTO_RECONNECT, settings.autoReconnect)
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "atv_remote"
        const val KEY_DEVICES = "devices"
        const val KEY_CUSTOM_APPS = "custom_apps"
        const val KEY_SENSITIVITY = "sensitivity"
        const val KEY_USE_MOUSE = "use_mouse_pointer"
        const val KEY_KB_KEYEVENTS = "keyboard_as_keyevents"
        const val KEY_HAPTICS = "haptics"
        const val KEY_AUTO_RECONNECT = "auto_reconnect"
    }
}
