package com.watchbridge.ui.screens

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.phone.Agenda
import com.watchbridge.phone.Condition
import com.watchbridge.phone.PhoneLink
import com.watchbridge.phone.Weather
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.Platter
import com.watchbridge.ui.components.SectionHeader
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.components.pressable
import com.watchbridge.ui.theme.NumberStyle
import com.watchbridge.ui.theme.SystemColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

private fun seconds() = System.currentTimeMillis() / 1000

fun timeOfDay(context: Context, seconds: Long): String =
    DateFormat.getTimeFormat(context).format(java.util.Date(seconds * 1000))

private fun dayName(seconds: Long): String = if (DateUtils.isToday(seconds * 1000)) "Today" else
    Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).dayOfWeek
        .getDisplayName(TextStyle.SHORT, Locale.getDefault())

fun dayAndTime(context: Context, event: Agenda.Event): String =
    dayName(event.start) + if (event.allDay) "" else " " + timeOfDay(context, event.start)

/** The sky as it looks now, from top to bottom. */
private fun skyColors(condition: Condition?): List<Color> = when (condition) {
    Condition.SUNNY -> listOf(Color(0xFF2F7FD6), Color(0xFF5FA8E8))
    Condition.CLEAR, null -> listOf(Color(0xFF0B1A3E), Color(0xFF2A3C70))
    Condition.PARTLY_CLOUDY -> listOf(Color(0xFF33699F), Color(0xFF6E97BD))
    Condition.CLOUDY, Condition.FOG -> listOf(Color(0xFF46566A), Color(0xFF6B7B8E))
    Condition.RAIN -> listOf(Color(0xFF2C3E55), Color(0xFF4A617A))
    Condition.SNOW -> listOf(Color(0xFF5B7490), Color(0xFF8CA3BA))
    Condition.STORM -> listOf(Color(0xFF23243A), Color(0xFF464869))
}

fun skyOf(condition: Condition?): Brush = Brush.verticalGradient(skyColors(condition))

@Composable
fun WeatherScreen() {
    val weather by PhoneLink.weather.collectAsState()
    val connected by PhoneLink.connected.collectAsState()
    val time = seconds()
    // The iPhone app answers with a fresh forecast, if it can
    LaunchedEffect(connected) {
        if (connected && weather?.let { time - it.at > 1800 } != false) PhoneLink.refreshWeather()
    }
    val now = weather
    WatchList(if (now == null) "Weather" else null, skyColors(now?.now(time)?.second).last()) {
        if (now == null) {
            item { Footnote("Turn on Weather in the Galaxios app on your iPhone, under Watch.") }
        } else {
            item { CurrentWeather(now, time) }
            val hours = now.hours.filter { it.time > time }.take(8)
            if (hours.isNotEmpty()) item {
                Platter {
                    hours.chunked(4).forEachIndexed { index, row ->
                        Row(
                            Modifier.fillMaxWidth().padding(top = if (index > 0) 8.dp else 0.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) { row.forEach { HourColumn(it) } }
                    }
                }
            }
            item {
                Platter {
                    val lowest = now.days.minOf { it.low }
                    val highest = now.days.maxOf { it.high }
                    now.days.forEach { DayRow(it, lowest, highest) }
                }
            }
            item {
                Footnote(
                    "Updated " + DateUtils.getRelativeTimeSpanString(
                        now.at * 1000, time * 1000, DateUtils.MINUTE_IN_MILLIS
                    ) + "\nWeather data by Open-Meteo.com"
                )
            }
        }
    }
}

@Composable
private fun CurrentWeather(weather: Weather, time: Long) {
    val (temperature, condition) = weather.now(time)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            weather.place, style = MaterialTheme.typography.title3, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 24.dp)
        )
        Text("$temperature°", style = NumberStyle.copy(fontSize = 54.sp), modifier = Modifier.padding(start = 12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(condition.icon), null, Modifier.size(20.dp))
            Text(condition.title, style = MaterialTheme.typography.body2, modifier = Modifier.padding(start = 5.dp))
        }
        Text(
            "H:${weather.high}°  L:${weather.low}°  Feels ${weather.feelsLike}°",
            style = MaterialTheme.typography.caption1, modifier = Modifier.padding(bottom = 4.dp)
        )
    }
}

