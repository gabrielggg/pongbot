package com.pongbot.controller.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pongbot.controller.robot.Commands
import com.pongbot.controller.ui.theme.Pong
import com.pongbot.controller.ui.theme.PongIcons
import com.pongbot.controller.ui.theme.SectionLabelStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = Pong.Card) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(Pong.CardHighest),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(icon, contentDescription = null, tint = Pong.OrangeSoft, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (subtitle != null) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
                    }
                }
                action?.invoke()
            }
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(Locale.US), style = SectionLabelStyle, color = Pong.TextMuted, modifier = modifier)
}

@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier, size: Dp = 10.dp, pulsing: Boolean = false) {
    val alpha = if (pulsing && !LocalInspectionMode.current) {
        val transition = rememberInfiniteTransition(label = "dot")
        transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.3f,
            animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
            label = "dotAlpha",
        ).value
    } else {
        1f
    }
    Box(modifier.size(size).alpha(alpha).clip(CircleShape).background(color))
}

@Composable
fun InfoRow(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Default.Info,
    color: Color = Pong.TextMuted,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
    }
}

@Composable
fun ValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = Pong.Text,
    leading: (@Composable () -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Pong.TextMuted, modifier = Modifier.weight(1f))
        if (leading != null) {
            leading()
            Spacer(Modifier.width(8.dp))
        }
        Text(value, style = MaterialTheme.typography.bodyMedium, color = valueColor)
    }
}

@Composable
fun CountStepper(
    value: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    range: IntRange = 0..9,
    label: (Int) -> String = { "$it" },
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        StepButton(PongIcons.Minus, "Fewer", enabled = value > range.first) { onChange(value - 1) }
        Text(
            label(value),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 30.dp),
        )
        StepButton(Icons.Default.Add, "More", enabled = value < range.last) { onChange(value + 1) }
    }
}

@Composable
private fun StepButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(36.dp),
        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Pong.CardHighest, contentColor = Pong.Text),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(18.dp))
    }
}

/** Chips in the app's orange when selected. */
@Composable
fun pongChipColors(): SelectableChipColors = FilterChipDefaults.filterChipColors(
    selectedContainerColor = Pong.Orange.copy(alpha = 0.22f),
    selectedLabelColor = Pong.OrangeSoft,
    selectedLeadingIconColor = Pong.OrangeSoft,
)

/** 2.0 -> "2.0 s", 12.0 -> "12 s". */
fun formatSeconds(seconds: Double): String =
    if (seconds >= 10) String.format(Locale.US, "%.0f s", seconds) else String.format(Locale.US, "%.1f s", seconds)

fun formatMs(ms: Number): String = String.format(Locale.US, "%.2f s", ms.toDouble() / 1000.0)

/** "level", "above level" or "below level" for the gun's angle against level. */
fun levelWord(degreesAboveLevel: Double): String = when {
    abs(degreesAboveLevel) < 0.05 -> "level"
    degreesAboveLevel > 0 -> "above level"
    else -> "below level"
}

/** "Level", "3.2° above level", "1.5° below level". */
fun formatLevel(degreesAboveLevel: Double): String =
    if (abs(degreesAboveLevel) < 0.05) "Level" else String.format(Locale.US, "%.1f° %s", abs(degreesAboveLevel), levelWord(degreesAboveLevel))

fun formatDegrees(degrees: Double): String {
    val value = if (abs(degrees) < 0.05) 0.0 else degrees
    return String.format(Locale.US, if (value == 0.0) "%.1f°" else "%+.1f°", value)
}

/** A wheel's PWM as a percentage of full speed, with its sign. */
fun formatPercent(pwm: Int): String = "${(pwm * 100.0 / Commands.PWM_FULL).roundToInt()}%"

fun formatSteps(steps: Long): String = if (steps > 0) "+$steps" else "$steps"
