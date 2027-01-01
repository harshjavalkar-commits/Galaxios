package com.watchbridge.health

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import kotlinx.coroutines.delay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.R
import com.watchbridge.ui.components.CapsuleButton
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.Platter
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.components.pressable
import com.watchbridge.ui.theme.SystemColors
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class SpO2Stage {
    READY,
    MEASURING,
    REPORT
}

internal enum class SpO2Zone {
    NORMAL,
    BORDERLINE,
    LOW
}

internal fun spo2ZoneOf(spo2: Int): SpO2Zone = when {
    spo2 >= 95 -> SpO2Zone.NORMAL
    spo2 >= 90 -> SpO2Zone.BORDERLINE
    else -> SpO2Zone.LOW
}

/** Maps SpO2 % onto [0f, 1f] for a 3-segment Low (<90) | Borderline (90-94) | Normal (95-100) bar. */
internal fun spo2BarPosition(spo2: Int): Float {
    val third = 1f / 3f
    return when {
        spo2 <= 80 -> 0.03f
        spo2 < 90 -> (((spo2 - 80f) / 10f) * third).coerceIn(0.03f, third)
        spo2 < 95 -> (third + ((spo2 - 90f) / 5f) * third).coerceIn(third, 2f * third)
        else -> (2f * third + ((spo2 - 95f) / 5f) * third).coerceIn(2f * third, 0.97f)
    }
}

@Composable
internal fun SpO2Flow(
    sensors: Sensors,
    lastReading: Reading?,
    isChinese: Boolean,
    onToggleLanguage: (Boolean) -> Unit,
    onReading: (Reading) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var stage by remember { mutableStateOf(SpO2Stage.READY) }
    var measuringState by remember { mutableStateOf<Measuring?>(null) }
    var reportReading by remember { mutableStateOf(lastReading) }
    var runId by remember { mutableIntStateOf(0) }

    if (stage == SpO2Stage.MEASURING) {
        LaunchedEffect(runId) {
            spo2Haptic(context, strong = false)
            measuringState = Measuring.Going(0f, null)
            sensors.measure(Kind.OXYGEN, null).collect { update ->
                if (update is Measuring.Done) {
                    // Smoothly sweep the outer bezel arc to 100% before revealing the report
                    measuringState = Measuring.Going(1f, context.getString(R.string.spo2_hint_complete))
                    spo2Haptic(context, strong = true)
                    delay(360)
                    onReading(update.reading)
                    reportReading = update.reading
                    stage = SpO2Stage.REPORT
                } else {
                    measuringState = update
                }
            }
        }
    }

    when (stage) {
        SpO2Stage.READY -> SpO2ReadyScreen(
            lastReading = reportReading ?: lastReading,
            isChinese = isChinese,
            onToggleLanguage = onToggleLanguage,
            onStart = {
                runId++
                stage = SpO2Stage.MEASURING
            },
            onViewLastReport = {
                reportReading = reportReading ?: lastReading
                stage = SpO2Stage.REPORT
            },
            onClose = onClose
        )
        SpO2Stage.MEASURING -> SpO2MeasuringScreen(
            state = measuringState,
            onRetry = {
                runId++
                measuringState = Measuring.Going(0f, null)
            },
            onCancel = {
                measuringState = null
                stage = SpO2Stage.READY
            }
        )
        SpO2Stage.REPORT -> {
            val reading = reportReading ?: lastReading
            if (reading != null) {
                SpO2ReportScreen(
                    reading = reading,
                    onMeasureAgain = {
                        runId++
                        stage = SpO2Stage.MEASURING
                    },
                    onDone = onClose
                )
            } else {
                stage = SpO2Stage.READY
            }
        }
    }
}

@Composable
private fun SpO2ReadyScreen(
    lastReading: Reading?,
    isChinese: Boolean,
    onToggleLanguage: (Boolean) -> Unit,
    onStart: () -> Unit,
    onViewLastReport: () -> Unit,
    onClose: () -> Unit
) {
    WatchList(stringResource(R.string.spo2_title), tint = SystemColors.Teal) {
        if (lastReading != null) {
            item {
                LastSpO2SummaryCard(reading = lastReading, onClick = onViewLastReport)
            }
        }
        item {
            CapsuleButton(stringResource(R.string.spo2_start_cta), SystemColors.Teal, onClick = onStart)
        }
        item {
            Footnote(stringResource(R.string.spo2_hint_ready))
        }
        item {
            SpO2LanguagePill(isChinese = isChinese, onToggle = onToggleLanguage)
        }
        item {
            CapsuleButton(stringResource(R.string.measure_cancel), null, onClick = onClose)
        }
    }
}

