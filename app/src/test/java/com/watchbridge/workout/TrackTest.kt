package com.watchbridge.workout

import com.watchbridge.workout.Track.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackTest {
    /** Three metres a second, with a place, a pulse and a step every second. */
    private fun run(seconds: IntRange) = seconds.flatMap { second ->
        val time = second.toDouble()
        listOf(
            Reading.Place(time, 1.0 + second * 1e-5, 2.0, 10.0), Reading.Pulse(time, 100 + second / 10),
            Reading.Step(time, 3.0)
        )
    }

    @Test
    fun `minutes handed over at once give the same points as one second at a time`() {
        val live = Track().apply { (1..150).forEach { add(run(it..it)) } }
        val batched = Track().apply { add(run(1..150).shuffled().sortedBy { it is Reading.Step }) }
        assertEquals(live.points.map { it.time }, batched.points.map { it.time })
        assertEquals(live.points.map { it.latitude }, batched.points.map { it.latitude })
        assertEquals(live.points.map { it.distance }, batched.points.map { it.distance })
        assertEquals(450.0, batched.distance, 0.001)
        assertEquals(3.0, batched.speed!!, 0.01)
    }

    @Test
    fun `kilometres keep their own times within a batch`() {
        val track = Track().apply { add(run(1..700)) }
        val workout = Workout(Sport.RUN, 0, 700, 700, track.distance.toFloat(), 0f, 0f, track.points)
        assertEquals(2, workout.splits(Units.KILOMETRES).size)
        workout.splits(Units.KILOMETRES).forEach { assertEquals(333.0, it.toDouble(), 3.0) }
    }

    @Test
    fun `nothing is drawn across a pause`() {
        val track = Track()
        track.add(run(1..30))
        track.setPaused(true)
        assertTrue(track.add(run(31..60).filter { it is Reading.Pulse }).isEmpty())
        assertNull(track.speed)
        track.setPaused(false)
        assertTrue(track.add(run(61..70)).first().afterPause)
        assertEquals(1, track.points.count { it.afterPause })
    }

    @Test
    fun `a total without the steps still counts`() {
        val track = Track()
        for (second in 1..20) track.reached(second.toDouble(), second * 5.0)
        assertEquals(100.0, track.distance, 0.001)
        assertEquals(5.0, track.speed!!, 0.01)
        assertTrue(track.reached(21.0, 50.0).isEmpty())
    }

    @Test
    fun `the route starts where the warm-up found it`() {
        val track = Track().apply { startAt(5.0, 6.0, 7.0) }
        val first = track.add(listOf(Reading.Pulse(1.0, 90))).single()
        assertEquals(5.0, first.latitude!!, 0.0)
        assertEquals(7.0, first.altitude!!, 0.0)
        track.finish(2)
        assertEquals(2, track.points.last().time)
    }
}
