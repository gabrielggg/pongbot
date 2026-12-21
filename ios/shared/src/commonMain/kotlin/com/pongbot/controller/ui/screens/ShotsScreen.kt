package com.pongbot.controller.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pongbot.controller.model.ShotPreset
import com.pongbot.controller.model.SpinInfo
import com.pongbot.controller.model.SpinKind
import com.pongbot.controller.robot.Commands
import com.pongbot.controller.robot.Wheel
import com.pongbot.controller.ui.PongbotActions
import com.pongbot.controller.ui.UiState
import com.pongbot.controller.ui.components.InfoRow
import com.pongbot.controller.ui.components.SectionCard
import com.pongbot.controller.ui.components.SectionLabel
import com.pongbot.controller.ui.components.SpinView
import com.pongbot.controller.ui.components.StatusDot
import com.pongbot.controller.ui.components.formatLevel
import com.pongbot.controller.ui.components.formatPercent
import com.pongbot.controller.ui.components.formatSeconds
import com.pongbot.controller.ui.components.formatSteps
import com.pongbot.controller.ui.components.pongChipColors
import com.pongbot.controller.ui.theme.Pong
import com.pongbot.controller.ui.theme.PongIcons
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun ShotsScreen(state: UiState, actions: PongbotActions, padding: PaddingValues) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SpinCard(state)
        WheelsCard(state, actions)
        HeightCard(state, actions)
        ShotPresetsCard(state, actions)
    }
}

