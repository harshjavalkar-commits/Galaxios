package com.watchbridge.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import com.watchbridge.health.ActivityGoals
import com.watchbridge.health.DailyActivity
import com.watchbridge.ui.theme.SystemColors

/** Move, Exercise and Stand around each other. Past its goal a ring goes on over its own start. */
@Composable
fun ActivityRings(activity: DailyActivity, goals: ActivityGoals, modifier: Modifier, width: Dp) {
    val rings = listOf(
        (activity.move ?: 0.0).toFloat() / goals.move to SystemColors.Pink,
        activity.exercise.toFloat() / goals.exercise to SystemColors.Exercise,
        activity.stand.toFloat() / goals.stand to SystemColors.Stand
    ).mapIndexed { index, (progress, color) ->
        val shown by animateFloatAsState(progress.coerceIn(0f, 10f), tween(800), label = "ring $index")
        shown to color
    }
    Canvas(modifier) {
        val line = width.toPx()
        val stroke = Stroke(line, cap = StrokeCap.Round)
        rings.forEachIndexed { index, (progress, color) ->
            val inset = line / 2 + index * line * 1.12f
            val area = Size(size.width - 2 * inset, size.height - 2 * inset)
            drawArc(color.copy(alpha = 0.22f), 0f, 360f, false, Offset(inset, inset), area, style = stroke)
            if (progress > 0f) drawArc(
                color, -90f, 360f * progress.coerceAtMost(1f), false, Offset(inset, inset), area, style = stroke
            )
            // The end, with its shadow on what it has passed
            if (progress > 1f) rotate(360f * (progress % 1f)) {
                val end = Offset(center.x, inset)
                drawCircle(
                    Brush.radialGradient(
                        0.55f to Color.Black.copy(alpha = 0.55f), 1f to Color.Transparent,
                        center = end + Offset(line * 0.18f, 0f), radius = line * 0.7f
                    ), line * 0.5f, end + Offset(line * 0.18f, 0f)
                )
                drawCircle(color, line / 2, end)
            }
        }
    }
}