@Composable
private fun LastSpO2SummaryCard(reading: Reading, onClick: () -> Unit) {
    val spo2 = reading.values["spo2"]?.toInt() ?: return
    val hr = reading.values["hr"]?.toInt()
    val zone = spo2ZoneOf(spo2)
    val zoneColor = zone.color()

    Platter(onClick = onClick, padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.spo2_last_reading),
                style = MaterialTheme.typography.caption3,
                color = MaterialTheme.colors.onSurfaceVariant
            )
            Box(
                Modifier
                    .background(zoneColor.copy(alpha = 0.22f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    stringResource(zone.shortLabelRes()),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = zoneColor
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    "$spo2",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = zoneColor
                )
                Text(
                    "%",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = zoneColor.copy(alpha = 0.85f),
                    modifier = Modifier.padding(bottom = 3.dp, start = 1.dp)
                )
            }
            if (hr != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.padding(bottom = 4.dp)
                ) {
                    Text("♥", fontSize = 11.sp, color = SystemColors.Pink)
                    Text("$hr bpm", style = MaterialTheme.typography.caption2, color = Color(0xFFD1D5DB))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        SpO2GaugeBar(position = spo2BarPosition(spo2))
    }
}

/**
 * Apple Watch Blood Oxygen–inspired optical spectroscopy screen:
 * - Floating Dynamic Island top status pill (SpO2 | countdown), clear of the circular bezel
 * - Center luminous dual-spectrum (crimson + cyan) rotating optical halo
 * - Full-circle outer bezel progress ring + localized real-time motion/fit feedback
 */
