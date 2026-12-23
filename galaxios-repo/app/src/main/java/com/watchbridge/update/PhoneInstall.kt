package com.watchbridge.update

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import com.watchbridge.R
import com.watchbridge.ancs.AncsConstants
import com.watchbridge.notification.NotificationChannels
import java.io.File

/**
 * Wear OS apps and watch faces sent from the iPhone. The system asks before anything is
 * installed: the watch only offers it, with a notification to tap.
 */
object PhoneInstall {
    private const val TAG = "PhoneInstall"
    private const val NOTIFICATION_ID = 9
    private const val ACTION_STATUS = "com.watchbridge.update.PHONE_INSTALL_STATUS"
    private const val EXTRA_NAME = "name"

    const val APK_TYPE = "application/vnd.android.package-archive"

    fun isApp(name: String, type: String) = type == APK_TYPE || name.endsWith(".apk", ignoreCase = true)

    fun install(context: Context, fileName: String, bytes: ByteArray, offset: Int, length: Int) {
        val apk = File(context.cacheDir, "from-iphone.apk")
        val name = runCatching {
            apk.outputStream().use { it.write(bytes, offset, length) }
            val info = context.packageManager.getPackageArchiveInfo(apk.path, 0)
                ?: return notify(context, "Couldn't install $fileName", "It isn't a Wear OS app.", null)
            info.applicationInfo?.let {
                it.sourceDir = apk.path
                it.publicSourceDir = apk.path
                context.packageManager.getApplicationLabel(it).toString()
            } ?: info.packageName
        }.getOrElse {
            Log.w(TAG, "Couldn't read $fileName", it)
            return notify(context, "Couldn't install $fileName", "It couldn't be saved on the watch.", null)
        }

        runCatching {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("app.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val status = Intent(context, PhoneInstallReceiver::class.java)
                    .setAction(ACTION_STATUS)
                    .putExtra(EXTRA_NAME, name)
                // Mutable: the installer adds its result to this intent
                val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                session.commit(
                    PendingIntent.getBroadcast(context, sessionId, status, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
                        .intentSender
                )
            }
            Log.i(TAG, "Offering $name")
        }.onFailure {
            Log.w(TAG, "Couldn't install $name", it)
            notify(context, "Couldn't install $name", it.message ?: "The watch refused it.", null)
        }
        apk.delete()
    }

    internal fun onStatus(context: Context, intent: Intent) {
        val name = intent.getStringExtra(EXTRA_NAME) ?: "The app"
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val open = PendingIntent.getActivity(
                    context, 0, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                notify(context, "Install $name?", "Sent from your iPhone. Tap to install it.", open)
            }
            PackageInstaller.STATUS_SUCCESS -> notify(context, "$name installed", "Sent from your iPhone.", null)
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Log.w(TAG, "Install failed: $status $message")
                notify(
                    context, "Couldn't install $name",
                    when (status) {
                        PackageInstaller.STATUS_FAILURE_STORAGE -> "There isn't enough space on the watch."
                        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "It isn't made for this watch."
                        PackageInstaller.STATUS_FAILURE_CONFLICT -> "Another version of it is installed."
                        else -> message ?: "The watch refused it."
                    },
                    null
                )
            }
        }
    }

    private fun notify(context: Context, title: String, text: String, tap: PendingIntent?) {
        val channel = NotificationChannels.channelForCategory(AncsConstants.CATEGORY_OTHER, vibrate = true)
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_galaxios)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .apply { if (tap != null) setContentIntent(tap).addAction(0, "Install", tap) }
            .build()
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }
}

/** The system installer's answer for an app sent from the iPhone. */
class PhoneInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = PhoneInstall.onStatus(context, intent)
}
