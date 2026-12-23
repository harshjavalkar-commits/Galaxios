package com.watchbridge.tile

import com.watchbridge.classic.Phonebook.Call
import com.watchbridge.classic.Phonebook.CallType
import org.junit.Assert.assertEquals
import org.junit.Test

class FavouritesTest {
    @Test
    fun mostCalledFirstWithoutMissedCalls() {
        val calls = listOf(
            Call("Omar", "+971501234567", CallType.DIALED, 5),
            Call("", "0501234567", CallType.RECEIVED, 4),
            Call("Sara", "+971509999999", CallType.DIALED, 3),
            Call("Spam", "+971500000000", CallType.MISSED, 2),
            Call("Spam", "+971500000000", CallType.MISSED, 1)
        )
        assertEquals(listOf("Omar", "Sara"), FavouritesTileService.favourites(calls).map { it.name })
    }

    @Test
    fun initials() {
        assertEquals("OH", FavouritesTileService.initials("Omar Hashimi"))
        assertEquals("SA", FavouritesTileService.initials("Sara"))
        assertEquals("#", FavouritesTileService.initials("+971 50"))
    }
}
