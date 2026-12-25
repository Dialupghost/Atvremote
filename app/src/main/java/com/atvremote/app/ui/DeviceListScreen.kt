package com.atvremote.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.atvremote.app.adb.ConnState
import com.atvremote.app.data.TvDevice
import com.atvremote.app.net.TvDiscovery
import com.atvremote.app.net.WakeOnLan

@Composable
fun DeviceListScreen(holder: RemoteHolder) {
    val context = LocalContext.current
    var deleteTarget by remember { mutableStateOf<TvDevice?>(null) }

    // Android 13+ needs the NEARBY_WIFI_DEVICES permission before mDNS
    // discovery is allowed. Ask once when the screen appears; manual entry
    // below always works regardless of the answer.
    var nearbyGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        nearbyGranted = granted
        if (granted) {
            holder.startDiscovery()
        } else {
            holder.showToast("Discovery permission denied — add the TV manually by IP below.")
        }
    }

    LaunchedEffect(Unit) {
        if (nearbyGranted) {
            holder.startDiscovery()
        } else {
            permissionLauncher.launch(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
    }
    DisposableEffect(Unit) {
        onDispose { holder.stopDiscovery() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.PageGradient)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        // -- Header ------------------------------------------------------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .background(Palette.AccentGradient),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.Tv, contentDescription = null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text("ATV Remote", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = Palette.TextPrimary)
                Text(
                    "Control your Android TV box",
                    fontSize = 14.sp,
                    color = Palette.TextSecondary
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        // -- Connected banner ----------------------------------------------------
        val active = holder.activeDevice
        if (active != null &&
            (holder.connState == ConnState.CONNECTED || holder.connState == ConnState.CONNECTING || holder.connState == ConnState.WAITING_AUTH)
        ) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Connected to ${active.displayName}",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Palette.TextPrimary
                        )
                        Text(active.addressLabel, fontSize = 13.sp, color = Palette.TextSecondary)
                    }
                    GradientButton(
                        text = "Open remote",
                        icon = Icons.Filled.ArrowForward,
                        height = 46.dp,
                        hapticsEnabled = holder.settings.haptics,
                        onClick = { holder.screen = Screen.Remote }
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        // -- One-time TV setup help ------------------------------------------------
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(
                    "First time? Enable network debugging on the TV",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Palette.TextPrimary
                )
                Spacer(Modifier.height(12.dp))
                SetupStep(
                    number = "1",
                    text = "On the TV, open Settings → Device Preferences (or About) and tap “Build” 7 times to unlock Developer options."
                )
                SetupStep(
                    number = "2",
                    text = "Turn on Network debugging (on NVIDIA Shield) or ADB debugging (Fire TV and most boxes) in Developer options."
                )
                SetupStep(
                    number = "3",
                    text = "Connect below, then press “Allow” on the pairing prompt shown on the TV screen. After that it just works."
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Has a “Wireless debugging” screen instead (Android 11+)? Pair with the 6-digit code below — it works on the random port shown there.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = Palette.Accent
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // -- Wireless pairing -----------------------------------------------------
        PairingCard(holder)

        Spacer(Modifier.height(16.dp))

        // -- Discovery -------------------------------------------------------------
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Wifi, contentDescription = null, tint = Palette.Accent, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Discover on Wi-Fi",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Palette.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    if (holder.isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Palette.Accent,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    GradientButton(
                        text = if (holder.isScanning) "Stop" else "Scan",
                        height = 42.dp,
                        hapticsEnabled = holder.settings.haptics,
                        onClick = {
                            if (holder.isScanning) {
                                holder.stopDiscovery()
                            } else if (nearbyGranted) {
                                holder.startDiscovery()
                            } else {
                                permissionLauncher.launch(Manifest.permission.NEARBY_WIFI_DEVICES)
                            }
                        }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (holder.isScanning) {
                        "Looking for TVs with debugging on…"
                    } else {
                        "TVs found on this network will appear here. You can also add one manually below."
                    },
                    fontSize = 13.sp,
                    color = Palette.TextSecondary
                )
                if (holder.discovered.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                }
                holder.discovered.forEach { found ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(found.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Palette.TextPrimary)
                            Text(
                                buildString {
                                    append("${found.host}:${found.port}")
                                    when (found.kind) {
                                        TvDiscovery.KIND_TLS_CONNECT -> append("  ·  Wireless debugging")
                                        TvDiscovery.KIND_TLS_PAIRING -> append("  ·  Pairing (use the code card above)")
                                        else -> append("  ·  Network debugging")
                                    }
                                },
                                fontSize = 13.sp,
                                color = Palette.TextSecondary
                            )
                        }
                        if (found.kind == TvDiscovery.KIND_TLS_PAIRING) {
                            GhostButton(
                                text = "Use for pairing",
                                height = 42.dp,
                                hapticsEnabled = holder.settings.haptics,
                                onClick = {
                                    holder.stopDiscovery()
                                    holder.fillPairingForm(found.host, found.port)
                                }
                            )
                        } else {
                            GhostButton(
                                text = "Connect",
                                height = 42.dp,
                                hapticsEnabled = holder.settings.haptics,
                                onClick = {
                                    val device = holder.addDevice(
                                        name = found.name,
                                        host = found.host,
                                        port = found.port,
                                        macAddress = null,
                                        mode = if (found.kind == TvDiscovery.KIND_TLS_CONNECT) {
                                            TvDevice.MODE_TLS
                                        } else {
                                            TvDevice.MODE_LEGACY
                                        }
                                    )
                                    holder.stopDiscovery()
                                    holder.connectTo(device)
                                }
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // -- Add manually ------------------------------------------------------------
        AddDeviceForm(holder)

        Spacer(Modifier.height(20.dp))

        // -- Saved devices -----------------------------------------------------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Your TVs",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = Palette.TextPrimary
            )
            Spacer(Modifier.width(10.dp))
            Text("${holder.devices.size}", fontSize = 14.sp, color = Palette.TextSecondary)
        }
        Spacer(Modifier.height(10.dp))

        if (holder.devices.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Filled.Tv,
                        contentDescription = null,
                        tint = Palette.TextSecondary,
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "No TVs saved yet",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = Palette.TextPrimary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Scan the Wi-Fi or add your box by its IP address above.",
                        fontSize = 13.sp,
                        color = Palette.TextSecondary
                    )
                }
            }
        } else {
            holder.devices.forEach { device ->
                val isActive = holder.activeDevice?.id == device.id
                val isBusy = isActive &&
                    (holder.connState == ConnState.CONNECTING || holder.connState == ConnState.WAITING_AUTH)
                val isConnected = isActive && holder.connState == ConnState.CONNECTED
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .background(Palette.AccentGradient),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.Tv, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                device.displayName,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Palette.TextPrimary
                            )
                            Text(
                                buildString {
                                    append(device.addressLabel)
                                    append(if (device.isTls) "  ·  Wireless debugging" else "  ·  Network debugging")
                                    if (!device.macAddress.isNullOrBlank()) append("  ·  MAC ${device.macAddress}")
                                },
                                fontSize = 13.sp,
                                color = Palette.TextSecondary
                            )
                            if (isBusy) {
                                Text(
                                    if (holder.connState == ConnState.WAITING_AUTH) {
                                        "Waiting for you to accept on the TV…"
                                    } else {
                                        "Connecting…"
                                    },
                                    fontSize = 12.sp,
                                    color = Palette.Warning
                                )
                            }
                        }
                        if (isConnected) {
                            GradientButton(
                                text = "Remote",
                                icon = Icons.Filled.ArrowForward,
                                height = 44.dp,
                                hapticsEnabled = holder.settings.haptics,
                                onClick = { holder.screen = Screen.Remote }
                            )
                        } else {
                            GradientButton(
                                text = if (isBusy) "…" else "Connect",
                                height = 44.dp,
                                enabled = !isBusy,
                                hapticsEnabled = holder.settings.haptics,
                                onClick = { holder.connectTo(device) }
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        IconCircleButton(
                            icon = Icons.Filled.Delete,
                            description = "Remove ${device.displayName}",
                            size = 44.dp,
                            tint = Palette.Danger,
                            hapticsEnabled = holder.settings.haptics,
                            onClick = { deleteTarget = device }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            "Tip: phone and TV must be on the same Wi-Fi network. Network debugging uses port 5555; " +
                "Wireless debugging (Android 11+) needs pairing with a code first, then connects on the port shown on the TV.",
            fontSize = 12.sp,
            color = Palette.TextSecondary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Spacer(Modifier.height(8.dp))
    }

    // -- Delete confirmation -----------------------------------------------------
    val target = deleteTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = Palette.SurfaceRaised,
            title = { Text("Remove this TV?", color = Palette.TextPrimary, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "${target.displayName} (${target.addressLabel}) will be removed from this phone.",
                    color = Palette.TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    holder.removeDevice(target)
                    deleteTarget = null
                    holder.showToast("Removed ${target.displayName}")
                }) {
                    Text("Remove", color = Palette.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Cancel", color = Palette.TextPrimary)
                }
            }
        )
    }
}

