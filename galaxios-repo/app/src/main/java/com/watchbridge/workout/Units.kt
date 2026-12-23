package com.watchbridge.workout

import android.content.Context
import java.util.Locale

/** How distances are shown. The codes are part of the messages from the iPhone app. */
enum class Units(val code: String, val metres: Double, val title: String) {
    KILOMETRES("km", 1000.0, "kilometre"),
    MILES("mi", 1609.344, "mile");

    val speedUnit get() = "$code/h"
    val heightUnit get() = if (this == MILES) "ft" else "m"

    fun distance(metres: Double): String = "%.2f".format(metres / this.metres)

    fun height(metres: Double): Int = (if (this == MILES) metres * 3.28084 else metres).toInt()

    /** Pace, or speed on a bike. */
    fun rate(metresPerSecond: Double?, sport: Sport): String =
        if (sport.showsSpeed) "%.1f".format((metresPerSecond ?: 0.0) * 3600 / metres)
        else formatPace(metresPerSecond?.let { metres / it })

    fun rateUnit(sport: Sport): String = if (sport.showsSpeed) speedUnit else "/$code"

    companion object {
        /** Where road signs are in miles. */
        private val MILES_REGIONS = setOf("US", "GB", "LR", "MM")

        fun of(code: String?): Units? = entries.find { it.code == code }

        /** For a watch that hasn't heard from the iPhone app. */
        fun ofRegion(locale: Locale): Units = if (locale.country in MILES_REGIONS) MILES else KILOMETRES

        fun default(context: Context): Units = ofRegion(context.resources.configuration.locales[0])
    }
}
