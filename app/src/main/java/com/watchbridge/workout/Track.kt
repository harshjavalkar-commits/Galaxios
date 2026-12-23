package com.watchbridge.workout

/**
 * Turns the sensors' readings into the points of a workout. With the screen off the watch collects
 * the readings while its processor sleeps and hands over minutes of them at once, so every reading
 * counts for the moment it was taken, not for when it arrives. Times are seconds since the start.
 */
class Track {
    sealed interface Reading {
        val time: Double

        data class Place(
            override val time: Double, val latitude: Double, val longitude: Double, val altitude: Double?
        ) : Reading

        data class Height(override val time: Double, val metres: Double) : Reading
        data class Pulse(override val time: Double, val bpm: Int) : Reading

        /** Metres covered since the reading before. */
        data class Step(override val time: Double, val metres: Double) : Reading
    }

    companion object {
        private const val MOVING_INTERVAL_S = 3
        private const val RESTING_INTERVAL_S = 10

        /** The current pace is the average over about this long, or it jumps around too much. */
        private const val PACE_WINDOW_S = 30.0
        private const val MIN_PACE_WINDOW_S = 8.0
    }

    private val _points = mutableListOf<WorkoutPoint>()
    val points: List<WorkoutPoint> get() = _points

    private val recent = ArrayDeque<Pair<Double, Double>>()
    private var place: Reading.Place? = null
    private var altitude: Double? = null
    private var pulse = 0
    private var paused = false
    private var pausedSinceLastPoint = false

    var distance = 0.0
        private set

    /** Metres per second, smoothed; null while standing still. */
    val speed: Double?
        get() {
            val first = recent.firstOrNull() ?: return null
            val last = recent.last()
            val span = last.first - first.first
            if (span < MIN_PACE_WINDOW_S) return null
            return ((last.second - first.second) / span).takeIf { it > 0.3 }
        }

    /** Where the workout starts, if already found while warming up. */
    fun startAt(latitude: Double, longitude: Double, altitude: Double?) {
        place = Reading.Place(0.0, latitude, longitude, altitude)
        this.altitude = altitude
    }

    /** Adds what came in together, in any order. Returns the new points. */
    fun add(readings: List<Reading>): List<WorkoutPoint> {
        val before = _points.size
        // Second by second, so a point has everything that belongs to its moment
        for ((second, together) in readings.sortedBy { it.time }.groupBy { it.time.toInt() }) {
            for (reading in together) when (reading) {
                is Reading.Place -> {
                    place = reading
                    if (altitude == null) altitude = reading.altitude
                }
                is Reading.Height -> altitude = reading.metres
                is Reading.Pulse -> pulse = reading.bpm
                is Reading.Step -> distance += reading.metres
            }
            if (paused) continue
            follow(together.last().time)
            addPoint(second, force = false)
        }
        return _points.subList(before, _points.size).toList()
    }

    /**
     * The watch's own total, as of [time]. It can be ahead: not every watch reports each step of
     * the way, and then this is all there is.
     */
    fun reached(time: Double, total: Double): List<WorkoutPoint> {
        if (total <= distance) return emptyList()
        distance = total
        if (paused) return emptyList()
        follow(time)
        val before = _points.size
        addPoint(time.toInt(), force = false)
        return _points.subList(before, _points.size).toList()
    }

    fun setPaused(on: Boolean) {
        paused = on
        if (on) {
            pausedSinceLastPoint = true
            recent.clear()
        }
    }

    /** The last point, whatever the time since the one before. */
    fun finish(time: Int) = addPoint(time, force = true)

    private fun follow(time: Double) {
        if (recent.isNotEmpty() && time < recent.last().first) return
        recent.addLast(time to distance)
        while (recent.size > 2 && time - recent.first().first > PACE_WINDOW_S) recent.removeFirst()
    }

    private fun addPoint(time: Int, force: Boolean) {
        val last = _points.lastOrNull()
        if (time < 0 || _points.size >= WorkoutFormat.MAX_POINTS) return
        if (last != null && time <= last.time) return
        val moved = last == null || distance - last.distance >= 3
        val due = last == null || time - last.time >= if (moved) MOVING_INTERVAL_S else RESTING_INTERVAL_S
        if (!due && !force) return
        _points += WorkoutPoint(
            time, place?.latitude, place?.longitude, altitude, pulse, distance.toFloat(),
            afterPause = pausedSinceLastPoint && last != null
        )
        pausedSinceLastPoint = false
    }
}