@Composable
private fun HourColumn(hour: Weather.Hour) {
    val context = LocalContext.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            DateFormat.format(if (DateFormat.is24HourFormat(context)) "HH" else "ha", hour.time * 1000).toString(),
            style = MaterialTheme.typography.caption3, color = MaterialTheme.colors.onSurfaceVariant
        )
        Image(painterResource(hour.condition.icon), hour.condition.title, Modifier.padding(vertical = 2.dp).size(20.dp))
        Text("${hour.temperature}°", style = MaterialTheme.typography.title3)
    }
}

/** The day's range, as a bar within that of the whole week. */
@Composable
private fun DayRow(day: Weather.Day, lowest: Int, highest: Int) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        val name = MaterialTheme.typography.caption1.copy(fontWeight = FontWeight.SemiBold)
        Text(dayName(day.time), style = name, maxLines = 1, modifier = Modifier.width(44.dp))
        Image(painterResource(day.condition.icon), day.condition.title, Modifier.size(18.dp))
        Text(
            "${day.low}°", style = name, textAlign = TextAlign.End, maxLines = 1,
            color = MaterialTheme.colors.onSurfaceVariant, modifier = Modifier.width(32.dp)
        )
        Canvas(Modifier.weight(1f).height(5.dp).padding(horizontal = 5.dp)) {
            val span = (highest - lowest).coerceAtLeast(1).toFloat()
            fun x(temperature: Int) = size.width * (temperature - lowest) / span
            val line = size.height
            drawLine(SystemColors.Platter, Offset(0f, line / 2), Offset(size.width, line / 2), line, StrokeCap.Round)
            drawLine(
                Brush.horizontalGradient(listOf(SystemColors.Teal, SystemColors.Yellow, SystemColors.Orange)),
                Offset(x(day.low), line / 2), Offset(x(day.high), line / 2), line, StrokeCap.Round
            )
        }
        Text("${day.high}°", style = name, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(30.dp))
    }
}

@Composable
fun CalendarScreen() {
    val agenda by PhoneLink.agenda.collectAsState()
    val context = LocalContext.current
    val time = seconds()
    WatchList("Up Next", SystemColors.Red) {
        val shown = agenda
        if (shown == null) {
            item { Footnote("Turn on Calendar and Reminders in the Galaxios app on your iPhone, under Watch.") }
            return@WatchList
        }
        val events = shown.upcoming(time)
        if (events.isEmpty() && shown.reminders.isEmpty()) item { Footnote("Nothing coming up") }
        items(events) { EventRow(it, context) }
        if (shown.reminders.isNotEmpty()) {
            item { SectionHeader("Reminders") }
            items(shown.reminders, key = { it.id }) { ReminderRow(it, context) }
        }
    }
}

@Composable
private fun EventRow(event: Agenda.Event, context: Context) = Platter {
    Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(Color(event.color), CircleShape))
        Column(Modifier.padding(start = 9.dp)) {
            Text(event.title, style = MaterialTheme.typography.title3, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                dayAndTime(context, event), style = MaterialTheme.typography.caption1,
                color = MaterialTheme.colors.onSurfaceVariant, maxLines = 1
            )
            if (event.place.isNotEmpty()) Text(
                event.place, style = MaterialTheme.typography.caption1,
                color = MaterialTheme.colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** A ring to tap when it's done, as in Reminders. */
@Composable
private fun ReminderRow(reminder: Agenda.Reminder, context: Context) {
    val connected by PhoneLink.connected.collectAsState()
    Platter(padding = PaddingValues(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).pressable(connected, "Complete") { PhoneLink.completeReminder(reminder.id) },
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(22.dp).border(2.dp, Color(reminder.color), CircleShape))
            }
            Column(Modifier.padding(start = 4.dp)) {
                Text(reminder.title, style = MaterialTheme.typography.body2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                reminder.due?.let { due ->
                    Text(
                        dayName(due) + " " + timeOfDay(context, due), style = MaterialTheme.typography.caption2,
                        color = if (due < seconds()) SystemColors.Red else MaterialTheme.colors.onSurfaceVariant
                    )
                }
            }
        }
    }
}
