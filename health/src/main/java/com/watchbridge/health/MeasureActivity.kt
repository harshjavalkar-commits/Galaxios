package com.watchbridge.health

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.os.VibrationEffect
import android.os.Vibrator
import java.util.Locale
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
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
import androidx.compose.ui.res.stringResource
import com.watchbridge.R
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
import androidx.compose.runtime.mutableIntStateOf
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
    private var bodyMode by mutableStateOf<String?>(null)
    private var ecgMode by mutableStateOf<String?>(null)
    private var launchToken by mutableIntStateOf(0)
    private var profile by mutableStateOf<Profile?>(null)
    /** For breathing, when the iPhone chose. */
    private var minutes = 0
    private val askSensors = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    /** For automatic checks: alerts, steps, then the sensors with the screen off, which Android wants asked last. */
    private val askChecks = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (Build.VERSION.SDK_INT >= 33) askSensors.launch(Manifest.permission.BODY_SENSORS_BACKGROUND)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Opened from a notification while the screen was off
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        sensors = Sensors(this)
        read(intent)
        if (Consent.given(this)) askForSensors()
        setContent {
            var agreed by remember { mutableStateOf(Consent.given(this)) }
            var privacy by remember { mutableStateOf(false) }
            var lang by remember { mutableStateOf(savedLanguage(this)) }
            val localizedContext = remember(lang) {
                val cfg = Configuration(resources.configuration)
                cfg.setLocale(if (lang == "zh") Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH)
                createConfigurationContext(cfg)
            }
            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedContext.resources.configuration
            ) {
                WatchBridgeTheme {
                    val current = kind
                    val close = { if (intent.getStringExtra(EXTRA_KIND) != null) finish() else kind = null }
                    if (!agreed) {
                        ConsentScreen(
                            onAgree = {
                                Consent.give(this)
                                agreed = true
                                askForSensors()
                            },
                            onDecline = ::finish
                        )
                    } else if (privacy && current == null) {
                        PrivacyScreen(
                            onWithdraw = {
                                Consent.withdraw(this)
                                profile = null
                                privacy = false
                                agreed = false
                            },
                            onClose = { privacy = false }
                        )
                    } else when (current) {
                        null -> Menu(
                            last = lastReadings(this),
                            isChinese = lang == "zh",
                            onToggleLanguage = { zh ->
                                lang = if (zh) "zh" else "en"
                                saveLanguage(this, lang)
                                BodyCompositionTileService.requestUpdate(this)
                                EcgQuickTileService.requestUpdate(this)
                            },
                            onPrivacy = { privacy = true },
                            onChecks = {
                                askChecks.launch(buildList {
                                    add(Manifest.permission.ACTIVITY_RECOGNITION)
                                    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                                }.toTypedArray())
                            },
                            onStart = {
                                bodyMode = null
                                ecgMode = null
                                kind = it
                            }
                        )
                        Kind.BREATHE -> Breathe(sensors, minutes, onReading = ::deliver, onClose = close)
                        Kind.BODY -> BodyCompositionFlow(
                            sensors = sensors,
                            profile = profile,
                            lastReading = lastBodyReading(this),
                            initialMode = bodyMode,
                            launchToken = launchToken,
                            isChinese = lang == "zh",
                            onToggleLanguage = { zh ->
                                lang = if (zh) "zh" else "en"
                                saveLanguage(this, lang)
                                BodyCompositionTileService.requestUpdate(this)
                                EcgQuickTileService.requestUpdate(this)
                            },
                            onSaveProfile = { updated ->
                                saveProfile(this, updated, fromWatch = true)
                                profile = updated
                                BodyCompositionTileService.requestUpdate(this)
                            },
                            onReading = ::deliver,
                            onClose = close
                        )
                        Kind.ECG -> EcgFlow(
                            sensors = sensors,
                            lastReading = lastReading(this, Kind.ECG),
                            lastPreviewStrip = lastEcgStrip(this),
                            initialMode = ecgMode,
                            launchToken = launchToken,
                            isChinese = lang == "zh",
                            onToggleLanguage = { zh ->
                                lang = if (zh) "zh" else "en"
                                saveLanguage(this, lang)
                                BodyCompositionTileService.requestUpdate(this)
                                EcgQuickTileService.requestUpdate(this)
                            },
                            onReading = { reading, strip ->
                                if (strip != null) saveEcgStrip(this, strip)
                                deliver(reading)
                            },
                            onClose = close
                        )
                        Kind.OXYGEN -> SpO2Flow(
                            sensors = sensors,
                            lastReading = lastReading(this, Kind.OXYGEN),
                            isChinese = lang == "zh",
                            onToggleLanguage = { zh ->
                                lang = if (zh) "zh" else "en"
                                saveLanguage(this, lang)
                                BodyCompositionTileService.requestUpdate(this)
                                EcgQuickTileService.requestUpdate(this)
                            },
                            onReading = ::deliver,
                            onClose = close
                        )
                        else -> Measure(current, sensors, profile, onReading = ::deliver, onClose = close)
                    }
                }
            }
        }
    }

    private fun askForSensors() {
        if (checkSelfPermission(Manifest.permission.BODY_SENSORS) != PackageManager.PERMISSION_GRANTED) {
            askSensors.launch(Manifest.permission.BODY_SENSORS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        read(intent)
    }

    override fun onStart() {
        super.onStart()
        Checks.screenOpen = true
        TrackingService.command(this, TrackingService.STOP_CHECK)
    }

    override fun onStop() {
        Checks.screenOpen = false
        super.onStop()
    }

    override fun onDestroy() {
        sensors.close()
        super.onDestroy()
    }

    private fun read(intent: Intent) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (intent.hasExtra(EXTRA_HEIGHT)) {
            val h = intent.getFloatExtra(EXTRA_HEIGHT, 0f)
            val w = intent.getFloatExtra(EXTRA_WEIGHT, 0f)
            val m = intent.getBooleanExtra(EXTRA_MALE, true)
            val a = intent.getIntExtra(EXTRA_AGE, 30)
            if (h > 50f && w > 20f) {
                val incomingSig = "%.1f/%.1f/%b/%d".format(Locale.US, h, w, m, a)
                val lastPhoneSig = prefs.getString(KEY_PHONE_PROFILE_SIG, null)
                val watchEdited = prefs.getBoolean(KEY_PROFILE_FROM_WATCH, false)
                // Accept iPhone profile if user hasn't edited on watch, or if iPhone profile actually changed
                if (!watchEdited || incomingSig != lastPhoneSig) {
                    saveProfile(this, Profile(h, w, m, a), fromWatch = false)
                    prefs.edit().putString(KEY_PHONE_PROFILE_SIG, incomingSig).apply()
                }
            }
        }
        profile = profile(this)
        minutes = intent.getIntExtra(EXTRA_MINUTES, 0)
        bodyMode = intent.getStringExtra(EXTRA_BODY_MODE)
        ecgMode = intent.getStringExtra(EXTRA_ECG_MODE)
        launchToken++
        intent.getStringExtra(EXTRA_KIND)?.let { name -> Kind.entries.firstOrNull { it.name.equals(name, true) && it.onDemand } }
            ?.let { kind = it }
    }

    private fun deliver(reading: Reading) {
        Galaxios.deliver(this, reading)
        if (reading.kind == Kind.BODY) {
            BodyCompositionTileService.requestUpdate(this)
        }
        if (reading.kind == Kind.ECG || reading.kind == Kind.OXYGEN) {
            EcgQuickTileService.requestUpdate(this)
        }
    }

    companion object {
        const val GALAXIOS = "com.watchbridge"
        const val ACTION_READING = "com.watchbridge.action.HEALTH_READING"
        const val PERMISSION_READINGS = "com.watchbridge.permission.HEALTH_READINGS"
        const val EXTRA_READING = "reading"
        const val EXTRA_KIND = "kind"
        const val EXTRA_BODY_MODE = "body_mode"
        const val EXTRA_ECG_MODE = "ecg_mode"
        const val EXTRA_HEIGHT = "height"
        const val EXTRA_WEIGHT = "weight"
        const val EXTRA_MALE = "male"
        const val EXTRA_AGE = "age"
        const val EXTRA_MINUTES = "minutes"
        private const val PREFS = "health"
        private const val KEY_LANG = "lang"
        private const val KEY_PROFILE_FROM_WATCH = "profile_from_watch"
        private const val KEY_PHONE_PROFILE_SIG = "phone_profile_sig"
        private const val KEY_ECG_STRIP = "last_ECG_strip"

        /** Defaults to English ("en") regardless of watch locale; user can toggle to "zh" in Menu. */
        fun savedLanguage(context: Context): String =
            context.getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_LANG, "en") ?: "en"

        fun localizedContext(context: Context): Context {
            val cfg = Configuration(context.resources.configuration)
            cfg.setLocale(if (savedLanguage(context) == "zh") Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH)
            return context.createConfigurationContext(cfg)
        }

        fun saveLanguage(context: Context, lang: String) {
            context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_LANG, lang).apply()
        }

        fun saveProfile(context: Context, p: Profile, fromWatch: Boolean) {
            context.getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putFloat(EXTRA_HEIGHT, p.height)
                .putFloat(EXTRA_WEIGHT, p.weight)
                .putBoolean(EXTRA_MALE, p.male)
                .putInt(EXTRA_AGE, p.age)
                .putBoolean(KEY_PROFILE_FROM_WATCH, fromWatch)
                .apply()
        }

        fun profile(context: Context): Profile? {
            val prefs = context.getSharedPreferences(PREFS, MODE_PRIVATE)
            return Profile(
                prefs.getFloat(EXTRA_HEIGHT, 0f), prefs.getFloat(EXTRA_WEIGHT, 0f),
                prefs.getBoolean(EXTRA_MALE, true), prefs.getInt(EXTRA_AGE, 30)
            ).takeIf { it.height > 50 && it.weight > 20 }
        }

        fun lastBodyReading(context: Context): Reading? = lastReading(context, Kind.BODY)

        fun lastReading(context: Context, kind: Kind): Reading? {
            val saved = context.getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString("last_${kind.name}", null) ?: return null
            return runCatching {
                val json = JSONObject(saved)
                val values = json.keys().asSequence().filter { it !in setOf("id", "kind", "at") }
                    .mapNotNull { k -> (json.opt(k) as? Number)?.let { k to it } }
                    .toMap()
                Reading(kind, json.getLong("at") * 1000, values)
            }.getOrNull()
        }

        fun saveEcgStrip(context: Context, strip: FloatArray) {
            // Quantize [-1..1] strip to compact signed bytes so Watch report preview persists across launches
            val bytes = ByteArray(strip.size) { i ->
                (strip[i] * 127f).toInt().coerceIn(-127, 127).toByte()
            }
            val encoded = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_ECG_STRIP, encoded).apply()
        }

        fun lastEcgStrip(context: Context): FloatArray? {
            val encoded = context.getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_ECG_STRIP, null)
                ?: return null
            return runCatching {
                val bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
                FloatArray(bytes.size) { i -> bytes[i] / 127f }
            }.getOrNull()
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

