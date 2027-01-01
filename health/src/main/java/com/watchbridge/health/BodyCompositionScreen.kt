package com.watchbridge.health

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.ExperimentalWearFoundationApi
import androidx.wear.compose.foundation.HierarchicalFocusCoordinator
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Picker
import androidx.wear.compose.material.PickerDefaults
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.rememberPickerState
import com.watchbridge.R
import com.watchbridge.ui.components.CapsuleButton
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.Platter
import com.watchbridge.ui.components.Ring
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.components.WatchScreen
import com.watchbridge.ui.components.pressable
import com.watchbridge.ui.theme.SystemColors
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private enum class BodyStage {
    EDIT_PROFILE,
    READY,
    MEASURING,
    REPORT
}

private enum class ProfileField {
    HEIGHT,
    WEIGHT,
    AGE
}

@Composable
internal fun BodyCompositionFlow(
    sensors: Sensors,
    profile: Profile?,
    lastReading: Reading?,
    initialMode: String? = null,
    launchToken: Int = 0,
    isChinese: Boolean,
    onToggleLanguage: (Boolean) -> Unit,
    onSaveProfile: (Profile) -> Unit,
    onReading: (Reading) -> Unit,
    onClose: () -> Unit
) {
    var stage by remember(launchToken) {
        val start = when {
            profile == null -> BodyStage.EDIT_PROFILE
            initialMode == BodyTileActivity.MODE_REPORT && lastReading != null -> BodyStage.REPORT
            initialMode == BodyTileActivity.MODE_MEASURE -> BodyStage.MEASURING
            else -> BodyStage.READY
        }
        mutableStateOf(start)
    }
    var measuringState by remember { mutableStateOf<Measuring?>(null) }
    var reportReading by remember { mutableStateOf<Reading?>(lastReading) }
    var measureRun by remember { mutableIntStateOf(0) }

    if (stage == BodyStage.MEASURING && profile != null) {
        LaunchedEffect(measureRun) {
            measuringState = Measuring.Going(0f, null)
            sensors.measure(Kind.BODY, profile).collect { update ->
                measuringState = update
                if (update is Measuring.Done) {
                    onReading(update.reading)
                    reportReading = update.reading
                    stage = BodyStage.REPORT
                }
            }
        }
    }

    when (stage) {
        BodyStage.EDIT_PROFILE -> BodyProfileEditor(
            initial = profile,
            isChinese = isChinese,
            onToggleLanguage = onToggleLanguage,
            onSave = { updated ->
                onSaveProfile(updated)
                stage = BodyStage.READY
            },
            onCancel = {
                if (profile != null) stage = BodyStage.READY else onClose()
            }
        )
        BodyStage.READY -> {
            val active = profile ?: Profile(170f, 65f, true, 25)
            val latestSummary = remember(reportReading, lastReading, active) {
                (reportReading ?: lastReading)?.let { BodyComposition.analyze(it.values, active) }
            }
            BodyReadyScreen(
                profile = active,
                lastSummary = latestSummary,
                isChinese = isChinese,
                onToggleLanguage = onToggleLanguage,
                onStart = {
                    measureRun++
                    stage = BodyStage.MEASURING
                },
                onEditProfile = { stage = BodyStage.EDIT_PROFILE },
                onViewLastReport = {
                    reportReading = reportReading ?: lastReading
                    stage = BodyStage.REPORT
                },
                onClose = onClose
            )
        }
        BodyStage.MEASURING -> BodyMeasuringScreen(
            state = measuringState,
            onRetry = {
                measureRun++
                measuringState = Measuring.Going(0f, null)
            },
            onEditProfile = {
                measuringState = null
                stage = BodyStage.EDIT_PROFILE
            },
            onCancel = {
                measuringState = null
                stage = BodyStage.READY
            }
        )
        BodyStage.REPORT -> {
            val reading = reportReading ?: lastReading
            val summary = reading?.let { BodyComposition.analyze(it.values, profile) }
            if (summary != null) {
                BodyReportScreen(
                    summary = summary,
                    onMeasureAgain = {
                        measureRun++
                        stage = BodyStage.MEASURING
                    },
                    onDone = onClose
                )
            } else {
                stage = BodyStage.READY
            }
        }
    }
}

/**
 * Samsung Health-style Body Profile editor:
 * Tap Height / Weight / Age to open a full-screen rotary bezel / crown number wheel.
 */