/**
 * Card for pairing with Android 11+ Wireless debugging: the TV shows an IP
 * address, a pairing port and a 6-digit code under
 * Settings → Network → Wireless debugging → Pair with code.
 */
@Composable
private fun PairingCard(holder: RemoteHolder) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Lock, contentDescription = null, tint = Palette.Accent, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    "Pair with code (Wireless debugging)",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Palette.TextPrimary
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "On the TV open Settings → Network → Wireless debugging → “Pair with code”. " +
                    "It shows an IP address, a pairing port and a 6-digit code — enter them here quickly (the code expires).",
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                color = Palette.TextSecondary
            )
            Spacer(Modifier.height(14.dp))

            RemoteTextField(
                value = holder.pairName,
                onValueChange = { holder.pairName = it; holder.pairingMessage = null },
                label = "Name (optional)",
                placeholder = "Living room TV"
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                RemoteTextField(
                    value = holder.pairHost,
                    onValueChange = { holder.pairHost = it; holder.pairingMessage = null },
                    label = "TV IP address",
                    placeholder = "192.168.1.50",
                    modifier = Modifier.weight(1.6f),
                    keyboardType = KeyboardType.Text
                )
                RemoteTextField(
                    value = holder.pairPort,
                    onValueChange = { holder.pairPort = it.filter { ch -> ch.isDigit() }; holder.pairingMessage = null },
                    label = "Pairing port",
                    placeholder = "37193",
                    modifier = Modifier.weight(1f),
                    keyboardType = KeyboardType.Number
                )
            }
            Spacer(Modifier.height(12.dp))
            RemoteTextField(
                value = holder.pairCode,
                onValueChange = { holder.pairCode = it.filter { ch -> ch.isDigit() }.take(6); holder.pairingMessage = null },
                label = "6-digit pairing code",
                placeholder = "123456",
                keyboardType = KeyboardType.Number
            )

            val message = holder.pairingMessage
            if (message != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    message,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = if (holder.pairingBusy) Palette.TextSecondary else Palette.Accent
                )
            }

            Spacer(Modifier.height(16.dp))
            GradientButton(
                modifier = Modifier.fillMaxWidth(),
                text = if (holder.pairingBusy) "Pairing…" else "Pair with code",
                icon = Icons.Filled.Lock,
                enabled = !holder.pairingBusy,
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.pairWithCode() }
            )
        }
    }
}

