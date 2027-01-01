package com.watchbridge.health

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.IBinder
import android.util.Log
import com.samsung.android.service.health.tracking.HealthTracker
import com.samsung.android.service.health.tracking.data.DataPoint
import com.samsung.android.service.health.tracking.data.DataType
import com.samsung.android.service.health.tracking.data.ExerciseState
import com.samsung.android.service.health.tracking.data.ExerciseType
import com.samsung.android.service.health.tracking.data.HealthTrackerType
import com.samsung.android.service.health.tracking.data.ValueKey
import com.watchbridge.R
import com.watchbridge.health.Sensors.Companion.round1
import com.watchbridge.health.Sensors.Companion.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import kotlin.math.roundToInt

private const val TAG = "GalaxiosTracking"

/** To Galaxios, which only takes it from an app signed with its own key. */
object Galaxios {
    const val PACKAGE = "com.watchbridge"
    const val PERMISSION = "com.watchbridge.permission.HEALTH_READINGS"
    const val ACTION_READING = "com.watchbridge.action.HEALTH_READING"
    const val ACTION_NIGHT = "com.watchbridge.action.HEALTH_NIGHT"

    fun deliver(context: Context, reading: Reading) {
        if (!Consent.given(context)) return
        if (reading.kind.onDemand || reading.kind == Kind.NIGHT || reading.kind == Kind.SWEAT) {
            context.getSharedPreferences("health", Context.MODE_PRIVATE).edit()
                .putString("last_${reading.kind.name}", reading.json(withExtra = false).toString()).apply()
        }
        context.sendBroadcast(
            Intent(ACTION_READING).setPackage(PACKAGE).putExtra("reading", reading.json().toString()), PERMISSION
        )
    }
}

/**
 * Overnight heart rate variability and wrist temperature, between bedtime and wake-up. Costs
 * battery, so it's off until turned on, here or on the iPhone.
 */
object Night {
    data class Settings(val on: Boolean, val start: Int, val end: Int) {
        fun json(): JSONObject = JSONObject().put("on", on).put("start", start).put("end", end)
    }

    private const val PREFS = "night"

    fun settings(context: Context): Settings = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).let {
        Settings(it.getBoolean("on", false), it.getInt("start", 23 * 60), it.getInt("end", 7 * 60))
    }

    fun set(context: Context, settings: Settings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("on", settings.on).putInt("start", settings.start.mod(1440)).putInt("end", settings.end.mod(1440))
            .apply()
        schedule(context)
        announce(context)
    }

    /** On, and allowed to be. */
    fun active(context: Context): Settings =
        settings(context).let { it.copy(on = it.on && Consent.given(context)) }

    /** So Galaxios can show it on the iPhone. */
    fun announce(context: Context) = context.sendBroadcast(
        Intent(Galaxios.ACTION_NIGHT).setPackage(Galaxios.PACKAGE).putExtra("night", active(context).json().toString()),
        Galaxios.PERMISSION
    )

    fun isNow(settings: Settings, minute: Int = minuteOfDay()): Boolean =
        if (settings.start <= settings.end) minute in settings.start until settings.end
        else minute >= settings.start || minute < settings.end

    private fun minuteOfDay() = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }

    /** The next time the clock shows [minute]. */
    private fun next(minute: Int): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, minute / 60)
        set(Calendar.MINUTE, minute % 60)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
    }.timeInMillis

    fun schedule(context: Context) {
        val settings = active(context)
        val alarms = context.getSystemService(AlarmManager::class.java)
        val start = alarm(context, TrackingService.START_NIGHT)
        val stop = alarm(context, TrackingService.STOP_NIGHT)
        alarms.cancel(start)
        alarms.cancel(stop)
        if (!settings.on) {
            TrackingService.command(context, TrackingService.STOP_NIGHT)
            return
        }
        fun at(time: Long, intent: PendingIntent) =
            if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, intent)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, intent)
        at(next(settings.start), start)
        at(next(settings.end), stop)
        if (isNow(settings)) TrackingService.command(context, TrackingService.START_NIGHT)
        else TrackingService.command(context, TrackingService.STOP_NIGHT)
    }

    private fun alarm(context: Context, action: String) = PendingIntent.getBroadcast(
        context, action.hashCode(), Intent(context, TrackingReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
}

/** Restarts and clock changes: the alarms again. */
class SystemReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> {
                Night.schedule(context)
                Checks.schedule(context)
            }
        }
    }
}

