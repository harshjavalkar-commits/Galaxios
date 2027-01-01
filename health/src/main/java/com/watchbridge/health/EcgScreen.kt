package com.watchbridge.health

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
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

private enum class EcgStage {
    READY,
    RECORDING,
    REPORT
}

@Composable
internal fun EcgFlow(
    sensors: Sensors,
    lastReading: Reading?,
    lastPreviewStrip: FloatArray?,
    initialMode: String? = null,
    launchToken: Int = 0,
    isChinese: Boolean,
    onToggleLanguage: (Boolean) -> Unit,
    onReading: (Reading, FloatArray?) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var stage by remember(launchToken) {
        val start = when {
            initialMode == EcgTileActivity.MODE_REPORT && lastReading != null -> EcgStage.REPORT
            initialMode == EcgTileActivity.MODE_MEASURE -> EcgStage.RECORDING
            else -> EcgStage.READY
        }
        mutableStateOf(start)
    }
    var measuringState by remember { mutableStateOf<Measuring?>(null) }
    var reportReading by remember { mutableStateOf(lastReading) }
    var reportStrip by remember { mutableStateOf(lastPreviewStrip) }
    var runId by remember { mutableIntStateOf(0) }

    if (stage == EcgStage.RECORDING) {
        LaunchedEffect(runId) {
            measuringState = Measuring.Going(0f, null)
            sensors.measure(Kind.ECG, null).collect { update ->
                measuringState = update
                if (update is Measuring.Done) {
                    val traceB64 = update.reading.extra?.optString("trace")
                    val strip = traceB64?.takeIf { it.isNotEmpty() }?.let { Ecg.decodePreviewStrip(it, 600) }
                    ecgHaptic(context, strong = true)
                    onReading(update.reading, strip)
                    reportReading = update.reading
                    reportStrip = strip
                    stage = EcgStage.REPORT
                }
            }
        }
    }

    when (stage) {
        EcgStage.READY -> EcgReadyScreen(
            lastReading = reportReading ?: lastReading,
            lastStrip = reportStrip ?: lastPreviewStrip,
            isChinese = isChinese,
            onToggleLanguage = onToggleLanguage,
            onStart = {
                runId++
                stage = EcgStage.RECORDING
            },
            onViewLastReport = {
                reportReading = reportReading ?: lastReading
                reportStrip = reportStrip ?: lastPreviewStrip
                stage = EcgStage.REPORT
            },
            onClose = onClose
        )
        EcgStage.RECORDING -> EcgRecordingScreen(
            state = measuringState,
            onRetry = {
                runId++
                measuringState = Measuring.Going(0f, null)
            },
            onCancel = {
                measuringState = null
                stage = EcgStage.READY
            }
        )
        EcgStage.REPORT -> {
            val reading = reportReading ?: lastReading
            if (reading != null) {
                EcgReportScreen(
                    reading = reading,
                    strip = reportStrip ?: lastPreviewStrip,
                    onMeasureAgain = {
                        runId++
                        stage = EcgStage.RECORDING
                    },
                    onDone = onClose
                )
            } else {
                stage = EcgStage.READY
            }
        }
    }
}

@Composable
private fun EcgReadyScreen(
    lastReading: Reading?,
    lastStrip: FloatArray?,
    isChinese: Boolean,
    onToggleLanguage: (Boolean) -> Unit,
    onStart: () -> Unit,
    onViewLastReport: () -> Unit,
    onClose: () -> Unit
) {
    WatchList(stringResource(R.string.ecg_title), tint = SystemColors.Pink) {
        if (lastReading != null) {
            item {
                LastEcgSummaryCard(
                    reading = lastReading,
                    strip = lastStrip,
                    onClick = onViewLastReport
                )
            }
        }
        item {
            CapsuleButton(stringResource(R.string.ecg_start_cta), SystemColors.Pink, onClick = onStart)
        }
        item {
            Footnote(stringResource(R.string.ecg_hint_ready))
        }
        item {
            EcgLanguagePill(isChinese = isChinese, onToggle = onToggleLanguage)
        }
        item {
            CapsuleButton(stringResource(R.string.measure_cancel), null, onClick = onClose)
        }
    }
}

