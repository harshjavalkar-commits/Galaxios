package com.watchbridge.tile

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import com.watchbridge.R
import com.watchbridge.phone.Condition
import com.watchbridge.phone.PhoneLink
import com.watchbridge.ui.FindPhoneActivity
import com.watchbridge.ui.GlanceActivity
import com.watchbridge.ui.screens.dayAndTime

/** The weather and the next event from the iPhone, and a button to find it. */
class TodayTileService : GlanceTile() {
    companion object {
        private const val SKY = 0xFF2B6CB0.toInt()

        fun requestUpdate(context: Context) = updateTile<TodayTileService>(context)
    }

    override val icons = Condition.entries.map { it.icon } + R.drawable.ic_find
    override val freshFor = 15 * 60_000L

    override fun content(device: DeviceParameters, tapped: String): LayoutElement {
        val now = System.currentTimeMillis() / 1000
        val width = device.screenWidthDp * 0.82f
        val weather = PhoneLink.weather.value?.takeUnless { it.isOld(now) }
        val weatherCard = if (weather == null) {
            card(
                column(text("Weather", 15f, bold = true), text("Turn on in the iPhone app", 12f), start = true),
                glance(false), width, SKY
            )
        } else {
            val (temperature, condition) = weather.now(now)
            card(
                row(
                    icon(condition.icon, 26f, null), space(6f), text("$temperature°", 28f, bold = true), space(8f),
                    column(
                        text(weather.place, 13f, bold = true), text("H:${weather.high}° L:${weather.low}°", 11f),
                        start = true
                    )
                ),
                glance(false), width, SKY
            )
        }
        val agenda = PhoneLink.agenda.value
        val next = agenda?.next(now)
        val (title, detail) = when {
            next != null -> next.title to dayAndTime(this, next)
            agenda != null -> "No Upcoming Events" to "Enjoy your day"
            else -> "Calendar" to "Turn on in the iPhone app"
        }
        return column(
            weatherCard,
            space(5f),
            card(
                column(
                    text(title, 15f, bold = true), text(detail, 13f, if (next != null) RED else GRAY), start = true
                ),
                glance(true), width
            ),
            space(5f),
            circle(
                icon(R.drawable.ic_find, 22f, GREEN), 40f, dark(GREEN), open(FindPhoneActivity::class.java), "Find iPhone"
            )
        )
    }

    private fun glance(calendar: Boolean) = open(
        GlanceActivity::class.java, if (calendar) "calendar" else "weather",
        GlanceActivity.EXTRA_CALENDAR to ActionBuilders.booleanExtra(calendar)
    )
}