@Composable
private fun SetupStep(number: String, text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(Palette.AccentGradient),
            contentAlignment = Alignment.Center
        ) {
            Text(number, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Text(text, fontSize = 14.sp, color = Palette.TextSecondary, lineHeight = 20.sp)
    }
}

@Composable
private fun AddDeviceForm(holder: RemoteHolder) {
    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("5555") }
    var mac by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var wireless by remember { mutableStateOf(false) }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = Palette.Accent, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    "Add a TV manually",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Palette.TextPrimary
                )
            }
            Spacer(Modifier.height(14.dp))

            // Connection flavor: plain Network debugging (5555) vs the newer
            // Wireless debugging TLS port (only works after code pairing).
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (wireless) {
                    GhostButton(
                        modifier = Modifier.weight(1f),
                        text = "Network debugging",
                        height = 44.dp,
                        hapticsEnabled = holder.settings.haptics,
                        onClick = {
                            wireless = false
                            if (port.isEmpty()) port = "5555"
                            error = null
                        }
                    )
                    GradientButton(
                        modifier = Modifier.weight(1f),
                        text = "Wireless debugging",
                        height = 44.dp,
                        hapticsEnabled = holder.settings.haptics,
                        onClick = { }
                    )
                } else {
                    GradientButton(
                        modifier = Modifier.weight(1f),
                        text = "Network debugging",
                        height = 44.dp,
                        hapticsEnabled = holder.settings.haptics,
                        onClick = { }
                    )
                    GhostButton(
                        modifier = Modifier.weight(1f),
                        text = "Wireless debugging",
                        height = 44.dp,
                        hapticsEnabled = holder.settings.haptics,
                        onClick = {
                            wireless = true
                            if (port == "5555") port = ""
                            error = null
                        }
                    )
                }
            }
            Spacer(Modifier.height(14.dp))

            RemoteTextField(
                value = name,
                onValueChange = { name = it; error = null },
                label = "Name (optional)",
                placeholder = "Living room TV"
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                RemoteTextField(
                    value = host,
                    onValueChange = { host = it; error = null },
                    label = "IP address",
                    placeholder = "192.168.1.50",
                    modifier = Modifier.weight(1.6f),
                    keyboardType = KeyboardType.Text
                )
                RemoteTextField(
                    value = port,
                    onValueChange = { port = it.filter { ch -> ch.isDigit() }; error = null },
                    label = if (wireless) "Connect port" else "Port",
                    placeholder = if (wireless) "37193" else "5555",
                    modifier = Modifier.weight(1f),
                    keyboardType = KeyboardType.Number
                )
            }
            Spacer(Modifier.height(12.dp))
            RemoteTextField(
                value = mac,
                onValueChange = { mac = it; error = null },
                label = "MAC address (optional, for Wake-on-LAN)",
                placeholder = "AA:BB:CC:DD:EE:FF",
                keyboardType = KeyboardType.Ascii
            )

            if (error != null) {
                Spacer(Modifier.height(12.dp))
                Text(error!!, fontSize = 13.sp, color = Palette.Danger)
            }

            if (wireless) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "Enter the IP and connect port from the TV's Wireless debugging screen (same IP, different port than pairing). Pair with the code above first if you haven't.",
                    fontSize = 12.5.sp,
                    color = Palette.Warning,
                    lineHeight = 17.sp
                )
            } else if (port.isNotBlank() && port != "5555") {
                Spacer(Modifier.height(10.dp))
                Text(
                    "Note: Network debugging normally uses port 5555. If your TV shows a random-looking port under Wireless debugging, pair with the code above and switch this to Wireless debugging.",
                    fontSize = 12.5.sp,
                    color = Palette.Warning,
                    lineHeight = 17.sp
                )
            }

            Spacer(Modifier.height(16.dp))
            GradientButton(
                modifier = Modifier.fillMaxWidth(),
                text = "Add & connect",
                icon = Icons.Filled.Tv,
                hapticsEnabled = holder.settings.haptics,
                onClick = {
                    val validationError = validateHostPortMac(host, port, mac)
                    if (validationError != null) {
                        error = validationError
                    } else {
                        val device = holder.addDevice(
                            name = name,
                            host = host.trim(),
                            port = port.toInt(),
                            macAddress = mac.trim().ifBlank { null },
                            mode = if (wireless) TvDevice.MODE_TLS else TvDevice.MODE_LEGACY
                        )
                        holder.connectTo(device)
                    }
                }
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "Find the IP in the TV's Settings → Network. It looks like 192.168.x.x.",
                fontSize = 12.sp,
                color = Palette.TextSecondary
            )
        }
    }
}

