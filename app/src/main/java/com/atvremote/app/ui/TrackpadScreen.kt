package com.atvremote.app.ui

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atvremote.app.data.KeyCodes
import kotlin.math.roundToInt

/**
 * Trackpad / mouse-pointer surface.
 *
 * The pad is a relative pointing surface: dragging moves a virtual cursor
 * (the dot on the pad) around a space the size of the TV screen. Dragging
 * also sends short touchscreen swipes at the cursor position, so scrollable
 * TV UI follows the finger, and the cursor stays in sync with where a tap
 * will land. Quick taps click, a still hold long-presses (then drags), and
 * the explicit buttons underneath guarantee click / right-click / long-press
 * work even on boxes where gestures are finicky.
 *
 * In mouse-pointer mode (settings), moves are sent as mouse MOTION events and
 * taps as mouse taps instead — some boxes show a real pointer for that.
 */
@Composable
fun TrackpadScreen(holder: RemoteHolder) {
    val haptic = LocalHapticFeedback.current
    var padWidthPx by remember { mutableStateOf(1) }
    var padHeightPx by remember { mutableStateOf(1) }
    var isDragging by remember { mutableStateOf(false) }

    val borderColor by animateColorAsState(
        targetValue = if (isDragging) Palette.Accent.copy(alpha = 0.85f) else Palette.Stroke,
        label = "padBorder"
    )

    // Cursor position in TV pixels, derived from the stored fractions.
    val cursorTvX = (holder.cursorX * holder.tvWidth).roundToInt()
    val cursorTvY = (holder.cursorY * holder.tvHeight).roundToInt()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        // -- Mode chips + reset -------------------------------------------------
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ModeChip(
                text = "Trackpad",
                selected = !holder.settings.useMousePointer,
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.updateSettings(holder.settings.copy(useMousePointer = false)) }
            )
            Spacer(Modifier.width(10.dp))
            ModeChip(
                text = "Mouse pointer",
                selected = holder.settings.useMousePointer,
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.updateSettings(holder.settings.copy(useMousePointer = true)) }
            )
            Spacer(Modifier.weight(1f))
            GhostButton(
                text = "Centre",
                height = 40.dp,
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.resetCursor() }
            )
        }

        Spacer(Modifier.height(14.dp))

        // -- The pad ---------------------------------------------------------------
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(28.dp))
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(Color(0xFF131E35), Color(0xFF0C1526))
                    )
                )
                .border(if (isDragging) 2.dp else 1.dp, borderColor, RoundedCornerShape(28.dp))
                .onSizeChanged { size ->
                    padWidthPx = size.width.coerceAtLeast(1)
                    padHeightPx = size.height.coerceAtLeast(1)
                }
                .pointerInput(holder.settings.useMousePointer, holder.settings.sensitivity, holder.tvWidth, holder.tvHeight) {
                    var activePointer: PointerId? = null
                    var lastPos = Offset.Zero
                    var downPos = Offset.Zero
                    var downTimeMs = 0L
                    var movedDistance = 0f
                    var longPressFired = false
                    var lastSentTvX = (holder.cursorX * holder.tvWidth).roundToInt()
                    var lastSentTvY = (holder.cursorY * holder.tvHeight).roundToInt()

                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == activePointer }
                                ?: event.changes.firstOrNull()
                            if (change == null) continue

                            if (change.pressed) {
                                if (activePointer == null) {
                                    activePointer = change.id
                                    lastPos = change.position
                                    downPos = change.position
                                    downTimeMs = change.uptimeMillis
                                    movedDistance = 0f
                                    longPressFired = false
                                    isDragging = true
                                    lastSentTvX = (holder.cursorX * holder.tvWidth).roundToInt()
                                    lastSentTvY = (holder.cursorY * holder.tvHeight).roundToInt()
                                } else if (change.id == activePointer) {
                                    val delta = change.position - lastPos
                                    lastPos = change.position
                                    movedDistance += delta.getDistance()

                                    // Still hold => long press at the cursor.
                                    if (!longPressFired &&
                                        change.uptimeMillis - downTimeMs > 450L &&
                                        movedDistance < 26f
                                    ) {
                                        longPressFired = true
                                        val (lx, ly) = holder.cursorPx()
                                        holder.client.longPress(lx, ly, mouse = holder.settings.useMousePointer)
                                        if (holder.settings.haptics) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }
                                    }

                                    if (delta != Offset.Zero && (movedDistance > 2f || longPressFired)) {
                                        val speedBoost = 1f + ((delta.getDistance() - 16f).coerceIn(0f, 70f) / 70f) * 0.9f
                                        val effective = delta * holder.settings.sensitivity * speedBoost
                                        val newFractionX = (holder.cursorX + effective.x / padWidthPx)
                                            .coerceIn(0.015f, 0.985f)
                                        val newFractionY = (holder.cursorY + effective.y / padHeightPx)
                                            .coerceIn(0.015f, 0.985f)
                                        holder.cursorX = newFractionX
                                        holder.cursorY = newFractionY

                                        val newTvX = (newFractionX * holder.tvWidth).roundToInt()
                                        val newTvY = (newFractionY * holder.tvHeight).roundToInt()
                                        if (holder.settings.useMousePointer) {
                                            holder.client.sendMouseSwipe(
                                                lastSentTvX, lastSentTvY, newTvX, newTvY,
                                                durationMs = 24, mouse = true
                                            )
                                        } else {
                                            holder.client.sendMouseSwipe(
                                                lastSentTvX, lastSentTvY, newTvX, newTvY,
                                                durationMs = 24, mouse = false
                                            )
                                        }
                                        lastSentTvX = newTvX
                                        lastSentTvY = newTvY
                                    }
                                }
                                change.consume()
                            } else {
                                if (change.id == activePointer) {
                                    val heldMs = change.uptimeMillis - downTimeMs
                                    if (!longPressFired && heldMs < 300L && movedDistance < 20f) {
                                        // Quick tap: click at the cursor.
                                        val (tx, ty) = holder.cursorPx()
                                        holder.client.tap(tx, ty, mouse = holder.settings.useMousePointer)
                                        if (holder.settings.haptics) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                    }
                                    activePointer = null
                                    isDragging = false
                                }
                            }
                        }
                    }
                }
        ) {
            // Dot grid texture
            Canvas(modifier = Modifier.fillMaxSize()) {
                val spacing = 26.dp.toPx()
                var x = spacing / 2
                while (x < size.width) {
                    var y = spacing / 2
                    while (y < size.height) {
                        drawCircle(
                            color = Color.White.copy(alpha = 0.05f),
                            radius = 2.2.dp.toPx(),
                            center = Offset(x, y)
                        )
                        y += spacing
                    }
                    x += spacing
                }
            }

            // Virtual cursor dot, positioned proportionally on the pad.
            if (padWidthPx > 1 && padHeightPx > 1) {
                val density = LocalDensity.current
                val dotSizePx = with(density) { 26.dp.toPx() }
                val cx = (holder.cursorX * padWidthPx - dotSizePx / 2).roundToInt()
                val cy = (holder.cursorY * padHeightPx - dotSizePx / 2).roundToInt()
                Box(
                    modifier = Modifier
                        .offset { IntOffset(cx, cy) }
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Palette.Accent.copy(alpha = 0.30f)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(11.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                    )
                }
            }

            // Live coordinates while dragging (helps aim taps precisely)
            if (isDragging) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(14.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.35f))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        "$cursorTvX, $cursorTvY",
                        fontSize = 12.sp,
                        color = Palette.Accent,
                        fontWeight = FontWeight.Medium
                    )
                }
            } else {
                Text(
                    "Drag to move · Tap to click · Hold for long-press",
                    fontSize = 12.sp,
                    color = Palette.TextSecondary.copy(alpha = 0.8f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 14.dp)
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // -- Sensitivity ------------------------------------------------------------
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Speed",
                fontSize = 13.sp,
                color = Palette.TextSecondary,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.width(12.dp))
            Slider(
                value = holder.settings.sensitivity,
                onValueChange = { holder.updateSettings(holder.settings.copy(sensitivity = it)) },
                valueRange = 0.5f..3.0f,
                steps = 9,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = Palette.Accent,
                    activeTrackColor = Palette.Accent,
                    inactiveTrackColor = Palette.SurfaceRaised
                )
            )
            Spacer(Modifier.width(10.dp))
            Text(
                "${"%.1f".format(holder.settings.sensitivity)}×",
                fontSize = 13.sp,
                color = Palette.TextPrimary,
                fontWeight = FontWeight.Medium
            )
        }

        Spacer(Modifier.height(10.dp))

        // -- Click buttons ------------------------------------------------------------
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GhostButton(
                modifier = Modifier.weight(1f),
                text = "Right-click",
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.sendKey(KeyCodes.BACK) }
            )
            GradientButton(
                modifier = Modifier.weight(1.25f),
                text = "Tap",
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.tapAtCursor() }
            )
            GhostButton(
                modifier = Modifier.weight(1f),
                text = "Long-press",
                hapticsEnabled = holder.settings.haptics,
                onClick = { holder.longPressAtCursor() }
            )
        }

        Spacer(Modifier.height(6.dp))
        Text(
            if (holder.settings.useMousePointer) {
                "Mouse mode: the TV may show a real pointer. Right-click sends Back, like a real mouse."
            } else {
                "The dot shows where a tap will land on the TV (${holder.tvWidth}×${holder.tvHeight})."
            },
            fontSize = 12.sp,
            color = Palette.TextSecondary
        )
    }
}

@Composable
private fun ModeChip(
    text: String,
    selected: Boolean,
    hapticsEnabled: Boolean,
    onClick: () -> Unit
) {
    PressableBox(
        modifier = Modifier
            .height(40.dp)
            .clip(RoundedCornerShape(50.dp))
            .background(if (selected) Palette.AccentGradient else androidx.compose.ui.graphics.Brush.linearGradient(listOf(Palette.SurfaceRaised, Palette.SurfaceRaised)))
            .border(1.dp, if (selected) Color.Transparent else Palette.Stroke, RoundedCornerShape(50.dp))
            .padding(horizontal = 16.dp),
        hapticsEnabled = hapticsEnabled,
        onClick = onClick
    ) {
        Text(
            text,
            fontSize = 13.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) Color.White else Palette.TextSecondary
        )
    }
}
