package com.atvremote.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atvremote.app.adb.ConnState
import com.atvremote.app.data.KeyCodes

@Composable
fun RemoteScreen(holder: RemoteHolder) {
    var showSettings by remember { mutableStateOf(false) }
    // Transport play/pause is a toggle: most Android TV media apps treat
    // KEYCODE_MEDIA_PLAY_PAUSE as toggle, so we mirror the icon locally.
    var isPlaying by remember { mutableStateOf(false) }
    val device = holder.activeDevice

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.PageGradient)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // -- Top bar -------------------------------------------------------------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconCircleButton(
                icon = Icons.Filled.ArrowBack,
                description = "Back to TVs",
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.screen = Screen.Devices }
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    device?.displayName ?: "Android TV",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Palette.TextPrimary,
                    maxLines = 1
                )
                Text(
                    buildString {
                        append(holder.tvModel ?: device?.addressLabel ?: "No device selected")
                        if (holder.tvModel != null && device != null) append(" · ${device.addressLabel}")
                    },
                    fontSize = 12.sp,
                    color = Palette.TextSecondary,
                    maxLines = 1
                )
            }
            StatusPill(holder.connState)
            Spacer(Modifier.width(10.dp))
            IconCircleButton(
                icon = Icons.Filled.Settings,
                description = "Remote settings",
                hapticsEnabled = holder.settings.haptics,
                onClick = { showSettings = true }
            )
            Spacer(Modifier.width(10.dp))
            IconCircleButton(
                icon = Icons.Filled.PowerSettingsNew,
                description = "Power",
                tint = Palette.Danger,
                hapticsEnabled = holder.settings.haptics,
                onClick = {
                    holder.sendKey(KeyCodes.POWER)
                    holder.showToast("Power pressed — many boxes need a long press to turn fully off")
                }
            )
        }

        // -- Connection status strip ------------------------------------------------
        ConnectionStrip(holder)

        // -- Mode switch --------------------------------------------------------------
        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
            ModeSegmentedControl(
                selected = holder.mode,
                hapticsEnabled = holder.settings.haptics,
                onSelect = { holder.mode = it }
            )
        }

        Spacer(Modifier.height(12.dp))

        // -- Active mode ---------------------------------------------------------------
        Box(modifier = Modifier.weight(1f)) {
            Crossfade(targetState = holder.mode, label = "remoteMode") { mode ->
                when (mode) {
                    RemoteMode.DPad -> DPadScreen(holder)
                    RemoteMode.Trackpad -> TrackpadScreen(holder)
                    RemoteMode.Keyboard -> KeyboardScreen(holder)
                    RemoteMode.Apps -> AppsScreen(holder)
                }
            }
        }

        // -- Transport bar (always reachable) ------------------------------------------
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconCircleButton(
                    icon = Icons.Filled.SkipPrevious,
                    description = "Previous",
                    size = 52.dp,
                    hapticsEnabled = holder.settings.haptics,
                    onClick = { holder.sendKey(KeyCodes.MEDIA_PREVIOUS) }
                )
                Spacer(Modifier.width(12.dp))
                PressableBox(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(Palette.AccentGradient),
                    hapticsEnabled = holder.settings.haptics,
                    onClick = {
                        isPlaying = !isPlaying
                        holder.sendKey(KeyCodes.MEDIA_PLAY_PAUSE)
                    }
                ) {
                    Icon(
                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = Color.White,
                        modifier = Modifier.size(32.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                IconCircleButton(
                    icon = Icons.Filled.SkipNext,
                    description = "Next",
                    size = 52.dp,
                    hapticsEnabled = holder.settings.haptics,
                    onClick = { holder.sendKey(KeyCodes.MEDIA_NEXT) }
                )

                Spacer(Modifier.weight(1f))

                PressableBox(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(Palette.SurfaceRaised)
                        .border(1.dp, Palette.Stroke, CircleShape),
                    repeat = true,
                    hapticsEnabled = holder.settings.haptics,
                    onPressStart = { holder.sendKey(KeyCodes.VOLUME_DOWN) }
                ) {
                    Icon(Icons.Filled.VolumeDown, contentDescription = "Volume down", tint = Palette.TextPrimary, modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.width(10.dp))
                IconCircleButton(
                    icon = Icons.Filled.VolumeOff,
                    description = "Mute",
                    size = 52.dp,
                    hapticsEnabled = holder.settings.haptics,
                    onClick = { holder.sendKey(KeyCodes.VOLUME_MUTE) }
                )
                Spacer(Modifier.width(10.dp))
                PressableBox(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(Palette.AccentGradient),
                    repeat = true,
                    hapticsEnabled = holder.settings.haptics,
                    onPressStart = { holder.sendKey(KeyCodes.VOLUME_UP) }
                ) {
                    Icon(Icons.Filled.VolumeUp, contentDescription = "Volume up", tint = Color.White, modifier = Modifier.size(24.dp))
                }
            }
        }
    }

    if (showSettings) {
        SettingsSheet(holder) { showSettings = false }
    }
}

