package com.watchbridge.phone

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The JSON is what MessagesTests (Swift) checks that the iPhone app sends: change both. */
class PhoneDataTest {
    @Test
    fun weather() {
        val weather = Weather.parse(
            JSONObject(
                """{"t":"weather","at":1000,"place":"London","temp":24,"feels":26,"code":2,"day":true,
                "hi":28,"lo":19,"hours":[[3600,25,0,1],[7200,22,61,0]],"days":[[0,95,28,19]]}"""
            )
        )
        assertEquals("London", weather.place)
        assertEquals(24 to Condition.PARTLY_CLOUDY, weather.now(1500))
        // Nothing newer for hours: the forecast says more than the old measurement
        assertEquals(22 to Condition.RAIN, weather.now(8000))
        assertEquals(Weather.Day(0, Condition.STORM, 28, 19), weather.days.single())
    }

    @Test
    fun agenda() {
        val agenda = Agenda.parse(
            JSONObject(
                """{"t":"agenda","events":[["Holiday","",0,90000,1,255],["Gym","Soho",4000,7600,0,16711680]],
                "todos":[["a1","Buy milk",0,255],["b2","Call home",5000,255]]}"""
            )
        )
        assertEquals("Gym", agenda.next(4100)?.title)
        assertNull(agenda.next(5000))
        assertEquals(0xFFFF0000.toInt(), agenda.events[1].color)
        assertEquals(listOf(null, 5000L), agenda.reminders.map { it.due })
        assertEquals(listOf("Holiday"), agenda.upcoming(8000).map { it.title })
    }
}