@Composable
private fun BodyProfileEditor(
    initial: Profile?,
    isChinese: Boolean,
    onToggleLanguage: (Boolean) -> Unit,
    onSave: (Profile) -> Unit,
    onCancel: () -> Unit
) {
    var height by remember { mutableIntStateOf((initial?.height ?: 170f).roundToInt().coerceIn(100, 230)) }
    // Store weight in exact tenths of kg (0.1 kg precision: 25.0..200.0 kg -> 250..2000)
    var weightTenths by remember {
        mutableIntStateOf(((initial?.weight ?: 65f) * 10f).roundToInt().coerceIn(250, 2000))
    }
    var male by remember { mutableStateOf(initial?.male ?: true) }
    var age by remember { mutableIntStateOf((initial?.age ?: 25).coerceIn(10, 99)) }
    var activePicker by remember { mutableStateOf<ProfileField?>(null) }

    when (activePicker) {
        ProfileField.HEIGHT -> {
            val options = remember { (100..230).toList() }
            RotaryWheelPickerScreen(
                title = stringResource(R.string.body_height_label),
                unit = "cm",
                count = options.size,
                initialIndex = (height - 100).coerceIn(0, options.lastIndex),
                format = { "${options[it]}" },
                onConfirm = { idx ->
                    height = options[idx]
                    activePicker = null
                },
                onBack = { activePicker = null }
            )
        }
        ProfileField.WEIGHT -> {
            DualRotaryWeightPickerScreen(
                title = stringResource(R.string.body_weight_label),
                initialTenths = weightTenths,
                onConfirm = { newTenths ->
                    weightTenths = newTenths
                    activePicker = null
                },
                onBack = { activePicker = null }
            )
        }
        ProfileField.AGE -> {
            val options = remember { (10..99).toList() }
            RotaryWheelPickerScreen(
                title = stringResource(R.string.body_age_label),
                unit = stringResource(R.string.body_age_unit),
                count = options.size,
                initialIndex = (age - 10).coerceIn(0, options.lastIndex),
                format = { "${options[it]}" },
                onConfirm = { idx ->
                    age = options[idx]
                    activePicker = null
                },
                onBack = { activePicker = null }
            )
        }
        null -> {
            WatchList(stringResource(R.string.body_profile_title), tint = SystemColors.Green) {
                if (initial == null) {
                    item { Footnote(stringResource(R.string.body_profile_setup_hint)) }
                }
                item {
                    ProfileFieldRow(
                        label = stringResource(R.string.body_height_label),
                        value = "$height cm"
                    ) { activePicker = ProfileField.HEIGHT }
                }
                item {
                    ProfileFieldRow(
                        label = stringResource(R.string.body_weight_label),
                        value = String.format(Locale.US, "%.1f kg", weightTenths / 10f)
                    ) { activePicker = ProfileField.WEIGHT }
                }
                item {
                    Platter(padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
                        Text(
                            stringResource(R.string.body_sex_label),
                            style = MaterialTheme.typography.caption3,
                            color = MaterialTheme.colors.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SexPill(
                                label = stringResource(R.string.body_sex_male),
                                selected = male,
                                modifier = Modifier.weight(1f)
                            ) { male = true }
                            SexPill(
                                label = stringResource(R.string.body_sex_female),
                                selected = !male,
                                modifier = Modifier.weight(1f)
                            ) { male = false }
                        }
                    }
                }
                item {
                    ProfileFieldRow(
                        label = stringResource(R.string.body_age_label),
                        value = "$age ${stringResource(R.string.body_age_unit)}"
                    ) { activePicker = ProfileField.AGE }
                }
                item {
                    CapsuleButton(stringResource(R.string.body_save_measure), SystemColors.Green) {
                        onSave(Profile(height = height.toFloat(), weight = weightTenths / 10f, male = male, age = age))
                    }
                }
                item {
                    LanguageTogglePill(isChinese = isChinese, onToggle = onToggleLanguage)
                }
                item {
                    CapsuleButton(stringResource(R.string.measure_cancel), null, onClick = onCancel)
                }
            }
        }
    }
}

@Composable
private fun ProfileFieldRow(label: String, value: String, onClick: () -> Unit) {
    Platter(onClick = onClick, padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.body1, color = Color.White)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(value, style = MaterialTheme.typography.body1, fontWeight = FontWeight.Bold, color = SystemColors.Green)
                Text("›", fontSize = 16.sp, color = Color(0xFF6B7280))
            }
        }
    }
}

