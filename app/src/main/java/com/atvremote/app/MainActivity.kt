package com.atvremote.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atvremote.app.ui.AtvRemoteTheme
import com.atvremote.app.ui.DeviceListScreen
import com.atvremote.app.ui.Palette
import com.atvremote.app.ui.RemoteHolder
import com.atvremote.app.ui.RemoteScreen
import com.atvremote.app.ui.Screen
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val holder = remember { RemoteHolder(applicationContext) }

            // Keep the screen awake while actually holding the remote; let it
            // sleep on the device list.
            DisposableEffect(holder.screen) {
                if (holder.screen == Screen.Remote) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                onDispose { }
            }
            // Shut the connection machinery down only when the activity is
            // truly finishing (not on configuration changes).
            DisposableEffect(Unit) {
                onDispose {
                    if (isFinishing) {
                        holder.shutdown()
                    }
                }
            }

            AtvRemoteTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Palette.Bg) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        when (holder.screen) {
                            Screen.Devices -> DeviceListScreen(holder)
                            Screen.Remote -> RemoteScreen(holder)
                        }
                        ToastOverlay(holder)
                    }
                }
            }
        }
    }
}

/** Small floating message pill (errors, launch confirmations, …). */
@Composable
private fun ToastOverlay(holder: RemoteHolder) {
    val message = holder.toast
    LaunchedEffect(message) {
        if (message != null) {
            delay(3400)
            holder.toast = null
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(bottom = 86.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        AnimatedVisibility(
            visible = message != null,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 }
        ) {
            if (message != null) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50.dp))
                        .background(Palette.SurfaceRaised.copy(alpha = 0.97f))
                        .border(1.dp, Palette.StrokeStrong, RoundedCornerShape(50.dp))
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Palette.Accent)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        message,
                        color = Palette.TextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2
                    )
                }
            }
        }
    }
}