/** The night's alarms, and Galaxios asking (for the iPhone, or a run starting). */
class TrackingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            // An alarm: also sets the one for tomorrow
            TrackingService.START_NIGHT, TrackingService.STOP_NIGHT -> Night.schedule(context)
            ACTION_SET_NIGHT -> {
                val now = Night.settings(context)
                Night.set(context, Night.Settings(
                    intent.getBooleanExtra("on", now.on), intent.getIntExtra("start", now.start),
                    intent.getIntExtra("end", now.end)
                ))
            }
            ACTION_ASK_NIGHT -> Night.announce(context)
            TrackingService.START_CHECK -> {
                Checks.schedule(context)
                if (Checks.isOn(context)) TrackingService.command(context, TrackingService.START_CHECK)
            }
            ACTION_WORKOUT -> Checks.setWorkout(context, intent.getBooleanExtra("on", false))
            TrackingService.START_RUN -> TrackingService.command(context, TrackingService.START_RUN) {
                putExtra("workout", intent.getLongExtra("workout", 0))
            }
            TrackingService.STOP_RUN -> TrackingService.command(context, TrackingService.STOP_RUN)
        }
    }

    companion object {
        const val ACTION_SET_NIGHT = "com.watchbridge.health.SET_NIGHT"
        const val ACTION_ASK_NIGHT = "com.watchbridge.health.ASK_NIGHT"
        const val ACTION_WORKOUT = "com.watchbridge.health.WORKOUT"
    }
}

/**
 * Runs while the night or a run is being tracked: Samsung's sensors only report to an app that's
 * running. The night's numbers are kept in a file as they come, so a restart loses nothing.
 */
class TrackingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var sensors: Sensors
    private var night: NightSession? = null
    private var run: RunSession? = null
    private var check: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        sensors = Sensors(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Restarted by Android: carry on with the night, if it's still night
        val action = intent?.action ?: if (Night.active(this).let { it.on && Night.isNow(it) }) START_NIGHT else null
        when (action) {
            START_NIGHT -> if (night == null && Night.active(this).on) {
                foreground()
                val checking = endCheck()
                night = NightSession(this, sensors).also { scope.launch { checking?.join(); it.start() } }
            }
            STOP_NIGHT -> night?.let { session ->
                night = null
                scope.launch {
                    session.stop()?.let { Galaxios.deliver(this@TrackingService, it) }
                    stopIfIdle()
                }
            }
            START_RUN -> if (run == null) {
                foreground()
                val checking = endCheck()
                run = RunSession(this, sensors, intent!!.getLongExtra("workout", 0))
                    .also { scope.launch { checking?.join(); it.start() } }
            }
            STOP_RUN -> run?.let { session ->
                run = null
                scope.launch {
                    session.stop()?.let { Galaxios.deliver(this@TrackingService, it) }
                    stopIfIdle()
                }
            }
            // The night measures the same by itself
            START_CHECK -> {
                foreground()
                if (night == null && run == null && check == null) check = scope.launch {
                    val me = coroutineContext[Job]
                    try {
                        Checks.run(this@TrackingService, sensors)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "The check failed", e)
                    } finally {
                        if (check === me) check = null
                        stopIfIdle()
                    }
                }
            }
            STOP_CHECK -> endCheck()
        }
        stopIfIdle()
        return START_STICKY
    }

    private fun endCheck(): Job? = check?.also {
        check = null
        it.cancel()
    }

    private fun stopIfIdle() {
        if (night == null && run == null && check == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        night?.release()
        run?.release()
        scope.cancel()
        sensors.close()
        super.onDestroy()
    }

    private fun foreground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Tracking", NotificationManager.IMPORTANCE_MIN)
        )
        val text = listOfNotNull(
            "Overnight HRV and temperature".takeIf { night != null || Night.isNow(Night.settings(this)) },
            "Sweat loss".takeIf { run != null }
        ).joinToString(", ").ifEmpty { "Automatic check" }
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_health)
            .setContentTitle("Galaxios Health")
            .setContentText(text)
            .setOngoing(true)
            .build()
        startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH)
    }

    companion object {
        const val START_NIGHT = "com.watchbridge.health.START_NIGHT"
        const val STOP_NIGHT = "com.watchbridge.health.STOP_NIGHT"
        const val START_RUN = "com.watchbridge.health.START_RUN"
        const val STOP_RUN = "com.watchbridge.health.STOP_RUN"
        const val START_CHECK = "com.watchbridge.health.START_CHECK"
        const val STOP_CHECK = "com.watchbridge.health.STOP_CHECK"
        private const val CHANNEL = "tracking"
        private const val ID = 4401

        fun command(context: Context, action: String, extras: Intent.() -> Unit = {}) {
            val intent = Intent(context, TrackingService::class.java).setAction(action).apply(extras)
            val starts = action == START_NIGHT || action == START_RUN || action == START_CHECK
            if (starts && !Consent.given(context)) {
                Log.i(TAG, "Not agreed to yet: nothing is tracked")
                return
            }
            if (starts && context.checkSelfPermission(Manifest.permission.BODY_SENSORS) != PackageManager.PERMISSION_GRANTED) {
                Log.w(TAG, "No sensor permission: can't track")
                return
            }
            runCatching {
                if (starts) context.startForegroundService(intent) else context.startService(intent)
            }.onFailure { Log.w(TAG, "Couldn't $action", it) }
        }
    }
}