@Composable
private fun SpinCard(state: UiState) {
    val top = state.robot.topWheel
    val bottom = state.robot.bottomWheel
    val spin = SpinInfo.of(top, bottom)
    val spinColor = when (spin.kind) {
        SpinKind.TOPSPIN -> Pong.Topspin
        SpinKind.BACKSPIN -> Pong.Backspin
        SpinKind.NONE -> Pong.TextMuted
    }
    SectionCard(title = "Spin", subtitle = "The faster wheel decides the spin", icon = PongIcons.Spin) {
        SpinView(top, bottom, Modifier.fillMaxWidth().height(190.dp))
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(
                label = "Spin",
                value = if (spin.kind == SpinKind.NONE) "None" else spin.kind.label,
                detail = if (spin.kind == SpinKind.NONE) "Wheels at the same speed" else "${(spin.spin * 100).roundToInt()}% wheel difference",
                color = spinColor,
                modifier = Modifier.weight(1f),
            )
            StatTile(
                label = "Ball speed",
                value = "${(spin.speed * 100).roundToInt()}%",
                detail = if (top == 0 && bottom == 0) "Wheels are off" else "Average of both wheels",
                color = Pong.Text,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, detail: String, color: Color, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = Pong.CardHigh) {
        Column(Modifier.padding(12.dp)) {
            SectionLabel(label)
            Text(value, style = MaterialTheme.typography.titleLarge, color = color)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
        }
    }
}

@Composable
private fun WheelsCard(state: UiState, actions: PongbotActions) {
    val reverse = state.robot.status.supportsReverseWheels
    SectionCard(
        title = "Launcher wheels",
        subtitle = if (reverse) "Left of the middle turns a wheel backwards, for stronger spin" else "Speed of each wheel",
        icon = PongIcons.Speed,
    ) {
        val enabled = !state.needsCalibration
        WheelControl(Wheel.TOP, "Top wheel", state.robot.topWheel, reverse, enabled, actions)
        Spacer(Modifier.height(10.dp))
        WheelControl(Wheel.BOTTOM, "Bottom wheel", state.robot.bottomWheel, reverse, enabled, actions)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = actions::swapWheels, enabled = enabled, modifier = Modifier.weight(1f)) {
                Icon(PongIcons.Swap, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Swap spin")
            }
            FilledTonalButton(onClick = actions::stopWheels, modifier = Modifier.weight(1f)) {
                Icon(PongIcons.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Stop wheels")
            }
        }
        if (!reverse) {
            Spacer(Modifier.height(10.dp))
            InfoRow("Running a wheel backwards needs firmware 3.5.0 or newer.")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WheelControl(wheel: Wheel, title: String, pwm: Int, reverse: Boolean, enabled: Boolean, actions: PongbotActions) {
    Surface(shape = RoundedCornerShape(16.dp), color = Pong.CardHigh) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(
                    when {
                        pwm > 0 -> Pong.Green
                        pwm < 0 -> Pong.Red
                        else -> Pong.Outline
                    },
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text(
                        when {
                            pwm > 0 -> "Forwards · ${formatPercent(pwm)}"
                            pwm < 0 -> "Backwards · ${formatPercent(-pwm)}"
                            else -> "Stopped"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Pong.TextMuted,
                    )
                }
                PwmStepper(
                    pwm = pwm,
                    min = if (reverse) -Commands.PWM_MAX else 0,
                    enabled = enabled,
                    onChange = { actions.setWheel(wheel, it, finished = true) },
                )
            }
            val color = if (pwm < 0) Pong.Red else Pong.Orange
            Slider(
                value = pwm.toFloat(),
                onValueChange = { actions.setWheel(wheel, it.roundToInt(), finished = false) },
                onValueChangeFinished = { actions.setWheel(wheel, pwm, finished = true) },
                enabled = enabled,
                valueRange = (if (reverse) -Commands.PWM_MAX.toFloat() else 0f)..Commands.PWM_MAX.toFloat(),
                colors = SliderDefaults.colors(thumbColor = color),
                track = { sliderState -> ZeroCenteredTrack(sliderState, color) },
            )
            if (reverse) {
                Box(Modifier.fillMaxWidth()) {
                    Text("Backwards", style = MaterialTheme.typography.labelSmall, color = Pong.TextMuted, modifier = Modifier.align(Alignment.CenterStart))
                    Text("0", style = MaterialTheme.typography.labelSmall, color = Pong.TextMuted, modifier = Modifier.align(Alignment.Center))
                    Text("Forwards", style = MaterialTheme.typography.labelSmall, color = Pong.TextMuted, modifier = Modifier.align(Alignment.CenterEnd))
                }
            }
            if (pwm != 0 && abs(pwm) <= Commands.KICK_UP_TO) {
                // About 500 is the least that starts a wheel by itself, so the firmware kicks slow ones
                Text(
                    "From standstill it starts at ${Commands.KICK_PWM} for ${formatSeconds(Commands.KICK_MS / 1000.0).replace(' ', '\u00a0')}, then runs at ${abs(pwm)}.",
                    style = MaterialTheme.typography.labelSmall,
                    color = Pong.TextMuted,
                )
            }
        }
    }
}

/** The slider's track, filled from 0 to the value: forwards to the right, backwards to the left. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ZeroCenteredTrack(state: SliderState, color: Color) {
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        val range = state.valueRange
        val span = range.endInclusive - range.start
        fun x(value: Float) = size.width * (value - range.start) / span
        val y = size.height / 2f
        drawLine(Pong.CardHighest, Offset(0f, y), Offset(size.width, y), strokeWidth = size.height, cap = StrokeCap.Round)
        val zero = x(0f.coerceIn(range.start, range.endInclusive))
        drawLine(color, Offset(zero, y), Offset(x(state.value), y), strokeWidth = size.height, cap = StrokeCap.Round)
        if (range.start < 0f) drawCircle(Pong.TextMuted, radius = size.height * 0.3f, center = Offset(zero, y))
    }
}

/** - and + in steps of 25, for exact settings such as B750. */
@Composable
private fun PwmStepper(pwm: Int, min: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        JogButton(PongIcons.Minus, "Slower", size = 36, enabled = enabled) { onChange((pwm - FINE_STEP).coerceAtLeast(min)) }
        Text(
            "$pwm",
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 58.dp),
        )
        JogButton(Icons.Default.Add, "Faster", size = 36, enabled = enabled) { onChange((pwm + FINE_STEP).coerceAtMost(Commands.PWM_MAX)) }
    }
}

