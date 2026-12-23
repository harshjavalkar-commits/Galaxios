package com.watchbridge.phone

import android.app.NotificationManager
import android.content.Context
import android.util.Log

/** The watch's own Do Not Disturb, so a Focus on the iPhone can switch it too. */
object DoNotDisturb {
    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    /** Has to be given in the watch's settings, or by install-watch.ps1. */
    fun isAllowed(context: Context): Boolean = manager(context).isNotificationPolicyAccessGranted

    fun isOn(context: Context): Boolean =
        manager(context).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL

    fun set(context: Context, on: Boolean) {
        if (!isAllowed(context) || isOn(context) == on) return
        runCatching {
            manager(context).setInterruptionFilter(
                if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                else NotificationManager.INTERRUPTION_FILTER_ALL
            )
        }.onFailure { Log.w("DoNotDisturb", "Couldn't change it", it) }
    }
}