/** Five-minute windows of beat-to-beat intervals, while the body is still; the skin's temperature. */
private class NightSession(private val context: Context, private val sensors: Sensors) {
    private val file = File(context.filesDir, "night.jsonl")
    private var heart: HealthTracker? = null
    private var skin: HealthTracker? = null
    private val beats = mutableListOf<Int>()
    private val rates = mutableListOf<Int>()
    private val temperatures = mutableListOf<Float>()
    private var windowStart = System.currentTimeMillis()

    suspend fun start() {
        // A file from an earlier night that never ended: that night is lost, this one starts clean
        if (file.exists() && System.currentTimeMillis() - file.lastModified() > 16 * 3600_000L) file.delete()
        if (!file.exists()) file.writeText(JSONObject().put("start", System.currentTimeMillis() / 1000).toString() + "\n")
        heart = sensors.tracker(HealthTrackerType.HEART_RATE_CONTINUOUS)?.also { tracker ->
            tracker.setEventListener(listener { point ->
                val ibis = point.value(ValueKey.HeartRateSet.IBI_LIST).orEmpty()
                val states = point.value(ValueKey.HeartRateSet.IBI_STATUS_LIST).orEmpty()
                ibis.forEachIndexed { i, ibi -> if (states.getOrNull(i) == 0 && ibi in 300..2000) beats += ibi }
                if (point.value(ValueKey.HeartRateSet.HEART_RATE_STATUS) == 1) {
                    point.value(ValueKey.HeartRateSet.HEART_RATE)?.takeIf { it in 30..220 }?.let { rates += it }
                }
                closeWindowIfDue()
            })
        }
        skin = sensors.tracker(HealthTrackerType.SKIN_TEMPERATURE_CONTINUOUS)?.also { tracker ->
            tracker.setEventListener(listener { point ->
                if (point.value(ValueKey.SkinTemperatureSet.STATUS) == 0) {
                    point.value(ValueKey.SkinTemperatureSet.OBJECT_TEMPERATURE)?.takeIf { it in 25f..42f }?.let { temperatures += it }
                }
                closeWindowIfDue()
            })
        }
        Log.i(TAG, "Night started: heart ${heart != null}, skin ${skin != null}")
    }

