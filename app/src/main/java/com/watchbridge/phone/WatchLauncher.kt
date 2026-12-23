package com.watchbridge.phone

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import com.watchbridge.R

/**
 * Opens a screen on the watch when the iPhone asks. Android lets an app in the background do that
 * only with the overlay permission (install-watch.ps1 grants it); otherwise a notification opens
 * it: at once while the screen is off, or as a card to tap.
 */
object WatchLauncher {
    private const val TAG = "WatchLauncher"
    private const val CHANNEL = "from_iphone"
    private const val ID = 7302

    fun open(context: Context, intent: Intent, title: String, text: String): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Settings.canDrawOverlays(context)) {
            runCatching { context.startActivity(intent) }
                .onSuccess { return true }
                .onFailure { Log.w(TAG, "Couldn't open $intent directly", it) }
        }
        return runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "From the iPhone", NotificationManager.IMPORTANCE_HIGH)
            )
            val open = PendingIntent.getActivity(
                context, intent.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            manager.notify(
                ID,
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_galaxios)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setCategory(NotificationCompat.CATEGORY_REMINDER)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setContentIntent(open)
                    .setFullScreenIntent(open, true)
                    .setAutoCancel(true)
                    .setTimeoutAfter(120_000)
                    .build()
            )
            true
        }.getOrElse {
            Log.w(TAG, "Couldn't show $title", it)
            false
        }
    }
}
