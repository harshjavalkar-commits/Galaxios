package com.watchbridge.health

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalContext
import com.watchbridge.ui.components.SwitchRow
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.ui.components.CapsuleButton
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.Ring
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.components.WatchScreen
import com.watchbridge.ui.theme.SystemColors
import com.watchbridge.ui.theme.WatchBridgeTheme
import org.json.JSONObject

/**
 * Galaxios Health's one screen: the measurements, or one measurement when Galaxios opened it
 * for the iPhone. Readings go to Galaxios, which sends them on to the iPhone.
 */
class MeasureActivity : ComponentActivity() {
    private lateinit var sensors: Sensors
    private var kind by mutableStateOf<Kind?>(null)
    private var profile: Profile? = null
    /** For breathing, when the iPhone chose. */
    private var minutes = 0
    private val askSensors = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Opened from a notification while the screen was off
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        sensors = Sensors(this)
        read(intent)
        if (checkSelfPermission(Manifest.permission.BODY_SENSORS) != PackageManager.PERMISSION_GRANTED) {
            askSensors.launch(Manifest.permission.BODY_SENSORS)
        }
        setContent {
            WatchBridgeTheme {
                val current = kind
                val close = { if (intent.getStringExtra(EXTRA_KIND) != null) finish() else kind = null }
                when (current) {
                    null -> Menu(lastReadings(this)) { kind = it }
                    Kind.BREATHE -> Breathe(sensors, minutes, onReading = ::deliver, onClose = close)
                    else -> Measure(current, sensors, profile, onReading = ::deliver, onClose = close)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        read(intent)
    }

    override fun onDestroy() {
        sensors.close()
        super.onDestroy()
    }

    private fun read(intent: Intent) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (intent.hasExtra(EXTRA_HEIGHT)) prefs.edit()
            .putFloat(EXTRA_HEIGHT, intent.getFloatExtra(EXTRA_HEIGHT, 0f))
            .putFloat(EXTRA_WEIGHT, intent.getFloatExtra(EXTRA_WEIGHT, 0f))
            .putBoolean(EXTRA_MALE, intent.getBooleanExtra(EXTRA_MALE, true))
            .putInt(EXTRA_AGE, intent.getIntExtra(EXTRA_AGE, 30))
            .apply()
        profile = profile(this)
        minutes = intent.getIntExtra(EXTRA_MINUTES, 0)
        intent.getStringExtra(EXTRA_KIND)?.let { name -> Kind.entries.firstOrNull { it.name.equals(name, true) && it.onDemand } }
            ?.let { kind = it }
    }

    private fun deliver(reading: Reading) = Galaxios.deliver(this, reading)

    companion object {
        const val GALAXIOS = "com.watchbridge"
        const val ACTION_READING = "com.watchbridge.action.HEALTH_READING"
        const val PERMISSION_READINGS = "com.watchbridge.permission.HEALTH_READINGS"
        const val EXTRA_READING = "reading"
        const val EXTRA_KIND = "kind"
        const val EXTRA_HEIGHT = "height"
        const val EXTRA_WEIGHT = "weight"
        const val EXTRA_MALE = "male"
        const val EXTRA_AGE = "age"
        const val EXTRA_MINUTES = "minutes"
        private const val PREFS = "health"

        fun profile(context: Context): Profile? {
            val prefs = context.getSharedPreferences(PREFS, MODE_PRIVATE)
            return Profile(
                prefs.getFloat(EXTRA_HEIGHT, 0f), prefs.getFloat(EXTRA_WEIGHT, 0f),
                prefs.getBoolean(EXTRA_MALE, true), prefs.getInt(EXTRA_AGE, 30)
            ).takeIf { it.height > 50 && it.weight > 20 }
        }

        fun lastReadings(context: Context): Map<Kind, String> {
            val prefs = context.getSharedPreferences(PREFS, MODE_PRIVATE)
            return Kind.entries.mapNotNull { kind ->
                prefs.getString("last_${kind.name}", null)?.let { saved ->
                    runCatching {
                        val json = JSONObject(saved)
                        val values = json.keys().asSequence().filter { it !in setOf("id", "kind", "at") }
                            .associateWith { json.get(it) as Number }
                        kind to Reading(kind, json.getLong("at") * 1000, values).headline
                    }.getOrNull()
                }
            }.toMap()
        }
    }
}

private fun Kind.color(): Color = when (this) {
    Kind.HEART -> SystemColors.Red
    Kind.OXYGEN -> SystemColors.Teal
    Kind.SKIN -> SystemColors.Orange
    Kind.HRV -> SystemColors.Indigo
    Kind.BODY -> SystemColors.Green
    Kind.ECG -> SystemColors.Pink
    Kind.BREATHE -> SystemColors.Teal
    Kind.NIGHT -> SystemColors.Indigo
    Kind.SWEAT -> SystemColors.Orange
}

private fun Kind.how(): String = when (this) {
    Kind.HEART -> "Keep still until it finds your pulse, about 20 seconds."
    Kind.OXYGEN -> "Rest your arm on a table, with the watch snug above the wrist bone, and keep still for 30 seconds."
    Kind.SKIN -> "Wear the watch snugly for a few seconds."
    Kind.HRV -> "Sit still and breathe normally. It measures for a minute once it finds your pulse."
    Kind.BODY -> "Hold your arms away from your body, and touch the two keys with your middle and ring fingers until it's done."
    Kind.ECG -> "Rest your arm on a table and a fingertip of the other hand on the top key for 30 seconds."
    Kind.BREATHE -> "Breathe in as the circle grows, and out as it shrinks."
    Kind.NIGHT, Kind.SWEAT -> ""
}

@Composable
private fun Menu(last: Map<Kind, String>, onStart: (Kind) -> Unit) {
    val context = LocalContext.current
    var night by remember { mutableStateOf(Night.settings(context)) }
    WatchList("Health") {
        Kind.entries.filter { it.onDemand }.forEach { kind ->
            item { CapsuleButton(kind.title, kind.color()) { onStart(kind) } }
            last[kind]?.let { item { Footnote("Last: $it") } }
        }
        item {
            SwitchRow(
                "Overnight", night.on,
                "HRV and temperature, %d:%02d–%d:%02d".format(night.start / 60, night.start % 60, night.end / 60, night.end % 60)
            ) { on ->
                night = night.copy(on = on)
                Night.set(context, night)
            }
        }
        last[Kind.NIGHT]?.let { item { Footnote("Last night: $it") } }
        item {
            Footnote("Readings go to your iPhone's Health through Galaxios. Overnight tracking uses more battery; set its hours on the iPhone. Stress is Galaxios's own estimate from your heart rate variability. For fitness, not for medical use.")
        }
    }
}

/** Slow breathing, six breaths a minute: four seconds in, six out. */
@Composable
private fun Breathe(sensors: Sensors, preset: Int, onReading: (Reading) -> Unit, onClose: () -> Unit) {
    val color = Kind.BREATHE.color()
    var length by remember { mutableStateOf(preset.takeIf { it in 1..10 }) }
    var state by remember { mutableStateOf<Measuring?>(null) }
    val context = LocalContext.current

    val chosen = length
    if (chosen != null) LaunchedEffect(chosen) {
        sensors.measure(Kind.BREATHE, null, chosen * 60).collect {
            state = it
            if (it is Measuring.Done) onReading(it.reading)
        }
    }

    WatchScreen(color) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (val now = state) {
                is Measuring.Done -> {
                    Text("Well Done", style = MaterialTheme.typography.title3)
                    Text(now.reading.headline, style = MaterialTheme.typography.title2, color = color)
                    now.reading.values["rmssd"]?.let { Footnote("${Sensors.stress(it.toFloat())} stress afterwards") }
                    Footnote("Saved as Mindful Minutes")
                    CapsuleButton("Done", color, onClick = onClose)
                }
                is Measuring.Failed -> {
                    Text(now.message, style = MaterialTheme.typography.caption2, textAlign = TextAlign.Center)
                    CapsuleButton("Close", null, onClick = onClose)
                }
                else -> if (chosen == null) {
                    Text("Breathe", style = MaterialTheme.typography.title3)
                    listOf(1, 3, 5).forEach { minutes ->
                        CapsuleButton("$minutes min", if (minutes == 1) color else null) { length = minutes }
                    }
                } else {
                    val transition = rememberInfiniteTransition(label = "breath")
                    val size by transition.animateFloat(
                        0.45f, 1f,
                        infiniteRepeatable(
                            keyframes {
                                durationMillis = 10_000
                                0.45f at 0 using FastOutSlowInEasing
                                1f at 4_000 using FastOutSlowInEasing
                                0.45f at 10_000
                            }
                        ),
                        label = "size"
                    )
                    var phase by remember { mutableStateOf(true) }
                    LaunchedEffect(Unit) {
                        while (true) {
                            phase = true
                            tick(context)
                            delay(4_000)
                            phase = false
                            tick(context)
                            delay(6_000)
                        }
                    }
                    Box(Modifier.size(110.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(110.dp * size).background(color.copy(alpha = 0.55f), CircleShape))
                    }
                    Text(if (phase) "Breathe in" else "Breathe out", style = MaterialTheme.typography.caption1)
                    CapsuleButton("End", null, onClick = onClose)
                }
            }
        }
    }
}