@Composable
private fun SpO2MeasuringScreen(
    state: Measuring?,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    val going = state as? Measuring.Going
    val rawProgress = (going?.progress ?: 0f).coerceIn(0f, 1f)
    val progress by animateFloatAsState(
        targetValue = rawProgress,
        animationSpec = tween(durationMillis = if (rawProgress >= 0.99f) 320 else 220, easing = FastOutSlowInEasing),
        label = "spo2_progress"
    )
    val remaining = ((1f - rawProgress) * Kind.OXYGEN.seconds).roundToInt().coerceIn(0, Kind.OXYGEN.seconds)
    val isWarning = going?.warning == true

    val transition = rememberInfiniteTransition(label = "spo2_halo")
    val spinDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "halo_spin"
    )
    val breath by transition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "halo_breath"
    )

    val accent = if (isWarning) SystemColors.Orange else SystemColors.Teal

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        (if (isWarning) SystemColors.Orange else Color(0xFF0A4D68)).copy(alpha = 0.24f),
                        Color.Black
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        if (state is Measuring.Failed) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(stringResource(R.string.spo2_title), style = MaterialTheme.typography.title3, color = SystemColors.Teal)
                Text(state.message, style = MaterialTheme.typography.caption2, textAlign = TextAlign.Center)
                CapsuleButton(stringResource(R.string.measure_try_again), SystemColors.Teal, onClick = onRetry)
                CapsuleButton(stringResource(R.string.measure_cancel), null, onClick = onCancel)
            }
            return@Box
        }

        Column(
            Modifier
                .fillMaxSize()
                .padding(top = 26.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Floating Dynamic Island status pill (matches ECG Dynamic Island aesthetic)
            Row(
                Modifier
                    .background(Color(0xFF10181E), RoundedCornerShape(50))
                    .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(50))
                    .padding(horizontal = 11.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .background(accent.copy(alpha = (breath - 0.1f).coerceIn(0.45f, 1f)), CircleShape)
                    )
                    Text(
                        text = "SpO₂",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
                Box(
                    Modifier
                        .width(1.dp)
                        .height(11.dp)
                        .background(Color(0xFF2B3A42))
                )
                Text(
                    text = "${remaining}s",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
            }

            // Center luminous optical dual-wavelength (Red + Cyan) spectroscopy rings
            Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val baseR = size.minDimension * 0.34f * breath
                    val offsetMag = size.minDimension * 0.085f

                    // Soft ambient core glow
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                (if (isWarning) SystemColors.Orange else SystemColors.Teal).copy(alpha = 0.28f),
                                Color.Transparent
                            ),
                            center = center,
                            radius = size.minDimension * 0.50f
                        ),
                        radius = size.minDimension * 0.50f,
                        center = center
                    )

                    // 4 layered translucent rotating spectroscopy rings (red + cyan optical LEDs)
                    val ringColors = if (isWarning) {
                        listOf(
                            SystemColors.Orange.copy(alpha = 0.55f),
                            Color(0xFFFACC15).copy(alpha = 0.45f),
                            SystemColors.Red.copy(alpha = 0.45f),
                            SystemColors.Orange.copy(alpha = 0.35f)
                        )
                    } else {
                        listOf(
                            Color(0xFF38BDF8).copy(alpha = 0.60f),
                            Color(0xFFFF375F).copy(alpha = 0.55f),
                            Color(0xFF2DD4BF).copy(alpha = 0.55f),
                            Color(0xFF818CF8).copy(alpha = 0.45f)
                        )
                    }

                    rotate(degrees = spinDeg, pivot = center) {
                        ringColors.forEachIndexed { idx, col ->
                            val angleRad = Math.toRadians(idx * 90.0)
                            val cx = center.x + (cos(angleRad) * offsetMag).toFloat()
                            val cy = center.y + (sin(angleRad) * offsetMag).toFloat()
                            drawCircle(
                                color = col,
                                radius = baseR,
                                center = Offset(cx, cy),
                                style = Stroke(width = 3.2.dp.toPx()),
                                blendMode = BlendMode.Screen
                            )
                        }
                    }

                    // Inner dark glass disc so center readout stays razor-legible
                    drawCircle(
                        color = Color(0xCC060B10),
                        radius = size.minDimension * 0.25f,
                        center = center
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "${(progress * 100).roundToInt()}%",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }

            // Bottom localized posture/motion guidance + compact Cancel pill
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = going?.hint ?: stringResource(R.string.spo2_hint_measuring),
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    color = if (isWarning) SystemColors.Orange else Color(0xFFD1D5DB),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
                Box(
                    Modifier
                        .pressable(onClick = onCancel)
                        .background(Color(0xFF22272E), RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        stringResource(R.string.measure_cancel),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        }

        // Full-circle outer bezel progress ring (rotated -90° so sweep gradient aligns seamlessly at 12 o'clock)
        Canvas(Modifier.fillMaxSize().padding(3.dp)) {
            val stroke = 3.5.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            val pivot = Offset(size.width / 2f, size.height / 2f)
            rotate(degrees = -90f, pivot = pivot) {
                drawArc(
                    color = Color(0xFF13222A),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(stroke)
                )
                if (progress > 0f) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            0.0f to Color(0xFF38BDF8),
                            0.55f to SystemColors.Teal,
                            1.0f to Color(0xFF30D158)
                        ),
                        startAngle = 0f,
                        sweepAngle = 360f * progress,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(stroke, cap = StrokeCap.Round)
                    )
                }
            }
        }
    }
}

@Composable
private fun SpO2ReportScreen(
    reading: Reading,
    onMeasureAgain: () -> Unit,
    onDone: () -> Unit
) {
    val spo2 = reading.values["spo2"]?.toInt() ?: 0
    val hr = reading.values["hr"]?.toInt()
    val zone = spo2ZoneOf(spo2)
    val zoneColor = zone.color()

    WatchList(stringResource(R.string.spo2_report_title), tint = SystemColors.Teal) {
        // Hero readout + clinical range zone badge + 3-segment precision bar
        item {
            Platter(padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.Center) {
                        Text(
                            text = "$spo2",
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold,
                            color = zoneColor
                        )
                        Text(
                            text = "%",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = zoneColor.copy(alpha = 0.85f),
                            modifier = Modifier.padding(bottom = 5.dp, start = 2.dp)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier
                            .background(zoneColor.copy(alpha = 0.20f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = stringResource(zone.fullLabelRes()),
                            style = MaterialTheme.typography.caption3,
                            fontWeight = FontWeight.SemiBold,
                            color = zoneColor
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    SpO2GaugeBar(position = spo2BarPosition(spo2))
                    Spacer(Modifier.height(4.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("<90%", fontSize = 9.5.sp, color = Color(0xFF9CA3AF))
                        Text("90–94%", fontSize = 9.5.sp, color = Color(0xFF9CA3AF))
                        Text("95–100%", fontSize = 9.5.sp, color = Color(0xFF9CA3AF))
                    }
                }
            }
        }

        // Secondary 2-column strip: Pulse Rate & Typical Reference Range
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (hr != null) {
                    Box(Modifier.weight(1f)) {
                        Platter(padding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    stringResource(R.string.spo2_pulse_label),
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colors.onSurfaceVariant
                                )
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text("$hr", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = SystemColors.Pink)
                                    Spacer(Modifier.width(2.dp))
                                    Text("bpm", fontSize = 9.5.sp, color = Color(0xFF9CA3AF), modifier = Modifier.padding(bottom = 2.dp))
                                }
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f)) {
                    Platter(padding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                stringResource(R.string.spo2_ref_label),
                                fontSize = 10.sp,
                                color = MaterialTheme.colors.onSurfaceVariant
                            )
                            Text(
                                "95–100%",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = SystemColors.Teal
                            )
                        }
                    }
                }
            }
        }

        item { Footnote(stringResource(R.string.measure_sent_to_iphone)) }
        item { Footnote(stringResource(R.string.ecg_disclaimer_short)) }
        item { CapsuleButton(stringResource(R.string.spo2_measure_again), null, onClick = onMeasureAgain) }
        item { CapsuleButton(stringResource(R.string.measure_done), SystemColors.Teal, onClick = onDone) }
    }
}

