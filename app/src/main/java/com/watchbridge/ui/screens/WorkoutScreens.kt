package com.watchbridge.ui.screens

import android.graphics.BitmapFactory
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.R
import com.watchbridge.phone.PhoneLink
import com.watchbridge.ui.components.CapsuleButton
import com.watchbridge.ui.components.CircleButton
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.NavigationRow
import com.watchbridge.ui.components.Platter
import com.watchbridge.ui.components.PlatterShape
import com.watchbridge.ui.components.SectionHeader
import com.watchbridge.ui.components.Spinner
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.components.WatchScreen
import com.watchbridge.ui.components.pressable
import com.watchbridge.ui.theme.NumberStyle
import com.watchbridge.ui.theme.SystemColors
import com.watchbridge.ui.theme.isSmallWatch
import com.watchbridge.workout.Sport
import com.watchbridge.workout.Units
import com.watchbridge.workout.Workout
import com.watchbridge.workout.WorkoutRecorder
import com.watchbridge.workout.WorkoutRecorder.Gps
import com.watchbridge.workout.WorkoutStore
import com.watchbridge.workout.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val Sport.color: Color
    get() = when (this) {
        Sport.RUN, Sport.TREADMILL -> SystemColors.Orange
        Sport.WALK, Sport.HIKE -> SystemColors.Green
        Sport.RIDE, Sport.SPIN -> SystemColors.Teal
        Sport.YOGA -> SystemColors.Indigo
        else -> SystemColors.Pink
    }

/** The tall green cards of the Workout app. */
@Composable
fun WorkoutListScreen(problem: String?, onStart: (Sport) -> Unit, onOpen: (Long) -> Unit) {
    val context = LocalContext.current
    val store = remember { WorkoutStore.get(context) }
    val revision by store.revision.collectAsState()
    val recent by produceState(emptyList<Workout>(), revision) {
        value = withContext(Dispatchers.IO) { store.ids().take(8).mapNotNull(store::load) }
    }
    val units by PhoneLink.units.collectAsState()
    WatchList("Workout") {
        if (problem != null) item { Footnote(problem, SystemColors.Orange) }
        items(Sport.entries) { sport -> SportCard(sport) { onStart(sport) } }
        if (recent.isNotEmpty()) {
            item { SectionHeader("Recent") }
            items(recent) { workout ->
                NavigationRow(
                    if (workout.distance > 100) "${units.distance(workout.distance.toDouble())} ${units.code}"
                    else formatDuration(workout.active),
                    workout.sport.icon, workout.sport.color,
                    DateUtils.formatDateTime(
                        context, workout.start * 1000,
                        DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL or DateUtils.FORMAT_SHOW_TIME
                    )
                ) { onOpen(workout.start) }
            }
        }
    }
}

@Composable
private fun SportCard(sport: Sport, onClick: () -> Unit) = Platter(
    brush = Brush.verticalGradient(listOf(sport.color.copy(alpha = 0.34f), sport.color.copy(alpha = 0.2f))),
    onClick = onClick
) {
    Icon(painterResource(sport.icon), null, Modifier.size(30.dp), tint = sport.color)
    Text(sport.title, style = MaterialTheme.typography.title3, modifier = Modifier.padding(top = 4.dp))
}

@Composable
fun ReadyScreen(
    live: WorkoutRecorder.Live, sport: Sport, needsPermission: Boolean, onStart: () -> Unit, onBack: () -> Unit
) = WatchScreen(sport.color) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Text(sport.title, style = MaterialTheme.typography.title2, modifier = Modifier.padding(top = 18.dp))
        Text(
            when {
                live.gps == Gps.SEARCHING -> "Finding GPS…"
                live.gps == Gps.READY -> "GPS ready"
                needsPermission -> "Location or sensors aren't allowed"
                live.heartRate > 0 -> "${live.heartRate} BPM"
                else -> "Ready when you are"
            },
            style = MaterialTheme.typography.caption1, textAlign = TextAlign.Center,
            color = if (live.gps == Gps.READY) SystemColors.Green else MaterialTheme.colors.onSurfaceVariant
        )
        Box(
            Modifier.padding(top = 8.dp).size(if (isSmallWatch) 66.dp else 78.dp).pressable(label = "Start", onClick = onStart)
                .background(SystemColors.Green, CircleShape),
            contentAlignment = Alignment.Center
        ) { Text("Start", style = MaterialTheme.typography.title2, color = Color.Black) }
        Box(Modifier.padding(top = 8.dp)) { CircleButton(R.drawable.ic_close, "Back", size = 34.dp, onClick = onBack) }
    }
}