private fun tick(context: Context) {
    runCatching {
        context.getSystemService(Vibrator::class.java)
            ?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
    }
}

@Composable
private fun Measure(
    kind: Kind, sensors: Sensors, profile: Profile?, onReading: (Reading) -> Unit, onClose: () -> Unit
) {
    var state by remember(kind) { mutableStateOf<Measuring?>(null) }
    var started by remember(kind) { mutableStateOf(kind == Kind.SKIN || kind == Kind.HEART) }

    if (started) LaunchedEffect(kind) {
        sensors.measure(kind, profile).collect {
            state = it
            if (it is Measuring.Done) onReading(it.reading)
        }
    }

    WatchScreen(kind.color()) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(kind.title, style = MaterialTheme.typography.title3, textAlign = TextAlign.Center)
            when (val now = state) {
                null -> {
                    Text(kind.how(), style = MaterialTheme.typography.caption2, textAlign = TextAlign.Center)
                    if (!started) CapsuleButton("Start", kind.color()) { started = true }
                }
                is Measuring.Going -> {
                    Ring(now.progress, kind.color(), Modifier.size(64.dp), width = 7.dp) {
                        Text("${(now.progress * 100).toInt()}%", style = MaterialTheme.typography.caption1)
                    }
                    Text(now.hint ?: kind.how(), style = MaterialTheme.typography.caption2, textAlign = TextAlign.Center)
                    CapsuleButton("Cancel", null, onClick = onClose)
                }
                is Measuring.Done -> {
                    Text(now.reading.headline, style = MaterialTheme.typography.title1, color = kind.color())
                    Footnote(if (kind == Kind.ECG) "The recording goes to your iPhone as a PDF" else "Sent to your iPhone")
                    CapsuleButton("Done", kind.color(), onClick = onClose)
                }
                is Measuring.Failed -> {
                    Text(now.message, style = MaterialTheme.typography.caption2, textAlign = TextAlign.Center)
                    CapsuleButton("Try Again", kind.color()) { state = null; started = false }
                }
            }
        }
    }
}
