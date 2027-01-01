package com.watchbridge.health

import org.json.JSONObject
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Active kilocalories, minutes and hours a day, as set on the iPhone. */
data class ActivityGoals(val move: Int = 400, val exercise: Int = 30, val stand: Int = 12)

/** What the iPhone counted today while the watch wasn't worn; see tellMissed in Companion.swift. */
data class MissedActivity(
    /** Midnight of that day, in seconds since 1970. */
    val day: Long = 0, val steps: Int = 0, val metres: Int = 0, val floors: Int = 0,
    val move: Int = 0, val exercise: Int = 0, val stand: Int = 0
) {
    /** Nothing once the day is over. */
    fun on(midnight: Long) = if (day == midnight) this else MissedActivity(midnight)

    companion object {
        fun parse(json: JSONObject): MissedActivity {
            fun part(key: String, most: Int) = json.optInt(key).coerceIn(0, most)
            return MissedActivity(
                json.getLong("day"), part("steps", 200_000), part("m", 500_000), part("floors", 5000),
                part("move", 20_000), part("exercise", 1440), part("stand", 24)
            )
        }
    }
}

/**
 * A day of Move, Exercise and Stand, worked out from what the watch recorded.
 * Must match DailyActivity.swift and ActiveEnergy.swift on the iPhone.
 */
data class DailyActivity(
    /** Active kilocalories. Null without a body profile or enough data to tell rest apart. */
    val move: Double? = null,
    /** Minutes of workouts and brisk walking. */
    val exercise: Int = 0,
    /** Hours with some standing and moving in them. */
    val stand: Int = 0
) {
    operator fun plus(missed: MissedActivity) = DailyActivity(
        move?.plus(missed.move), exercise + missed.exercise, min(24, stand + missed.stand)
    )

    companion object {
        /** Steps a minute that make a walk brisk, and steps an hour that count as having been up. */
        private const val BRISK_PACE = 90.0
        private const val STANDING_STEPS = 50.0
        private const val WALK_STEPS = 100.0
        private const val USUAL_PACE = 110.0
        private const val LEAST_ACTIVE = 0.1
        /** Kilocalories a kilogram a kilometre on top of rest, and the metres a second of a run: see ActiveEnergy.swift. */
        private const val WALKING = 0.6
        private const val RUNNING = 1.0
        private const val RUNNING_SPEED = 2.2

        /** Mifflin-St Jeor: kilocalories a day at rest. */
        fun restingPerDay(heightCm: Double, weightKg: Double, male: Boolean, age: Int): Double =
            10 * weightKg + 6.25 * heightCm - 5 * age + if (male) 5 else -161

        /** Kilocalories a second at rest: the watch's own idea of it, kept near what the profile says. */
        fun restingRate(measured: Double?, perDay: Double?): Double? {
            val expected = perDay?.div(86_400) ?: return measured
            return max(expected, min(measured ?: 0.0, expected * 1.3))
        }

        /**
         * [workouts] are start and active seconds. The watch leaves the calories of short walks out, or
         * gives none at all: an hour then counts with what its [distance] takes.
         */
        fun of(
            from: Long, until: Long, calories: List<HealthRecord>, steps: List<HealthRecord>,
            distance: List<HealthRecord>, workouts: List<Pair<Long, Int>>, restingRate: Double?, weightKg: Double?
        ): DailyActivity {
            val day = from until until
            val hours = max(1, ((until - from + 3599) / 3600).toInt())

            fun byHour(records: List<HealthRecord>, value: (HealthRecord) -> Double): DoubleArray {
                val result = DoubleArray(hours)
                for (record in records) if (record.start in day) {
                    result[((record.start - from) / 3600).toInt()] += value(record)
                }
                return result
            }
            val move = if (restingRate == null && weightKg == null) null else {
                val burned = byHour(calories) {
                    if (restingRate == null || it.end <= it.start) 0.0
                    else (it.value - restingRate * (it.end - it.start)).takeIf { kcal -> kcal >= LEAST_ACTIVE } ?: 0.0
                }
                val walked = byHour(distance) {
                    val seconds = it.end - it.start
                    val isRun = seconds >= 60 && it.value / seconds >= RUNNING_SPEED
                    (if (isRun) RUNNING else WALKING) * (weightKg ?: 0.0) * it.value / 1000
                }
                (0 until hours).sumOf { max(burned[it], walked[it]) }
            }

            // Minutes of the day, each only once: a walk may also have been recorded as a workout
            val minutes = HashSet<Int>()
            fun add(start: Long, seconds: Long) {
                val first = floor((start - from) / 60.0).toInt()
                for (minute in first until first + (seconds / 60.0).roundToInt()) {
                    if (minute >= 0 && minute < (until - from) / 60) minutes += minute
                }
            }
            val stepsByHour = DoubleArray(hours)
            for (record in steps) {
                if (record.start !in day) continue
                stepsByHour[((record.start - from) / 3600).toInt()] += record.value
                val seconds = record.end - record.start
                if (seconds >= 60 && record.value * 60 / seconds >= BRISK_PACE) add(record.start, seconds)
                // A short walk may come with the quiet minutes around it
                else if (record.value >= WALK_STEPS) add(record.start, (record.value / USUAL_PACE).toLong() * 60)
            }
            workouts.forEach { (start, active) -> add(start, active.coerceAtLeast(0).toLong()) }

            val exercised = minutes.mapTo(HashSet()) { it / 60 }
            return DailyActivity(
                move, minutes.size, (0 until hours).count { stepsByHour[it] >= STANDING_STEPS || it in exercised }
            )
        }
    }
}
