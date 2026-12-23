package com.watchbridge.phone

/**
 * The iPhone's battery. iOS tells any paired watch the level. Whether it's charging, only the
 * Galaxios app on the iPhone can tell, so without its answer the level's direction says it.
 *
 * [charging] is null until known.
 */
data class PhoneBattery(val level: Int, val charging: Boolean? = null) {
    val isCharging get() = charging == true

    /** Low enough to worry about: not while it's filling up. */
    val isLow get() = level <= LOW_PERCENT && !isCharging

    /** In a word, or null when there's nothing to add to the level. */
    val status get() = when {
        !isCharging -> null
        level >= 100 -> "Charged"
        else -> "Charging"
    }

    val description get() = "iPhone battery $level percent" + (status?.let { ", ${it.lowercase()}" } ?: "")

    /** iOS reported a new level. */
    fun at(level: Int) = PhoneBattery(
        level, when {
            level > this.level -> true
            level < this.level -> false
            else -> charging
        }
    )

    companion object {
        const val LOW_PERCENT = 20
    }
}
