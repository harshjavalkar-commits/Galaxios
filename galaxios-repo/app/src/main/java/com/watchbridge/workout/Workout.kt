package com.watchbridge.workout

import androidx.annotation.DrawableRes
import androidx.health.services.client.data.ExerciseType
import com.watchbridge.R
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** The codes are part of the wire format (see Workout.swift): never renumber them. */
enum class Sport(
    val code: Int, val title: String, @DrawableRes val icon: Int, val type: ExerciseType,
    val outdoor: Boolean, val showsSpeed: Boolean = false, val hasDistance: Boolean = true
) {
    RUN(1, "Outdoor Run", R.drawable.ic_run, ExerciseType.RUNNING, outdoor = true),
    WALK(2, "Outdoor Walk", R.drawable.ic_steps, ExerciseType.WALKING, outdoor = true),
    RIDE(3, "Outdoor Cycle", R.drawable.ic_bike, ExerciseType.BIKING, outdoor = true, showsSpeed = true),
    HIKE(4, "Hiking", R.drawable.ic_hike, ExerciseType.HIKING, outdoor = true),
    TREADMILL(5, "Indoor Run", R.drawable.ic_run, ExerciseType.RUNNING_TREADMILL, outdoor = false),
    SPIN(6, "Indoor Cycle", R.drawable.ic_bike, ExerciseType.BIKING_STATIONARY, outdoor = false, hasDistance = false),
    STRENGTH(7, "Strength", R.drawable.ic_strength, ExerciseType.STRENGTH_TRAINING, outdoor = false, hasDistance = false),
    HIIT(8, "HIIT", R.drawable.ic_flash, ExerciseType.HIGH_INTENSITY_INTERVAL_TRAINING, outdoor = false, hasDistance = false),
    YOGA(9, "Yoga", R.drawable.ic_yoga, ExerciseType.YOGA, outdoor = false, hasDistance = false),
    OTHER(10, "Other", R.drawable.ic_timer, ExerciseType.WORKOUT, outdoor = false, hasDistance = false);

    companion object {
        fun of(code: Int) = entries.find { it.code == code } ?: OTHER
    }
}

/** Where and how the workout was going, [time] seconds after its start. */
data class WorkoutPoint(
    val time: Int,
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Metres; null when unknown. */
    val altitude: Double? = null,
    /** 0 when unknown. */
    val heartRate: Int = 0,
    /** Metres since the start. */
    val distance: Float = 0f,
    /** The workout was paused right before this point: don't connect it to the one before. */
    val afterPause: Boolean = false
)

/** A finished workout. Times are seconds since 1970; [start] also identifies it. */
data class Workout(
    val sport: Sport,
    val start: Long,
    val end: Long,
    /** Seconds without the pauses. */
    val active: Int,
    val distance: Float,
    val calories: Float,
    val ascent: Float,
    val points: List<WorkoutPoint>
) {
    val heartRates get() = points.mapNotNull { it.heartRate.takeIf { bpm -> bpm > 0 } }
    val averageHeartRate get() = heartRates.takeIf { it.isNotEmpty() }?.average()?.roundToInt()

    /** Seconds each full kilometre or mile took, without pauses. */
    fun splits(units: Units): List<Int> = splitsOf(points, units.metres)
}

fun splitsOf(points: List<WorkoutPoint>, length: Double): List<Int> {
    val splits = mutableListOf<Int>()
    var moving = 0.0
    var splitStart = 0.0
    points.zipWithNext { a, b ->
        val seconds = if (b.afterPause) 0.0 else (b.time - a.time).toDouble()
        val metres = (b.distance - a.distance).toDouble()
        var next = (splits.size + 1) * length
        while (metres > 0 && b.distance >= next) {
            val at = moving + seconds * ((next - a.distance) / metres)
            splits += (at - splitStart).roundToInt()
            splitStart = at
            next += length
        }
        moving += seconds
    }
    return splits
}

/** The wire and file format (little-endian). Must match Workout.swift, tested with the same bytes. */
object WorkoutFormat {
    const val MARK: Byte = 'W'.code.toByte()
    private const val VERSION: Byte = 1
    private const val HEADER_SIZE = 33
    private const val POINT_SIZE = 18
    const val MAX_POINTS = 0xFFFF
    private const val NO_COORDINATE = Int.MAX_VALUE
    private const val NO_ALTITUDE = Short.MAX_VALUE

    fun encode(workout: Workout): ByteArray {
        val points = workout.points.take(MAX_POINTS)
        val buffer = ByteBuffer.allocate(HEADER_SIZE + points.size * POINT_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(MARK).put(VERSION).put(workout.sport.code.toByte())
            .putInt(workout.start.toInt()).putInt(workout.end.toInt()).putInt(workout.active)
            .putFloat(workout.distance).putFloat(workout.calories).putFloat(workout.ascent)
            .putInt(0) // Reserved
            .putShort(points.size.toShort())
        for (point in points) {
            val located = point.latitude != null && point.longitude != null
            buffer.putShort(point.time.coerceAtMost(0xFFFF).toShort())
                .putInt(if (located) (point.latitude!! * 1e7).roundToInt() else NO_COORDINATE)
                .putInt(if (located) (point.longitude!! * 1e7).roundToInt() else NO_COORDINATE)
                .putShort(
                    point.altitude?.let { (it * 2).roundToInt().coerceIn(-32768, 32766).toShort() } ?: NO_ALTITUDE
                )
                .put(point.heartRate.coerceIn(0, 255).toByte())
                .putFloat(point.distance)
                .put(if (point.afterPause) 1 else 0)
        }
        return buffer.array()
    }

    fun decode(bytes: ByteArray): Workout? {
        if (bytes.size < HEADER_SIZE) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buffer.get() != MARK || buffer.get() != VERSION) return null
        val sport = Sport.of(buffer.get().toInt())
        val start = buffer.int.toLong() and 0xFFFFFFFFL
        val end = buffer.int.toLong() and 0xFFFFFFFFL
        val active = buffer.int
        val distance = buffer.float
        val calories = buffer.float
        val ascent = buffer.float
        buffer.int
        val count = buffer.short.toInt() and 0xFFFF
        if (buffer.remaining() != count * POINT_SIZE) return null
        val points = List(count) {
            val time = buffer.short.toInt() and 0xFFFF
            val latitude = buffer.int
            val longitude = buffer.int
            val altitude = buffer.short
            WorkoutPoint(
                time,
                if (latitude == NO_COORDINATE) null else latitude / 1e7,
                if (longitude == NO_COORDINATE) null else longitude / 1e7,
                if (altitude == NO_ALTITUDE) null else altitude / 2.0,
                buffer.get().toInt() and 0xFF,
                buffer.float,
                buffer.get().toInt() and 1 != 0
            )
        }
        return Workout(sport, start, end, active, distance, calories, ascent, points)
    }
}

fun formatDuration(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}

/** Minutes and seconds per kilometre or mile, as in 5'32". */
fun formatPace(seconds: Double?): String {
    if (seconds == null || !seconds.isFinite() || seconds <= 0 || seconds > 3599) return "--'--\""
    val s = seconds.roundToInt()
    return "%d'%02d\"".format(s / 60, s % 60)
}
