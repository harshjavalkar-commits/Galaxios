package com.watchbridge.ui

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.R
import com.watchbridge.phone.PhoneLink
import com.watchbridge.phone.WatchRinger
import com.watchbridge.ui.components.CircleButton
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.WatchScreen
import com.watchbridge.ui.theme.SystemColors
import com.watchbridge.ui.theme.isSmallWatch
import com.watchbridge.ui.theme.WatchBridgeTheme

/** On the watch's screen while it rings for Find My Watch. */
class FindWatchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            WatchBridgeTheme {
                val ringing by WatchRinger.ringing.collectAsState()
                LaunchedEffect(ringing) { if (!ringing) finish() }
                BigButton(
                    "Here I am", "Your iPhone is looking for this watch",
                    R.drawable.ic_check, "Stop", SystemColors.Green
                ) { WatchRinger.stop(this) }
            }
        }
    }
}

/** Plays a sound on the iPhone, like the button in the Apple Watch's Control Centre. */
class FindPhoneActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            WatchBridgeTheme {
                val connected by PhoneLink.connected.collectAsState()
                val ringing by PhoneLink.phoneRinging.collectAsState()
                BigButton(
                    "Find iPhone",
                    when {
                        !connected -> "Your iPhone is out of reach, or its Galaxios app is closed"
                        ringing -> "Playing a sound on your iPhone"
                        else -> "Plays a loud sound, even when it's silent"
                    },
                    if (ringing) R.drawable.ic_close else R.drawable.ic_find,
                    if (ringing) "Stop" else "Play Sound",
                    if (ringing) SystemColors.Red else SystemColors.Green,
                    enabled = connected
                ) { PhoneLink.findPhone(!ringing) }
            }
        }
    }
}

@Composable
private fun BigButton(
    title: String, detail: String, @DrawableRes icon: Int, label: String, color: Color,
    enabled: Boolean = true, onClick: () -> Unit
) = WatchScreen(color) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 18.dp).padding(top = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Text(title, style = MaterialTheme.typography.title2)
        Footnote(detail)
        Spacer(Modifier.height(6.dp))
        CircleButton(
            icon, label, if (enabled) color else Color.White, if (isSmallWatch) 58.dp else 68.dp, filled = enabled, enabled = enabled,
            showLabel = true, onClick = onClick
        )
    }
}
