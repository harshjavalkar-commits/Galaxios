package com.watchbridge.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.watchbridge.notification.CallNotificationHandler
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.R
import com.watchbridge.ancs.AncsConstants
import com.watchbridge.call.WatchCalls
import com.watchbridge.ui.components.CircleButton
import com.watchbridge.ui.components.WatchScreen
import com.watchbridge.ui.theme.SystemColors
import com.watchbridge.ui.theme.WatchBridgeTheme

class IncomingCallActivity : ComponentActivity() {

    private var callUid: Int = -1
    private var callerName by mutableStateOf("Unknown Caller")

    /** Listens for as long as the screen exists: a call can end while the watch's screen is off. */
    private val callDismissedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getStringExtra(CallNotificationHandler.EXTRA_KIND) != CallNotificationHandler.KIND_ACTIVE) finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readExtras(intent)
        registerReceiver(
            callDismissedReceiver,
            IntentFilter(CallNotificationHandler.ACTION_CALL_DISMISSED),
            RECEIVER_NOT_EXPORTED
        )
        setContent {
            WatchBridgeTheme {
                IncomingCallScreen(
                    callerName = callerName,
                    onAccept = {
                        // Talk on the watch when it's the phone's hands-free device,
                        // otherwise answer on the phone
                        if (WatchCalls.answer(this)) finish() else performAction(AncsConstants.ACTION_POSITIVE)
                    },
                    onDecline = { performAction(AncsConstants.ACTION_NEGATIVE) }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readExtras(intent)
    }

    override fun onDestroy() {
        unregisterReceiver(callDismissedReceiver)
        super.onDestroy()
    }

    private fun readExtras(intent: Intent) {
        callUid = intent.getIntExtra("call_uid", -1)
        callerName = intent.getStringExtra("caller_name") ?: "Unknown Caller"
    }

    private fun performAction(actionId: Byte) {
        val intent = Intent("com.watchbridge.ACTION_PERFORM").apply {
            setPackage(packageName)
            putExtra("notification_uid", callUid)
            putExtra("action_id", actionId)
            putExtra("is_call", true)
        }
        sendBroadcast(intent)
        finish()
    }
}

@Composable
private fun IncomingCallScreen(callerName: String, onAccept: () -> Unit, onDecline: () -> Unit) =
    WatchScreen(SystemColors.Gray) {
        Column(
            Modifier.fillMaxSize().padding(top = 40.dp, bottom = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.padding(horizontal = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    callerName, style = MaterialTheme.typography.title1, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Text(
                    "iPhone call", style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(30.dp)) {
                CircleButton(R.drawable.ic_call_decline, "Decline", SystemColors.Red, 60.dp, filled = true, onClick = onDecline)
                CircleButton(R.drawable.ic_call_accept, "Accept", SystemColors.Green, 60.dp, filled = true, onClick = onAccept)
            }
        }
    }