@Composable
private fun RemoteTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, color = Palette.TextSecondary) },
        placeholder = { Text(placeholder, color = Palette.TextSecondary.copy(alpha = 0.55f)) },
        singleLine = true,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            autoCorrectEnabled = false
        ),
        colors = TextFieldDefaults.colors(
            focusedTextColor = Palette.TextPrimary,
            unfocusedTextColor = Palette.TextPrimary,
            focusedContainerColor = Palette.Surface,
            unfocusedContainerColor = Palette.Surface,
            focusedIndicatorColor = Palette.Accent,
            unfocusedIndicatorColor = Palette.StrokeStrong,
            cursorColor = Palette.Accent,
            focusedLabelColor = Palette.Accent,
            unfocusedLabelColor = Palette.TextSecondary
        )
    )
}

private val IPV4_REGEX = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
private val HOSTNAME_REGEX = Regex("""^[A-Za-z0-9]([A-Za-z0-9.\-]*[A-Za-z0-9])?$""")

private fun validateHostPortMac(host: String, portText: String, mac: String): String? {
    val cleanHost = host.trim()
    if (cleanHost.isEmpty()) return "Enter the TV's IP address."
    val ipMatch = IPV4_REGEX.matchEntire(cleanHost)
    if (ipMatch != null) {
        val octetsOk = ipMatch.groupValues.drop(1).all { (it.toIntOrNull() ?: 999) in 0..255 }
        if (!octetsOk) return "That IP address has an invalid number."
    } else if (!HOSTNAME_REGEX.matches(cleanHost)) {
        return "Enter a valid IPv4 address (like 192.168.1.50) or hostname."
    }
    val port = portText.toIntOrNull() ?: return "Enter the ADB port (usually 5555)."
    if (port !in 1..65535) return "Port must be between 1 and 65535."
    if (mac.isNotBlank() && !WakeOnLan.isValidMac(mac)) {
        return "That MAC address doesn't look right (like AA:BB:CC:DD:EE:FF)."
    }
    return null
}
