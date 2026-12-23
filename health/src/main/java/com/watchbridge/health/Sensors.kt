package com.watchbridge.health

import android.content.Context
import android.util.Log
import com.samsung.android.service.health.tracking.ConnectionListener
import com.samsung.android.service.health.tracking.HealthTracker
import com.samsung.android.service.health.tracking.HealthTrackerException
import com.samsung.android.service.health.tracking.HealthTrackingService
import com.samsung.android.service.health.tracking.data.DataPoint
import com.samsung.android.service.health.tracking.data.ExerciseType
import com.samsung.android.service.health.tracking.data.HealthTrackerType
import com.samsung.android.service.health.tracking.data.TrackerUserProfile
import com.samsung.android.service.health.tracking.data.ValueKey
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What a measurement is doing. [progress] is 0 to 1. */
sealed interface Measuring {
    data class Going(val progress: Float, val hint: String?) : Measuring
    data class Done(val reading: Reading) : Measuring
    data class Failed(val message: String) : Measuring
}

/** [onDemand]: measured from the menu. The others come from tracking in the background. */
enum class Kind(val title: String, val seconds: Int, val onDemand: Boolean = true) {
    HEART("Heart Rate", 20),
    OXYGEN("Blood Oxygen", 30),
    SKIN("Skin Temperature", 10),
    HRV("Stress and HRV", 60),
    BODY("Body Composition", 30),
    ECG("ECG", 30),
    BREATHE("Breathe", 60),
    NIGHT("Overnight", 0, onDemand = false),
    SWEAT("Sweat Loss", 0, onDemand = false)
}

/** A finished measurement, as Galaxios sends it to the iPhone. */
data class Reading(
    val kind: Kind, val at: Long, val values: Map<String, Number>,
    /** Lists and traces, which the watch doesn't keep as its last reading. */
    val extra: JSONObject? = null
) {
    fun json(withExtra: Boolean = true): JSONObject = JSONObject().apply {
        put("id", "${kind.name.lowercase()}-$at")
        put("kind", kind.name.lowercase())
        put("at", at / 1000)
        values.forEach { (key, value) -> put(key, value) }
        if (withExtra) extra?.let { more -> more.keys().forEach { put(it, more.get(it)) } }
    }

    /** The main number, as the watch shows it. */
    val headline: String get() = when (kind) {
        Kind.HEART -> "${values["hr"]} bpm"
        Kind.OXYGEN -> "${values["spo2"]}%"
        Kind.SKIN -> "%.1f °C".format(values["temp"]!!.toFloat())
        Kind.HRV -> "${Sensors.stress(values["rmssd"]!!.toFloat())} stress"
        Kind.BODY -> "%.1f%% fat".format(values["fat"]!!.toFloat())
        Kind.ECG -> values["hr"]?.let { "$it bpm" } ?: "Recorded"
        Kind.BREATHE -> "${values["minutes"]} min" + (values["hr"]?.let { ", $it bpm" } ?: "")
        Kind.NIGHT -> values["sdnn"]?.let { "HRV ${it.toFloat().roundToInt()} ms" } ?: "%.1f °C".format(values["temp"]!!.toFloat())
        Kind.SWEAT -> "${values["ml"]} ml"
    }
}

/** Height in cm, weight in kg, sex as the iPhone's Health has it. */
data class Profile(val height: Float, val weight: Float, val male: Boolean, val age: Int) {
    fun tracker(): TrackerUserProfile = TrackerUserProfile.Builder()
        .setHeight(height).setWeight(weight).setGender(if (male) 1 else 0).setAge(age).build()
}

/** Samsung's Health Sensor SDK, one measurement at a time. */
class Sensors(private val context: Context) {
    private var service: HealthTrackingService? = null

    private suspend fun service(): HealthTrackingService = service ?: suspendCancellableCoroutine { done ->
        lateinit var created: HealthTrackingService
        created = HealthTrackingService(object : ConnectionListener {
            override fun onConnectionSuccess() {
                service = created
                if (done.isActive) done.resume(created)
            }
            override fun onConnectionEnded() { service = null }
            override fun onConnectionFailed(e: HealthTrackerException) {
                Log.w(TAG, "Health Platform: ${e.errorCode} ${e.message}")
                if (done.isActive) done.resumeWith(Result.failure(e))
            }
        }, context)
        created.connectService()
    }

    fun close() {
        runCatching { service?.disconnectService() }
        service = null
    }

