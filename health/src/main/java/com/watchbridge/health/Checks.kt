package com.watchbridge.health

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import com.watchbridge.R
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val TAG = "GalaxiosChecks"

/** Something in a check worth telling the wearer, once a second check agrees. */
enum class Concern(val title: String, val advice: String, val next: Kind) {
    HIGH_HEART("High heart rate", "You seem to be resting. Sit down; tap to take an ECG.", Kind.ECG),
    LOW_HEART("Low heart rate", "If you feel dizzy or faint, get help. Tap to take an ECG.", Kind.ECG),
    LOW_OXYGEN("Low blood oxygen", "Often a loose watch. Tighten it, keep still and tap to measure again.", Kind.OXYGEN),
    STRESS("Stress higher than usual", "Take a minute. Tap to breathe.", Kind.BREATHE);

    companion object {
        const val HIGH_BPM = 120
        const val LOW_BPM = 40
        const val LOW_SPO2 = 90
        /** Checks before "usual" means anything: about a morning's worth. */
        const val LEARNING = 10
        /** More steps than this between two checks isn't resting. */
        const val RESTING_STEPS = 100
        const val CONFIRM_WITHIN_MS = 25 * 60_000L

        /** [usual]: RMSSD of earlier checks. Stress counts only by day, and against the wearer's own usual. */
        fun of(hr: Int?, rmssd: Float?, usual: List<Float>, spo2: Int?, night: Boolean): Set<Concern> = buildSet {
            if (hr != null && hr >= HIGH_BPM) add(HIGH_HEART)
            if (hr != null && hr < LOW_BPM) add(LOW_HEART)
            if (spo2 != null && spo2 < LOW_SPO2) add(LOW_OXYGEN)
            if (rmssd != null && !night && usual.size >= LEARNING &&
                Sensors.stress(rmssd) == "High" && rmssd < 0.7f * Sensors.median(usual)
            ) add(STRESS)
        }

        /** Those the check before saw too; a fast pulse or stress only if the wearer stayed put, as far as known. */
        fun confirmed(now: Set<Concern>, before: Set<Concern>, apartMs: Long, steps: Int?): Set<Concern> =
            if (apartMs !in 0..CONFIRM_WITHIN_MS) emptySet()
            else now.intersect(before).filterTo(mutableSetOf()) {
                it == LOW_HEART || it == LOW_OXYGEN || steps != null && steps in 0..RESTING_STEPS
            }
    }
}

/**
 * Heart rate, stress, skin temperature and blood oxygen by themselves, every so often, and an
 * alert when two checks in a row are off. Costs battery, so it's off until turned on.
 */
object Checks {
    private const val PREFS = "checks"
    val INTERVALS = listOf(15, 30, 60)
    private const val OXYGEN_EVERY_MS = 2 * 3600_000L - 5 * 60_000L
    private const val AGAIN_MS = 10 * 60_000L
    private const val QUIET_MS = 2 * 3600_000L
    private const val LONGEST_WORKOUT_MS = 6 * 3600_000L
    private const val KEPT = 60
    private const val CHANNEL = "alerts"

    /** The wearer is measuring: two at a time disturb each other. */
    @Volatile var screenOpen = false

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isOn(context: Context) = prefs(context).getBoolean("on", false)
    fun minutes(context: Context) = prefs(context).getInt("minutes", 30)

    fun set(context: Context, on: Boolean, minutes: Int = minutes(context)) {
        prefs(context).edit().putBoolean("on", on).putInt("minutes", minutes).apply()
        schedule(context, 60_000)
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
        schedule(context)
    }

    /** From Galaxios: a fast pulse is no news during a workout. */
    fun setWorkout(context: Context, going: Boolean) =
        prefs(context).edit().putLong("workout", if (going) System.currentTimeMillis() else 0).apply()

    /** The next check; only ever one is waiting. */
    fun schedule(context: Context, inMs: Long = minutes(context) * 60_000L) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, TrackingService.START_CHECK.hashCode(),
            Intent(context, TrackingReceiver::class.java).setAction(TrackingService.START_CHECK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        alarms.cancel(intent)
        if (!isOn(context) || !Consent.given(context)) {
            TrackingService.command(context, TrackingService.STOP_CHECK)
            return
        }
        val at = System.currentTimeMillis() + inMs
        if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
    }