/**
 * Full-screen Samsung Clock / Samsung Health-style rotary number wheel.
 * Supports Watch6 Classic physical rotating bezel, touch drag/swipe, AND tap-to-step with haptic ticks.
 */
@OptIn(ExperimentalWearFoundationApi::class)
@Composable
private fun RotaryWheelPickerScreen(
    title: String,
    unit: String,
    count: Int,
    initialIndex: Int,
    format: (Int) -> String,
    onConfirm: (Int) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = rememberPickerState(
        initialNumberOfOptions = count,
        initiallySelectedOption = initialIndex,
        repeatItems = false
    )

    // Subtle haptic tick on every option change as user rotates bezel or swipes/taps
    var lastTicked by remember { mutableIntStateOf(initialIndex) }
    LaunchedEffect(state.selectedOption) {
        if (state.selectedOption != lastTicked) {
            lastTicked = state.selectedOption
            bodyHapticTick(context)
        }
    }

    val fraction = if (count > 1) state.selectedOption.toFloat() / (count - 1).toFloat() else 0f

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = 18.dp, bottom = 14.dp, start = 18.dp, end = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                if (unit.isNotEmpty()) "$title · $unit" else title,
                style = MaterialTheme.typography.caption1,
                fontWeight = FontWeight.SemiBold,
                color = SystemColors.Green,
                textAlign = TextAlign.Center
            )

            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                // Center highlight pill behind active number (Samsung timer look)
                Box(
                    Modifier
                        .fillMaxWidth(0.76f)
                        .height(54.dp)
                        .background(SystemColors.Green.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                        .border(1.dp, SystemColors.Green.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                )
                HierarchicalFocusCoordinator(requiresFocus = { true }) {
                    Picker(
                        state = state,
                        contentDescription = title,
                        modifier = Modifier.fillMaxSize(),
                        separation = 6.dp,
                        userScrollEnabled = true,
                        flingBehavior = PickerDefaults.flingBehavior(state)
                    ) { optionIndex ->
                        val selected = optionIndex == state.selectedOption
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    if (!selected) {
                                        scope.launch { state.animateScrollToOption(optionIndex) }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = format(optionIndex),
                                    style = TextStyle(
                                        fontSize = if (selected) 34.sp else 20.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) Color.White else Color(0xFF6B7280),
                                        textAlign = TextAlign.Center,
                                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                                    )
                                )
                                if (selected && unit.isNotEmpty()) {
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = unit,
                                        style = TextStyle(
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = SystemColors.Green,
                                            platformStyle = PlatformTextStyle(includeFontPadding = false)
                                        ),
                                        modifier = Modifier.padding(top = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .pressable(onClick = onBack)
                        .background(Color(0xFF2C2C2E), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("✕", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Box(
                    Modifier
                        .size(44.dp)
                        .pressable { onConfirm(state.selectedOption) }
                        .background(SystemColors.Green, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("✓", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                }
            }
        }

        // Drawn on top so Picker's top/bottom black fade never clips the outer bezel dial arc
        BezelProgressArc(fraction = fraction)
    }
}

/**
 * Samsung Health-style dual-wheel Weight picker with 0.1 kg precision (whole kg + .0..9 tenths).
 * Supports BOTH physical rotating bezel (switches seamlessly to whichever column you tap/touch)
 * AND direct finger swipe/drag or tap-to-step on either wheel at any time.
 */
@OptIn(ExperimentalWearFoundationApi::class)
@Composable
private fun DualRotaryWeightPickerScreen(
    title: String,
    initialTenths: Int,
    onConfirm: (Int) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clamped = initialTenths.coerceIn(250, 2000)
    val wholeOptions = remember { (25..200).toList() }
    val tenthOptions = remember { (0..9).toList() }

    val wholeState = rememberPickerState(
        initialNumberOfOptions = wholeOptions.size,
        initiallySelectedOption = (clamped / 10 - 25).coerceIn(0, wholeOptions.lastIndex),
        repeatItems = false
    )
    val tenthState = rememberPickerState(
        initialNumberOfOptions = tenthOptions.size,
        initiallySelectedOption = (clamped % 10).coerceIn(0, 9),
        repeatItems = false
    )

    // 0 = whole kg wheel has bezel focus, 1 = 0.1 kg decimal wheel has bezel focus
    var activeCol by remember { mutableIntStateOf(0) }

    var lastWhole by remember { mutableIntStateOf(wholeState.selectedOption) }
    LaunchedEffect(wholeState.selectedOption) {
        if (wholeState.selectedOption != lastWhole) {
            lastWhole = wholeState.selectedOption
            bodyHapticTick(context)
        }
    }
    var lastTenth by remember { mutableIntStateOf(tenthState.selectedOption) }
    LaunchedEffect(tenthState.selectedOption) {
        if (tenthState.selectedOption != lastTenth) {
            lastTenth = tenthState.selectedOption
            bodyHapticTick(context)
        }
    }

    val fraction = if (activeCol == 0) {
        wholeState.selectedOption.toFloat() / (wholeOptions.size - 1).toFloat()
    } else {
        tenthState.selectedOption.toFloat() / 9f
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = 18.dp, bottom = 14.dp, start = 16.dp, end = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "$title · kg",
                style = MaterialTheme.typography.caption1,
                fontWeight = FontWeight.SemiBold,
                color = SystemColors.Green,
                textAlign = TextAlign.Center
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Whole kg column (25..200)
                Box(
                    Modifier
                        .width(86.dp)
                        .fillMaxHeight()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Initial)
                                    activeCol = 0
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val focused = activeCol == 0
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .background(
                                if (focused) SystemColors.Green.copy(alpha = 0.14f) else Color(0xFF1A1C20),
                                RoundedCornerShape(16.dp)
                            )
                            .border(
                                1.dp,
                                if (focused) SystemColors.Green.copy(alpha = 0.55f) else Color(0xFF2C2C2E),
                                RoundedCornerShape(16.dp)
                            )
                    )
                    HierarchicalFocusCoordinator(requiresFocus = { activeCol == 0 }) {
                        Picker(
                            state = wholeState,
                            contentDescription = title,
                            modifier = Modifier.fillMaxSize(),
                            separation = 6.dp,
                            userScrollEnabled = true,
                            flingBehavior = PickerDefaults.flingBehavior(wholeState)
                        ) { idx ->
                            val selected = idx == wholeState.selectedOption
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        activeCol = 0
                                        if (!selected) {
                                            scope.launch { wholeState.animateScrollToOption(idx) }
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${wholeOptions[idx]}",
                                    style = TextStyle(
                                        fontSize = if (selected) 32.sp else 18.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) Color.White else Color(0xFF6B7280),
                                        textAlign = TextAlign.Center,
                                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                                    )
                                )
                            }
                        }
                    }
                }

                // Decimal point separator
                Text(
                    text = ".",
                    style = TextStyle(
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        color = SystemColors.Green,
                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                    ),
                    modifier = Modifier.padding(horizontal = 4.dp)
                )

                // Tenths column (.0 .. .9)
                Box(
                    Modifier
                        .width(56.dp)
                        .fillMaxHeight()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Initial)
                                    activeCol = 1
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val focused = activeCol == 1
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .background(
                                if (focused) SystemColors.Green.copy(alpha = 0.14f) else Color(0xFF1A1C20),
                                RoundedCornerShape(16.dp)
                            )
                            .border(
                                1.dp,
                                if (focused) SystemColors.Green.copy(alpha = 0.55f) else Color(0xFF2C2C2E),
                                RoundedCornerShape(16.dp)
                            )
                    )
                    HierarchicalFocusCoordinator(requiresFocus = { activeCol == 1 }) {
                        Picker(
                            state = tenthState,
                            contentDescription = "$title 0.1",
                            modifier = Modifier.fillMaxSize(),
                            separation = 6.dp,
                            userScrollEnabled = true,
                            flingBehavior = PickerDefaults.flingBehavior(tenthState)
                        ) { idx ->
                            val selected = idx == tenthState.selectedOption
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        activeCol = 1
                                        if (!selected) {
                                            scope.launch { tenthState.animateScrollToOption(idx) }
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${tenthOptions[idx]}",
                                    style = TextStyle(
                                        fontSize = if (selected) 32.sp else 18.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) Color.White else Color(0xFF6B7280),
                                        textAlign = TextAlign.Center,
                                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                                    )
                                )
                            }
                        }
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .pressable(onClick = onBack)
                        .background(Color(0xFF2C2C2E), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("✕", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Box(
                    Modifier
                        .size(44.dp)
                        .pressable {
                            val whole = wholeOptions[wholeState.selectedOption]
                            val tenth = tenthOptions[tenthState.selectedOption]
                            onConfirm((whole * 10 + tenth).coerceIn(250, 2000))
                        }
                        .background(SystemColors.Green, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("✓", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                }
            }
        }

        BezelProgressArc(fraction = fraction)
    }
}

@Composable
private fun BezelProgressArc(fraction: Float) {
    Canvas(Modifier.fillMaxSize().padding(4.dp)) {
        val stroke = 3.dp.toPx()
        val inset = stroke / 2f
        val arcSize = Size(size.width - stroke, size.height - stroke)
        drawArc(
            color = Color(0xFF1F2937),
            startAngle = -60f,
            sweepAngle = 120f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(stroke, cap = StrokeCap.Round)
        )
        drawArc(
            color = SystemColors.Green,
            startAngle = -60f,
            sweepAngle = (120f * fraction).coerceAtLeast(4f),
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(stroke, cap = StrokeCap.Round)
        )
    }
}

private fun bodyHapticTick(context: Context) {
    runCatching {
        context.getSystemService(Vibrator::class.java)
            ?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
    }
}

@Composable
private fun SexPill(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .pressable(onClick = onClick)
            .background(if (selected) SystemColors.Green else Color(0xFF2C2C2E), RoundedCornerShape(16.dp))
            .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            style = MaterialTheme.typography.caption2,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) Color.Black else Color.White
        )
    }
}

