package com.atvremote.app.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atvremote.app.data.KeyCodes
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun DPadScreen(holder: RemoteHolder) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(8.dp))

        DPad(holder)

        Spacer(Modifier.height(26.dp))

        // Primary navigation row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ActionPill(
                modifier = Modifier.weight(1f),
                label = "Back",
                icon = { tint -> Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = tint, modifier = Modifier.size(24.dp)) },
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.sendKey(KeyCodes.BACK) }
            )
            ActionPill(
                modifier = Modifier.weight(1f),
                label = "Home",
                icon = { tint -> Icon(Icons.Filled.Home, contentDescription = "Home", tint = tint, modifier = Modifier.size(24.dp)) },
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.sendKey(KeyCodes.HOME) }
            )
            ActionPill(
                modifier = Modifier.weight(1f),
                label = "Recents",
                icon = { tint -> Icon(Icons.Filled.Layers, contentDescription = "Recents", tint = tint, modifier = Modifier.size(24.dp)) },
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.sendKey(KeyCodes.APP_SWITCH) }
            )
            ActionPill(
                modifier = Modifier.weight(1f),
                label = "Menu",
                icon = { tint -> Icon(Icons.Filled.Menu, contentDescription = "Menu", tint = tint, modifier = Modifier.size(24.dp)) },
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.sendKey(KeyCodes.MENU) }
            )
        }

        Spacer(Modifier.height(12.dp))

        // Secondary row: channels & quick actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ActionPill(
                modifier = Modifier.weight(1f),
                label = "CH −",
                icon = { tint -> Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Channel down", tint = tint, modifier = Modifier.size(24.dp)) },
                hapticsEnabled = holder.settings.haptics,
                repeat = true,
                onPressStart = { holder.sendKey(KeyCodes.CHANNEL_DOWN) }
            )
            ActionPill(
                modifier = Modifier.weight(1f),
                label = "Info",
                icon = { tint -> Icon(Icons.Filled.Info, contentDescription = "Info", tint = tint, modifier = Modifier.size(24.dp)) },
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.sendKey(KeyCodes.INFO) }
            )
            ActionPill(
                modifier = Modifier.weight(1f),
                label = "Search",
                icon = { tint -> Icon(Icons.Filled.Search, contentDescription = "Search", tint = tint, modifier = Modifier.size(24.dp)) },
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.sendKey(KeyCodes.SEARCH) }
            )
            ActionPill(
                modifier = Modifier.weight(1f),
                label = "CH +",
                icon = { tint -> Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Channel up", tint = tint, modifier = Modifier.size(24.dp)) },
                hapticsEnabled = holder.settings.haptics,
                repeat = true,
                onPressStart = { holder.sendKey(KeyCodes.CHANNEL_UP) }
            )
        }

        Spacer(Modifier.height(16.dp))
        Text(
            "Hold a direction to repeat · Tap OK to select",
            fontSize = 12.5.sp,
            color = Palette.TextSecondary
        )
    }
}

@Composable
private fun ActionPill(
    modifier: Modifier = Modifier,
    label: String,
    repeat: Boolean = false,
    hapticsEnabled: Boolean,
    icon: @Composable (Color) -> Unit,
    onPressStart: () -> Unit = {},
    onClick: () -> Unit = {}
) {
    PressableBox(
        modifier = modifier
            .height(66.dp)
            .clip(RoundedCornerShape(19.dp))
            .background(Palette.SurfaceRaised.copy(alpha = 0.92f))
            .border(1.dp, Palette.Stroke, RoundedCornerShape(19.dp)),
        repeat = repeat,
        hapticsEnabled = hapticsEnabled,
        onPressStart = onPressStart,
        onClick = onClick
    ) { pressed ->
        val tint = if (pressed) Palette.Accent else Palette.TextPrimary
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            icon(tint)
            Spacer(Modifier.height(3.dp))
            Text(
                label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (pressed) Palette.Accent else Palette.TextSecondary
            )
        }
    }
}