@Composable
fun WorkoutSummaryScreen(id: Long, onDone: () -> Unit) {
    val context = LocalContext.current
    val store = remember { WorkoutStore.get(context) }
    val revision by store.revision.collectAsState()
    val max by PhoneLink.maxHeartRate.collectAsState()
    val units by PhoneLink.units.collectAsState()
    val workout by produceState<Workout?>(null, id) { value = withContext(Dispatchers.IO) { store.load(id) } }
    val map by produceState<ImageBitmap?>(null, id, revision) {
        value = withContext(Dispatchers.IO) {
            store.map(id)?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() }
        }
    }
    val done = workout ?: return WatchScreen { Spinner() }
    val splits = remember(done, units) { done.splits(units) }
    val hasRoute = remember(done) { done.points.count { it.latitude != null } > 1 }
    val hasClimbs = remember(done) { done.points.mapNotNull { it.altitude }.distinct().size > 5 }
    val synced = remember(revision) { store.isSynced(id) }
    WatchList(done.sport.title, done.sport.color) {
        if (hasRoute) item {
            val box = Modifier.fillMaxWidth().aspectRatio(1.3f).clip(PlatterShape).background(SystemColors.Platter)
            val image = map
            if (image != null) Image(image, "Map of the route", box, contentScale = ContentScale.Crop)
            else Box(box) { RouteView(done.points, Modifier.fillMaxSize().padding(18.dp)) }
        }
        item { Totals(done, units) }
        if (done.heartRates.size > 5) item {
            ChartCard("Heart Rate") { HeartRateChart(done.points, max, it) }
        }
        if (hasClimbs) item { ChartCard("Elevation") { ElevationChart(done.points, it) } }
        if (splits.isNotEmpty()) item { SplitsCard(splits, done.sport) }
        item { Footnote(if (synced) "Saved on your iPhone" else "Goes to your iPhone when it's near") }
        item { CapsuleButton("Done", null, onClick = onDone) }
    }
}

@Composable
private fun Totals(done: Workout, units: Units) = Platter {
    SummaryRow("Workout Time", formatDuration(done.active), WorkoutYellow)
    if (done.distance > 10) {
        SummaryRow("Distance", units.distance(done.distance.toDouble()), SystemColors.Teal, units.code)
        val speed = done.distance.toDouble() / done.active.coerceAtLeast(1)
        SummaryRow(
            if (done.sport.showsSpeed) "Avg. Speed" else "Avg. Pace",
            units.rate(speed, done.sport), SystemColors.Teal, units.rateUnit(done.sport)
        )
    }
    if (done.ascent >= 1) SummaryRow(
        "Elevation Gain", units.height(done.ascent.toDouble()).toString(), SystemColors.Green, units.heightUnit
    )
    done.averageHeartRate?.let { SummaryRow("Avg. Heart Rate", it.toString(), SystemColors.Red, "BPM") }
    if (done.calories >= 1) SummaryRow("Calories", done.calories.toInt().toString(), SystemColors.Pink, "kcal")
}

/** A name, and below it the number in its color with a smaller unit in capitals. */
@Composable
private fun SummaryRow(name: String, value: String, color: Color, unit: String = "") {
    Column(Modifier.padding(vertical = 3.dp)) {
        Text(name, style = MaterialTheme.typography.body2)
        Row {
            Text(value, style = NumberStyle.copy(fontSize = 25.sp), color = color, modifier = Modifier.alignByBaseline())
            if (unit.isNotEmpty()) Text(
                unit.uppercase(), style = NumberStyle.copy(fontSize = 15.sp), color = color,
                modifier = Modifier.padding(start = 2.dp).alignByBaseline()
            )
        }
    }
}
