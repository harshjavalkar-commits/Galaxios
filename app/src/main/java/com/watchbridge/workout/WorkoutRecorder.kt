package com.watchbridge.workout

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.concurrent.futures.await
import androidx.core.content.ContextCompat
import androidx.health.services.client.ExerciseClient
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.ComparisonType
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.DataTypeCondition
import androidx.health.services.client.data.ExerciseConfig
import androidx.health.services.client.data.ExerciseGoal
import androidx.health.services.client.data.ExerciseLapSummary
import androidx.health.services.client.data.ExerciseState
import androidx.health.services.client.data.ExerciseTrackedStatus
import androidx.health.services.client.data.ExerciseTypeCapabilities
import androidx.health.services.client.data.ExerciseUpdate
import androidx.health.services.client.data.LocationAvailability
import androidx.health.services.client.data.WarmUpConfig
import com.watchbridge.health.HealthRecorder
import com.watchbridge.phone.HealthSensors
import com.watchbridge.phone.PhoneLink
import com.watchbridge.workout.Track.Reading
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant

/** Records one workout at a time with the watch's GPS and sensors. [WorkoutService] keeps it alive. */
object WorkoutRecorder {
    private const val TAG = "WorkoutRecorder"
    private const val SHORTEST_S = 10
    private const val FLUSH_MS = 2_000L
    /** How much of a workout can be lost at most when the app is ended. */
    private const val DRAFT_EVERY_MS = 60_000L

    val PERMISSIONS: List<String>
        get() = HealthRecorder.PERMISSIONS.toList() + Manifest.permission.ACCESS_COARSE_LOCATION +
            Manifest.permission.ACCESS_FINE_LOCATION

    enum class Phase { IDLE, PREPARING, ACTIVE, PAUSED, ENDING }
    enum class Gps { OFF, SEARCHING, READY }

    data class Split(val number: Int, val seconds: Int)

    data class Live(
        val phase: Phase = Phase.IDLE,
        val sport: Sport = Sport.RUN,
        val units: Units = Units.KILOMETRES,
        /** Seconds since 1970. */
        val startedAt: Long = 0,
        /** Active time at [checkpointAt] (elapsedRealtime); it runs on from there while active. */
        val activeMs: Long = 0,
        val checkpointAt: Long = 0,
        val distance: Double = 0.0,
        val heartRate: Int = 0,
        val calories: Double = 0.0,
        val ascent: Double = 0.0,
        /** Metres per second, smoothed; null while standing still. */
        val speed: Double? = null,
        val gps: Gps = Gps.OFF,
        val autoPaused: Boolean = false,
        val splits: List<Split> = emptyList(),
        val route: List<WorkoutPoint> = emptyList(),
        val problem: String? = null
    ) {
        val isRunning get() = phase == Phase.ACTIVE || phase == Phase.PAUSED
        fun activeSeconds(now: Long = SystemClock.elapsedRealtime()): Int =
            ((activeMs + if (phase == Phase.ACTIVE) (now - checkpointAt).coerceAtLeast(0) else 0) / 1000).toInt()
    }

    private val _live = MutableStateFlow(Live())
    val live: StateFlow<Live> = _live.asStateFlow()

    /** The workout just saved, for its summary. */
    private val _finished = MutableStateFlow<Long?>(null)
    val finished: StateFlow<Long?> = _finished.asStateFlow()

    private val control = Mutex()
    private val saving = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    @Volatile private var draftAt = 0L
    private lateinit var app: Context

    // Guarded by `lock`: updates come in on another thread than start and end
    private val lock = Any()
    private var track = Track()
    /** Where the warm-up found the watch. */
    private var warmUpPlace: Track.Reading.Place? = null
    /** The watch reports every bit of the way, not just the total. */
    private var reportsSteps = false

    private fun client(context: Context): ExerciseClient = HealthServices.getClient(context).exerciseClient

    private fun isGranted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun missingPermissions(context: Context): List<String> = PERMISSIONS.filterNot { isGranted(context, it) }

