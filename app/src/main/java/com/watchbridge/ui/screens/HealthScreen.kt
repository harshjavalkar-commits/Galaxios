package com.watchbridge.ui.screens

import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.R
import com.watchbridge.health.ActivityGoals
import com.watchbridge.health.DailyActivity
import com.watchbridge.health.HealthGattServer
import com.watchbridge.health.HealthRecorder
import com.watchbridge.health.HealthStore
import com.watchbridge.health.HealthSummary
import com.watchbridge.phone.PhoneLink
import com.watchbridge.ui.components.ActivityRings
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.MetricCard
import com.watchbridge.ui.components.NavigationRow
import com.watchbridge.ui.components.Platter
import com.watchbridge.ui.components.RingValue
import com.watchbridge.ui.components.SwitchRow
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.theme.SystemColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private fun ago(seconds: Long): String = DateUtils.getRelativeTimeSpanString(
    seconds * 1000, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
).toString()

@Composable
fun HealthScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { HealthStore.get(context) }
    val revision by store.revision.collectAsState()
    val missed by PhoneLink.missed.collectAsState()
    val health by produceState(HealthSummary(), revision, missed) {
        value = withContext(Dispatchers.IO) { HealthSummary.read(context) }
    }
    val problem by HealthRecorder.problem.collectAsState()
    val units by PhoneLink.units.collectAsState()
    val goal by PhoneLink.stepGoal.collectAsState()
    val goals by PhoneLink.activityGoals.collectAsState()
    var enabled by remember { mutableStateOf(HealthRecorder.isEnabled(context)) }

    fun backgroundGranted() =
        HealthRecorder.BACKGROUND_PERMISSION?.let { HealthRecorder.isGranted(context, it) } ?: true
    var inBackground by remember { mutableStateOf(backgroundGranted()) }

    fun setRecording(on: Boolean) {
        HealthRecorder.setEnabled(context, on)
        enabled = on
        HealthGattServer.instance?.monitor?.refreshRecording()
        scope.launch { HealthRecorder.apply(context.applicationContext) }
    }

    val backgroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        inBackground = backgroundGranted()
        if (enabled) setRecording(true)
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.any { it }) {
            setRecording(true)
            // Android only lets an app ask for background access after the normal one
            if (!backgroundGranted()) backgroundLauncher.launch(HealthRecorder.BACKGROUND_PERMISSION!!)
        }
    }

    WatchList(if (enabled) null else "Health", SystemColors.Pink) {
        if (enabled) {
            item { Rings(health.activity, goals) }
            if (health.activity.move == null) item {
                Footnote("Move needs your height and weight: set Body Profile in the iPhone app.")
            }
            item {
                MetricCard(
                    "Steps", R.drawable.ic_steps, SystemColors.Pink, "%,d".format(health.steps), "of %,d".format(goal)
                )
            }
            item {
                MetricCard(
                    "Heart Rate", R.drawable.ic_health, SystemColors.Red, health.bpm?.toString() ?: "--", "BPM",
                    when {
                        health.bpm == null -> "Wear the watch to measure"
                        health.range != null -> "${ago(health.bpmAt)} · ${health.range!!.first}–${health.range!!.last} today"
                        else -> ago(health.bpmAt)
                    }
                )
            }
            item {
                MetricCard(
                    "Distance", R.drawable.ic_distance, SystemColors.Teal, units.distance(health.distanceM), units.code
                )
            }
            if (health.floors > 0) item {
                MetricCard("Floors", R.drawable.ic_hike, SystemColors.Green, health.floors.toString(), "climbed")
            }
        }
        item {
            SwitchRow("Record Health", enabled, "Steps, distance, heart rate and sleep") { on ->
                val missing = HealthRecorder.PERMISSIONS.filterNot { HealthRecorder.isGranted(context, it) }
                when {
                    !on -> setRecording(false)
                    missing.isNotEmpty() -> permissionLauncher.launch(missing.toTypedArray())
                    else -> setRecording(true)
                }
            }
        }
        if (enabled && !inBackground) item {
            NavigationRow(
                "Allow All the Time", R.drawable.ic_health, SystemColors.Blue, "For heart rate in the background"
            ) { backgroundLauncher.launch(HealthRecorder.BACKGROUND_PERMISSION!!) }
        }
        item {
            Footnote(
                problem ?: when {
                    !enabled -> "Stays on your watch until the Galaxios app on your iPhone collects it."
                    health.syncedAt == 0L -> "Not sent to an iPhone yet"
                    health.waiting > 0 -> "Last sent ${ago(health.syncedAt)}, ${health.waiting} waiting"
                    else -> "Up to date on your iPhone, ${ago(health.syncedAt)}"
                },
                if (problem != null) SystemColors.Orange else MaterialTheme.colors.onSurfaceVariant
            )
        }
    }
}

/** The three rings, and below them what each stands at, as in the Activity app. */
@Composable
private fun Rings(activity: DailyActivity, goals: ActivityGoals) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        ActivityRings(activity, goals, Modifier.padding(top = 2.dp, bottom = 10.dp).size(132.dp), 15.dp)
        Platter {
            Goal("Move", activity.move?.roundToInt()?.toString() ?: "--", goals.move, "KCAL", SystemColors.Pink)
            Goal("Exercise", activity.exercise.toString(), goals.exercise, "MIN", SystemColors.Exercise)
            Goal("Stand", activity.stand.toString(), goals.stand, "HR", SystemColors.Stand)
        }
    }
}

@Composable
private fun Goal(name: String, value: String, goal: Int, unit: String, color: Color) {
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(name, style = MaterialTheme.typography.caption1)
        RingValue(value, goal, unit, color, 21.sp)
    }
}