private fun EcgRhythm.labelRes(): Int = when (this) {
    EcgRhythm.SINUS -> R.string.ecg_rhythm_sinus
    EcgRhythm.LOW_HR -> R.string.ecg_rhythm_low_hr
    EcgRhythm.HIGH_HR -> R.string.ecg_rhythm_high_hr
    EcgRhythm.IRREGULAR -> R.string.ecg_rhythm_irregular
    EcgRhythm.BORDERLINE -> R.string.ecg_rhythm_borderline
    EcgRhythm.INCONCLUSIVE -> R.string.ecg_rhythm_inconclusive
}

private fun EcgRhythm.color(): Color = when (this) {
    EcgRhythm.SINUS -> SystemColors.Green
    EcgRhythm.BORDERLINE, EcgRhythm.LOW_HR, EcgRhythm.HIGH_HR -> SystemColors.Orange
    EcgRhythm.IRREGULAR -> SystemColors.Red
    EcgRhythm.INCONCLUSIVE -> Color(0xFF94A3B8)
}

@Composable
private fun Menu(
    last: Map<Kind, String>,
    isChinese: Boolean,
    onToggleLanguage: (Boolean) -> Unit,
    onPrivacy: () -> Unit,
    onChecks: () -> Unit,
    onStart: (Kind) -> Unit
) {
    val context = LocalContext.current
    var night by remember { mutableStateOf(Night.settings(context)) }
    var checks by remember { mutableStateOf(Checks.isOn(context)) }
    var every by remember { mutableIntStateOf(Checks.minutes(context)) }
    val thermometer = remember { Sensors.hasThermometer() }
    WatchList("Health") {
        Kind.entries.filter { it.onDemand && (it != Kind.SKIN || thermometer) }.forEach { kind ->
            item { CapsuleButton(kind.title, kind.color()) { onStart(kind) } }
            last[kind]?.let { item { Footnote(stringResource(R.string.measure_last_fmt, it)) } }
        }
        item {
            SwitchRow("Automatic Checks", checks, "Heart, stress, oxygen${if (thermometer) ", temperature" else ""}; alerts when something's off") { on ->
                checks = on
                Checks.set(context, on)
                if (on) onChecks()
            }
        }
        if (checks) item {
            CapsuleButton("Every $every min", null) {
                every = Checks.INTERVALS.let { it[(it.indexOf(every) + 1) % it.size] }
                Checks.set(context, true, every)
            }
        }
        item {
            SwitchRow(
                "Overnight", night.on,
                "${if (thermometer) "HRV and temperature" else "HRV"}, %d:%02d–%d:%02d".format(night.start / 60, night.start % 60, night.end / 60, night.end % 60)
            ) { on ->
                night = night.copy(on = on)
                Night.set(context, night)
            }
        }
        last[Kind.NIGHT]?.let { item { Footnote("Last night: $it") } }
        item {
            SwitchRow(
                stringResource(R.string.lang_label),
                isChinese,
                stringResource(R.string.lang_summary),
                onCheckedChange = onToggleLanguage
            )
        }
        item { CapsuleButton(stringResource(R.string.privacy_title), null, onClick = onPrivacy) }
        item {
            Footnote("Readings go to your iPhone's Health through Galaxios. Automatic checks and overnight tracking use more battery; set the night's hours on the iPhone. Stress is Galaxios's own estimate from your heart rate variability. For fitness, not for medical use.")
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
                    if (kind == Kind.ECG) {
                        val rhythm = EcgRhythm.fromCode(now.reading.values["rhythm"]?.toInt())
                        Text(
                            stringResource(rhythm.labelRes()),
                            style = MaterialTheme.typography.caption1,
                            color = rhythm.color(),
                            textAlign = TextAlign.Center
                        )
                        now.reading.values["regularity"]?.toInt()?.let { reg ->
                            Footnote(stringResource(R.string.ecg_regularity_fmt, reg))
                        }
                        when (rhythm) {
                            EcgRhythm.IRREGULAR -> Footnote(stringResource(R.string.ecg_irregular_advice))
                            EcgRhythm.INCONCLUSIVE -> Footnote(stringResource(R.string.ecg_inconclusive_advice))
                            else -> Footnote(stringResource(R.string.ecg_disclaimer_short))
                        }
                    } else {
                        Footnote(stringResource(R.string.measure_sent_to_iphone))
                    }
                    CapsuleButton(stringResource(R.string.measure_done), kind.color(), onClick = onClose)
                }
                is Measuring.Failed -> {
                    Text(now.message, style = MaterialTheme.typography.caption2, textAlign = TextAlign.Center)
                    CapsuleButton(stringResource(R.string.measure_try_again), kind.color()) { state = null; started = false }
                }
            }
        }
    }
}
