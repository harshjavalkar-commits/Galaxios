package com.watchbridge.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.ui.components.Platter
import com.watchbridge.ui.theme.SystemColors
import com.watchbridge.workout.Sport
import com.watchbridge.workout.WorkoutPoint
import com.watchbridge.workout.formatPace
import kotlin.math.cos

private val RouteColor = Color(0xFFFF6B22)

/** The five training zones, from easy to all-out. */
val ZoneColors = listOf(
    SystemColors.Blue, SystemColors.Teal, SystemColors.Green, SystemColors.Orange, SystemColors.Red
)

fun zoneOf(heartRate: Int, max: Int): Int = when {
    heartRate < max * 0.6 -> 0
    heartRate < max * 0.7 -> 1
    heartRate < max * 0.8 -> 2
    heartRate < max * 0.9 -> 3
    else -> 4
}

/** The shape of the route, north up. */
@Composable
fun RouteView(points: List<WorkoutPoint>, modifier: Modifier, showPosition: Boolean = false) {
    val route = remember(points) { points.filter { it.latitude != null && it.longitude != null } }
    Canvas(modifier) {
        if (route.isEmpty()) return@Canvas
        val minLat = route.minOf { it.latitude!! }
        val maxLat = route.maxOf { it.latitude!! }
        val minLon = route.minOf { it.longitude!! }
        val maxLon = route.maxOf { it.longitude!! }
        // Degrees of longitude get narrower away from the equator
        val narrow = cos(Math.toRadians((minLat + maxLat) / 2))
        // At least about 100 m across, so the first steps don't fill the screen
        val degreesPerPixel = maxOf(
            (maxLat - minLat) / size.height, (maxLon - minLon) * narrow / size.width, 0.0009 / size.minDimension
        )
        fun place(point: WorkoutPoint) = Offset(
            (size.width / 2 + (point.longitude!! - (minLon + maxLon) / 2) * narrow / degreesPerPixel).toFloat(),
            (size.height / 2 - (point.latitude!! - (minLat + maxLat) / 2) / degreesPerPixel).toFloat()
        )
        val path = Path()
        route.forEachIndexed { index, point ->
            val at = place(point)
            if (index == 0 || point.afterPause) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
        }
        drawPath(path, RouteColor, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(SystemColors.Green, 5.dp.toPx(), place(route.first()))
        drawCircle(Color.White, 7.dp.toPx(), place(route.last()))
        drawCircle(if (showPosition) SystemColors.Blue else SystemColors.Red, 5.dp.toPx(), place(route.last()))
    }
}

@Composable
fun ChartCard(title: String, chart: @Composable (Modifier) -> Unit) {
    Platter {
        Text(title, style = MaterialTheme.typography.caption1, color = MaterialTheme.colors.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        chart(Modifier.fillMaxWidth().height(62.dp))
    }
}

/** Each stretch in the color of its training zone. */
@Composable
fun HeartRateChart(points: List<WorkoutPoint>, max: Int, modifier: Modifier) {
    val measured = remember(points) { points.filter { it.heartRate > 0 } }
    Canvas(modifier) {
        val low = measured.minOf { it.heartRate } - 5
        val high = measured.maxOf { it.heartRate } + 5
        val length = measured.last().time.coerceAtLeast(1)
        fun at(point: WorkoutPoint) = Offset(
            size.width * point.time / length, size.height * (high - point.heartRate) / (high - low)
        )
        measured.zipWithNext { a, b ->
            drawLine(ZoneColors[zoneOf(b.heartRate, max)], at(a), at(b), 2.5.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
fun ElevationChart(points: List<WorkoutPoint>, modifier: Modifier) {
    val measured = remember(points) { points.filter { it.altitude != null } }
    Canvas(modifier) {
        val low = measured.minOf { it.altitude!! }
        // A flat route should look flat
        val span = maxOf(measured.maxOf { it.altitude!! } - low, 20.0)
        val length = measured.last().time.coerceAtLeast(1)
        val path = Path().apply {
            moveTo(0f, size.height)
            measured.forEach {
                val height = 0.1 + (it.altitude!! - low) / span * 0.9
                lineTo(size.width * it.time / length, (size.height * (1 - height)).toFloat())
            }
            lineTo(size.width, size.height)
            close()
        }
        drawPath(path, SystemColors.Green.copy(alpha = 0.6f))
    }
}

@Composable
fun SplitsCard(splits: List<Int>, sport: Sport) {
    Platter {
        Text("Splits", style = MaterialTheme.typography.caption1, color = MaterialTheme.colors.onSurfaceVariant)
        val fastest = splits.min().coerceAtLeast(1)
        splits.take(50).forEachIndexed { index, seconds ->
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}", style = MaterialTheme.typography.caption2, modifier = Modifier.width(22.dp))
                Canvas(Modifier.weight(1f).height(14.dp)) {
                    // Faster splits get longer bars
                    drawRoundRect(
                        sport.color.copy(alpha = if (seconds <= fastest) 1f else 0.5f),
                        size = Size(size.width * fastest / seconds.coerceAtLeast(1), size.height),
                        cornerRadius = CornerRadius(4.dp.toPx())
                    )
                }
                Text(
                    if (sport.showsSpeed) "%.1f".format(3600.0 / seconds.coerceAtLeast(1))
                    else formatPace(seconds.toDouble()),
                    style = MaterialTheme.typography.caption2, textAlign = TextAlign.End,
                    modifier = Modifier.width(52.dp)
                )
            }
        }
    }
}