@Composable
private fun HeightCard(state: UiState, actions: PongbotActions) {
    val robot = state.robot
    SectionCard(title = "Height", subtitle = "Tilt sets how high the ball flies", icon = PongIcons.Aim) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(formatSteps(robot.tiltSteps) + " steps", style = MaterialTheme.typography.headlineSmall)
                Text(formatLevel(state.tiltAboveLevel), style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
            }
            JogButton(Icons.Default.KeyboardArrowDown, "Tilt down", enabled = !state.needsCalibration) { actions.jogTilt(-1) }
            Spacer(Modifier.width(10.dp))
            JogButton(Icons.Default.KeyboardArrowUp, "Tilt up", enabled = !state.needsCalibration) { actions.jogTilt(1) }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Step", style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
            TILT_STEPS.forEach { steps ->
                FilterChip(
                    selected = state.tiltJog == steps,
                    onClick = { actions.setTiltJog(steps) },
                    label = { Text("$steps") },
                    colors = pongChipColors(),
                )
            }
            Spacer(Modifier.weight(1f))
            val level = (state.calibration.tilt.levelSteps * robot.stepMode / 8.0).toLong()
            TextButton(onClick = actions::tiltToLevel, enabled = !state.needsCalibration && robot.tiltSteps != level) { Text("Level") }
        }
    }
}

@Composable
fun JogButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, size: Int = 52, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(size.dp),
        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Pong.CardHighest, contentColor = Pong.Text),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size((size * 0.55f).dp))
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ShotPresetsCard(state: UiState, actions: PongbotActions) {
    var saving by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ShotPreset?>(null) }
    SectionCard(
        title = "Shots",
        subtitle = "Tap to set the wheels and height. Long-press one of yours to delete it.",
        icon = PongIcons.Save,
        action = {
            TextButton(onClick = { saving = true }) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Save")
            }
        },
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 2) {
            state.shotPresets.forEach { shot ->
                val active = shot.top == state.robot.topWheel && shot.bottom == state.robot.bottomWheel &&
                    (shot.tilt == null || shot.tilt.toLong() == state.robot.tiltSteps)
                val color = when (shot.spin.kind) {
                    SpinKind.TOPSPIN -> Pong.Topspin
                    SpinKind.BACKSPIN -> Pong.Backspin
                    SpinKind.NONE -> Pong.TextMuted
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (active) color.copy(alpha = 0.16f) else Pong.CardHigh,
                    border = if (active) BorderStroke(1.5.dp, color) else null,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .combinedClickable(
                            onClick = { actions.applyShot(shot) },
                            onLongClick = { if (!shot.builtIn) deleting = shot },
                        ),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(color, size = 8.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(shot.name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                            if (active) Icon(Icons.Default.Check, contentDescription = "In use", tint = color, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Top ${shot.top} · Bottom ${shot.bottom}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Pong.Text,
                        )
                        Text(
                            (shot.tilt?.let { "Tilt ${formatSteps(it.toLong())}" } ?: "Keeps the height") +
                                if (shot.tested) " · tested" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = Pong.TextMuted,
                        )
                    }
                }
            }
        }
    }
    if (saving) {
        NameDialog(
            title = "Save this shot",
            initial = "${SpinInfo.of(state.robot.topWheel, state.robot.bottomWheel).kind.label} ${state.robot.topWheel}/${state.robot.bottomWheel}",
            onDismiss = { saving = false },
            onSave = {
                actions.saveShotPreset(it)
                saving = false
            },
        )
    }
    deleting?.let { shot ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"${shot.name}\"?") },
            confirmButton = {
                TextButton(onClick = {
                    actions.deleteShotPreset(shot)
                    deleting = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

private const val FINE_STEP = 25
private val TILT_STEPS = listOf(10, 50, 100)
