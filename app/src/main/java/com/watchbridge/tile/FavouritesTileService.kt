package com.watchbridge.tile

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import com.watchbridge.MainActivity
import com.watchbridge.classic.Phonebook
import com.watchbridge.ui.CallActivity

/**
 * The people called most, one tap from the watch face. Worked out from the iPhone's recent
 * calls, which the Phone screen brings over: nothing is fetched for the tile itself.
 */
class FavouritesTileService : GlanceTile() {
    companion object {
        fun requestUpdate(context: Context) = updateTile<FavouritesTileService>(context)

        /** Up to [count] people, most calls first, missed calls not counted. */
        fun favourites(calls: List<Phonebook.Call>, count: Int = 4): List<Phonebook.Call> = calls
            .filter { it.type != Phonebook.CallType.MISSED }
            .groupBy { Phonebook.numberKey(it.number) ?: it.number }
            .filterKeys { it.isNotBlank() }
            .values.sortedWith(compareByDescending<List<Phonebook.Call>> { it.size }.thenByDescending { it.maxOf { call -> call.at } })
            .take(count)
            .map { group -> group.firstOrNull { it.name.isNotBlank() } ?: group.first() }

        fun initials(name: String): String {
            val words = name.split(' ').filter { word -> word.firstOrNull()?.isLetter() == true }
            return when {
                words.isEmpty() -> "#"
                words.size == 1 -> words[0].take(2)
                else -> "${words.first().first()}${words.last().first()}"
            }.uppercase()
        }
    }

    override val icons = emptyList<Int>()

    override fun content(device: DeviceParameters, tapped: String): LayoutElement {
        val people = favourites(Phonebook.get(this).calls.value)
        val title = text("Favourites", 14f, GREEN, bold = true)
        if (people.isEmpty()) return column(
            title, space(6f),
            text("Open Phone in Galaxios once to see the people you call most.", 13f, GRAY, lines = 3),
            space(8f), capsule("Open Galaxios", dark(GREEN), open(MainActivity::class.java))
        )
        val size = device.screenWidthDp * 0.27f
        fun person(call: Phonebook.Call): LayoutElement {
            val name = call.name.ifBlank { call.number }
            return column(
                circle(
                    text(initials(name), 20f, GREEN, bold = true), size, dark(GREEN),
                    open(CallActivity::class.java, "call_${call.number}", CallActivity.EXTRA_NUMBER to ActionBuilders.stringExtra(call.number)),
                    "Call $name"
                ),
                space(2f), text(name.substringBefore(' '), 11f, GRAY)
            )
        }
        val rows = people.chunked(2).map { pair ->
            if (pair.size == 2) row(person(pair[0]), space(10f), person(pair[1])) else row(person(pair[0]))
        }
        return column(title, space(4f), *rows.flatMap { listOf(it, space(4f)) }.dropLast(1).toTypedArray())
    }
}
