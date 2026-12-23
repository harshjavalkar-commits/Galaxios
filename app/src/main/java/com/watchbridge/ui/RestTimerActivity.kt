package com.watchbridge.ui

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.R
import com.watchbridge.timer.RestTimer
import com.watchbridge.ui.components.CapsuleButton
import com.watchbridge.ui.components.CircleButton
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.components.WatchScreen
import com.watchbridge.ui.components.pressable
import com.watchbridge.ui.theme.NumberStyle
import com.watchbridge.ui.theme.SystemColors
import com.watchbridge.ui.theme.WatchBridgeTheme
import kotlinx.coroutines.delay

/**
 * The "Rest Timer" launcher icon: a standalone between-sets timer. Preset durations,
 * a countdown ring, and a buzz that cuts through a workout when the rest is over
 * (the buzz itself comes from the alarm, so it fires even with this screen gone).
 */
class RestTimerActivity : ComponentActivity() {

    companion object {
        /** Start a timer of this many seconds immediately (used by the tile's presets). */
        const val EXTRA_DURATION_S = "duration_s"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val requested = intent.getIntExtra(EXTRA_DURATION_S, 0)
        if (requested > 0) RestTimer.start(this, requested)

        setContent {
            WatchBridgeTheme {
                RestTimerScreen(
                    onKeepScreenOn = { on ->
                        if (on) {
                            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        } else {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun RestTimerScreen(onKeepScreenOn: (Boolean) -> Unit) {
    val context = LocalContext.current

    var running by remember { mutableStateOf(RestTimer.isRunning(context)) }
    var remainingMs by remember { mutableLongStateOf(RestTimer.remainingMs(context)) }
    var totalMs by remember { mutableLongStateOf(remainingMs) }

    // Tick while running; the screen staying on is what makes the countdown glanceable
    LaunchedEffect(running) {
        onKeepScreenOn(running)
        while (running) {
            remainingMs = RestTimer.remainingMs(context)
            if (remainingMs <= 0) running = false
            delay(100)
        }
    }

    if (running) {
        WatchScreen {
            Countdown(
                remainingMs, totalMs,
                onMore = {
                    RestTimer.extend(context, 15)
                    totalMs += 15_000
                    remainingMs = RestTimer.remainingMs(context)
                },
                onCancel = {
                    RestTimer.cancel(context)
                    running = false
                }
            )
        }
        return
    }
    val start = { seconds: Int ->
        RestTimer.start(context, seconds)
        totalMs = seconds * 1000L
        remainingMs = totalMs
        running = true
    }
    val last = remember { RestTimer.lastDurationSeconds(context) }
    WatchList("Rest Timer", SystemColors.Orange) {
        // Round choices, two by two, as in the Timers app
        items(RestTimer.PRESETS_S.chunked(2)) { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { seconds -> Preset(formatTime(seconds * 1000L)) { start(seconds) } }
            }
        }
        if (last !in RestTimer.PRESETS_S) item {
            CapsuleButton("Repeat ${formatTime(last * 1000L)}", SystemColors.Orange) { start(last) }
        }
    }
}

@Composable
private fun Preset(time: String, onClick: () -> Unit) {
    Box(
        Modifier.size(72.dp).pressable(onClick = onClick)
            .background(SystemColors.Orange.copy(alpha = 0.28f), CircleShape),
        contentAlignment = Alignment.Center
    ) { Text(time, style = NumberStyle.copy(fontSize = 22.sp), color = SystemColors.Orange) }
}

@Composable
private fun Countdown(remainingMs: Long, totalMs: Long, onMore: () -> Unit, onCancel: () -> Unit) {
    // Follows the clock exactly, so it isn't animated on top of that
    Canvas(Modifier.fillMaxSize().padding(5.dp)) {
        val stroke = Stroke(7.dp.toPx(), cap = StrokeCap.Round)
        val inset = stroke.width / 2
        val area = Size(size.width - stroke.width, size.height - stroke.width)
        drawArc(SystemColors.Orange.copy(alpha = 0.25f), 0f, 360f, false, Offset(inset, inset), area, style = stroke)
        val left = if (totalMs > 0) remainingMs.toFloat() / totalMs else 0f
        drawArc(SystemColors.Orange, -90f, -360f * left, false, Offset(inset, inset), area, style = stroke)
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(formatTime(remainingMs), style = NumberStyle.copy(fontSize = 46.sp))
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            CircleButton(R.drawable.ic_close, "Cancel", size = 46.dp, onClick = onCancel)
            Box(
                Modifier.size(46.dp).pressable(label = "15 seconds more", onClick = onMore)
                    .background(SystemColors.Orange.copy(alpha = 0.28f), CircleShape),
                contentAlignment = Alignment.Center
            ) { Text("+15", style = MaterialTheme.typography.button, color = SystemColors.Orange) }
        }
    }
}

/** 90500ms → "1:31" (rounded up, so the buzz lands at "0:00", not after a second of it). */
private fun formatTime(ms: Long): String {
    val totalSeconds = (ms + 999) / 1000
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}