/** The big directional pad with a glowing OK centre. */
@Composable
private fun DPad(holder: RemoteHolder) {
    val haptics = holder.settings.haptics
    Box(
        modifier = Modifier.size(312.dp),
        contentAlignment = Alignment.Center
    ) {
        // Plate with a soft radial glow and decorative tick ring.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF1A2947),
                            Color(0xFF111C33),
                            Color(0xFF0B1220)
                        )
                    )
                )
                .border(1.dp, Palette.Stroke, CircleShape)
        )
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 2.dp.toPx()
            drawCircle(
                color = Palette.StrokeStrong.copy(alpha = 0.5f),
                radius = size.minDimension / 2 - 10.dp.toPx(),
                style = Stroke(width = strokeWidth)
            )
            // Tick marks around the rim
            val centre = this.center
            val ringRadius = size.minDimension / 2 - 22.dp.toPx()
            for (i in 0 until 24) {
                val angle = (i / 24f) * 2f * Math.PI.toFloat()
                val major = i % 6 == 0
                val tickLength = if (major) 9.dp.toPx() else 5.dp.toPx()
                val outer = Offset(
                    centre.x + cos(angle) * ringRadius,
                    centre.y + sin(angle) * ringRadius
                )
                val inner = Offset(
                    centre.x + cos(angle) * (ringRadius - tickLength),
                    centre.y + sin(angle) * (ringRadius - tickLength)
                )
                drawLine(
                    color = Palette.Accent.copy(alpha = if (major) 0.5f else 0.22f),
                    start = inner,
                    end = outer,
                    strokeWidth = 2.dp.toPx()
                )
            }
        }

        // Directional buttons
        DirectionButton(
            modifier = Modifier.align(Alignment.TopCenter),
            icon = { tint -> Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Up", tint = tint, modifier = Modifier.size(38.dp)) },
            hapticsEnabled = haptics,
            onPressStart = { holder.sendKey(KeyCodes.DPAD_UP) }
        )
        DirectionButton(
            modifier = Modifier.align(Alignment.BottomCenter),
            icon = { tint -> Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Down", tint = tint, modifier = Modifier.size(38.dp)) },
            hapticsEnabled = haptics,
            onPressStart = { holder.sendKey(KeyCodes.DPAD_DOWN) }
        )
        DirectionButton(
            modifier = Modifier.align(Alignment.CenterStart),
            icon = { tint -> Icon(Icons.Filled.KeyboardArrowLeft, contentDescription = "Left", tint = tint, modifier = Modifier.size(38.dp)) },
            hapticsEnabled = haptics,
            onPressStart = { holder.sendKey(KeyCodes.DPAD_LEFT) }
        )
        DirectionButton(
            modifier = Modifier.align(Alignment.CenterEnd),
            icon = { tint -> Icon(Icons.Filled.KeyboardArrowRight, contentDescription = "Right", tint = tint, modifier = Modifier.size(38.dp)) },
            hapticsEnabled = haptics,
            onPressStart = { holder.sendKey(KeyCodes.DPAD_RIGHT) }
        )

        // OK centre
        PressableBox(
            modifier = Modifier
                .size(118.dp)
                .clip(CircleShape)
                .background(Palette.AccentGradient)
                .border(2.dp, Color.White.copy(alpha = 0.18f), CircleShape),
            hapticsEnabled = haptics,
            onClick = { holder.sendKey(KeyCodes.DPAD_CENTER) }
        ) {
            Text(
                "OK",
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

@Composable
private fun DirectionButton(
    modifier: Modifier = Modifier,
    hapticsEnabled: Boolean,
    icon: @Composable (Color) -> Unit,
    onPressStart: () -> Unit
) {
    PressableBox(
        modifier = modifier
            .size(92.dp)
            .padding(10.dp),
        repeat = true,
        hapticsEnabled = hapticsEnabled,
        onPressStart = onPressStart
    ) { pressed ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(if (pressed) Palette.Accent.copy(alpha = 0.18f) else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            icon(if (pressed) Palette.Accent else Palette.TextPrimary)
        }
    }
}
