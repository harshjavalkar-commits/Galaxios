package com.watchbridge.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The hex string is shared with WorkoutTests (Swift): change it on both sides only. */
class WorkoutFormatTest {
    private val workout = Workout(
        Sport.RUN, 1_765_324_800, 1_765_325_400, 590, 2000f, 150.5f, 12f,
        listOf(
            WorkoutPoint(0, 25.1972, 55.2744, 10.5, 90, 0f),
            WorkoutPoint(300, null, null, null, 0, 1000f, afterPause = true)
        )
    )

    @Test
    fun format() {
        val bytes = WorkoutFormat.encode(workout)
        assertEquals(
            "570101" + "00b83869" + "58ba3869" + "4e020000" + "0000fa44" + "00801643" + "00004041" +
                "00000000" + "0200" +
                "0000" + "a0c9040f" + "4034f220" + "1500" + "5a" + "00000000" + "00" +
                "2c01" + "ffffff7f" + "ffffff7f" + "ff7f" + "00" + "00007a44" + "01",
            bytes.joinToString("") { "%02x".format(it) }
        )
        assertEquals(workout, WorkoutFormat.decode(bytes))
        assertNull(WorkoutFormat.decode(bytes.copyOf(bytes.size - 1)))
    }

    @Test
    fun splitsLeaveOutPauses() {
        val points = listOf(
            WorkoutPoint(0), WorkoutPoint(240, distance = 800f), WorkoutPoint(300, distance = 1000f),
            WorkoutPoint(900, distance = 1000f, afterPause = true),
            WorkoutPoint(1500, distance = 3000f), WorkoutPoint(1600, distance = 3400f)
        )
        assertEquals(listOf(300, 300, 300), workout.copy(points = points).splits(Units.KILOMETRES))
        assertEquals("5'32\"", formatPace(332.0))
        assertEquals("1:02:05", formatDuration(3725))
    }
}