    suspend fun run(context: Context, sensors: Sensors) {
        // The sensors report nothing to a sleeping watch
        val lock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "galaxios:check")
        lock.acquire(8 * 60_000L)
        try {
            check(context, sensors)
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    private suspend fun check(context: Context, sensors: Sensors) {
        val prefs = prefs(context)
        val now = System.currentTimeMillis()
        val skip = when {
            !isOn(context) || !Consent.given(context) -> "off"
            screenOpen -> "the wearer is measuring"
            now - prefs.getLong("workout", 0) < LONGEST_WORKOUT_MS -> "a workout"
            context.getSystemService(BatteryManager::class.java).isCharging -> "charging"
            value(context, Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT) == 0f -> "not worn"
            else -> null
        }
        if (skip != null) {
            Log.i(TAG, "Skipped: $skip")
            return
        }

        suspend fun measure(kind: Kind): Reading? {
            val end = withTimeoutOrNull(180_000) {
                // SDNN needs two minutes of beats to settle, and nobody is waiting for it here
                sensors.measure(kind, null, if (kind == Kind.HRV) 120 else kind.seconds, background = true).first { it !is Measuring.Going }
            }
            if (end is Measuring.Failed) Log.i(TAG, "$kind: ${end.message}")
            val reading = (end as? Measuring.Done)?.reading ?: return null
            return reading.copy(values = reading.values + ("auto" to 1)).also { Galaxios.deliver(context, it) }
        }

        val before = prefs.getStringSet("concerns", emptySet()).orEmpty()
            .mapNotNullTo(mutableSetOf()) { name -> Concern.entries.firstOrNull { it.name == name } }
        // Moving about spoils the stress reading, not always the pulse
        val pulse = measure(Kind.HRV) ?: measure(Kind.HEART)
        if (pulse != null && Sensors.hasThermometer()) measure(Kind.SKIN)
        val oxygenDue = now - prefs.getLong("oxygen", 0) >= OXYGEN_EVERY_MS || Concern.LOW_OXYGEN in before
        val oxygen = if (pulse != null && oxygenDue) measure(Kind.OXYGEN) else null

        val steps = value(context, Sensor.TYPE_STEP_COUNTER)?.toInt()
        val rmssd = pulse?.values?.get("rmssd")?.toFloat()
        val night = Night.isNow(Night.settings(context))
        val usual = prefs.getString("usual", "").orEmpty().split(",").mapNotNull { it.toFloatOrNull() }
        val found = Concern.of(pulse?.values?.get("hr")?.toInt(), rmssd, usual, oxygen?.values?.get("spo2")?.toInt(), night)
        val stepsThen = prefs.getInt("steps", -1)
        val sure = Concern.confirmed(
            found, before, now - prefs.getLong("at", 0),
            if (steps != null && stepsThen >= 0) steps - stepsThen else null
        )
        Log.i(TAG, "Checked: ${pulse?.values}, oxygen ${oxygen?.values?.get("spo2")}, found $found, sure $sure")

        val again = (found - before).isNotEmpty() && !prefs.getBoolean("again", false)
        prefs.edit().apply {
            putLong("at", now)
            putInt("steps", steps ?: -1)
            putStringSet("concerns", found.mapTo(mutableSetOf()) { it.name })
            putBoolean("again", again)
            if (oxygen != null) putLong("oxygen", now)
            if (rmssd != null && !night) putString("usual", (usual + rmssd).takeLast(KEPT).joinToString(","))
        }.apply()
        if (again) schedule(context, AGAIN_MS)
        sure.filter { now - prefs.getLong("told_${it.name}", 0) >= QUIET_MS }.forEach { concern ->
            prefs.edit().putLong("told_${concern.name}", now).apply()
            val number = when (concern) {
                Concern.HIGH_HEART, Concern.LOW_HEART -> "${pulse?.values?.get("hr")} bpm. "
                Concern.LOW_OXYGEN -> "${oxygen?.values?.get("spo2")}%. "
                Concern.STRESS -> ""
            }
            tell(context, concern, number + concern.advice)
        }
    }

    private fun tell(context: Context, concern: Concern, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Health alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
            }
        )
        val open = PendingIntent.getActivity(
            context, concern.ordinal,
            Intent(context, MeasureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MeasureActivity.EXTRA_KIND, concern.next.name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        manager.notify(
            4410 + concern.ordinal,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_health)
                .setContentTitle(concern.title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        )
    }

    /** What an on-change sensor says right now; null when the watch lacks it or may not tell. */
    private suspend fun value(context: Context, type: Int): Float? {
        val manager = context.getSystemService(SensorManager::class.java)
        val sensor = manager.getDefaultSensor(type) ?: return null
        return withTimeoutOrNull(3_000) {
            suspendCancellableCoroutine { done ->
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        manager.unregisterListener(this)
                        if (done.isActive) done.resume(event.values[0])
                    }
                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
                }
                done.invokeOnCancellation { manager.unregisterListener(listener) }
                if (!manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL) && done.isActive) {
                    done.resume(null)
                }
            }
        }
    }
}
