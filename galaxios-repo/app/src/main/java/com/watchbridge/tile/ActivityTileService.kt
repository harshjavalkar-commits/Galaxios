package com.watchbridge.tile

import android.content.Context
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import com.watchbridge.MainActivity
import com.watchbridge.R
import com.watchbridge.health.HealthRecorder
import com.watchbridge.health.HealthStore
import com.watchbridge.health.HealthSummary
import com.watchbridge.phone.PhoneLink
import com.watchbridge.ui.WorkoutActivity

/** Today's steps as a ring, the heart rate, and a way into a workout. */
class ActivityTileService : GlanceTile() {
    companion object {
        fun requestUpdate(context: Context) = updateTile<ActivityTileService>(context)
    }

    override val icons = listOf(R.drawable.ic_steps, R.drawable.ic_health, R.drawable.ic_run)
    override val freshFor = 10 * 60_000L

    override fun content(device: DeviceParameters, tapped: String): LayoutElement {
        val goal = PhoneLink.stepGoal.value
        val app = open(MainActivity::class.java)
        if (!HealthRecorder.isEnabled(this)) return ring(
            0f, PINK,
            column(
                icon(R.drawable.ic_steps, 26f, PINK), space(4f), text("Activity", 19f, bold = true),
                text("Turn on Record Health in Galaxios", 13f, GRAY, lines = 2)
            ), app
        )
        val health = HealthSummary.read(HealthStore.get(this))
        val distance = PhoneLink.units.value.let { "${it.distance(health.distanceM)} ${it.code}" }
        return ring(
            health.steps.toFloat() / goal, PINK,
            column(
                icon(R.drawable.ic_steps, 20f, PINK),
                text("%,d".format(health.steps), 34f, bold = true),
                text("of %,d steps".format(goal), 13f, GRAY),
                space(4f),
                row(
                    icon(R.drawable.ic_health, 13f, RED), space(4f), text(health.bpm?.toString() ?: "--", 14f, bold = true),
                    space(10f), text(distance, 14f, bold = true)
                ),
                space(8f),
                circle(
                    icon(R.drawable.ic_run, 20f, GREEN), 38f, dark(GREEN), open(WorkoutActivity::class.java), "Workout"
                )
            ), app
        )
    }
}