    fun usesGps(context: Context, sport: Sport) =
        sport.outdoor && isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION)

    /** Finds the GPS signal while the user is still choosing, so the route starts at the start. */
    suspend fun prepare(context: Context, sport: Sport) = control.withLock {
        app = context.applicationContext
        if (_live.value.phase.let { it != Phase.IDLE && it != Phase.PREPARING }) return@withLock
        val gps = usesGps(app, sport)
        _live.value = Live(Phase.PREPARING, sport, gps = if (gps) Gps.SEARCHING else Gps.OFF)
        runCatching {
            val client = client(app)
            client.setUpdateCallback(callback)
            val supported = client.getCapabilitiesAsync().await().typeToCapabilities[sport.type]
                ?.supportedDataTypes.orEmpty()
            val wanted = buildSet {
                add(DataType.HEART_RATE_BPM)
                if (gps) add(DataType.LOCATION)
            }.filter { it in supported }.toSet()
            if (wanted.isNotEmpty()) client.prepareExerciseAsync(WarmUpConfig(sport.type, wanted)).await()
        }.onFailure { Log.w(TAG, "Warm-up not possible: ${it.message}") }
        Unit
    }

    suspend fun start(context: Context, sport: Sport): Boolean = control.withLock {
        app = context.applicationContext
        val before = _live.value
        if (before.isRunning) return@withLock true
        synchronized(lock) {
            track = Track()
            // A place found while warming up is where the route starts; an older one isn't
            if (before.phase == Phase.PREPARING && before.gps == Gps.READY) {
                warmUpPlace?.let { track.startAt(it.latitude, it.longitude, it.altitude) }
            }
            warmUpPlace = null
        }
        _finished.value = null
        val useGps = usesGps(app, sport)
        val units = PhoneLink.units.value
        try {
            val client = client(app)
            client.setUpdateCallback(callback)
            val tracked = client.getCurrentExerciseInfoAsync().await().exerciseTrackedStatus
            if (tracked == ExerciseTrackedStatus.OTHER_APP_IN_PROGRESS) {
                fail("Another app is recording a workout. End it there first.")
                return@withLock false
            }
            val offered = client.getCapabilitiesAsync().await().typeToCapabilities
            val type = if (sport.type in offered) sport.type else Sport.OTHER.type
            val capabilities = offered[type]
            val wanted = buildSet {
                add(DataType.HEART_RATE_BPM)
                add(DataType.CALORIES_TOTAL)
                if (sport.hasDistance) {
                    add(DataType.DISTANCE)
                    add(DataType.DISTANCE_TOTAL)
                }
                if (useGps) {
                    add(DataType.LOCATION)
                    add(DataType.ELEVATION_GAIN_TOTAL)
                    add(DataType.ABSOLUTE_ELEVATION)
                }
            }.filter { it in capabilities?.supportedDataTypes.orEmpty() }.toSet()
            synchronized(lock) { reportsSteps = DataType.DISTANCE in wanted }
            val config = ExerciseConfig.builder(type)
                .setDataTypes(wanted)
                .setExerciseGoals(milestones(wanted, capabilities, units))
                .setIsGpsEnabled(useGps)
                .setIsAutoPauseAndResumeEnabled(
                    (sport == Sport.RUN || sport == Sport.RIDE) && capabilities?.supportsAutoPauseAndResume == true
                )
                .build()
            client.startExerciseAsync(config).await()
            draftAt = SystemClock.elapsedRealtime()
            _live.value = Live(
                Phase.ACTIVE, sport, units, System.currentTimeMillis() / 1000,
                checkpointAt = SystemClock.elapsedRealtime(),
                gps = when {
                    !useGps -> Gps.OFF
                    before.phase == Phase.PREPARING -> before.gps
                    else -> Gps.SEARCHING
                }
            )
            Log.i(TAG, "Started $sport with $wanted")
            HealthSensors.workout(app, true)
            if (sport == Sport.RUN || sport == Sport.TREADMILL) {
                HealthSensors.startRun(app, _live.value.startedAt)
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't start", e)
            fail("Couldn't start the workout. Try again.")
            false
        }
    }

    /** The watch wakes the app at every kilometre or mile, also when the screen is off. */
    private fun milestones(
        wanted: Set<DataType<*, *>>, capabilities: ExerciseTypeCapabilities?, units: Units
    ): List<ExerciseGoal<Double>> {
        val reached = ComparisonType.GREATER_THAN_OR_EQUAL
        if (DataType.DISTANCE_TOTAL !in wanted ||
            reached !in capabilities?.supportedMilestones?.get(DataType.DISTANCE_TOTAL).orEmpty()
        ) return emptyList()
        return listOf(
            ExerciseGoal.createMilestone(
                DataTypeCondition(DataType.DISTANCE_TOTAL, units.metres, reached), units.metres
            )
        )
    }

    fun fail(problem: String) {
        _live.value = Live(problem = problem)
    }

    suspend fun pause() = command { it.pauseExerciseAsync().await() }
    suspend fun resume() = command { it.resumeExerciseAsync().await() }

    private suspend fun command(action: suspend (ExerciseClient) -> Unit) = control.withLock {
        runCatching { action(client(app)) }.onFailure { Log.w(TAG, "Command failed", it) }
        Unit
    }

    /** Leaves the start screen without starting. */
    suspend fun cancel(context: Context) = control.withLock {
        app = context.applicationContext
        if (_live.value.phase != Phase.PREPARING) return@withLock
        runCatching { client(app).endExerciseAsync().await() }
        release()
        _live.value = Live()
    }

    /** Ends and saves; a workout of a few seconds is thrown away. */
    suspend fun end(context: Context) = control.withLock {
        app = context.applicationContext
        if (!_live.value.isRunning) return@withLock
        // What the watch collected with the screen off and didn't hand over yet
        runCatching { withTimeoutOrNull(FLUSH_MS) { client(app).flushAsync().await() } }
        val running = _live.value
        if (!running.isRunning) return@withLock
        HealthSensors.stopRun(app)
        HealthSensors.workout(app, false)
        _live.value = running.copy(phase = Phase.ENDING, activeMs = running.activeSeconds() * 1000L)
        runCatching { client(app).endExerciseAsync().await() }.onFailure { Log.w(TAG, "End failed", it) }
        release()
        val live = _live.value
        val recorded = synchronized(lock) {
            track.finish((System.currentTimeMillis() / 1000 - live.startedAt).toInt())
            track.points.toList()
        }
        val active = live.activeSeconds()
        if (active >= SHORTEST_S) {
            val workout = live.toWorkout(recorded)
            WorkoutStore.get(app).save(workout)
            _finished.value = workout.start
            Log.i(TAG, "Saved: ${active}s, ${live.distance.toInt()} m, ${recorded.size} points")
        }
        // After a draft that is still being written
        saving.launch { WorkoutStore.get(app).clearDraft() }.join()
        _live.value = Live()
    }

    /**
     * Android ended the app during a workout: keeps what was recorded until then. Called when the
     * app starts. Returns that workout, or null.
     */
    suspend fun recover(context: Context): Workout? = control.withLock {
        app = context.applicationContext
        val store = WorkoutStore.get(app)
        if (_live.value.isRunning || !store.hasDraft) return@withLock null
        val found = store.recoverDraft(SHORTEST_S)
        Log.i(TAG, "Recovered an interrupted workout: ${found?.active} s")
        // The watch's health service goes on without the app
        runCatching {
            val client = client(app)
            if (client.getCurrentExerciseInfoAsync().await().exerciseTrackedStatus ==
                ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS
            ) client.endExerciseAsync().await()
        }.onFailure { Log.w(TAG, "Couldn't end the old workout: ${it.message}") }
        found
    }

    private fun saveDraft() {
        val now = SystemClock.elapsedRealtime()
        if (now - draftAt < DRAFT_EVERY_MS) return
        draftAt = now
        saving.launch {
            val live = _live.value
            if (!live.isRunning) return@launch
            val recorded = synchronized(lock) { track.points.toList() }
            runCatching { WorkoutStore.get(app).saveDraft(live.toWorkout(recorded)) }
                .onFailure { Log.w(TAG, "Couldn't save a draft", it) }
        }
    }

    private fun Live.toWorkout(points: List<WorkoutPoint>) = Workout(
        sport, startedAt, System.currentTimeMillis() / 1000, activeSeconds(),
        distance.toFloat(), calories.toFloat(), ascent.toFloat(), points
    )

    private suspend fun release() {
        runCatching { client(app).clearUpdateCallbackAsync(callback).await() }
    }

    private val callback = object : ExerciseUpdateCallback {
        override fun onRegistered() = Unit
        override fun onRegistrationFailed(throwable: Throwable) {
            Log.e(TAG, "No updates from the watch's health service", throwable)
        }

        override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) = Unit

        override fun onAvailabilityChanged(dataType: DataType<*, *>, availability: Availability) {
            if (dataType != DataType.LOCATION) return
            val ready = availability == LocationAvailability.ACQUIRED_TETHERED ||
                availability == LocationAvailability.ACQUIRED_UNTETHERED
            _live.update { it.copy(gps = if (ready) Gps.READY else Gps.SEARCHING) }
        }

        override fun onExerciseUpdateReceived(update: ExerciseUpdate) = handle(update)
    }

    /** With the screen off an update holds minutes of readings, each with the moment it was taken. */
    private fun handle(update: ExerciseUpdate) {
        val metrics = update.latestMetrics
        val before = _live.value
        val boot = Instant.ofEpochMilli(System.currentTimeMillis() - SystemClock.elapsedRealtime())
        fun since(moment: Instant) = moment.toEpochMilli() / 1000.0 - before.startedAt

        val places = metrics.getData(DataType.LOCATION).map {
            Reading.Place(
                since(it.getTimeInstant(boot)), it.value.latitude, it.value.longitude,
                it.value.altitude.takeIf { metres -> metres.isFinite() }
            )
        }
        val pulses = metrics.getData(DataType.HEART_RATE_BPM).filter { it.value > 0 }
            .map { Reading.Pulse(since(it.getTimeInstant(boot)), it.value.toInt()) }
        val heartRate = pulses.lastOrNull()?.bpm

        if (!before.isRunning) {
            places.lastOrNull()?.let { synchronized(lock) { warmUpPlace = it } }
            if (heartRate != null) _live.update { it.copy(heartRate = heartRate) }
            return
        }
        val readings = places + pulses +
            metrics.getData(DataType.ABSOLUTE_ELEVATION).filter { it.value.isFinite() }
                .map { Reading.Height(since(it.getTimeInstant(boot)), it.value) } +
            metrics.getData(DataType.DISTANCE).map { Reading.Step(since(it.getEndInstant(boot)), it.value) }
        val total = metrics.getData(DataType.DISTANCE_TOTAL)?.total ?: 0.0

        val state = update.exerciseStateInfo.state
        val paused = state.isPaused
        val now = SystemClock.elapsedRealtime()
        val new: List<WorkoutPoint>
        val walked: Double
        val speed: Double?
        synchronized(lock) {
            // Readings that come with the news of a pause are from before it
            if (!paused) track.setPaused(false)
            val added = track.add(readings)
            new = if (reportsSteps) added else added + track.reached(since(Instant.now()), total)
            if (paused) track.setPaused(true)
            walked = track.distance
            speed = track.speed
        }
        val checkpoint = update.activeDurationCheckpoint
        _live.update { live ->
            if (!live.isRunning) return@update live
            live.copy(
                phase = if (paused) Phase.PAUSED else Phase.ACTIVE,
                autoPaused = state == ExerciseState.AUTO_PAUSED,
                // The checkpoint says how long it had been active at a moment in the past
                activeMs = when {
                    checkpoint == null -> live.activeSeconds(now) * 1000L
                    paused -> checkpoint.activeDuration.toMillis()
                    else -> checkpoint.activeDuration.toMillis() +
                        (System.currentTimeMillis() - checkpoint.time.toEpochMilli()).coerceAtLeast(0)
                },
                checkpointAt = now,
                distance = maxOf(live.distance, total, walked),
                calories = maxOf(live.calories, metrics.getData(DataType.CALORIES_TOTAL)?.total ?: 0.0),
                ascent = maxOf(live.ascent, metrics.getData(DataType.ELEVATION_GAIN_TOTAL)?.total ?: 0.0),
                heartRate = heartRate ?: live.heartRate,
                speed = speed,
                route = live.route + new.filter { it.latitude != null }
            )
        }
        checkSplit(walked)
        saveDraft()
        // Ended by the system, e.g. because another app started a workout
        if (state.isEnded) WorkoutService.finish(app)
    }

    /** A buzz and a message for every kilometre or mile. */
    private fun checkSplit(walked: Double) {
        val live = _live.value
        if (!live.sport.hasDistance || (walked / live.units.metres).toInt() <= live.splits.size) return
        val splits = synchronized(lock) { splitsOf(track.points, live.units.metres) }
            .mapIndexed { index, seconds -> Split(index + 1, seconds) }
        if (splits.size <= live.splits.size) return
        _live.update { it.copy(splits = splits) }
        WorkoutService.buzz(app)
    }
}
