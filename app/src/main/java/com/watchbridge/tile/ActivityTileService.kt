package com.watchbridge.tile

import android.content.Context
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import com.watchbridge.MainActivity
import com.watchbridge.R
import com.watchbridge.health.HealthRecorder
import com.watchbridge.health.HealthSummary
import com.watchbridge.phone.PhoneLink
import com.watchbridge.ui.WorkoutActivity
import kotlin.math.roundToInt

/** Today's three rings, and a way into a workout. */
class ActivityTileService : GlanceTile() {
    companion object {
        fun requestUpdate(context: Context) = updateTile<ActivityTileService>(context)
    }

    override val icons = listOf(R.drawable.ic_steps, R.drawable.ic_run)
    override val freshFor = 10 * 60_000L

    override fun content(device: DeviceParameters, tapped: String): LayoutElement {
        val app = open(MainActivity::class.java)
        if (!HealthRecorder.isEnabled(this)) return ring(
            0f, PINK,
            column(
                icon(R.drawable.ic_steps, 26f, PINK), space(4f), text("Activity", 19f, bold = true),
                text("Turn on Record Health in Galaxios", 13f, GRAY, lines = 2)
            ), app
        )
        val activity = HealthSummary.read(this).activity
        val goals = PhoneLink.activityGoals.value
        return rings(
            listOf(
                (activity.move ?: 0.0).toFloat() / goals.move to PINK,
                activity.exercise.toFloat() / goals.exercise to EXERCISE,
                activity.stand.toFloat() / goals.stand to STAND
            ),
            column(
                text("${activity.move?.roundToInt() ?: "--"}/${goals.move}", 19f, PINK, bold = true),
                text("${activity.exercise}/${goals.exercise}", 19f, EXERCISE, bold = true),
                text("${activity.stand}/${goals.stand}", 19f, STAND, bold = true),
                space(5f),
                circle(
                    icon(R.drawable.ic_run, 18f, GREEN), 34f, dark(GREEN), open(WorkoutActivity::class.java), "Workout"
                )
            ), app
        )
    }
}