@Composable
private fun SpO2GaugeBar(position: Float) {
    Canvas(Modifier.fillMaxWidth().height(10.dp)) {
        val w = size.width
        val barH = 4.5.dp.toPx()
        val y = (size.height - barH) / 2f
        val gap = 3.dp.toPx()
        val segW = (w - gap * 2f) / 3f
        val radius = CornerRadius(barH / 2f, barH / 2f)

        // Low (<90% Red) | Borderline (90-94% Orange) | Normal (95-100% Cyan-Green)
        drawRoundRect(SystemColors.Red, Offset(0f, y), Size(segW, barH), radius)
        drawRoundRect(SystemColors.Orange, Offset(segW + gap, y), Size(segW, barH), radius)
        drawRoundRect(SystemColors.Teal, Offset((segW + gap) * 2f, y), Size(segW, barH), radius)

        val cx = (position.coerceIn(0.03f, 0.97f) * w)
        drawCircle(Color.White, radius = 4.6.dp.toPx(), center = Offset(cx, size.height / 2f))
    }
}

@Composable
private fun SpO2LanguagePill(isChinese: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF1C1C1E), RoundedCornerShape(22.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            Modifier
                .weight(1f)
                .pressable { if (!isChinese) onToggle(true) }
                .background(if (isChinese) SystemColors.Teal else Color.Transparent, RoundedCornerShape(18.dp))
                .padding(vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "中文",
                style = MaterialTheme.typography.caption2,
                fontWeight = FontWeight.SemiBold,
                color = if (isChinese) Color.Black else Color(0xFFA1A1A6)
            )
        }
        Box(
            Modifier
                .weight(1f)
                .pressable { if (isChinese) onToggle(false) }
                .background(if (!isChinese) SystemColors.Teal else Color.Transparent, RoundedCornerShape(18.dp))
                .padding(vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "English",
                style = MaterialTheme.typography.caption2,
                fontWeight = FontWeight.SemiBold,
                color = if (!isChinese) Color.Black else Color(0xFFA1A1A6)
            )
        }
    }
}

private fun SpO2Zone.color(): Color = when (this) {
    SpO2Zone.NORMAL -> SystemColors.Teal
    SpO2Zone.BORDERLINE -> SystemColors.Orange
    SpO2Zone.LOW -> SystemColors.Red
}

private fun SpO2Zone.shortLabelRes(): Int = when (this) {
    SpO2Zone.NORMAL -> R.string.spo2_zone_normal_short
    SpO2Zone.BORDERLINE -> R.string.spo2_zone_borderline_short
    SpO2Zone.LOW -> R.string.spo2_zone_low_short
}

private fun SpO2Zone.fullLabelRes(): Int = when (this) {
    SpO2Zone.NORMAL -> R.string.spo2_zone_normal
    SpO2Zone.BORDERLINE -> R.string.spo2_zone_borderline
    SpO2Zone.LOW -> R.string.spo2_zone_low
}

private fun spo2Haptic(context: Context, strong: Boolean) {
    runCatching {
        val effect = if (strong) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_TICK
        context.getSystemService(Vibrator::class.java)
            ?.vibrate(VibrationEffect.createPredefined(effect))
    }
}
