package com.atvremote.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val TileGradients: List<Brush> = listOf(
    Brush.linearGradient(listOf(Color(0xFFEF4444), Color(0xFFB91C1C))),
    Brush.linearGradient(listOf(Color(0xFF0EA5E9), Color(0xFF0369A1))),
    Brush.linearGradient(listOf(Color(0xFF8B5CF6), Color(0xFF6D28D9))),
    Brush.linearGradient(listOf(Color(0xFF22D3EE), Color(0xFF0891B2))),
    Brush.linearGradient(listOf(Color(0xFF34D399), Color(0xFF059669))),
    Brush.linearGradient(listOf(Color(0xFFF59E0B), Color(0xFFD97706))),
    Brush.linearGradient(listOf(Color(0xFFEC4899), Color(0xFFBE185D))),
    Brush.linearGradient(listOf(Color(0xFF64748B), Color(0xFF334155)))
)

@Composable
fun AppsScreen(holder: RemoteHolder) {
    var showAddDialog by remember { mutableStateOf(false) }
    var fullscreenSnapshot by remember { mutableStateOf(false) }

    val allApps = remember(holder.customApps.toList()) {
        PredefinedApps + holder.customApps.map { custom ->
            QuickApp(label = custom.label, packageName = custom.packageName, custom = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Quick launch", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary)
                Text(
                    "Opens the app on your TV",
                    fontSize = 12.5.sp,
                    color = Palette.TextSecondary
                )
            }
            IconCircleButton(
                icon = Icons.Filled.Add,
                description = "Add your own app",
                hapticsEnabled = holder.settings.haptics,
                onClick = { showAddDialog = true }
            )
        }

        Spacer(Modifier.height(12.dp))

        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            items(allApps, key = { it.packageName.ifBlank { it.label } }) { app ->
                AppTile(
                    app = app,
                    gradient = TileGradients[app.label.hashCode().mod(TileGradients.size).let { if (it < 0) -it else it }],
                    hapticsEnabled = holder.settings.haptics,
                    onClick = { holder.launchApp(app) },
                    onRemove = if (app.custom) {
                        { holder.removeCustomApp(com.atvremote.app.data.CustomApp(app.label, app.packageName)) }
                    } else {
                        null
                    }
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // -- Screen capture ---------------------------------------------------------
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.CameraAlt,
                        contentDescription = null,
                        tint = Palette.Accent,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.size(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("TV screen capture", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary)
                        Text("See what the TV is showing", fontSize = 12.5.sp, color = Palette.TextSecondary)
                    }
                    if (holder.snapshotLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = Palette.Accent,
                            strokeWidth = 2.dp
                        )
                    } else {
                        GradientButton(
                            text = "Capture",
                            height = 42.dp,
                            hapticsEnabled = holder.settings.haptics,
                            onClick = { holder.captureSnapshot() }
                        )
                    }
                }
                val bitmap = holder.snapshotBitmap
                if (bitmap != null) {
                    Spacer(Modifier.height(12.dp))
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "TV screen capture — tap to enlarge",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .border(1.dp, Palette.Stroke, RoundedCornerShape(16.dp))
                            .clickable { fullscreenSnapshot = true }
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Tap to enlarge",
                        fontSize = 12.sp,
                        color = Palette.TextSecondary,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )
                }
            }
        }
    }

    if (showAddDialog) {
        AddAppDialog(
            holder = holder,
            onDismiss = { showAddDialog = false }
        )
    }

    val dialogBitmap = holder.snapshotBitmap
    if (fullscreenSnapshot && dialogBitmap != null) {
        val bitmap = dialogBitmap
        Dialog(
                onDismissRequest = { fullscreenSnapshot = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .clickable { fullscreenSnapshot = false },
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "TV screen, full size",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                    )
                }
            }
    }
}

@Composable
private fun AppTile(
    app: QuickApp,
    gradient: Brush,
    hapticsEnabled: Boolean,
    onClick: () -> Unit,
    onRemove: (() -> Unit)?
) {
    Box(modifier = Modifier.fillMaxWidth()) {
        PressableBox(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            hapticsEnabled = hapticsEnabled,
            onClick = onClick
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(gradient)
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(20.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        initialsFor(app.label),
                        color = Color.White,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                Spacer(Modifier.height(7.dp))
                Text(
                    app.label,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Palette.TextPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (onRemove != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Palette.Danger)
                    .clickable { onRemove() },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Remove ${app.label}", tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
    }
}

private fun initialsFor(label: String): String {
    val words = label.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return "?"
    return if (words.size == 1) {
        words[0].take(2).uppercase()
    } else {
        (words[0].take(1) + words[1].take(1)).uppercase()
    }
}

@Composable
private fun AddAppDialog(holder: RemoteHolder, onDismiss: () -> Unit) {
    var label by remember { mutableStateOf("") }
    var packageName by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceRaised,
        title = { Text("Add your own app", color = Palette.TextPrimary, fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                Text(
                    "Enter the Android package name as installed on the TV (for example tv.plex or org.xbmc.kodi).",
                    color = Palette.TextSecondary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it; error = null },
                    label = { Text("Label", color = Palette.TextSecondary) },
                    placeholder = { Text("My app", color = Palette.TextSecondary.copy(alpha = 0.55f)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = TextFieldDefaults.colors(
                        focusedTextColor = Palette.TextPrimary,
                        unfocusedTextColor = Palette.TextPrimary,
                        focusedContainerColor = Palette.Surface,
                        unfocusedContainerColor = Palette.Surface,
                        focusedIndicatorColor = Palette.Accent,
                        unfocusedIndicatorColor = Palette.StrokeStrong,
                        cursorColor = Palette.Accent
                    )
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it; error = null },
                    label = { Text("Package name", color = Palette.TextSecondary) },
                    placeholder = { Text("com.example.app", color = Palette.TextSecondary.copy(alpha = 0.55f)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = TextFieldDefaults.colors(
                        focusedTextColor = Palette.TextPrimary,
                        unfocusedTextColor = Palette.TextPrimary,
                        focusedContainerColor = Palette.Surface,
                        unfocusedContainerColor = Palette.Surface,
                        focusedIndicatorColor = Palette.Accent,
                        unfocusedIndicatorColor = Palette.StrokeStrong,
                        cursorColor = Palette.Accent
                    )
                )
                if (error != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(error!!, color = Palette.Danger, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val clean = com.atvremote.app.data.ShellQuote.sanitizePackageName(packageName)
                if (!com.atvremote.app.data.ShellQuote.isValidPackageName(clean)) {
                    error = "That doesn't look like a package name (needs at least one dot, letters and underscores only)."
                } else {
                    holder.addCustomApp(label, clean)
                    onDismiss()
                }
            }) {
                Text("Add app", color = Palette.Accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = Palette.TextPrimary)
            }
        }
    )
}
