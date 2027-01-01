package com.watchbridge.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.times
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.health.ActivityGoals
import com.watchbridge.health.DailyActivity
import com.watchbridge.ui.theme.NumberStyle
import com.watchbridge.ui.theme.SystemColors

val PlatterShape = RoundedCornerShape(24.dp)

/** Pressing makes a thing smaller and dimmer, as on an Apple Watch. */
@Composable
fun Modifier.pressable(
    enabled: Boolean = true, label: String? = null, role: Role = Role.Button, onClick: () -> Unit
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shrink by animateFloatAsState(if (pressed) 0.94f else 1f, label = "press")
    return graphicsLayer {
        scaleX = shrink
        scaleY = shrink
        alpha = if (pressed) 0.7f else 1f
    }.clickable(source, null, enabled, label, role, onClick)
}

/** A card of a list. */
@Composable
fun Platter(
    modifier: Modifier = Modifier,
    brush: Brush? = null,
    padding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.pressable(onClick = onClick) else Modifier)
            .then(
                if (brush != null) Modifier.background(brush, PlatterShape)
                else Modifier.background(SystemColors.Platter, PlatterShape)
            )
            .padding(padding),
        content = content
    )
}

/** A white symbol on a round colored badge. */
@Composable
fun IconBadge(@DrawableRes icon: Int, color: Color, size: Dp = 30.dp) {
    Box(Modifier.size(size).background(color, CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(size * 0.58f), tint = Color.White)
    }
}

/** A list row that opens something. */
@Composable
fun NavigationRow(
    title: String, @DrawableRes icon: Int, color: Color, detail: String? = null, onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().pressable(onClick = onClick).background(SystemColors.Platter, PlatterShape)
            .defaultMinSize(minHeight = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconBadge(icon, color)
        RowText(title, detail, Modifier.padding(start = 10.dp))
    }
}

@Composable
private fun RowText(title: String, detail: String?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.body1, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (detail != null) Text(
            detail, style = MaterialTheme.typography.caption3, maxLines = 3, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colors.onSurfaceVariant
        )
    }
}

/** A list row with a green switch. */
@Composable
fun SwitchRow(
    title: String, checked: Boolean, detail: String? = null, @DrawableRes icon: Int? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().semantics { stateDescription = if (checked) "On" else "Off" }
            .pressable(role = Role.Switch) { onCheckedChange(!checked) }
            .background(SystemColors.Platter, PlatterShape)
            .defaultMinSize(minHeight = 48.dp).padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.padding(end = 9.dp).size(20.dp))
        RowText(title, detail, Modifier.weight(1f).padding(end = 8.dp))
        IosSwitch(checked)
    }
}

@Composable
private fun IosSwitch(on: Boolean) {
    val track by animateColorAsState(if (on) SystemColors.Green else SystemColors.Track, label = "track")
    val at by animateDpAsState(if (on) 14.dp else 0.dp, label = "thumb")
    Box(Modifier.size(width = 40.dp, height = 26.dp).background(track, CircleShape).padding(2.dp)) {
        Box(Modifier.offset(x = at).size(22.dp).background(Color.White, CircleShape))
    }
}

/** The main thing to do is filled with color; the others are gray. */
@Composable
fun CapsuleButton(
    label: String, color: Color? = SystemColors.Blue, @DrawableRes icon: Int? = null,
    enabled: Boolean = true, onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().pressable(enabled, onClick = onClick)
            .background(color ?: SystemColors.Platter, CircleShape)
            .defaultMinSize(minHeight = 44.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.padding(end = 7.dp).size(18.dp))
        Text(label, style = MaterialTheme.typography.button, textAlign = TextAlign.Center, maxLines = 2)
    }
}