    private fun closeWindowIfDue(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - windowStart < WINDOW_MS) return
        val clean = Sensors.steady(beats)
        val line = JSONObject().put("at", now / 1000)
        // Half a window's worth of clean beats: the body was still, the numbers mean something
        if (clean.size >= 150) {
            line.put("sdnn", Sensors.sdnn(clean).round1()).put("rmssd", Sensors.rmssd(clean).round1())
                .put("beats", clean.size)
        }
        if (rates.size >= 10) line.put("hr", rates.average().roundToInt())
        if (temperatures.isNotEmpty()) line.put("temp", Sensors.median(temperatures).round1())
        if (line.length() > 1) runCatching { file.appendText(line.toString() + "\n") }
        beats.clear()
        rates.clear()
        temperatures.clear()
        windowStart = now
    }

    suspend fun stop(): Reading? {
        heart?.let { runCatching { it.flush() } }
        skin?.let { runCatching { it.flush() } }
        delay(1500)
        closeWindowIfDue(force = true)
        release()
        val lines = runCatching { file.readLines() }.getOrDefault(emptyList()).mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
        file.delete()
        val start = lines.firstOrNull()?.optLong("start") ?: return null
        val windows = lines.drop(1)
        val hrv = windows.filter { it.has("sdnn") }
        val temps = windows.filter { it.has("temp") }
        Log.i(TAG, "Night ended: ${windows.size} windows, ${hrv.size} with HRV, ${temps.size} with temperature")
        if (hrv.isEmpty() && temps.size < 6) return null
        val end = windows.lastOrNull()?.optLong("at") ?: (System.currentTimeMillis() / 1000)
        val values = buildMap<String, Number> {
            put("start", start)
            put("hours", ((end - start) / 360f).roundToInt() / 10f)
            if (hrv.isNotEmpty()) {
                put("sdnn", Sensors.median(hrv.map { it.getDouble("sdnn").toFloat() }).round1())
                put("rmssd", Sensors.median(hrv.map { it.getDouble("rmssd").toFloat() }).round1())
            }
            windows.filter { it.has("hr") }.minOfOrNull { it.getInt("hr") }?.let { put("hr", it) }
            if (temps.size >= 6) put("temp", Sensors.median(temps.map { it.getDouble("temp").toFloat() }).round1())
        }
        val extra = JSONObject()
            .put("windows", JSONArray(hrv.map { JSONArray(listOf(it.getLong("at"), it.getDouble("sdnn"), it.optInt("hr"))) }))
            .put("temps", JSONArray(temps.map { JSONArray(listOf(it.getLong("at"), it.getDouble("temp"))) }))
        return Reading(Kind.NIGHT, end * 1000, values, extra)
    }

    fun release() {
        heart?.let { runCatching { it.unsetEventListener() } }
        skin?.let { runCatching { it.unsetEventListener() } }
        heart = null
        skin = null
    }

    companion object {
        private const val WINDOW_MS = 5 * 60_000L
    }
}

/**
 * Samsung's sweat loss estimate for a run: it needs the steps a minute, which come from the
 * watch's step counter.
 */
private class RunSession(private val context: Context, private val sensors: Sensors, private val workout: Long) {
    private var tracker: HealthTracker? = null
    private var steps: SensorEventListener? = null
    private var result: Float? = null
    private var status: Int? = null

    suspend fun start() {
        val profile = MeasureActivity.profile(context) ?: run {
            Log.i(TAG, "Sweat loss needs height and weight from the iPhone")
            return
        }
        tracker = sensors.tracker(HealthTrackerType.SWEAT_LOSS, profile, ExerciseType.RUNNING)?.also { tracker ->
            tracker.setEventListener(listener { point ->
                status = point.value(ValueKey.SweatLossSet.STATUS)
                point.value(ValueKey.SweatLossSet.SWEAT_LOSS)?.let { result = it }
            })
            tracker.setExerciseState(ExerciseState.START)
        } ?: return
        // Steps a minute, as the run goes
        val manager = context.getSystemService(SensorManager::class.java)
        val counter = manager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return
        var last: Pair<Long, Float>? = null
        steps = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val now = System.currentTimeMillis()
                val count = event.values[0]
                val before = last
                if (before == null) {
                    last = now to count
                } else if (now - before.first >= 60_000) {
                    val perMinute = (count - before.second) * 60_000f / (now - before.first)
                    runCatching { tracker?.setExerciseData(DataType.STEP_PER_MINUTE, floatArrayOf(perMinute), longArrayOf(now)) }
                    last = now to count
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }.also { manager.registerListener(it, counter, SensorManager.SENSOR_DELAY_NORMAL, 10_000_000) }
        Log.i(TAG, "Sweat loss started for the run at $workout")
    }

    suspend fun stop(): Reading? {
        val tracker = tracker ?: return null
        runCatching { tracker.setExerciseState(ExerciseState.STOP) }
        // The estimate comes a moment after the end
        repeat(20) {
            if (result != null) return@repeat
            delay(500)
        }
        release()
        val ml = result
        Log.i(TAG, "Sweat loss: $ml ml, status $status")
        if (ml == null || ml <= 0f) return null
        return Reading(Kind.SWEAT, System.currentTimeMillis(), mapOf("ml" to ml.roundToInt(), "workout" to workout, "status" to (status ?: -1)))
    }

    fun release() {
        steps?.let { context.getSystemService(SensorManager::class.java).unregisterListener(it) }
        steps = null
        tracker?.let { runCatching { it.unsetEventListener() } }
        tracker = null
    }
}

private fun listener(received: (DataPoint) -> Unit) = object : HealthTracker.TrackerEventListener {
    override fun onDataReceived(points: MutableList<DataPoint>) = points.forEach(received)
    override fun onFlushCompleted() {}
    override fun onError(error: HealthTracker.TrackerError) {
        Log.w(TAG, "Tracker error: $error")
    }
}
