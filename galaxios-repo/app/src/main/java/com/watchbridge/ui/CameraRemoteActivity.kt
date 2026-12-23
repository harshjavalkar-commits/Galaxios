package com.watchbridge.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.R
import com.watchbridge.camera.CameraRemote
import com.watchbridge.phone.PhoneLink
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.WatchScreen
import com.watchbridge.ui.components.pressable
import com.watchbridge.ui.screens.LiveCameraScreen
import com.watchbridge.ui.theme.NumberStyle
import com.watchbridge.ui.theme.SystemColors
import com.watchbridge.ui.theme.WatchBridgeTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The "Camera Remote" launcher icon: a shutter button for the iPhone Camera app.
 * The remote is only active while this screen is open.
 */
class CameraRemoteActivity : ComponentActivity() {

    private companion object {
        const val PREFS_NAME = "camera_remote"
        const val KEY_TIMER_SECONDS = "timer_seconds"
    }

    private lateinit var remote: CameraRemote

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) remote.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        remote = CameraRemote(this)
        // Framing a shot takes a while; don't let the watch screen go dark meanwhile
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

        setContent {
            WatchBridgeTheme {
                val status by remote.status.collectAsState()
                val canSee by PhoneLink.connected.collectAsState()
                var live by rememberSaveable { mutableStateOf(false) }
                if (live) {
                    BackHandler { live = false }
                    LiveCameraScreen()
                } else CameraRemoteScreen(
                    onLiveView = if (canSee) ({ live = true }) else null,
                    status = status,
                    initialTimerSeconds = prefs.getInt(KEY_TIMER_SECONDS, 0),
                    onTimerChange = { prefs.edit().putInt(KEY_TIMER_SECONDS, it).apply() },
                    onShutter = remote::shutter,
                    onRetry = remote::reconnect
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
            == PackageManager.PERMISSION_GRANTED
        ) {
            remote.start()
        } else {
            permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }

    override fun onStop() {
        // Don't stay connected to the iPhone as an input device in the background
        remote.stop()
        super.onStop()
    }
}

/** Self-timer choices, cycled by the chip: 0 = take the photo right away. */
private val TIMER_OPTIONS = listOf(0, 3, 5)

@Composable
private fun CameraRemoteScreen(
    /** Null without the Galaxios app on the iPhone. */
    onLiveView: (() -> Unit)?,
    status: CameraRemote.Status,
    initialTimerSeconds: Int,
    onTimerChange: (Int) -> Unit,
    onShutter: () -> Boolean,
    onRetry: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var timerSeconds by remember {
        mutableIntStateOf(initialTimerSeconds.takeIf { it in TIMER_OPTIONS } ?: 0)
    }
    var countdown by remember { mutableIntStateOf(0) }

    fun takePhoto() {
        if (onShutter()) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1000)
            if (countdown == 1) {
                takePhoto()
            } else {
                // A light tick each second, so the countdown can be felt without looking
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            countdown -= 1
        }
    }

    val connected = status == CameraRemote.Status.CONNECTED
    WatchScreen {
        Column(
            Modifier.fillMaxSize().padding(top = 32.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween
        ) {
            Footnote(
                when (status) {
                    CameraRemote.Status.CONNECTED -> "Open Camera on your iPhone"
                    CameraRemote.Status.CONNECTING -> "Connecting…"
                    CameraRemote.Status.DISCONNECTED -> "Not connected. Tap to try again"
                    CameraRemote.Status.NO_IPHONE -> "No iPhone is paired"
                    CameraRemote.Status.UNSUPPORTED -> "Not supported on this watch"
                }
            )
            // The white shutter of the Camera app
            Box(
                Modifier.size(80.dp).pressable(label = "Take photo") {
                    when {
                        !connected -> onRetry()
                        // Tapping again during the countdown cancels it
                        countdown > 0 -> countdown = 0
                        timerSeconds == 0 -> takePhoto()
                        else -> countdown = timerSeconds
                    }
                }.border(4.dp, Color.White, CircleShape).padding(7.dp)
                    .background(if (connected) Color.White else SystemColors.Track, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (countdown > 0) Text("$countdown", style = NumberStyle.copy(fontSize = 36.sp), color = Color.Black)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallChoice(
                    R.drawable.ic_timer, if (timerSeconds == 0) "Off" else "${timerSeconds}s",
                    if (timerSeconds == 0) Color.White else SystemColors.Yellow, countdown == 0
                ) {
                    timerSeconds = TIMER_OPTIONS[(TIMER_OPTIONS.indexOf(timerSeconds) + 1) % TIMER_OPTIONS.size]
                    onTimerChange(timerSeconds)
                }
                if (onLiveView != null) SmallChoice(R.drawable.ic_camera, "Live", Color.White, true, onLiveView)
            }
        }
    }
}

@Composable
private fun SmallChoice(@DrawableRes icon: Int, label: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.height(36.dp).pressable(enabled, onClick = onClick).background(SystemColors.Platter, CircleShape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(painterResource(icon), null, Modifier.size(17.dp), tint = color)
        Text(label, style = MaterialTheme.typography.caption1, color = color, modifier = Modifier.padding(start = 5.dp))
    }
}
