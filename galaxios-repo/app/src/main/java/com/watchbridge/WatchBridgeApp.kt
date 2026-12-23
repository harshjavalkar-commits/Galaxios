package com.watchbridge

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.watchbridge.notification.NotificationChannels
import com.watchbridge.phone.PhoneLink
import com.watchbridge.settings.SettingsManager
import com.watchbridge.workout.WorkoutRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class WatchBridgeApp : Application() {

    companion object {
        const val SERVICE_CHANNEL_ID = "watchbridge_service"
        const val CONNECTION_ALERTS_CHANNEL_ID = "watchbridge_connection_alerts"
        const val MEDIA_CHANNEL_ID = "watchbridge_media"
        const val PHONE_BATTERY_CHANNEL_ID = "watchbridge_phone_battery"
        const val REST_TIMER_CHANNEL_ID = "watchbridge_rest_timer"
        const val LEFT_BEHIND_CHANNEL_ID = "watchbridge_left_behind"
        const val FIND_WATCH_CHANNEL_ID = "watchbridge_find_watch"
    }

    override fun onCreate() {
        super.onCreate()
        PhoneLink.init(this)
        createServiceChannel()
        NotificationChannels.createAll(this, vibrate = SettingsManager(this).isVibrationEnabled)
        // A workout that was cut off when Android ended the app
        CoroutineScope(Dispatchers.Default).launch {
            if (WorkoutRecorder.recover(this@WatchBridgeApp) != null) PhoneLink.sendWorkouts()
        }
    }

    private fun createServiceChannel() {
        val channel = NotificationChannel(
            SERVICE_CHANNEL_ID,
            getString(R.string.notification_channel_service),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps BLE connection alive"
            setShowBadge(false)
        }

        val alerts = NotificationChannel(
            CONNECTION_ALERTS_CHANNEL_ID,
            "Connection alerts",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Problems that stop phone notifications, like Bluetooth being off"
            setShowBadge(false)
        }

        val media = NotificationChannel(
            MEDIA_CHANNEL_ID,
            "Now playing",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Music playing on your phone, with playback controls"
            setShowBadge(false)
        }

        val phoneBattery = NotificationChannel(
            PHONE_BATTERY_CHANNEL_ID,
            "Phone battery",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alert when the phone's battery runs low"
            setShowBadge(false)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 200, 100, 200)
        }

        val restTimer = NotificationChannel(
            REST_TIMER_CHANNEL_ID,
            "Rest timer",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Rest timer finished"
            setShowBadge(false)
            enableVibration(true)
            // Long, insistent: has to be felt mid-workout with the arm in motion
            vibrationPattern = longArrayOf(0, 400, 150, 400, 150, 600)
        }

        val leftBehind = NotificationChannel(
            LEFT_BEHIND_CHANNEL_ID,
            "iPhone left behind",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "When the iPhone stays out of reach"
            setShowBadge(false)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 300, 150, 300)
        }

        // Silent: WatchRinger plays the sound and vibrates itself
        val findWatch = NotificationChannel(
            FIND_WATCH_CHANNEL_ID,
            "Find my watch",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "When the iPhone is looking for the watch"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(
            listOf(channel, alerts, media, phoneBattery, restTimer, leftBehind, findWatch)
        )
    }
}
