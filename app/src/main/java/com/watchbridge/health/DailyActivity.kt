package com.watchbridge.health

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Active kilocalories, minutes and hours a day, as set on the iPhone. */
data class ActivityGoals(val move: Int = 400, val exercise: Int = 30, val stand: Int = 12)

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
    companion object {
        /** Steps a minute that make a walk brisk, and steps an hour that count as having been up. */
        private const val BRISK_PACE = 90.0
        private const val STANDING_STEPS = 50.0
        private const val LEAST_ACTIVE = 0.1

        /** Mifflin-St Jeor: kilocalories a day at rest. */
        fun restingPerDay(heightCm: Double, weightKg: Double, male: Boolean, age: Int): Double =
            10 * weightKg + 6.25 * heightCm - 5 * age + if (male) 5 else -161

        /** Kilocalories a second at rest: the watch's own idea of it, kept near what the profile says. */
        fun restingRate(measured: Double?, perDay: Double?): Double? {
            val expected = perDay?.div(86_400) ?: return measured
            return max(expected, min(measured ?: 0.0, expected * 1.3))
        }

        /** [workouts] are start and active seconds. */
        fun of(
            from: Long, until: Long, calories: List<HealthRecord>, steps: List<HealthRecord>,
            workouts: List<Pair<Long, Int>>, restingRate: Double?
        ): DailyActivity {
            val day = from until until
            val hours = max(1, ((until - from + 3599) / 3600).toInt())

            val move = restingRate?.let { rate ->
                calories.filter { it.start in day && it.end > it.start }
                    .map { it.value - rate * (it.end - it.start) }.filter { it >= LEAST_ACTIVE }.sum()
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
            }
            workouts.forEach { (start, active) -> add(start, active.coerceAtLeast(0).toLong()) }

            val exercised = minutes.mapTo(HashSet()) { it / 60 }
            return DailyActivity(
                move, minutes.size, (0 until hours).count { stepsByHour[it] >= STANDING_STEPS || it in exercised }
            )
        }
    }
}