@Composable
private fun LanguageTogglePill(isChinese: Boolean, onToggle: (Boolean) -> Unit) {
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
                .background(if (isChinese) SystemColors.Green else Color.Transparent, RoundedCornerShape(18.dp))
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
                .background(if (!isChinese) SystemColors.Green else Color.Transparent, RoundedCornerShape(18.dp))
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

@Composable
private fun BodyReadyScreen(
    profile: Profile,
    lastSummary: BodySummary?,
    isChinese: Boolean,
    onToggleLanguage: (Boolean) -> Unit,
    onStart: () -> Unit,
    onEditProfile: () -> Unit,
    onViewLastReport: () -> Unit,
    onClose: () -> Unit
) {
    val sexLabel = stringResource(if (profile.male) R.string.body_sex_male else R.string.body_sex_female)
    WatchList(stringResource(R.string.body_title), tint = SystemColors.Green) {
        if (lastSummary != null) {
            item {
                LastSummaryCard(summary = lastSummary, onClick = onViewLastReport)
            }
        }
        item {
            CapsuleButton(stringResource(R.string.body_tile_measure), SystemColors.Green, onClick = onStart)
        }
        item {
            Platter(onClick = onEditProfile, padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.body_profile_title),
                        style = MaterialTheme.typography.caption3,
                        color = MaterialTheme.colors.onSurfaceVariant
                    )
                    Text(
                        stringResource(R.string.body_edit_short),
                        style = MaterialTheme.typography.caption3,
                        fontWeight = FontWeight.SemiBold,
                        color = SystemColors.Green
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(R.string.body_profile_fmt, profile.height, profile.weight, sexLabel, profile.age),
                    style = MaterialTheme.typography.caption1,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            }
        }
        item { Footnote(stringResource(R.string.body_hint_start)) }
        item { LanguageTogglePill(isChinese = isChinese, onToggle = onToggleLanguage) }
        item { CapsuleButton(stringResource(R.string.measure_cancel), null, onClick = onClose) }
    }
}