/** A round button, in its color on a darker shade of it. */
@Composable
fun CircleButton(
    @DrawableRes icon: Int, label: String, color: Color = Color.White, size: Dp = 52.dp,
    filled: Boolean = false, enabled: Boolean = true, showLabel: Boolean = false, onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(size).pressable(enabled, label, onClick = onClick).background(
                if (filled) color else if (color == Color.White) SystemColors.Platter else color.copy(alpha = 0.28f),
                CircleShape
            ),
            contentAlignment = Alignment.Center
        ) {
            val symbol = if (filled) Color.White else color
            Icon(
                painterResource(icon), label, Modifier.size(size * 0.46f),
                tint = if (enabled) symbol else symbol.copy(alpha = 0.35f)
            )
        }
        if (showLabel) Text(
            label, style = MaterialTheme.typography.caption3, maxLines = 1, modifier = Modifier.padding(top = 4.dp)
        )
    }
}

/** Above a group of rows. */
@Composable
fun SectionHeader(title: String) = Text(
    title, style = MaterialTheme.typography.caption1, color = MaterialTheme.colors.onSurfaceVariant,
    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp)
)

/** An explanation below a row. */
@Composable
fun Footnote(text: String, color: Color = MaterialTheme.colors.onSurfaceVariant) = Text(
    text, style = MaterialTheme.typography.caption3, color = color, textAlign = TextAlign.Center,
    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
)

/** One health value: colored symbol and name, then a large number with a small unit. */
@Composable
fun MetricCard(
    name: String, @DrawableRes icon: Int, color: Color, value: String, unit: String, detail: String? = null
) = Platter {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(14.dp), tint = color)
        Text(
            name, style = MaterialTheme.typography.caption1, color = color, modifier = Modifier.padding(start = 5.dp)
        )
    }
    Row {
        Text(value, style = MaterialTheme.typography.title1, modifier = Modifier.alignByBaseline())
        Text(
            unit, style = MaterialTheme.typography.caption1, color = MaterialTheme.colors.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp).alignByBaseline()
        )
    }
    if (detail != null) Text(
        detail, style = MaterialTheme.typography.caption3, color = MaterialTheme.colors.onSurfaceVariant
    )
}

/** A ring that closes as a goal gets nearer, as in the Activity app. */
@Composable
fun Ring(
    progress: Float, color: Color, modifier: Modifier, width: Dp = 10.dp, content: @Composable () -> Unit = {}
) {
    val shown by animateFloatAsState(progress.coerceIn(0f, 1f), tween(700), label = "ring")
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val stroke = Stroke(width.toPx(), cap = StrokeCap.Round)
            val inset = width.toPx() / 2
            val area = Size(size.width - 2 * inset, size.height - 2 * inset)
            drawArc(color.copy(alpha = 0.25f), 0f, 360f, false, Offset(inset, inset), area, style = stroke)
            if (shown > 0f) drawArc(color, -90f, 360f * shown, false, Offset(inset, inset), area, style = stroke)
        }
        content()
    }
}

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

/** "312/400 KCAL", in the color of its ring. */
@Composable
fun RingValue(value: String, goal: Int, unit: String, color: Color, size: TextUnit) = Row {
    Text("$value/$goal", style = NumberStyle.copy(fontSize = size), color = color, modifier = Modifier.alignByBaseline())
    Text(
        unit, style = NumberStyle.copy(fontSize = size * 0.68f), color = color,
        modifier = Modifier.padding(start = 1.dp).alignByBaseline()
    )
}

/** Busy: the spokes of iOS, not a running circle. */
@Composable
fun Spinner(modifier: Modifier = Modifier, size: Dp = 30.dp) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val at by transition.animateFloat(0f, 8f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "spoke")
    Canvas(modifier.size(size)) {
        val length = this.size.minDimension / 2
        repeat(8) { spoke ->
            val behind = (at.toInt() - spoke).mod(8)
            rotate(spoke * 45f) {
                drawLine(
                    Color.White.copy(alpha = 1f - behind * 0.11f), Offset(center.x, center.y - length * 0.95f),
                    Offset(center.x, center.y - length * 0.5f), length * 0.2f, StrokeCap.Round
                )
            }
        }
    }
}
