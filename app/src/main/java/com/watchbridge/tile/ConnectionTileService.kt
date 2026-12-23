package com.watchbridge.tile

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.tiles.EventBuilders
import com.watchbridge.MainActivity
import com.watchbridge.R
import com.watchbridge.ble.BondManager
import com.watchbridge.ble.ConnectionStateMachine.State
import com.watchbridge.phone.PhoneBattery
import com.watchbridge.phone.PhoneLink
import com.watchbridge.service.PhoneSwitch
import com.watchbridge.service.UseAndroidActivity
import com.watchbridge.service.WatchBridgeService
import com.watchbridge.settings.SettingsManager

/** The iPhone with its battery around it, and a button to reconnect or to use an Android phone. */
class ConnectionTileService : GlanceTile() {
    companion object {
        fun requestUpdate(context: Context) = updateTile<ConnectionTileService>(context)
    }

    private class Status(
        val label: String, val detail: String, val color: Int, val button: String, val target: Class<out Activity>
    )

    override val icons = listOf(R.drawable.ic_phone, R.drawable.ic_flash)

    override fun content(device: DeviceParameters, tapped: String): LayoutElement {
        val status = currentStatus()
        // Turned off in Settings: only the connection
        val battery = if (SettingsManager(this).isPhoneInfoShown) {
            WatchBridgeService.connectionManager?.phoneBattery?.value
        } else null
        val color = when {
            battery == null -> status.color
            battery.isLow -> RED
            else -> GREEN
        }
        return ring(
            (battery?.level ?: 0) / 100f, color,
            column(
                icon(R.drawable.ic_phone, 28f),
                space(3f),
                if (battery != null) level(battery) else text(status.label, 19f, bold = true),
                text(if (battery != null) phoneName() else status.detail, 13f, GRAY, lines = 2),
                space(8f),
                capsule(status.button, if (battery != null) PLATTER else BLUE, open(status.target))
            ),
            open(MainActivity::class.java, "app")
        )
    }

    private fun level(battery: PhoneBattery): LayoutElement {
        val percent = text("${battery.level}%", 30f, bold = true)
        val status = battery.status ?: return percent
        return column(percent, row(icon(R.drawable.ic_flash, 13f, GREEN), space(2f), text(status, 13f, GREEN)))
    }

    /** It may have been plugged in since the iPhone last said something. */
    override fun onTileEnterEvent(requestParams: EventBuilders.TileEnterEvent) = PhoneLink.askBattery()

    /** As on the watch's Bluetooth, or what the phone calls itself. */
    @SuppressLint("MissingPermission")
    private fun phoneName(): String {
        // Paired devices can't be listed without the Bluetooth permission
        val bluetoothName = runCatching {
            BondManager(this).getBondedDevice()?.let { it.alias ?: it.name }
        }.getOrNull()?.trim()?.ifEmpty { null }
        return bluetoothName ?: WatchBridgeService.connectionManager?.phoneDeviceName?.value ?: "iPhone"
    }

    private fun currentStatus(): Status {
        if (PhoneSwitch.isAndroid(this)) return Status(
            "Using Android", "Your iPhone is quiet", GRAY, "Use iPhone", ReconnectActivity::class.java
        )
        val state = WatchBridgeService.stateMachine?.state?.value
            ?: return Status("Not Running", "Start it to connect", RED, "Start", ReconnectActivity::class.java)
        return when (state) {
            State.READY -> Status("Connected", "iPhone", GREEN, "Use Android", UseAndroidActivity::class.java)
            State.NOT_SHARING ->
                Status("No Notifications", "Turn on sharing on iPhone", ORANGE, "Open", MainActivity::class.java)
            State.CONNECTING, State.CONNECTED, State.RECONNECTING ->
                Status("Connecting…", "To your iPhone", BLUE, "Open", MainActivity::class.java)
            State.WAITING_TO_RECONNECT ->
                Status("Disconnected", "Trying again soon", ORANGE, "Reconnect", ReconnectActivity::class.java)
            State.BLUETOOTH_OFF -> Status("Bluetooth Off", "Turn it on", RED, "Open", MainActivity::class.java)
            State.WAITING_FOR_PHONE ->
                Status("Out of Reach", "Connects when near", ORANGE, "Reconnect", ReconnectActivity::class.java)
            State.ADVERTISING -> Status("Pairing…", "Tap Galaxios on iPhone", BLUE, "Open", MainActivity::class.java)
            State.IDLE, State.DISCONNECTED ->
                Status("Disconnected", "No notifications", RED, "Reconnect", ReconnectActivity::class.java)
            State.FAILED -> Status("Not Paired", "Pair your iPhone", RED, "Open", MainActivity::class.java)
        }
    }
}