@Composable
private fun ConnectionStrip(holder: RemoteHolder) {
    val state = holder.connState
    val show = state == ConnState.CONNECTING || state == ConnState.WAITING_AUTH ||
        state == ConnState.ERROR || state == ConnState.DISCONNECTED
    AnimatedVisibility(visible = show, enter = fadeIn(), exit = fadeOut()) {
        val (title, subtitle) = when (state) {
            ConnState.CONNECTING -> "Connecting to ${holder.activeDevice?.displayName ?: "TV"}…" to "Make sure the TV is awake and on the same Wi-Fi."
            ConnState.WAITING_AUTH -> "Accept the pairing prompt on the TV" to "Look for “Allow debugging?” on the big screen, then you're done forever."
            ConnState.ERROR -> "Connection problem" to (holder.connMessage ?: "Something went wrong.")
            else -> "Disconnected" to "The connection to the TV was lost."
        }
        val accent = if (state == ConnState.ERROR || state == ConnState.DISCONNECTED) Palette.Danger else Palette.Warning
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Palette.SurfaceRaised.copy(alpha = 0.92f))
                .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary)
                Text(subtitle, fontSize = 12.sp, color = Palette.TextSecondary)
            }
            if (state == ConnState.ERROR || state == ConnState.DISCONNECTED) {
                GradientButton(
                    text = "Reconnect",
                    height = 42.dp,
                    hapticsEnabled = holder.settings.haptics,
                    onClick = {
                        val device = holder.activeDevice
                        if (device != null) {
                            holder.connectTo(device)
                        }
                    }
                )
            } else if (state == ConnState.CONNECTING || state == ConnState.WAITING_AUTH) {
                GhostButton(
                    text = "Cancel",
                    height = 42.dp,
                    hapticsEnabled = holder.settings.haptics,
                    onClick = { holder.disconnect() }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(holder: RemoteHolder, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Palette.BgSoft,
        contentColor = Palette.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 8.dp)
        ) {
            Text("Remote settings", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Palette.TextPrimary)
            Spacer(Modifier.height(6.dp))
            Text(
                "Changes save automatically.",
                fontSize = 13.sp,
                color = Palette.TextSecondary
            )
            Spacer(Modifier.height(18.dp))

            SettingSwitchRow(
                title = "Vibration",
                subtitle = "Short haptic tick on button presses",
                checked = holder.settings.haptics,
                onCheckedChange = { holder.updateSettings(holder.settings.copy(haptics = it)) }
            )
            SettingSwitchRow(
                title = "Auto-reconnect",
                subtitle = "Keep retrying if the TV connection drops",
                checked = holder.settings.autoReconnect,
                onCheckedChange = { holder.updateSettings(holder.settings.copy(autoReconnect = it)) }
            )
            SettingSwitchRow(
                title = "Mouse pointer mode",
                subtitle = "Trackpad sends an emulated mouse instead of touch. Experimental — some boxes only support touch.",
                checked = holder.settings.useMousePointer,
                onCheckedChange = { holder.updateSettings(holder.settings.copy(useMousePointer = it)) }
            )
            SettingSwitchRow(
                title = "Keyboard as key events",
                subtitle = "Type by sending individual key presses. Slower, but helps in apps that ignore typed text.",
                checked = holder.settings.keyboardAsKeyevents,
                onCheckedChange = { holder.updateSettings(holder.settings.copy(keyboardAsKeyevents = it)) }
            )

            Spacer(Modifier.height(14.dp))
            GhostButton(
                modifier = Modifier.fillMaxWidth(),
                text = "Disconnect from ${holder.activeDevice?.displayName ?: "TV"}",
                hapticsEnabled = holder.settings.haptics,
                onClick = {
                    holder.disconnect()
                    onDismiss()
                    holder.screen = Screen.Devices
                }
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "Disconnecting stops auto-reconnect. The TV will ask you to pair again next time only if you removed this phone in the TV's developer options.",
                fontSize = 12.sp,
                color = Palette.TextSecondary
            )
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Palette.TextPrimary)
            Text(subtitle, fontSize = 13.sp, color = Palette.TextSecondary)
        }
        Spacer(Modifier.width(14.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Palette.Accent,
                uncheckedThumbColor = Palette.TextSecondary,
                uncheckedTrackColor = Palette.SurfaceRaised,
                uncheckedBorderColor = Palette.StrokeStrong
            )
        )
    }
}