@Composable
private fun LastEcgSummaryCard(
    reading: Reading,
    strip: FloatArray?,
    onClick: () -> Unit
) {
    val rhythm = EcgRhythm.fromCode(reading.values["rhythm"]?.toInt())
    val hr = reading.values["hr"]?.toInt()
    val rhythmColor = rhythm.badgeColor()

    Platter(onClick = onClick, padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.ecg_last_recording),
                style = MaterialTheme.typography.caption3,
                color = MaterialTheme.colors.onSurfaceVariant
            )
            Box(
                Modifier
                    .background(rhythmColor.copy(alpha = 0.22f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    stringResource(rhythm.shortLabelRes()),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = rhythmColor
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    hr?.toString() ?: "--",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    "bpm",
                    fontSize = 11.sp,
                    color = SystemColors.Pink,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
            if (strip != null && strip.size >= 24) {
                // Miniature sparkline preview of the saved recording
                val preview = remember(strip) {
                    val len = minOf(strip.size, 90)
                    strip.copyOfRange(0, len)
                }
                Canvas(
                    Modifier
                        .width(74.dp)
                        .height(26.dp)
                ) {
                    drawEcgPath(preview, SystemColors.Pink, strokeWidthPx = 1.6.dp.toPx(), drawGlow = false)
                }
            }
        }
    }
}

/**
 * Live 30-second scrolling Lead-I ECG oscilloscope screen with outer bezel countdown ring,
 * real-time BPM readout, and medical millimeter grid.
 */
@Composable
private fun EcgRecordingScreen(
    state: Measuring?,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val going = state as? Measuring.Going
    val snap = going?.ecg
    val leadOn = snap?.leadOn == true
    val progress = going?.progress ?: 0f

    // Subtle haptic tick when finger first makes contact
    var prevLead by remember { mutableStateOf(false) }
    LaunchedEffect(leadOn) {
        if (leadOn && !prevLead) {
            ecgHaptic(context, strong = false)
        }
        prevLead = leadOn
    }

    // Gentle heartbeat pulse dot when finger contact is active
    val pulseTransition = rememberInfiniteTransition(label = "ecg_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 550, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        if (state is Measuring.Failed) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(stringResource(R.string.ecg_title), style = MaterialTheme.typography.title3, color = SystemColors.Pink)
                Text(state.message, style = MaterialTheme.typography.caption2, textAlign = TextAlign.Center)
                CapsuleButton(stringResource(R.string.measure_try_again), SystemColors.Pink, onClick = onRetry)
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
            // Floating Dynamic Island-style status pill (clears outer bezel arc with generous breathing room)
            Row(
                Modifier
                    .background(Color(0xFF151217), RoundedCornerShape(50))
                    .border(
                        1.dp,
                        if (leadOn) SystemColors.Pink.copy(alpha = 0.55f) else Color(0xFF2E2A30),
                        RoundedCornerShape(50)
                    )
                    .padding(horizontal = 11.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "♥",
                        fontSize = 11.sp,
                        color = if (leadOn) SystemColors.Pink.copy(alpha = pulseAlpha) else Color(0xFF52525B)
                    )
                    Text(
                        text = snap?.liveHr?.toString() ?: "--",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = "bpm",
                        fontSize = 9.5.sp,
                        color = Color(0xFF9CA3AF)
                    )
                }
                Box(
                    Modifier
                        .width(1.dp)
                        .height(11.dp)
                        .background(Color(0xFF3A353D))
                )
                Text(
                    text = "${snap?.remainingSeconds ?: 30}s",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (leadOn) SystemColors.Pink else Color(0xFFA1A1AA)
                )
            }

            // Full-bleed equator ECG oscilloscope strip (no boxy corners sticking into the circular bezel)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .background(Color(0xFF10070A))
            ) {
                val wave = snap?.wave
                Canvas(Modifier.fillMaxSize()) {
                    // Subtle top & bottom crimson hairlines framing the equator strip
                    val edgeColor = if (leadOn) SystemColors.Pink.copy(alpha = 0.38f) else Color(0xFF2C2C2E)
                    drawLine(edgeColor, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1.dp.toPx())
                    drawLine(edgeColor, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())

                    drawMedicalGrid()
                    if (wave != null && wave.size >= 2) {
                        val lineColor = if (leadOn) SystemColors.Pink else Color(0xFF6B7280)
                        drawEcgPath(
                            points = wave,
                            color = lineColor,
                            strokeWidthPx = 2.0.dp.toPx(),
                            drawGlow = leadOn,
                            drawCursor = leadOn,
                            insetHorizontalPx = 10.dp.toPx()
                        )
                    } else {
                        val midY = size.height / 2f
                        drawLine(
                            color = Color(0xFF4B5563),
                            start = Offset(10.dp.toPx(), midY),
                            end = Offset(size.width - 10.dp.toPx(), midY),
                            strokeWidth = 1.5.dp.toPx()
                        )
                    }
                }
            }

            // Bottom centered guidance + compact Cancel pill (safely inside the 6 o'clock chord)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = going?.hint ?: stringResource(R.string.ecg_hint_ready),
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    color = Color(0xFFD1D5DB),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
                Box(
                    Modifier
                        .pressable(onClick = onCancel)
                        .background(Color(0xFF262628), RoundedCornerShape(16.dp))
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

        // Full-circle outer bezel countdown arc (drawn on top, Apple Watch / Samsung ECG style)
        Canvas(Modifier.fillMaxSize().padding(3.dp)) {
            val stroke = 3.5.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(
                color = Color(0xFF1F161A),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(stroke)
            )
            if (progress > 0f) {
                drawArc(
                    color = SystemColors.Pink,
                    startAngle = -90f,
                    sweepAngle = 360f * progress.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round)
                )
            }
        }
    }
}