    /** For tracking in the background; null when the watch can't. */
    suspend fun tracker(
        type: HealthTrackerType, profile: Profile? = null, exercise: ExerciseType? = null
    ): HealthTracker? {
        val service = runCatching { service() }.getOrNull() ?: return null
        if (type !in service.trackingCapability.supportHealthTrackerTypes) return null
        return runCatching {
            when {
                exercise != null -> service.getHealthTracker(type, profile!!.tracker(), exercise)
                profile != null -> service.getHealthTracker(type, profile.tracker())
                else -> service.getHealthTracker(type)
            }
        }.onFailure { Log.w(TAG, "No $type tracker", it) }.getOrNull()
    }

    /** [length] in seconds, for breathing. */
    fun measure(kind: Kind, profile: Profile?, length: Int = kind.seconds): Flow<Measuring> = callbackFlow {
        val started = System.currentTimeMillis()
        // The pulse takes 5 to 20 seconds to lock on: HRV's minute counts from then
        var locked = 0L
        fun progress(): Float {
            val from = if (kind == Kind.HRV) locked.takeIf { it > 0 } ?: return 0f else started
            return ((System.currentTimeMillis() - from) / (length * 1000f)).coerceIn(0f, 0.99f)
        }
        var hint: String? = when (kind) {
            Kind.HEART, Kind.HRV -> "Finding your pulse…"
            Kind.ECG -> "Rest a fingertip on the top key"
            else -> null
        }

        val service = try {
            service()
        } catch (e: Exception) {
            trySend(Measuring.Failed(
                if ((e as? HealthTrackerException)?.hasResolution() == true) "Update Health Platform from the Galaxy Store first"
                else "Health Platform isn't answering. Is its Developer mode on?"
            ))
            close()
            return@callbackFlow
        }
        val type = when (kind) {
            Kind.OXYGEN -> HealthTrackerType.SPO2_ON_DEMAND
            Kind.SKIN -> HealthTrackerType.SKIN_TEMPERATURE_ON_DEMAND
            Kind.HEART, Kind.HRV, Kind.BREATHE -> HealthTrackerType.HEART_RATE_CONTINUOUS
            Kind.BODY -> HealthTrackerType.BIA_ON_DEMAND
            Kind.ECG -> HealthTrackerType.ECG_ON_DEMAND
            Kind.NIGHT, Kind.SWEAT -> error("$kind is tracked, not measured")
        }
        if (type !in service.trackingCapability.supportHealthTrackerTypes) {
            trySend(Measuring.Failed("This watch can't measure ${kind.title.lowercase()}"))
            close()
            return@callbackFlow
        }
        if (kind == Kind.BODY && profile == null) {
            trySend(Measuring.Failed("Open Galaxios on the iPhone, so the watch gets your height and weight from Health"))
            close()
            return@callbackFlow
        }
        val tracker: HealthTracker = if (kind == Kind.BODY) service.getHealthTracker(type, profile!!.tracker())
            else service.getHealthTracker(type)

        val beats = mutableListOf<Int>()
        val rates = mutableListOf<Int>()
        val temperatures = mutableListOf<Pair<Float, Float>>()
        val ecg = Ecg()
        var leadOn = false

        var ended = false

        fun finish(values: Map<String, Number>) {
            if (ended) return
            ended = true
            Log.i(TAG, "$kind: $values")
            trySend(Measuring.Done(Reading(kind, System.currentTimeMillis(), values)))
            close()
        }

        fun fail(message: String) {
            if (ended) return
            ended = true
            Log.i(TAG, "$kind failed: $message")
            trySend(Measuring.Failed(message))
            close()
        }

        fun received(point: DataPoint) {
            when (kind) {
                Kind.OXYGEN -> when (point.value(ValueKey.SpO2Set.STATUS)) {
                    2 -> {
                        val spo2 = point.value(ValueKey.SpO2Set.SPO2) ?: 0
                        if (spo2 in 70..100) finish(buildMap {
                            put("spo2", spo2)
                            point.value(ValueKey.SpO2Set.HEART_RATE)?.takeIf { it in 30..220 }?.let { put("hr", it) }
                            point.value(ValueKey.SpO2Set.ACCURACY_FLAG)?.let { put("accuracy", it) }
                        }) else fail("That didn't give a clear reading. Try again")
                    }
                    -4 -> hint = "Keep your arm still"
                    -5 -> hint = "Wear the watch a little higher and tighter"
                    -6 -> fail("It took too long. Rest your arm on a table and try again")
                    else -> {}
                }
                Kind.SKIN -> if (point.value(ValueKey.SkinTemperatureSet.STATUS) == 0) {
                    val skin = point.value(ValueKey.SkinTemperatureSet.OBJECT_TEMPERATURE)
                    val air = point.value(ValueKey.SkinTemperatureSet.AMBIENT_TEMPERATURE)
                    if (skin != null && skin in 20f..45f) temperatures += skin to (air ?: Float.NaN)
                }
                Kind.ECG -> {
                    // The watch reports contact (0) or no contact (5) only on the first point of
                    // each batch of 10, and -1 on the rest: those keep the last state it reported
                    when (point.value(ValueKey.EcgSet.LEAD_OFF)) {
                        0 -> leadOn = true
                        5 -> leadOn = false
                        else -> {}
                    }
                    val on = leadOn
                    val mv = point.value(ValueKey.EcgSet.ECG_MV)
                    if (on && mv != null) {
                        ecg.add(point.timestamp, mv)
                        hint = "Keep your finger still on the key"
                    } else {
                        ecg.touchLost()
                        hint = if (ecg.started) "Keep your finger on the top key" else "Rest a fingertip on the top key"
                    }
                }
                Kind.NIGHT, Kind.SWEAT -> {}
                Kind.HEART, Kind.HRV, Kind.BREATHE -> {
                    val ibis = point.value(ValueKey.HeartRateSet.IBI_LIST).orEmpty()
                    val states = point.value(ValueKey.HeartRateSet.IBI_STATUS_LIST).orEmpty()
                    ibis.forEachIndexed { i, ibi -> if (states.getOrNull(i) == 0 && ibi in 300..2000) beats += ibi }
                    when (point.value(ValueKey.HeartRateSet.HEART_RATE_STATUS)) {
                        1 -> {
                            point.value(ValueKey.HeartRateSet.HEART_RATE)?.takeIf { it in 30..220 }?.let { rates += it }
                            if (locked == 0L) {
                                locked = System.currentTimeMillis()
                                beats.clear()   // those before the lock are mostly noise
                            }
                            hint = null
                        }
                        -2, -8, -10 -> hint = "Keep still, with your arm resting"
                        -3 -> hint = "Put the watch on"
                        else -> {}
                    }
                }
                Kind.BODY -> {
                    val status = point.value(ValueKey.BiaSet.STATUS)
                    val fat = point.value(ValueKey.BiaSet.BODY_FAT_RATIO)
                    if (status == 0 && fat != null && fat > 0f) finish(buildMap {
                        put("fat", fat)
                        point.value(ValueKey.BiaSet.BODY_FAT_MASS)?.let { put("fatMass", it) }
                        point.value(ValueKey.BiaSet.FAT_FREE_MASS)?.let { put("lean", it) }
                        point.value(ValueKey.BiaSet.SKELETAL_MUSCLE_MASS)?.let { put("muscle", it) }
                        point.value(ValueKey.BiaSet.TOTAL_BODY_WATER)?.let { put("water", it) }
                        point.value(ValueKey.BiaSet.BASAL_METABOLIC_RATE)?.let { put("bmr", it) }
                        put("weight", profile!!.weight)
                    }) else hint = when (status) {
                        4, 10 -> "Wear the watch tighter"
                        7, 8, 9 -> "Keep a finger on each key"
                        11 -> "Your fingers are dry. Moisten them a little"
                        14 -> "Don't let your hands touch"
                        15 -> "Touch only the keys, not the case"
                        13, 17 -> "Hold still and try again"
                        18 -> "Check your height and weight in Health on the iPhone"
                        else -> hint
                    }
                }
            }
        }

        tracker.setEventListener(object : HealthTracker.TrackerEventListener {
            override fun onDataReceived(points: MutableList<DataPoint>) = points.forEach(::received)
            override fun onFlushCompleted() {}
            override fun onError(error: HealthTracker.TrackerError) = fail(
                if (error == HealthTracker.TrackerError.SDK_POLICY_ERROR) "Turn on Developer mode in Settings › Apps › Health Platform"
                else "Galaxios Health may not use the sensors. Allow it in Settings › Apps"
            )
        })

        // The clock: progress, and the end of the measurements that run for a set time
        launch {
            while (true) {
                delay(500)
                val elapsed = (System.currentTimeMillis() - started) / 1000
                when {
                    // One value every 5 seconds: the second is steadier than the first
                    kind == Kind.SKIN && (temperatures.size >= 2 || temperatures.size == 1 && elapsed >= 12) -> {
                        val recent = temperatures.takeLast(2)
                        finish(buildMap {
                            put("temp", recent.map { it.first }.average().toFloat().round1())
                            recent.map { it.second }.filter { !it.isNaN() }.takeIf { it.isNotEmpty() }
                                ?.let { put("ambient", it.average().toFloat().round1()) }
                        })
                    }
                    kind == Kind.HEART && rates.size >= 6 ->
                        finish(mapOf("hr" to rates.takeLast(4).average().roundToInt()))
                    kind == Kind.HEART && elapsed >= 40 ->
                        fail("The watch couldn't find your pulse. Wear it snugly above the wrist bone and keep still")
                    kind == Kind.HRV && locked == 0L && elapsed >= 40 ->
                        fail("The watch couldn't find your pulse. Wear it snugly above the wrist bone and keep still")
                    kind == Kind.ECG && ecg.isDone -> ecg.result()?.let { (values, trace) ->
                        if (ended) return@let
                        ended = true
                        Log.i(TAG, "ECG: $values, ${ecg.count} samples")
                        trySend(Measuring.Done(Reading(kind, System.currentTimeMillis(), values, trace)))
                        close()
                    } ?: fail("The recording wasn't clear. Rest your arm on a table and try again")
                    kind == Kind.ECG && !ecg.started && elapsed >= 60 ->
                        fail("The watch didn't feel your finger. Rest a fingertip on the top key and try again")
                    kind == Kind.ECG -> trySend(Measuring.Going(ecg.progress, hint))
                    kind == Kind.BREATHE && elapsed >= length -> {
                        val clean = steady(beats)
                        finish(buildMap {
                            put("minutes", length / 60)
                            put("start", started / 1000)
                            if (rates.isNotEmpty()) put("hr", rates.average().roundToInt())
                            if (clean.size >= 30) put("rmssd", rmssd(clean).round1())
                        })
                    }
                    kind == Kind.BREATHE -> trySend(Measuring.Going(progress(), null))
                    kind == Kind.HRV && locked > 0 && System.currentTimeMillis() - locked >= kind.seconds * 1000L -> {
                        val clean = steady(beats)
                        if (clean.size < 30) fail("The watch couldn't count enough beats. Sit still and try again")
                        else finish(buildMap {
                            put("sdnn", sdnn(clean).round1())
                            put("rmssd", rmssd(clean).round1())
                            put("hr", if (rates.isNotEmpty()) rates.average().roundToInt() else (60_000.0 / clean.average()).roundToInt())
                            put("beats", clean.size)
                        })
                    }
                    kind != Kind.HRV && kind != Kind.HEART && elapsed >= kind.seconds + 20 -> fail(
                        if (kind == Kind.SKIN) "The watch couldn't read your skin temperature. Wear it snugly and try again"
                        else "It took too long. Try again"
                    )
                    else -> trySend(Measuring.Going(progress(), hint))
                }
            }
        }

        awaitClose { runCatching { tracker.unsetEventListener() } }
    }