@Composable
private fun LastSummaryCard(summary: BodySummary, onClick: () -> Unit) {
    val typeShort = when (summary.bodyType) {
        BodyType.D_SHAPE -> stringResource(R.string.body_type_d_short)
        BodyType.I_SHAPE -> stringResource(R.string.body_type_i_short)
        BodyType.C_SHAPE -> stringResource(R.string.body_type_c_short)
    }
    val typeColor = when (summary.bodyType) {
        BodyType.D_SHAPE -> SystemColors.Teal
        BodyType.I_SHAPE -> SystemColors.Green
        BodyType.C_SHAPE -> SystemColors.Orange
    }
    Platter(onClick = onClick, padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.body_last_report),
                style = MaterialTheme.typography.caption3,
                color = MaterialTheme.colors.onSurfaceVariant
            )
            Box(
                Modifier
                    .background(typeColor.copy(alpha = 0.22f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(typeShort, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = typeColor)
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Column {
                Text(
                    String.format(Locale.US, "%.1f%%", summary.fatPct),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = summary.fatZone.color()
                )
                Text(
                    stringResource(R.string.body_metric_fat),
                    style = MaterialTheme.typography.caption3,
                    color = MaterialTheme.colors.onSurfaceVariant
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                val muscleText = summary.muscleKg?.let { String.format(Locale.US, "%.1f kg", it) }
                    ?: String.format(Locale.US, "%.1f kg", summary.weightKg)
                Text(muscleText, style = MaterialTheme.typography.body1, fontWeight = FontWeight.Bold, color = Color.White)
                Text(
                    if (summary.muscleKg != null) stringResource(R.string.body_metric_muscle)
                    else stringResource(R.string.body_cid_weight),
                    style = MaterialTheme.typography.caption3,
                    color = MaterialTheme.colors.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun BodyMeasuringScreen(
    state: Measuring?,
    onRetry: () -> Unit,
    onEditProfile: () -> Unit,
    onCancel: () -> Unit
) {
    WatchScreen(SystemColors.Green) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(stringResource(R.string.body_title), style = MaterialTheme.typography.caption1, color = SystemColors.Green, fontWeight = FontWeight.SemiBold)
            when (val now = state) {
                is Measuring.Failed -> {
                    Text(now.message, style = MaterialTheme.typography.caption2, textAlign = TextAlign.Center)
                    CapsuleButton(stringResource(R.string.measure_try_again), SystemColors.Green, onClick = onRetry)
                    CapsuleButton(stringResource(R.string.body_edit_profile), null, onClick = onEditProfile)
                }
                else -> {
                    val progress = (now as? Measuring.Going)?.progress ?: 0f
                    val hint = (now as? Measuring.Going)?.hint ?: stringResource(R.string.body_hint_start)
                    Ring(progress, SystemColors.Green, Modifier.size(102.dp), width = 9.dp) {
                        Text(
                            "${(progress * 100).toInt()}%",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                    Text(
                        hint,
                        style = MaterialTheme.typography.caption2,
                        textAlign = TextAlign.Center,
                        color = Color(0xFFD1D5DB),
                        maxLines = 2
                    )
                    CapsuleButton(stringResource(R.string.measure_cancel), null, onClick = onCancel)
                }
            }
        }
    }
}

@Composable
private fun BodyReportScreen(
    summary: BodySummary,
    onMeasureAgain: () -> Unit,
    onDone: () -> Unit
) {
    val bodyTypeLabel = when (summary.bodyType) {
        BodyType.D_SHAPE -> stringResource(R.string.body_type_d)
        BodyType.I_SHAPE -> stringResource(R.string.body_type_i)
        BodyType.C_SHAPE -> stringResource(R.string.body_type_c)
    }
    val bodyTypeColor = when (summary.bodyType) {
        BodyType.D_SHAPE -> SystemColors.Teal
        BodyType.I_SHAPE -> SystemColors.Green
        BodyType.C_SHAPE -> SystemColors.Orange
    }

    WatchList(stringResource(R.string.body_report_title), tint = SystemColors.Green) {
        // Hero card: Body Fat % + C/I/D Body Type badge + Samsung-style 3-bar C/I/D silhouette
        item {
            Platter(padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        String.format(Locale.US, "%.1f%%", summary.fatPct),
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        color = summary.fatZone.color()
                    )
                    Text(
                        stringResource(R.string.body_metric_fat),
                        style = MaterialTheme.typography.caption3,
                        color = MaterialTheme.colors.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier
                            .background(bodyTypeColor.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            bodyTypeLabel,
                            style = MaterialTheme.typography.caption3,
                            fontWeight = FontWeight.SemiBold,
                            color = bodyTypeColor
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    CidMiniBars(summary = summary)
                }
            }
        }

        // Quick 2-column strip for BMI & BMR
        if (summary.bmi != null || summary.bmrKcal != null) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (summary.bmi != null) {
                        Box(Modifier.weight(1f)) {
                            QuickStatTile(
                                label = "BMI",
                                value = String.format(Locale.US, "%.1f", summary.bmi),
                                accent = summary.bmiZone?.color() ?: Color.White
                            )
                        }
                    }
                    if (summary.bmrKcal != null) {
                        Box(Modifier.weight(1f)) {
                            QuickStatTile(
                                label = "BMR",
                                value = "${summary.bmrKcal}",
                                unit = "kcal",
                                accent = SystemColors.Teal
                            )
                        }
                    }
                }
            }
        }

        item {
            val primary = String.format(Locale.US, "%.1f kg", summary.weightKg)
            val secondary = summary.bmi?.let { String.format(Locale.US, "BMI %.1f", it) }
            MetricCard(
                title = stringResource(R.string.body_metric_weight_bmi),
                primary = primary,
                secondary = secondary,
                zone = summary.bmiZone,
                position = summary.bmi?.let { BodyComposition.BMI_RANGE.barPosition(it) }
            )
        }

        if (summary.muscleKg != null || summary.musclePct != null) {
            item {
                val primary = summary.muscleKg?.let { String.format(Locale.US, "%.1f kg", it) }
                    ?: String.format(Locale.US, "%.1f%%", summary.musclePct ?: 0f)
                val secondary = if (summary.muscleKg != null && summary.musclePct != null) {
                    String.format(Locale.US, "%.1f%%", summary.musclePct)
                } else null
                MetricCard(
                    title = stringResource(R.string.body_metric_muscle),
                    primary = primary,
                    secondary = secondary,
                    zone = summary.muscleZone,
                    position = summary.musclePct?.let { BodyComposition.muscleRange(summary.male).barPosition(it) }
                )
            }
        }

        item {
            val primary = summary.fatMassKg?.let { String.format(Locale.US, "%.1f kg", it) }
                ?: String.format(Locale.US, "%.1f%%", summary.fatPct)
            val secondary = String.format(Locale.US, "%.1f%%", summary.fatPct)
            MetricCard(
                title = stringResource(R.string.body_metric_fat),
                primary = primary,
                secondary = secondary,
                zone = summary.fatZone,
                position = BodyComposition.fatRange(summary.male).barPosition(summary.fatPct)
            )
        }

        if (summary.waterKg != null) {
            item {
                MetricCard(
                    title = stringResource(R.string.body_metric_water),
                    primary = String.format(Locale.US, "%.1f kg", summary.waterKg),
                    secondary = summary.waterPct?.let { String.format(Locale.US, "%.1f%%", it) },
                    zone = summary.waterZone,
                    position = summary.waterPct?.let { BodyComposition.waterRange(summary.male).barPosition(it) }
                )
            }
        }

        if (summary.leanKg != null) {
            item {
                MetricCard(
                    title = stringResource(R.string.body_metric_lean),
                    primary = String.format(Locale.US, "%.1f kg", summary.leanKg),
                    secondary = summary.leanPct?.let { String.format(Locale.US, "%.1f%%", it) },
                    zone = null,
                    position = null
                )
            }
        }

        if (summary.impedanceOhm != null) {
            item {
                val stabilityZone = when (summary.stability) {
                    ContactStability.STABLE -> stringResource(R.string.body_stability_stable)
                    ContactStability.FAIR -> stringResource(R.string.body_stability_fair)
                    ContactStability.SHAKY -> stringResource(R.string.body_stability_shaky)
                    null -> null
                }
                val stabilityColor = when (summary.stability) {
                    ContactStability.STABLE -> SystemColors.Green
                    ContactStability.FAIR -> Color(0xFFFACC15)
                    ContactStability.SHAKY -> SystemColors.Orange
                    null -> Color(0xFFB0B8C4)
                }
                val secondary = buildList {
                    summary.phaseAngleDeg?.let { add(stringResource(R.string.body_phase_fmt, it)) }
                    summary.impedanceSpreadOhm?.let { add(String.format(Locale.US, "Δ%.1fΩ", it)) }
                }.takeIf { it.isNotEmpty() }?.joinToString(" · ")
                Platter(padding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.body_metric_impedance),
                            style = MaterialTheme.typography.caption3,
                            color = MaterialTheme.colors.onSurfaceVariant
                        )
                        if (stabilityZone != null) {
                            Text(
                                stabilityZone,
                                style = MaterialTheme.typography.caption3,
                                fontWeight = FontWeight.SemiBold,
                                color = stabilityColor
                            )
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Text(
                            String.format(Locale.US, "%.1f Ω", summary.impedanceOhm),
                            style = MaterialTheme.typography.body1,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        if (secondary != null) {
                            Text(secondary, style = MaterialTheme.typography.caption2, color = Color(0xFFB0B8C4))
                        }
                    }
                }
            }
        }

        item { Footnote(stringResource(R.string.body_synced_detail)) }
        item { CapsuleButton(stringResource(R.string.body_measure_again), null, onClick = onMeasureAgain) }
        item { CapsuleButton(stringResource(R.string.measure_done), SystemColors.Green, onClick = onDone) }
    }
}

/**
 * Samsung Health-style 3-bar C / I / D silhouette visual (Weight / Skeletal Muscle / Body Fat).
 */
@Composable
private fun CidMiniBars(summary: BodySummary) {
    val weightPos = summary.bmi?.let { BodyComposition.BMI_RANGE.barPosition(it) } ?: 0.5f
    val musclePos = summary.musclePct?.let { BodyComposition.muscleRange(summary.male).barPosition(it) } ?: 0.5f
    val fatPos = BodyComposition.fatRange(summary.male).barPosition(summary.fatPct)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CidMiniBarRow(
            label = stringResource(R.string.body_cid_weight),
            fraction = weightPos,
            color = summary.bmiZone?.color() ?: SystemColors.Green
        )
        CidMiniBarRow(
            label = stringResource(R.string.body_cid_muscle),
            fraction = musclePos,
            color = summary.muscleZone?.color() ?: SystemColors.Teal
        )
        CidMiniBarRow(
            label = stringResource(R.string.body_cid_fat),
            fraction = fatPos,
            color = summary.fatZone.color()
        )
    }
}

@Composable
private fun CidMiniBarRow(label: String, fraction: Float, color: Color) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            label,
            fontSize = 10.sp,
            color = Color(0xFFA1A1A6),
            modifier = Modifier.width(38.dp),
            maxLines = 1
        )
        Canvas(Modifier.weight(1f).height(6.dp)) {
            val r = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(Color(0xFF2C2C2E), Offset.Zero, size, r)
            val fillW = (size.width * fraction.coerceIn(0.12f, 1f))
            drawRoundRect(color, Offset.Zero, Size(fillW, size.height), r)
        }
    }
}

