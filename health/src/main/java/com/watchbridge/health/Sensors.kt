package com.watchbridge.health

import android.content.Context
import android.util.Log
import com.watchbridge.R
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
    data class Going(
        val progress: Float,
        val hint: String?,
        val ecg: EcgLiveSnapshot? = null,
        val warning: Boolean = false
    ) : Measuring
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

    /** [length] in seconds, for breathing. [background]: with the screen off. */
    fun measure(
        kind: Kind, profile: Profile?, length: Int = kind.seconds, background: Boolean = false
    ): Flow<Measuring> = callbackFlow {
        val started = System.currentTimeMillis()
        // The pulse takes 5 to 20 seconds to lock on: HRV's minute counts from then
        var locked = 0L
        fun progress(): Float {
            val from = if (kind == Kind.HRV) locked.takeIf { it > 0 } ?: return 0f else started
            return ((System.currentTimeMillis() - from) / (length * 1000f)).coerceIn(0f, 0.99f)
        }
        fun lstr(resId: Int): String = MeasureActivity.localizedContext(context).getString(resId)
        var hint: String? = when (kind) {
            Kind.HEART, Kind.HRV -> "Finding your pulse…"
            Kind.OXYGEN -> lstr(R.string.spo2_hint_start)
            Kind.ECG -> lstr(R.string.ecg_hint_touch_key)
            Kind.BODY -> lstr(R.string.bia_hint_touch_keys)
            else -> null
        }
        var spo2Warning = false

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
            trySend(Measuring.Failed("Set your height, weight, sex, and age in Body Profile first"))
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
        var biaProgress = 0f
        var biaScaleIs100 = false
        var biaSawFractional = false
        var biaLastGoodPointAt = 0L
        val biaSteadySamples = mutableListOf<BiaSample>()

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
                Kind.OXYGEN -> {
                    when (point.value(ValueKey.SpO2Set.STATUS)) {
                        2 -> {
                            spo2Warning = false
                            val spo2 = point.value(ValueKey.SpO2Set.SPO2) ?: 0
                            if (spo2 in 70..100) finish(buildMap {
                                put("spo2", spo2)
                                point.value(ValueKey.SpO2Set.HEART_RATE)?.takeIf { it in 30..220 }?.let { put("hr", it) }
                                point.value(ValueKey.SpO2Set.ACCURACY_FLAG)?.let { put("accuracy", it) }
                            }) else fail(lstr(R.string.spo2_fail_unclear))
                        }
                        0 -> {
                            spo2Warning = false
                            hint = lstr(R.string.spo2_hint_measuring)
                        }
                        -4 -> {
                            spo2Warning = true
                            hint = lstr(R.string.spo2_hint_moved)
                        }
                        -5 -> {
                            spo2Warning = true
                            hint = lstr(R.string.spo2_hint_tighter)
                        }
                        -6 -> fail(lstr(R.string.spo2_fail_timeout))
                        else -> {}
                    }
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
                        hint = lstr(if (ecg.started) R.string.ecg_hint_recording else R.string.ecg_hint_settling)
                    } else {
                        ecg.touchLost()
                        hint = lstr(if (ecg.started) R.string.ecg_hint_keep_finger else R.string.ecg_hint_touch_key)
                    }
                }
                Kind.NIGHT, Kind.SWEAT -> {}
                Kind.HEART, Kind.HRV, Kind.BREATHE -> {
                    val ibis = point.value(ValueKey.HeartRateSet.IBI_LIST).orEmpty()
                    val states = point.value(ValueKey.HeartRateSet.IBI_STATUS_LIST).orEmpty()
                    beats += heard(ibis, states)
                    when (point.value(ValueKey.HeartRateSet.HEART_RATE_STATUS)) {
                        1 -> {
                            point.value(ValueKey.HeartRateSet.HEART_RATE)?.takeIf { it in 30..220 }?.let { rates += it }
                            if (locked == 0L) {
                                locked = System.currentTimeMillis()
                                // Those before the lock are mostly noise. With the screen off they come
                                // in batches, all in the first point, so the good ones would go too
                                if (!background) beats.clear()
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
                    val rawProg = point.value(ValueKey.BiaSet.PROGRESS)
                    val fat = point.value(ValueKey.BiaSet.BODY_FAT_RATIO)
                    val imp = point.value(ValueKey.BiaSet.BODY_IMPEDANCE_MAGNITUDE)
                    val phase = point.value(ValueKey.BiaSet.BODY_IMPEDANCE_DEGREE)

                    if (rawProg != null) {
                        when {
                            rawProg > 1.01f -> {
                                biaScaleIs100 = true
                                biaProgress = (rawProg / 100f).coerceIn(0f, 1f)
                            }
                            rawProg in 0.001f..0.999f -> {
                                biaSawFractional = true
                                biaProgress = rawProg.coerceIn(0f, 1f)
                            }
                            rawProg >= 0.999f -> {
                                biaProgress = if (biaScaleIs100) (rawProg / 100f).coerceIn(0f, 1f) else 1f
                            }
                            else -> {
                                // 0f means measurement hasn't progressed yet or reset after contact loss
                                biaProgress = 0f
                                biaSteadySamples.clear()
                            }
                        }
                    }

                    val elapsedSec = (System.currentTimeMillis() - started) / 1000L
                    val progressComplete = when {
                        rawProg == null -> false
                        biaScaleIs100 -> rawProg >= 99.5f
                        biaSawFractional -> rawProg >= 0.995f
                        // Guard against rawProg == 1.0 meaning 1% on a 0..100 scale at t = 1s
                        else -> rawProg >= 0.995f && elapsedSec >= 8L
                    }
                    // Human body BIA impedance is ~150..1200 Ohm; >1500 Ohm indicates poor/open electrode contact
                    val impedancePlausible = imp == null || imp in 100f..1500f

                    // Collect steady-state plateau frames (prog >= 45%) for trimmed-median fusion
                    if (status == 0 && biaProgress >= 0.45f && fat != null && fat in 2f..70f && impedancePlausible) {
                        biaSteadySamples += BiaSample(
                            fatPct = fat,
                            fatMassKg = point.value(ValueKey.BiaSet.BODY_FAT_MASS),
                            leanKg = point.value(ValueKey.BiaSet.FAT_FREE_MASS),
                            leanPct = point.value(ValueKey.BiaSet.FAT_FREE_RATIO),
                            muscleKg = point.value(ValueKey.BiaSet.SKELETAL_MUSCLE_MASS),
                            musclePct = point.value(ValueKey.BiaSet.SKELETAL_MUSCLE_RATIO),
                            waterKg = point.value(ValueKey.BiaSet.TOTAL_BODY_WATER),
                            bmrKcal = point.value(ValueKey.BiaSet.BASAL_METABOLIC_RATE),
                            impedanceOhm = imp,
                            phaseAngleDeg = phase
                        )
                    }

                    if (status == 0 && progressComplete && fat != null && fat in 2f..70f && impedancePlausible) {
                        val fused = BodyComposition.fuseSteadySamples(biaSteadySamples)
                        finish(buildMap {
                            put("fat", fused?.fatPct ?: fat.round1())
                            (fused?.fatMassKg ?: point.value(ValueKey.BiaSet.BODY_FAT_MASS)?.takeIf { it > 0f }?.round1())?.let { put("fatMass", it) }
                            (fused?.leanKg ?: point.value(ValueKey.BiaSet.FAT_FREE_MASS)?.takeIf { it > 0f }?.round1())?.let { put("lean", it) }
                            (fused?.leanPct ?: point.value(ValueKey.BiaSet.FAT_FREE_RATIO)?.takeIf { it > 0f }?.round1())?.let { put("leanPct", it) }
                            (fused?.muscleKg ?: point.value(ValueKey.BiaSet.SKELETAL_MUSCLE_MASS)?.takeIf { it > 0f }?.round1())?.let { put("muscle", it) }
                            (fused?.musclePct ?: point.value(ValueKey.BiaSet.SKELETAL_MUSCLE_RATIO)?.takeIf { it > 0f }?.round1())?.let { put("musclePct", it) }
                            (fused?.waterKg ?: point.value(ValueKey.BiaSet.TOTAL_BODY_WATER)?.takeIf { it > 0f }?.round1())?.let { put("water", it) }
                            (fused?.bmrKcal ?: point.value(ValueKey.BiaSet.BASAL_METABOLIC_RATE)?.takeIf { it > 0f }?.roundToInt())?.let { put("bmr", it) }
                            (fused?.impedanceOhm ?: imp?.takeIf { it > 0f }?.round1())?.let { put("impedance", it) }
                            (fused?.phaseAngleDeg ?: phase?.takeIf { it != 0f }?.round1())?.let { put("phaseAngle", it) }
                            fused?.let {
                                put("stability", it.stability.code)
                                it.impedanceSpreadOhm?.let { spread -> put("impSpread", spread) }
                            }
                            put("weight", profile!!.weight.round1())
                            put("height", profile.height.round1())
                            BodyComposition.bmi(profile.height, profile.weight)?.let { put("bmi", it) }
                            put("age", profile.age)
                            put("male", if (profile.male) 1 else 0)
                        })
                    } else if (status == 0 && !impedancePlausible && progressComplete) {
                        biaProgress = 0f
                        biaSteadySamples.clear()
                        hint = lstr(R.string.bia_hint_poor_contact)
                    } else {
                        if (status == 0 && biaProgress > 0f) biaLastGoodPointAt = System.currentTimeMillis()
                        hint = when (status) {
                            0 -> lstr(if (biaProgress > 0f) R.string.bia_hint_measuring else R.string.bia_hint_touch_keys)
                            4, 10 -> lstr(R.string.bia_hint_tighter)
                            7, 8, 9 -> lstr(R.string.bia_hint_keep_fingers)
                            11 -> lstr(R.string.bia_hint_dry_fingers)
                            14 -> lstr(R.string.bia_hint_hands_apart)
                            15 -> lstr(R.string.bia_hint_keys_only)
                            13, 17 -> lstr(R.string.bia_hint_hold_still)
                            18 -> lstr(R.string.bia_hint_check_profile)
                            else -> hint
                        }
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
            var flushed = started
            while (true) {
                delay(
                    when (kind) {
                        Kind.ECG -> 50L
                        Kind.OXYGEN -> 200L
                        else -> 500L
                    }
                )
                val elapsed = (System.currentTimeMillis() - started) / 1000
                // With the screen off the watch saves the pulse up for minutes, unless asked
                if (background && type == HealthTrackerType.HEART_RATE_CONTINUOUS && System.currentTimeMillis() - flushed >= 8_000) {
                    flushed = System.currentTimeMillis()
                    runCatching { tracker.flush() }
                }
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
                        fail(lstr(R.string.ecg_fail_no_finger))
                    kind == Kind.ECG -> trySend(Measuring.Going(ecg.progress, hint, ecg.liveSnapshot(leadOn)))
                    kind == Kind.BREATHE && elapsed >= length -> {
                        val clean = steady(beats)
                        finish(buildMap {
                            put("minutes", length / 60)
                            put("start", started / 1000)
                            if (rates.isNotEmpty()) put("hr", rates.average().roundToInt())
                            if (clean.size >= 30) put("rmssd", rmssd(beats).round1())
                        })
                    }
                    kind == Kind.BREATHE -> trySend(Measuring.Going(progress(), null))
                    kind == Kind.HRV && locked > 0 && System.currentTimeMillis() - locked >= length * 1000L -> {
                        val clean = steady(beats)
                        if (clean.size < 30) {
                            Log.i(TAG, "$kind: ${clean.size} steady of ${beats.count { it != MISSED }} beats, ${beats.size} reported, ${rates.size} rates")
                            fail("The watch couldn't count enough beats. Sit still and try again")
                        } else finish(buildMap {
                            put("sdnn", sdnn(clean).round1())
                            put("rmssd", rmssd(beats).round1())
                            put("hr", if (rates.isNotEmpty()) rates.average().roundToInt() else (60_000.0 / clean.average()).roundToInt())
                            put("beats", clean.size)
                        })
                    }
                    kind == Kind.BODY && elapsed >= 75 && biaProgress < 0.05f -> fail(
                        "Couldn't detect both fingers. Moisten fingertips slightly, keep arms apart, and try again"
                    )
                    kind == Kind.BODY && elapsed >= 90 -> fail(
                        "Measurement timed out. Keep still with middle & ring fingers on both keys"
                    )
                    kind == Kind.BODY -> trySend(Measuring.Going(biaProgress.coerceIn(0f, 0.99f), hint))
                    kind == Kind.OXYGEN && elapsed >= kind.seconds + 20 -> fail(lstr(R.string.spo2_fail_timeout))
                    kind == Kind.OXYGEN -> trySend(Measuring.Going(progress(), hint, warning = spo2Warning))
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

        /** The Galaxy Watch 4 family (SM-R86x to SM-R89x) has no thermometer. */
        fun hasThermometer(model: String = android.os.Build.MODEL): Boolean = !model.matches(Regex("SM-R8[6-9].*"))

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

        /** In a list of beats: one the watch wasn't sure of. */
        const val MISSED = 0

        /** The beats of a data point, with the doubtful ones marked so that their neighbours aren't taken for a pair. */
        fun heard(ibis: List<Int>, states: List<Int>): List<Int> = ibis.mapIndexed { i, ibi ->
            if (states.getOrNull(i) == 0 && ibi in 300..2000) ibi else MISSED
        }

        /** More than a fifth apart: a missed or extra beat, not variability. */
        private fun pair(a: Int, b: Int) = a != MISSED && b != MISSED && abs(b - a) <= a / 5

        /** Drops the missed beats, and those too far off the one before. */
        fun steady(ibis: List<Int>): List<Int> = ibis.filter { it != MISSED }.let { heard ->
            heard.filterIndexed { i, ibi -> i == 0 || pair(heard[i - 1], ibi) }
        }

        /** Standard deviation of the beat-to-beat intervals: what Apple Health keeps as HRV. */
        fun sdnn(ibis: List<Int>): Float {
            val mean = ibis.average()
            return sqrt(ibis.sumOf { (it - mean) * (it - mean) } / (ibis.size - 1)).toFloat()
        }

        fun median(values: List<Float>): Float = values.sorted().let { sorted ->
            if (sorted.size % 2 == 1) sorted[sorted.size / 2] else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
        }

        /** From one beat to the very next only: across a missed one it would be too much. */
        fun rmssd(ibis: List<Int>): Float = ibis.zipWithNext().filter { (a, b) -> pair(a, b) }.let { pairs ->
            if (pairs.isEmpty()) 0f else sqrt(pairs.map { (a, b) -> ((b - a) * (b - a)).toDouble() }.average()).toFloat()
        }
    }
}
