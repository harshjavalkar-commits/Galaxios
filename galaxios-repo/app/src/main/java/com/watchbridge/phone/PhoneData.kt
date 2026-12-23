package com.watchbridge.phone

import androidx.annotation.DrawableRes
import com.watchbridge.R
import org.json.JSONArray
import org.json.JSONObject

/** The weather where the iPhone is. Times are seconds since 1970; temperatures in the user's unit. */
data class Weather(
    val at: Long,
    val place: String,
    val temperature: Int,
    val feelsLike: Int,
    val condition: Condition,
    val high: Int,
    val low: Int,
    val hours: List<Hour>,
    val days: List<Day>
) {
    data class Hour(val time: Long, val temperature: Int, val condition: Condition)
    data class Day(val time: Long, val condition: Condition, val high: Int, val low: Int)

    /** The forecast for the current hour, when the phone hasn't sent anything newer. */
    fun now(time: Long): Pair<Int, Condition> =
        hours.lastOrNull { it.time <= time }?.takeIf { time - at > 3600 }?.let { it.temperature to it.condition }
            ?: (temperature to condition)

    fun isOld(time: Long) = time - at > 12 * 3600

    companion object {
        fun parse(json: JSONObject): Weather = Weather(
            json.getLong("at"), json.optString("place"), json.getInt("temp"), json.getInt("feels"),
            Condition.of(json.getInt("code"), json.optBoolean("day", true)), json.getInt("hi"), json.getInt("lo"),
            json.getJSONArray("hours").rows { Hour(it.getLong(0), it.getInt(1), Condition.of(it.getInt(2), it.getInt(3) == 1)) },
            json.getJSONArray("days").rows { Day(it.getLong(0), Condition.of(it.getInt(1), true), it.getInt(2), it.getInt(3)) }
        )
    }
}

enum class Condition(val title: String, @DrawableRes val icon: Int) {
    SUNNY("Sunny", R.drawable.ic_w_sun),
    CLEAR("Clear", R.drawable.ic_w_moon),
    PARTLY_CLOUDY("Partly Cloudy", R.drawable.ic_w_partly),
    CLOUDY("Cloudy", R.drawable.ic_w_cloud),
    FOG("Fog", R.drawable.ic_w_fog),
    RAIN("Rain", R.drawable.ic_w_rain),
    SNOW("Snow", R.drawable.ic_w_snow),
    STORM("Thunderstorms", R.drawable.ic_w_storm);

    companion object {
        /** From a WMO weather code. */
        fun of(code: Int, day: Boolean): Condition = when (code) {
            0, 1 -> if (day) SUNNY else CLEAR
            2 -> if (day) PARTLY_CLOUDY else CLOUDY
            3 -> CLOUDY
            45, 48 -> FOG
            in 51..67, in 80..82 -> RAIN
            in 71..77, 85, 86 -> SNOW
            in 95..99 -> STORM
            else -> CLOUDY
        }
    }
}

/** What's next in the iPhone's Calendar and Reminders. */
data class Agenda(val events: List<Event>, val reminders: List<Reminder>) {
    data class Event(
        val title: String, val place: String, val start: Long, val end: Long, val allDay: Boolean, val color: Int
    )
    /** [due] is null without a date. */
    data class Reminder(val id: String, val title: String, val due: Long?, val color: Int)

    fun upcoming(time: Long) = events.filter { it.end > time }

    /** For the watch face: what's on now only counts for its first ten minutes. */
    fun next(time: Long) = events.firstOrNull { !it.allDay && it.start > time - 600 && it.end > time }

    companion object {
        fun parse(json: JSONObject) = Agenda(
            json.getJSONArray("events").rows {
                Event(it.getString(0), it.getString(1), it.getLong(2), it.getLong(3), it.getInt(4) == 1, color(it.getInt(5)))
            },
            json.getJSONArray("todos").rows {
                Reminder(it.getString(0), it.getString(1), it.getLong(2).takeIf { due -> due > 0 }, color(it.getInt(3)))
            }
        )

        private fun color(rgb: Int) = rgb or 0xFF000000.toInt()
    }
}

private fun <T> JSONArray.rows(read: (JSONArray) -> T): List<T> = List(length()) { read(getJSONArray(it)) }
