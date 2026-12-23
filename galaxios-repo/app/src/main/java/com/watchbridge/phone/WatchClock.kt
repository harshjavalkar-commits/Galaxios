package com.watchbridge.phone

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateFormat
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.watchbridge.R
import com.watchbridge.WatchBridgeApp
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.TimeZone
import kotlin.math.abs

/**
 * The iPhone's time, from the Current Time Service that iOS offers every Bluetooth accessory.
 *
 * [wall] is the iPhone's local clock reading, stored as if it were UTC. [offsetMinutes] is the
 * iPhone's UTC offset with daylight saving, when iOS says it. [readAt] is the watch's
 * [SystemClock.elapsedRealtime] when it arrived, which a wrong clock doesn't move.
 */
data class PhoneTime(val wall: Long, val offsetMinutes: Int?, val readAt: Long) {

    /** The iPhone's local clock reading now. */
    fun wallNow(): Long = wall + (SystemClock.elapsedRealtime() - readAt)

    companion object {
        /** Current Time (0x2A2B): year, month, day, hours, minutes, seconds, weekday, 1/256 s, reason. */
        fun parse(time: ByteArray?, local: ByteArray?, readAt: Long = SystemClock.elapsedRealtime()): PhoneTime? {
            if (time == null || time.size < 7) return null
            val year = (time[0].toInt() and 0xFF) or ((time[1].toInt() and 0xFF) shl 8)
            val month = time[2].toInt()
            val day = time[3].toInt()
            if (year < 2000 || month !in 1..12 || day !in 1..31) return null
            val wall = try {
                LocalDateTime.of(year, month, day, time[4].toInt(), time[5].toInt(), time[6].toInt())
                    .toInstant(ZoneOffset.UTC).toEpochMilli()
            } catch (_: Exception) {
                return null
            }
            val fraction = if (time.size > 8) (time[8].toInt() and 0xFF) * 1000L / 256 else 0L
            return PhoneTime(wall + fraction, offset(local), readAt)
        }

        /** Local Time Information (0x2A0F): the zone in 15-minute steps, then the daylight saving. */
        fun offset(local: ByteArray?): Int? {
            if (local == null || local.size < 2) return null
            val zone = local[0].toInt()
            if (zone == -128) return null
            val saving = when (local[1].toInt() and 0xFF) {
                0 -> 0
                2 -> 30
                4 -> 60
                8 -> 120
                else -> return null
            }
            return zone * 15 + saving
        }
    }
}

/**
 * Tells the wearer when the watch's clock or time zone doesn't match the iPhone's.
 *
 * Only system apps may set either on Wear OS, so Galaxios can't fix them by itself. A watch set up
 * without an Android phone often has the wrong zone, and a wrong clock stops Google sign-in.
 */
object WatchClock {
    private const val TAG = "WatchClock"
    private const val ID = 7303
    /** Bluetooth and rounding stay well within this. */
    private const val SLACK_MS = 90_000L
    private const val REMIND_MS = 12 * 60 * 60_000L

    @Volatile private var last: PhoneTime? = null
    private var watching = false

    fun update(context: Context, time: PhoneTime?) {
        if (time == null) return
        last = time
        check(context.applicationContext)
        watch(context.applicationContext)
    }

    /** Check again when the wearer changes the time or zone, so the notice goes away once it's right. */
    @Synchronized
    private fun watch(context: Context) {
        if (watching) return
        watching = true
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = check(context)
        }, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun check(context: Context) {
        val phone = last ?: return
        val now = System.currentTimeMillis()
        val watchOffset = TimeZone.getDefault().getOffset(now) / 60_000
        val phoneWall = phone.wallNow()
        val watchWall = now + watchOffset * 60_000L

        val zoneWrong = phone.offsetMinutes != null && phone.offsetMinutes != watchOffset
        // With the iPhone's offset the clocks compare exactly; without it, only what they show
        val clockOff = when (val offset = phone.offsetMinutes) {
            null -> watchWall - phoneWall
            else -> now - (phoneWall - offset * 60_000L)
        }
        val clockWrong = abs(clockOff) > SLACK_MS
        val prefs = context.getSharedPreferences("watch_clock", Context.MODE_PRIVATE)
        val nm = context.getSystemService(NotificationManager::class.java)

        if (!zoneWrong && !clockWrong) {
            if (prefs.contains("told")) {
                Log.i(TAG, "The watch's time matches the iPhone again")
                prefs.edit().remove("told").remove("toldAt").apply()
                nm.cancel(ID)
            }
            return
        }
        Log.i(TAG, "Watch ${utc(watchOffset)}, clock off by ${clockOff / 1000} s; iPhone ${phone.offsetMinutes?.let(::utc)}")

        // A clock that's merely wrong corrects itself on Wi-Fi with network time on
        var networkTime = false
        if (clockWrong && WatchSettings.canWriteSecure(context) &&
            Settings.Global.getInt(context.contentResolver, Settings.Global.AUTO_TIME, 1) == 0
        ) {
            networkTime = Settings.Global.putInt(context.contentResolver, Settings.Global.AUTO_TIME, 1)
            Log.i(TAG, "Turned on network time: $networkTime")
        }

        val what = "${zoneWrong}:${phone.offsetMinutes}:${watchOffset}:$clockWrong"
        if (prefs.getString("told", null) == what && now - prefs.getLong("toldAt", 0) < REMIND_MS) return
        prefs.edit().putString("told", what).putLong("toldAt", now).apply()

        val text = buildString {
            append("iPhone ").append(show(context, phoneWall))
            phone.offsetMinutes?.let { append(" (").append(utc(it)).append(")") }
            append(", watch ").append(show(context, watchWall))
            if (phone.offsetMinutes != null) append(" (").append(utc(watchOffset)).append(")")
            append(". ")
            append(
                when {
                    zoneWrong -> "Set the watch's time zone to match."
                    networkTime -> "Network time is on now, so it sets itself on Wi-Fi."
                    else -> "Set the watch's time, or connect it to Wi-Fi."
                }
            )
        }
        val open = PendingIntent.getActivity(
            context, ID, settingsIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, WatchBridgeApp.CONNECTION_ALERTS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_galaxios)
            .setContentTitle(if (zoneWrong) "Wrong time zone" else "Watch time is off")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        nm.notify(ID, notification)
    }

    private fun settingsIntent(context: Context): Intent {
        val date = Intent(Settings.ACTION_DATE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val found = context.packageManager.resolveActivity(date, PackageManager.MATCH_DEFAULT_ONLY)
        return if (found != null) date else Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun show(context: Context, wall: Long): String {
        val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
        return DateTimeFormatter.ofPattern(pattern).format(Instant.ofEpochMilli(wall).atOffset(ZoneOffset.UTC))
    }

    private fun utc(minutes: Int): String {
        val sign = if (minutes < 0) "−" else "+"
        val m = abs(minutes)
        return if (m % 60 == 0) "UTC$sign${m / 60}" else "UTC$sign${m / 60}:${"%02d".format(m % 60)}"
    }
}