    companion object {
        private const val TAG = "GalaxiosHealth"

        const val TAG_PUBLIC = TAG

        fun <T> DataPoint.value(key: ValueKey<T>): T? = runCatching { getValue(key) }.getOrNull()

        /**
         * Galaxios's own estimate, from how much the heartbeat varies at rest: a calm body varies
         * it more. Samsung's stress score stays inside Samsung Health.
         */
        fun stress(rmssd: Float): String = when {
            rmssd >= 40 -> "Low"
            rmssd >= 20 -> "Medium"
            else -> "High"
        }

        fun Float.round1() = (this * 10).roundToInt() / 10f

        /** Drops beats more than a fifth off the one before: missed or extra beats, not variability. */
        fun steady(ibis: List<Int>): List<Int> = ibis.filterIndexed { i, ibi ->
            i == 0 || abs(ibi - ibis[i - 1]) <= ibis[i - 1] / 5
        }

        /** Standard deviation of the beat-to-beat intervals: what Apple Health keeps as HRV. */
        fun sdnn(ibis: List<Int>): Float {
            val mean = ibis.average()
            return sqrt(ibis.sumOf { (it - mean) * (it - mean) } / (ibis.size - 1)).toFloat()
        }

        fun median(values: List<Float>): Float = values.sorted().let { sorted ->
            if (sorted.size % 2 == 1) sorted[sorted.size / 2] else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
        }

        fun rmssd(ibis: List<Int>): Float =
            sqrt(ibis.zipWithNext { a, b -> ((b - a) * (b - a)).toDouble() }.average()).toFloat()
    }
}
