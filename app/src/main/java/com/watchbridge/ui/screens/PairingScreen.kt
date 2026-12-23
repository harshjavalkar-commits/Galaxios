package com.watchbridge.ui.screens

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.R
import com.watchbridge.ble.BleAdvertiser
import com.watchbridge.ble.ConnectionStateMachine.State
import com.watchbridge.call.WatchCalls
import com.watchbridge.service.WatchBridgeService
import com.watchbridge.ui.components.CapsuleButton
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.NavigationRow
import com.watchbridge.ui.components.Platter
import com.watchbridge.ui.components.SectionHeader
import com.watchbridge.ui.components.Spinner
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.theme.SystemColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

@SuppressLint("MissingPermission")
@Composable
fun PairingScreen(
    onStartAdvertising: () -> Unit,
    onDeviceSelected: (BluetoothDevice) -> Unit,
    onConnected: () -> Unit
) {
    val context = LocalContext.current
    val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    val notStarted = remember { MutableStateFlow(State.IDLE) }
    val state by (WatchBridgeService.stateMachine?.state ?: notStarted).collectAsState()
    val notAdvertising = remember { MutableStateFlow(BleAdvertiser.State.IDLE) }
    val advertiser by (WatchBridgeService.advertiser?.state ?: notAdvertising).collectAsState()
    val paired = adapter?.bondedDevices?.toList().orEmpty()

    // With "Calls on Watch" on, pairing ends with one more step: making the watch the
    // phone's call audio. Often that link comes up with the pairing; this covers when it doesn't.
    var showCallStep by remember { mutableStateOf(false) }

    LaunchedEffect(state) {
        if (state == State.READY) {
            delay(500)
            if (WatchCalls.isEnabled(context)) showCallStep = true else onConnected()
        }
    }

    if (showCallStep) return WatchList("Paired", SystemColors.Green) {
        item {
            Platter {
                Text("One More Step for Calls", style = MaterialTheme.typography.title3)
                Text(
                    // The phone lists the watch once, under the name it was paired with
                    // ("Galaxios"); that one entry also carries the call audio
                    "On your iPhone, open Settings → Bluetooth. The watch you just paired (“Galaxios” or " +
                        "“${adapter?.name ?: "this watch"}”) should say Connected. If it doesn't, tap it.",
                    style = MaterialTheme.typography.caption1, color = MaterialTheme.colors.onSurfaceVariant
                )
            }
        }
        item { CapsuleButton("Done", onClick = onConnected) }
    }

    WatchList("Pair iPhone", SystemColors.Blue) {
        when (state) {
            State.ADVERTISING -> {
                item { Spinner(Modifier.padding(vertical = 6.dp)) }
                item {
                    Platter {
                        Text("On Your iPhone", style = MaterialTheme.typography.title3)
                        Text(
                            "1. Open Settings\n2. Tap Bluetooth\n3. Tap Galaxios",
                            style = MaterialTheme.typography.body2, color = MaterialTheme.colors.onSurfaceVariant
                        )
                    }
                }
                item {
                    CapsuleButton("Cancel", null) {
                        val machine = WatchBridgeService.stateMachine
                        WatchBridgeService.advertiser?.let { machine?.stopAdvertising(it) }
                    }
                }
            }
            State.CONNECTING, State.CONNECTED -> {
                item { Spinner(Modifier.padding(vertical = 10.dp)) }
                item { Text("Connecting…", style = MaterialTheme.typography.title3) }
                item { Footnote("Tap Pair on your iPhone if it asks") }
            }
            else -> {
                item { CapsuleButton("Start Pairing", onClick = onStartAdvertising) }
                item {
                    Footnote(
                        when {
                            state == State.BLUETOOTH_OFF -> "Bluetooth is off. Turn it on first."
                            advertiser == BleAdvertiser.State.FAILED ->
                                "Couldn't become visible. Turn Bluetooth off and on, then try again."
                            else -> "Makes this watch visible to your iPhone"
                        }
                    )
                }
            }
        }
        if (paired.isNotEmpty()) {
            item { SectionHeader("My Devices") }
            items(paired) { device ->
                NavigationRow(device.name ?: "iPhone", R.drawable.ic_phone, SystemColors.Gray) {
                    onDeviceSelected(adapter.getRemoteDevice(device.address))
                }
            }
        }
    }
}
