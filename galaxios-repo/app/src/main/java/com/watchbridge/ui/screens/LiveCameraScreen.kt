package com.watchbridge.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.R
import com.watchbridge.phone.PhoneLink
import com.watchbridge.ui.components.pressable
import com.watchbridge.ui.theme.NumberStyle
import com.watchbridge.ui.theme.SystemColors
import kotlinx.coroutines.delay

/** What the iPhone's camera sees, with a shutter: the camera is in the Galaxios app. */
@Composable
fun LiveCameraScreen() {
    val state by PhoneLink.camera.collectAsState()
    val connected by PhoneLink.connected.collectAsState()
    val preview by PhoneLink.preview.collectAsState()
    val haptics = LocalHapticFeedback.current
    var countdown by remember { mutableIntStateOf(0) }
    val recording by PhoneLink.recording.collectAsState()
    var video by remember { mutableStateOf(false) }
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(recording) {
        seconds = 0
        while (recording) {
            delay(1000)
            seconds += 1
        }
    }
    DisposableEffect(Unit) {
        PhoneLink.openCamera()
        onDispose { PhoneLink.closeCamera() }
    }
    LaunchedEffect(countdown) {
        if (countdown == 0) return@LaunchedEffect
        delay(1000)
        if (countdown == 1) {
            PhoneLink.takePhoto()
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        } else {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        countdown -= 1
    }

    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        val image = preview
        if (state == PhoneLink.Camera.ON && image != null) {
            Image(
                image.asImageBitmap(), "What the iPhone sees", Modifier.fillMaxSize(), contentScale = ContentScale.Crop
            )
            if (countdown > 0) Text("$countdown", style = NumberStyle.copy(fontSize = 70.sp))
            // Photo or video, like the iPhone's own camera; the time while recording
            Text(
                if (recording) "%d:%02d".format(seconds / 60, seconds % 60) else if (video) "VIDEO" else "PHOTO",
                style = MaterialTheme.typography.caption2, color = if (video && !recording) SystemColors.Yellow else Color.White,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 14.dp)
                    .background(if (recording) SystemColors.Red else Color.Black.copy(alpha = 0.55f), CircleShape)
                    .clickable(enabled = !recording, onClickLabel = if (video) "Take photos" else "Record video") { video = !video }
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            )
        } else {
            Text(
                when {
                    !connected -> "Your iPhone is out of reach"
                    state == PhoneLink.Camera.TAP_PHONE -> "Tap the notification on your iPhone to open the camera"
                    state == PhoneLink.Camera.NOT_ALLOWED -> "Allow the camera for Galaxios in your iPhone's Settings"
                    else -> "Opening the camera on your iPhone…"
                },
                style = MaterialTheme.typography.caption1, textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 34.dp)
            )
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            val on = state == PhoneLink.Camera.ON
            SmallButton(R.drawable.ic_timer, "Timer", on && !video) { countdown = if (countdown > 0) 0 else 3 }
            Box(
                Modifier.size(54.dp).border(3.dp, Color.White, CircleShape).padding(if (recording) 15.dp else 6.dp)
                    .clip(if (recording) RoundedCornerShape(5.dp) else CircleShape)
                    .background(if (!on) Color.Gray else if (video) SystemColors.Red else Color.White)
                    .clickable(enabled = on, onClickLabel = if (!video) "Take photo" else if (recording) "Stop recording" else "Record video") {
                        if (video) PhoneLink.recordVideo(!recording) else PhoneLink.takePhoto()
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
            )
            SmallButton(R.drawable.ic_swap, "Switch camera", on && !recording) { PhoneLink.flipCamera() }
        }
    }
}

@Composable
private fun SmallButton(icon: Int, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(38.dp).pressable(enabled, label, onClick = onClick)
            .background(Color.Black.copy(alpha = if (enabled) 0.55f else 0.3f), CircleShape),
        contentAlignment = Alignment.Center
    ) { Icon(painterResource(icon), label, Modifier.size(18.dp), tint = Color.White) }
}
