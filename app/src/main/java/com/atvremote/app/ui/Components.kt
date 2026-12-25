package com.atvremote.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atvremote.app.adb.ConnState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The one pressable surface used across the whole remote. It gives every
 * control the same satisfying feel: slight spring scale-down while pressed,
 * a haptic tick, and — when [repeat] is true (D-pad directions, volume,
 * backspace) — auto-repeat after a short hold delay, just like a real remote.
 *
 * Non-repeat buttons fire [onClick] on release (standard button behaviour);
 * repeat buttons fire [onPressStart] immediately and then repeatedly.
 */
@Composable
fun PressableBox(
    modifier: Modifier = Modifier,
    repeat: Boolean = false,
    hapticsEnabled: Boolean = true,
    onPressStart: () -> Unit = {},
    onPressEnd: () -> Unit = {},
    onClick: () -> Unit = {},
    content: @Composable BoxScope.(pressed: Boolean) -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 420f),
        label = "pressScale"
    )
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    // pointerInput only restarts when its keys change, so always call the
    // latest lambdas through updated-state holders (important for keys whose
    // action changes, like the keyboard's symbol layer).
    val latestOnClick = rememberUpdatedState(onClick)
    val latestOnPressStart = rememberUpdatedState(onPressStart)
    val latestOnPressEnd = rememberUpdatedState(onPressEnd)

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .pointerInput(repeat, hapticsEnabled) {
                detectTapGestures(
                    onPress = { _ ->
                        pressed = true
                        latestOnPressStart.value()
                        if (hapticsEnabled) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        if (repeat) {
                            val job = scope.launch {
                                delay(380)
                                while (isActive) {
                                    latestOnPressStart.value()
                                    delay(85)
                                }
                            }
                            try {
                                tryAwaitRelease()
                            } finally {
                                job.cancel()
                            }
                        } else {
                            val released = tryAwaitRelease()
                            if (released) latestOnClick.value()
                        }
                        pressed = false
                        latestOnPressEnd.value()
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        content(pressed)
    }
}

/** Frosted card used for panels and list rows. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(Palette.Surface.copy(alpha = 0.88f))
            .border(1.dp, Palette.Stroke, RoundedCornerShape(24.dp))
    ) {
        content()
    }
}

/** Primary gradient button with an icon and label. */
@Composable
fun GradientButton(
    modifier: Modifier = Modifier,
    text: String,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    hapticsEnabled: Boolean = true,
    height: Dp = 54.dp,
    onClick: () -> Unit
) {
    PressableBox(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(18.dp))
            .background(if (enabled) Palette.AccentGradient else Brush.linearGradient(listOf(Palette.SurfaceKey, Palette.SurfaceKey))),
        hapticsEnabled = hapticsEnabled,
        onClick = { if (enabled) onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/** Quiet bordered button (secondary actions). */
@Composable
fun GhostButton(
    modifier: Modifier = Modifier,
    text: String,
    icon: ImageVector? = null,
    hapticsEnabled: Boolean = true,
    height: Dp = 54.dp,
    onClick: () -> Unit
) {
    PressableBox(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(18.dp))
            .background(Palette.SurfaceRaised.copy(alpha = 0.9f))
            .border(1.dp, Palette.Stroke, RoundedCornerShape(18.dp)),
        hapticsEnabled = hapticsEnabled,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = Palette.TextPrimary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text,
                color = Palette.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

/** Circular icon-only button with a frosted background. */
@Composable
fun IconCircleButton(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    tint: Color = Palette.TextPrimary,
    background: Brush? = null,
    hapticsEnabled: Boolean = true,
    onClick: () -> Unit
) {
    PressableBox(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(background ?: Brush.linearGradient(listOf(Palette.SurfaceRaised, Palette.SurfaceRaised)))
            .border(1.dp, Palette.Stroke, CircleShape)
            .semantics { contentDescription = description },
        hapticsEnabled = hapticsEnabled,
        onClick = onClick
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(size * 0.46f))
    }
}

/** Small animated connection indicator: label + breathing status dot. */
@Composable
fun StatusPill(state: ConnState) {
    val (dotColor, label) = when (state) {
        ConnState.CONNECTED -> Palette.Success to "Connected"
        ConnState.CONNECTING -> Palette.Warning to "Connecting…"
        ConnState.WAITING_AUTH -> Palette.Warning to "Accept on TV"
        ConnState.ERROR -> Palette.Danger to "Error"
        ConnState.DISCONNECTED -> Palette.TextSecondary to "Offline"
    }
    val transition = rememberInfiniteTransition(label = "statusPulse")
    val pulsing = state == ConnState.CONNECTED || state == ConnState.WAITING_AUTH
    val pulseSpec: InfiniteRepeatableSpec<Float> =
        if (pulsing) {
            infiniteRepeatable(tween(1100), RepeatMode.Reverse)
        } else {
            infiniteRepeatable(tween(1))
        }
    val pulse by transition.animateFloat(
        initialValue = 0.7f,
        // When not pulsing initial == target, so the dot stays still.
        targetValue = if (pulsing) 1f else 0.7f,
        animationSpec = pulseSpec,
        label = "pulseAlpha"
    )
    val animatedDot by animateColorAsState(dotColor, label = "dotColor")

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50.dp))
            .background(Palette.SurfaceRaised.copy(alpha = 0.92f))
            .border(1.dp, Palette.Stroke, RoundedCornerShape(50.dp))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(animatedDot.copy(alpha = pulse))
        )
        Spacer(Modifier.width(8.dp))
        Text(label, color = animatedDot, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** The four-way mode switch (D-Pad / Trackpad / Keyboard / Apps). */
@Composable
fun ModeSegmentedControl(
    selected: RemoteMode,
    hapticsEnabled: Boolean,
    onSelect: (RemoteMode) -> Unit
) {
    val modes = listOf(
        RemoteMode.DPad to "D-Pad",
        RemoteMode.Trackpad to "Trackpad",
        RemoteMode.Keyboard to "Keys",
        RemoteMode.Apps to "Apps"
    )
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Palette.Surface.copy(alpha = 0.9f))
            .border(1.dp, Palette.Stroke, RoundedCornerShape(20.dp))
            .padding(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        modes.forEach { (mode, label) ->
            val isSelected = mode == selected
            PressableBox(
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(if (isSelected) Palette.AccentGradient else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent))),
                hapticsEnabled = hapticsEnabled,
                onClick = { onSelect(mode) }
            ) { pressed ->
                val bgAlpha by animateFloatAsState(if (pressed && !isSelected) 0.12f else 0f, label = "segPress")
                if (!isSelected && bgAlpha > 0.01f) {
                    Box(
                        Modifier.size(200.dp).background(Palette.Accent.copy(alpha = bgAlpha))
                    )
                }
                Text(
                    label,
                    color = if (isSelected) Color.White else Palette.TextSecondary,
                    fontSize = 14.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}
