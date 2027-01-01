package com.watchbridge.health

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/** Follows the watch's own battery, charging and on-wrist state for the iPhone app. */
class WatchMonitor(private val context: Context) {

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val _state = MutableStateFlow(WatchState())
    val state: StateFlow<WatchState> = _state.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_BATTERY_CHANGED) readBattery(intent)
            _state.update { it.copy(batterySaver = power.isPowerSaveMode) }
        }
    }

    /** Reports only when the watch is put on or taken off, so it costs no battery to watch. */
    private val wristListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            _state.update { it.copy(onWrist = event.values[0] > 0.5f) }
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }

    fun start() {
        refreshRecording()
        // The battery broadcast is sticky: registering returns the current state
        context.registerReceiver(
            receiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
        )?.let(::readBattery)
        sensors.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT, true)?.let {
            sensors.registerListener(wristListener, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    fun stop() {
        runCatching { context.unregisterReceiver(receiver) }
        sensors.unregisterListener(wristListener)
    }

    fun refreshRecording() {
        _state.update { it.copy(recording = HealthRecorder.isEnabled(context)) }
    }

    private fun readBattery(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        if (level < 0 || scale <= 0) return
        _state.update { it.copy(battery = level * 100 / scale, charging = plugged) }
    }

    /** Details the iPhone app shows but that don't need to be pushed. Stays under 512 bytes. */
    fun details(store: HealthStore): ByteArray {
        val midnight = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        val storage = StatFs(Environment.getDataDirectory().path)
        val temperature = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val json = JSONObject()
            .put("model", Build.MODEL)
            .put("maker", Build.MANUFACTURER)
            .put("android", Build.VERSION.RELEASE)
            .put("app", context.packageManager.getPackageInfo(context.packageName, 0).versionName)
            .put("freeMB", storage.availableBytes / 1_048_576)
            .put("totalMB", storage.totalBytes / 1_048_576)
            .put("uptimeS", SystemClock.elapsedRealtime() / 1000)
            .put("steps", store.total(HealthType.STEPS, midnight).toLong())
            .put("distanceM", store.total(HealthType.DISTANCE, midnight).toLong())
            .put("floors", store.total(HealthType.FLOORS, midnight).toLong())
            .put("kcal", store.total(HealthType.CALORIES, midnight).toLong())
        if (temperature >= 0) json.put("batteryC", temperature / 10.0)
        store.latestHeartRate()?.let { json.put("bpm", it.value.toInt()).put("bpmAt", it.start) }
        return json.toString().toByteArray()
    }
}