@Composable
private fun QuickStatTile(label: String, value: String, unit: String? = null, accent: Color) {
    Platter(padding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, fontSize = 10.sp, color = MaterialTheme.colors.onSurfaceVariant)
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.Center) {
                Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = accent)
                if (unit != null) {
                    Spacer(Modifier.width(2.dp))
                    Text(unit, fontSize = 9.sp, color = Color(0xFF9CA3AF), modifier = Modifier.padding(bottom = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun MetricCard(
    title: String,
    primary: String,
    secondary: String?,
    zone: RangeZone?,
    position: Float?
) {
    Platter(padding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.caption3, color = MaterialTheme.colors.onSurfaceVariant)
            if (zone != null) {
                Text(
                    zone.label(),
                    style = MaterialTheme.typography.caption3,
                    fontWeight = FontWeight.SemiBold,
                    color = zone.color()
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Text(primary, style = MaterialTheme.typography.body1, fontWeight = FontWeight.Bold, color = Color.White)
            if (secondary != null) {
                Text(secondary, style = MaterialTheme.typography.caption2, color = Color(0xFFB0B8C4))
            }
        }
        if (position != null) {
            Spacer(Modifier.height(6.dp))
            RangeGaugeBar(position = position)
        }
    }
}

@Composable
private fun RangeGaugeBar(position: Float) {
    Canvas(Modifier.fillMaxWidth().height(10.dp)) {
        val w = size.width
        val barH = 4.dp.toPx()
        val y = (size.height - barH) / 2f
        val gap = 3.dp.toPx()
        val segW = (w - gap * 2f) / 3f
        val radius = CornerRadius(barH / 2f, barH / 2f)

        drawRoundRect(Color(0xFF38BDF8), Offset(0f, y), Size(segW, barH), radius)
        drawRoundRect(SystemColors.Green, Offset(segW + gap, y), Size(segW, barH), radius)
        drawRoundRect(SystemColors.Orange, Offset((segW + gap) * 2f, y), Size(segW, barH), radius)

        val cx = (position.coerceIn(0.03f, 0.97f) * w)
        drawCircle(Color.White, radius = 4.5.dp.toPx(), center = Offset(cx, size.height / 2f))
    }
}

@Composable
private fun RangeZone.label(): String = when (this) {
    RangeZone.LOW -> stringResource(R.string.body_zone_low)
    RangeZone.NORMAL -> stringResource(R.string.body_zone_normal)
    RangeZone.HIGH -> stringResource(R.string.body_zone_high)
}

private fun RangeZone.color(): Color = when (this) {
    RangeZone.LOW -> Color(0xFF38BDF8)
    RangeZone.NORMAL -> SystemColors.Green
    RangeZone.HIGH -> SystemColors.Orange
}
