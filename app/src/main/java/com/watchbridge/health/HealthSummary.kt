package com.watchbridge.health

import android.content.Context
import com.watchbridge.phone.PhoneLink
import com.watchbridge.workout.WorkoutStore
import java.time.LocalDate
import java.time.ZoneId

/** Today so far, as the watch recorded it. */
data class HealthSummary(
    val steps: Int = 0,
    val distanceM: Double = 0.0,
    val floors: Int = 0,
    val bpm: Int? = null,
    val bpmAt: Long = 0,
    /** The lowest and highest heart rate. */
    val range: IntRange? = null,
    /** Move, Exercise and Stand. */
    val activity: DailyActivity = DailyActivity(),
    val waiting: Int = 0,
    val syncedAt: Long = 0
) {
    companion object {
        fun read(context: Context): HealthSummary {
            val store = HealthStore.get(context)
            val today = LocalDate.now()
            val midnight = today.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
            val heart = store.latestHeartRate()
            return HealthSummary(
                steps = store.total(HealthType.STEPS, midnight).toInt(),
                distanceM = store.total(HealthType.DISTANCE, midnight),
                floors = store.total(HealthType.FLOORS, midnight).toInt(),
                bpm = heart?.value?.toInt(),
                bpmAt = heart?.start ?: 0,
                range = store.heartRateRange(midnight),
                activity = activity(
                    context, store, midnight, today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
                ),
                waiting = store.waitingCount(),
                syncedAt = store.ackedAt
            )
        }

        private fun activity(context: Context, store: HealthStore, from: Long, until: Long): DailyActivity {
            val perDay = PhoneLink.profile.value?.let {
                DailyActivity.restingPerDay(it.height.toDouble(), it.weight.toDouble(), it.male, it.age)
            }
            val workouts = WorkoutStore.get(context)
            return DailyActivity.of(
                from, until, store.since(HealthType.CALORIES, from), store.since(HealthType.STEPS, from),
                // One from before midnight may go on into today
                workouts.ids().filter { it >= from - 12 * 3600 }.mapNotNull(workouts::load).map { it.start to it.active },
                DailyActivity.restingRate(store.measuredRestingRate(), perDay)
            )
        }
    }
}