@Composable
private fun EcgReportScreen(
    reading: Reading,
    strip: FloatArray?,
    onMeasureAgain: () -> Unit,
    onDone: () -> Unit
) {
    val rhythm = EcgRhythm.fromCode(reading.values["rhythm"]?.toInt())
    val rhythmColor = rhythm.badgeColor()
    val hr = reading.values["hr"]?.toInt()
    val minHr = reading.values["minHr"]?.toInt()
    val maxHr = reading.values["maxHr"]?.toInt()
    val regularity = reading.values["regularity"]?.toInt()
    val beats = reading.values["beats"]?.toInt()

    WatchList(stringResource(R.string.ecg_report_title), tint = SystemColors.Pink) {
        // Hero card: HR + Rhythm classification + Beats / HR range
        item {
            Platter(padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.Center) {
                        Text(
                            hr?.toString() ?: "--",
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "bpm",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = SystemColors.Pink,
                            modifier = Modifier.padding(bottom = 5.dp)
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    Box(
                        Modifier
                            .background(rhythmColor.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            stringResource(rhythm.fullLabelRes()),
                            style = MaterialTheme.typography.caption3,
                            fontWeight = FontWeight.SemiBold,
                            color = rhythmColor,
                            textAlign = TextAlign.Center
                        )
                    }
                    if (minHr != null && maxHr != null || beats != null && beats > 0) {
                        Spacer(Modifier.height(6.dp))
                        val meta = buildList {
                            if (minHr != null && maxHr != null) add(stringResource(R.string.ecg_range_fmt, minHr, maxHr))
                            if (beats != null && beats > 0) add(stringResource(R.string.ecg_beats_fmt, beats))
                        }.joinToString(" · ")
                        Text(meta, fontSize = 10.5.sp, color = Color(0xFFA1A1A6), textAlign = TextAlign.Center)
                    }
                }
            }
        }

        // Scrollable full-recording ECG waveform strip on medical grid
        if (strip != null && strip.size >= 24) {
            item {
                val scrollState = rememberScrollState()
                Platter(padding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(84.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF10070A))
                                .border(1.dp, SystemColors.Pink.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                                .horizontalScroll(scrollState)
                        ) {
                            val stripWidthDp = (strip.size * 1.15f).coerceIn(220f, 760f).dp
                            Canvas(
                                Modifier
                                    .width(stripWidthDp)
                                    .height(84.dp)
                                    .padding(vertical = 6.dp)
                            ) {
                                drawMedicalGrid()
                                drawEcgPath(
                                    points = strip,
                                    color = SystemColors.Pink,
                                    strokeWidthPx = 1.9.dp.toPx(),
                                    drawGlow = true,
                                    drawCursor = false
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.ecg_strip_caption),
                            fontSize = 10.sp,
                            color = Color(0xFF9CA3AF),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        if (regularity != null) {
            item { Footnote(stringResource(R.string.ecg_regularity_fmt, regularity)) }
        }
        item {
            when (rhythm) {
                EcgRhythm.IRREGULAR -> Footnote(stringResource(R.string.ecg_irregular_advice))
                EcgRhythm.INCONCLUSIVE -> Footnote(stringResource(R.string.ecg_inconclusive_advice))
                else -> Footnote(stringResource(R.string.ecg_disclaimer_short))
            }
        }
        item { CapsuleButton(stringResource(R.string.ecg_measure_again), null, onClick = onMeasureAgain) }
        item { CapsuleButton(stringResource(R.string.measure_done), SystemColors.Pink, onClick = onDone) }
    }
}

@Composable
private fun EcgLanguagePill(isChinese: Boolean, onToggle: (Boolean) -> Unit) {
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
                .background(if (isChinese) SystemColors.Pink else Color.Transparent, RoundedCornerShape(18.dp))
                .padding(vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "中文",
                style = MaterialTheme.typography.caption2,
                fontWeight = FontWeight.SemiBold,
                color = if (isChinese) Color.White else Color(0xFFA1A1A6)
            )
        }
        Box(
            Modifier
                .weight(1f)
                .pressable { if (isChinese) onToggle(false) }
                .background(if (!isChinese) SystemColors.Pink else Color.Transparent, RoundedCornerShape(18.dp))
                .padding(vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "English",
                style = MaterialTheme.typography.caption2,
                fontWeight = FontWeight.SemiBold,
                color = if (!isChinese) Color.White else Color(0xFFA1A1A6)
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawMedicalGrid() {
    val minorStep = 8.dp.toPx()
    val majorEvery = 5
    val minorColor = Color(0xFF7F1D1D).copy(alpha = 0.22f)
    val majorColor = Color(0xFF991B1B).copy(alpha = 0.42f)

    var col = 0
    var x = 0f
    while (x <= size.width) {
        val isMajor = col % majorEvery == 0
        drawLine(
            color = if (isMajor) majorColor else minorColor,
            start = Offset(x, 0f),
            end = Offset(x, size.height),
            strokeWidth = if (isMajor) 0.9f else 0.5f
        )
        x += minorStep
        col++
    }
    var row = 0
    var y = 0f
    while (y <= size.height) {
        val isMajor = row % majorEvery == 0
        drawLine(
            color = if (isMajor) majorColor else minorColor,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = if (isMajor) 0.9f else 0.5f
        )
        y += minorStep
        row++
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawEcgPath(
    points: FloatArray,
    color: Color,
    strokeWidthPx: Float,
    drawGlow: Boolean = true,
    drawCursor: Boolean = false,
    insetHorizontalPx: Float = 0f
) {
    if (points.size < 2) return
    val left = insetHorizontalPx
    val w = (size.width - insetHorizontalPx * 2f).coerceAtLeast(1f)
    val h = size.height
    val midY = h * 0.56f
    val amp = h * 0.38f
    val dx = w / (points.size - 1).toFloat()

    val path = Path()
    for (i in points.indices) {
        val x = left + i * dx
        val y = (midY - points[i] * amp).coerceIn(4f, h - 4f)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }

    if (drawGlow) {
        drawPath(
            path = path,
            color = color.copy(alpha = 0.25f),
            style = Stroke(width = strokeWidthPx * 2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )

    if (drawCursor) {
        val tipX = left + (points.size - 1) * dx
        val tipY = (midY - points.last() * amp).coerceIn(5f, h - 5f)
        drawCircle(color.copy(alpha = 0.35f), radius = 5.5.dp.toPx(), center = Offset(tipX, tipY))
        drawCircle(Color.White, radius = 2.4.dp.toPx(), center = Offset(tipX, tipY))
    }
}

private fun ecgHaptic(context: Context, strong: Boolean) {
    runCatching {
        val effect = if (strong) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_TICK
        context.getSystemService(Vibrator::class.java)
            ?.vibrate(VibrationEffect.createPredefined(effect))
    }
}

internal fun EcgRhythm.fullLabelRes(): Int = when (this) {
    EcgRhythm.SINUS -> R.string.ecg_rhythm_sinus
    EcgRhythm.LOW_HR -> R.string.ecg_rhythm_low_hr
    EcgRhythm.HIGH_HR -> R.string.ecg_rhythm_high_hr
    EcgRhythm.IRREGULAR -> R.string.ecg_rhythm_irregular
    EcgRhythm.BORDERLINE -> R.string.ecg_rhythm_borderline
    EcgRhythm.INCONCLUSIVE -> R.string.ecg_rhythm_inconclusive
}

internal fun EcgRhythm.shortLabelRes(): Int = when (this) {
    EcgRhythm.SINUS -> R.string.ecg_rhythm_sinus_short
    EcgRhythm.LOW_HR -> R.string.ecg_rhythm_low_short
    EcgRhythm.HIGH_HR -> R.string.ecg_rhythm_high_short
    EcgRhythm.IRREGULAR -> R.string.ecg_rhythm_irregular_short
    EcgRhythm.BORDERLINE -> R.string.ecg_rhythm_borderline_short
    EcgRhythm.INCONCLUSIVE -> R.string.ecg_rhythm_inconclusive_short
}

internal fun EcgRhythm.badgeColor(): Color = when (this) {
    EcgRhythm.SINUS -> SystemColors.Green
    EcgRhythm.BORDERLINE, EcgRhythm.LOW_HR, EcgRhythm.HIGH_HR -> SystemColors.Orange
    EcgRhythm.IRREGULAR -> SystemColors.Red
    EcgRhythm.INCONCLUSIVE -> Color(0xFF94A3B8)
}
