package com.atvremote.app.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atvremote.app.data.KeyCodes
import kotlinx.coroutines.delay

/**
 * On-screen keyboard for typing into TV apps (search boxes, login fields…).
 *
 * Letters are batched and flushed as a single `input text` command after a
 * short pause — far less network chatter than one command per keystroke.
 * (Settings can switch to per-key keyevents for stubborn apps.)
 * Backspace edits the pending buffer first, exactly like a real keyboard.
 */
@Composable
fun KeyboardScreen(holder: RemoteHolder) {
    var caps by remember { mutableStateOf(false) }
    var symbols by remember { mutableStateOf(false) }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                holder.flushPendingText()
                holder.typeText(spoken)
                holder.showToast("Sent: “$spoken”")
            }
        }
    }

    fun launchMic() {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to your TV")
            }
            micLauncher.launch(intent)
        } catch (_: Exception) {
            holder.showToast("Voice input isn't available on this phone.")
        }
    }

    // Flush the typed-text buffer shortly after typing pauses.
    LaunchedEffect(holder.pendingText) {
        if (holder.pendingText.isNotEmpty()) {
            delay(450)
            holder.flushPendingText()
        }
    }
    // Leaving the keyboard mode mid-typing still delivers the text.
    DisposableEffect(Unit) {
        onDispose { holder.flushPendingText() }
    }

    fun typeChar(ch: String) {
        if (holder.settings.keyboardAsKeyevents) {
            holder.flushPendingText()
            holder.typeText(ch)
        } else {
            holder.queueText(ch)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        // -- Toolbar: navigation + mic -------------------------------------------
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ToolbarKey(
                modifier = Modifier.weight(1.1f),
                icon = Icons.Filled.ArrowBack,
                label = "Back",
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.flushPendingText(); holder.sendKey(KeyCodes.BACK) }
            )
            ToolbarKey(
                modifier = Modifier.weight(1.1f),
                icon = Icons.Filled.Home,
                label = "Home",
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.flushPendingText(); holder.sendKey(KeyCodes.HOME) }
            )
            ToolbarKey(
                modifier = Modifier.weight(0.8f),
                icon = Icons.Filled.KeyboardArrowLeft,
                label = null,
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.flushPendingText(); holder.sendKey(KeyCodes.DPAD_LEFT) }
            )
            ToolbarKey(
                modifier = Modifier.weight(0.8f),
                icon = Icons.Filled.KeyboardArrowUp,
                label = null,
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.flushPendingText(); holder.sendKey(KeyCodes.DPAD_UP) }
            )
            ToolbarKey(
                modifier = Modifier.weight(0.8f),
                icon = Icons.Filled.KeyboardArrowDown,
                label = null,
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.flushPendingText(); holder.sendKey(KeyCodes.DPAD_DOWN) }
            )
            ToolbarKey(
                modifier = Modifier.weight(0.8f),
                icon = Icons.Filled.KeyboardArrowRight,
                label = null,
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.flushPendingText(); holder.sendKey(KeyCodes.DPAD_RIGHT) }
            )
            PressableBox(
                modifier = Modifier
                    .size(50.dp)
                    .clip(CircleShape)
                    .background(Palette.AccentGradient),
                hapticsEnabled = holder.settings.haptics,
                onClick = { launchMic() }
            ) {
                Icon(Icons.Filled.Mic, contentDescription = "Voice typing", tint = Color.White, modifier = Modifier.size(24.dp))
            }
        }

        Spacer(Modifier.height(12.dp))

        // -- Key rows ---------------------------------------------------------------
        val row1 = if (symbols) "!@#$%^&*()" else "1234567890"
        val row2 = if (symbols) "-_+=/\\|~<>" else if (caps) "QWERTYUIOP" else "qwertyuiop"
        val row3 = if (symbols) ":;\"'?!.,(" else if (caps) "ASDFGHJKL" else "asdfghjkl"
        val row4Letters = if (caps && !symbols) "ZXCVBNM" else "zxcvbnm"

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            KeyRow(row1) { ch -> typeChar(ch.toString()) }
            KeyRow(row2) { ch -> typeChar(ch.toString()) }
            KeyRow(row3) { ch -> typeChar(ch.toString()) }

            // Row 4: shift toggle, letters, backspace
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SpecialKey(
                    modifier = Modifier.weight(1.15f),
                    label = if (caps) "CAPS" else "Shift",
                    active = caps,
                    hapticsEnabled = holder.settings.haptics,
                    onClick = { caps = !caps }
                )
                row4Letters.forEach { ch ->
                    LetterKey(
                        modifier = Modifier.weight(1f),
                        text = ch.toString(),
                        hapticsEnabled = holder.settings.haptics,
                        onClick = { typeChar(ch.toString()) }
                    )
                }
                PressableBox(
                    modifier = Modifier
                        .weight(1.5f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Palette.SurfaceRaised)
                        .border(1.dp, Palette.Stroke, RoundedCornerShape(14.dp)),
                    repeat = true,
                    hapticsEnabled = holder.settings.haptics,
                    onPressStart = {
                        if (holder.pendingText.isNotEmpty()) {
                            holder.pendingText = holder.pendingText.dropLast(1)
                        } else {
                            holder.sendKey(KeyCodes.DEL)
                        }
                    }
                ) { pressed ->
                    Icon(
                        Icons.Filled.Backspace,
                        contentDescription = "Delete",
                        tint = if (pressed) Palette.Accent else Palette.TextPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            // Row 5: symbols toggle, space, enter
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SpecialKey(
                    modifier = Modifier.weight(1.3f),
                    label = if (symbols) "ABC" else "?123",
                    active = symbols,
                    hapticsEnabled = holder.settings.haptics,
                    onClick = { symbols = !symbols }
                )
                LetterKey(
                    modifier = Modifier.weight(1f),
                    text = ".",
                    hapticsEnabled = holder.settings.haptics,
                    onClick = { typeChar(".") }
                )
                PressableBox(
                    modifier = Modifier
                        .weight(4.2f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Palette.SurfaceKey)
                        .border(1.dp, Palette.Stroke, RoundedCornerShape(14.dp)),
                    hapticsEnabled = holder.settings.haptics,
                    onClick = {
                        holder.flushPendingText()
                        holder.sendKey(KeyCodes.SPACE)
                    }
                ) { pressed ->
                    Text(
                        "Space",
                        fontSize = 14.sp,
                        color = if (pressed) Palette.Accent else Palette.TextSecondary,
                        fontWeight = FontWeight.Medium
                    )
                }
                PressableBox(
                    modifier = Modifier
                        .weight(1.7f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Palette.AccentGradient),
                    hapticsEnabled = holder.settings.haptics,
                    onClick = {
                        holder.flushPendingText()
                        holder.sendKey(KeyCodes.ENTER)
                    }
                ) {
                    Text(
                        "Enter ↵",
                        fontSize = 15.sp,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (holder.pendingText.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Sending typed text…",
                fontSize = 12.sp,
                color = Palette.Accent,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.KeyRow(keys: String, onKey: (Char) -> Unit) {
    Row(
        modifier = Modifier.weight(1f),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        keys.forEach { ch ->
            LetterKey(
                modifier = Modifier.weight(1f),
                text = ch.toString(),
                onClick = { onKey(ch) }
            )
        }
    }
}

@Composable
private fun LetterKey(
    modifier: Modifier = Modifier,
    text: String,
    hapticsEnabled: Boolean = true,
    onClick: () -> Unit
) {
    PressableBox(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(14.dp)),
        hapticsEnabled = hapticsEnabled,
        onClick = onClick
    ) { pressed ->
        val bg by animateColorAsState(
            targetValue = if (pressed) Palette.Accent.copy(alpha = 0.35f) else Palette.SurfaceKey,
            label = "keyBg"
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(bg)
                .border(1.dp, Palette.Stroke, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                color = if (pressed) Color.White else Palette.TextPrimary,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun SpecialKey(
    modifier: Modifier = Modifier,
    label: String,
    active: Boolean,
    hapticsEnabled: Boolean,
    onClick: () -> Unit
) {
    PressableBox(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) Palette.AccentGradient else androidx.compose.ui.graphics.Brush.linearGradient(listOf(Palette.SurfaceRaised, Palette.SurfaceRaised)))
            .border(1.dp, if (active) Color.Transparent else Palette.Stroke, RoundedCornerShape(14.dp)),
        hapticsEnabled = hapticsEnabled,
        onClick = onClick
    ) {
        Text(
            label,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (active) Color.White else Palette.TextPrimary
        )
    }
}

@Composable
private fun ToolbarKey(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String?,
    hapticsEnabled: Boolean,
    onClick: () -> Unit
) {
    PressableBox(
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.SurfaceRaised.copy(alpha = 0.92f))
            .border(1.dp, Palette.Stroke, RoundedCornerShape(14.dp)),
        hapticsEnabled = hapticsEnabled,
        onClick = onClick
    ) { pressed ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (pressed) Palette.Accent else Palette.TextPrimary,
                modifier = Modifier.size(21.dp)
            )
            if (label != null) {
                Spacer(Modifier.width(5.dp))
                Text(
                    label,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (pressed) Palette.Accent else Palette.TextPrimary
                )
            }
        }
    }
}
