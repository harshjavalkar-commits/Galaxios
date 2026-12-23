package com.watchbridge.tile

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import com.watchbridge.timer.RestTimer
import com.watchbridge.ui.RestTimerActivity

/**
 * Rest timer tile: one swipe from the watch face to the preset durations, so starting a
 * rest between sets never takes more than two taps. While a timer runs, the tile shows
 * roughly how much is left (tiles don't tick; the countdown lives in the app) and taps
 * open the full timer.
 */
class RestTimerTileService : GlanceTile() {
    companion object {
        fun requestUpdate(context: Context) = updateTile<RestTimerTileService>(context)
    }

    override val icons = emptyList<Int>()

    // Now and then, so a finished timer's "running" face doesn't linger
    override val freshFor = 30_000L

    override fun content(device: DeviceParameters, tapped: String): LayoutElement {
        if (RestTimer.isRunning(this)) {
            val left = RestTimer.remainingMs(this)
            val total = RestTimer.lastDurationSeconds(this) * 1000f
            return ring(
                left / total, ORANGE,
                column(text("~" + time(((left + 999) / 1000).toInt()), 38f, bold = true), text("Tap to open", 13f, GRAY)),
                timer(0)
            )
        }
        val size = device.screenWidthDp * 0.31f
        fun preset(seconds: Int) = circle(
            text(time(seconds), 21f, ORANGE, bold = true), size, dark(ORANGE), timer(seconds), "${time(seconds)} rest"
        )
        val (first, second) = RestTimer.PRESETS_S.chunked(2)
        return column(
            text("Rest Timer", 14f, ORANGE, bold = true), space(5f),
            row(preset(first[0]), space(8f), preset(first[1])), space(6f),
            row(preset(second[0]), space(8f), preset(second[1]))
        )
    }

    private fun time(seconds: Int) = "%d:%02d".format(seconds / 60, seconds % 60)

    /** Opens the timer; more than 0 [seconds] starts it on the way in. */
    private fun timer(seconds: Int) = open(
        RestTimerActivity::class.java, if (seconds > 0) "start_$seconds" else "open",
        if (seconds > 0) RestTimerActivity.EXTRA_DURATION_S to ActionBuilders.intExtra(seconds) else null
    )
}
