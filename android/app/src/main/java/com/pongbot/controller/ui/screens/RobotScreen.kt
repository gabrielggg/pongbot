package com.pongbot.controller.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pongbot.controller.robot.Axis
import com.pongbot.controller.robot.Commands
import com.pongbot.controller.robot.FeedingMode
import com.pongbot.controller.robot.Geometry
import com.pongbot.controller.ui.PongbotActions
import com.pongbot.controller.ui.UiState
import com.pongbot.controller.ui.components.InfoRow
import com.pongbot.controller.ui.components.SectionCard
import com.pongbot.controller.ui.components.StatusDot
import com.pongbot.controller.ui.components.ValueRow
import com.pongbot.controller.ui.components.formatMs
import com.pongbot.controller.ui.theme.Pong
import com.pongbot.controller.ui.theme.PongIcons
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun RobotScreen(state: UiState, actions: PongbotActions, padding: PaddingValues) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        StatusCard(state, actions)
        TurretSpeedCard(state, actions)
        PanTiltSpeedCard(state, actions)
        StepModeCard(state, actions)
        DirectionsCard(state, actions)
        SaveCard(state, actions)
    }
}

@Composable
private fun StatusCard(state: UiState, actions: PongbotActions) {
    val status = state.robot.status
    SectionCard(
        title = "Robot",
        subtitle = if (state.connected) state.link.name else "Not connected",
        icon = Icons.Default.Settings,
        action = {
            TextButton(onClick = actions::refreshStatus, enabled = state.connected) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Refresh")
            }
        },
    ) {
        ValueRow("Firmware", status.firmwareVersion ?: "—")
        HorizontalDivider(color = Pong.CardHighest)
        ValueRow(
            "Ball switch",
            when (status.switchPressed) {
                true -> "Pressed"
                false -> "Released"
                null -> "—"
            },
            leading = status.switchPressed?.let { { StatusDot(if (it) Pong.Amber else Pong.Green, size = 8.dp) } },
        )
        status.switchPresses?.let { presses ->
            HorizontalDivider(color = Pong.CardHighest)
            ValueRow(
                "Switch presses since power-on",
                when (status.switchRestsHigh) {
                    true -> "$presses · rests HIGH"
                    false -> "$presses · rests LOW"
                    null -> "$presses"
                },
            )
        }
        HorizontalDivider(color = Pong.CardHighest)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Stepper motors", style = MaterialTheme.typography.bodyMedium, color = Pong.TextMuted)
                Text("Off lets you turn pan, tilt and the turret by hand", style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
            }
            Switch(
                checked = status.driversEnabled ?: true,
                onCheckedChange = actions::setDriversEnabled,
                enabled = state.connected,
                colors = SwitchDefaults.colors(checkedTrackColor = Pong.Orange),
            )
        }
        HorizontalDivider(color = Pong.CardHighest)
        ValueRow(
            "Feeding",
            when (state.robot.run.mode) {
                FeedingMode.OFF -> "Off"
                FeedingMode.AT_POSITION -> "At one spot (x)"
                FeedingMode.PROGRAM -> "Ball program"
            },
        )
        ValueRow("Wheels (top / bottom)", "${state.robot.topWheel} / ${state.robot.bottomWheel}")
        status.ballsFired?.let { ValueRow("Balls fired (last report)", "$it") }
        Spacer(Modifier.height(6.dp))
        InfoRow("Refresh asks the robot for a report. Its motors pause for about a second while it answers.")
    }
}

@Composable
private fun TurretSpeedCard(state: UiState, actions: PongbotActions) {
    val current = state.robot.turretSpeed
    var speed by remember(current) { mutableFloatStateOf(current.toFloat()) }
    val turning = Geometry.turningMs(speed.toDouble())
    SectionCard(title = "Turret speed", subtitle = "How fast the turret turns to bring the next ball", icon = PongIcons.Speed) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${speed.roundToInt()}", style = MaterialTheme.typography.displaySmall)
            Text(" mm/s", style = MaterialTheme.typography.titleMedium, color = Pong.TextMuted, modifier = Modifier.padding(bottom = 6.dp))
            Spacer(Modifier.weight(1f))
            Text(
                String.format(Locale.US, "%.2f turns/s", Geometry.turretTurnsPerSecond(speed.toDouble())),
                style = MaterialTheme.typography.bodyMedium,
                color = Pong.OrangeSoft,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        Slider(
            value = speed,
            onValueChange = { speed = (it / 5).roundToInt() * 5f },
            onValueChangeFinished = { if (speed.toDouble() != current) actions.setMaxSpeed(Axis.TURRET, speed.toDouble()) },
            valueRange = 40f..200f,
            enabled = state.connected,
            colors = SliderDefaults.colors(thumbColor = Pong.Orange, activeTrackColor = Pong.Orange, inactiveTrackColor = Pong.CardHighest),
        )
        ValueRow("Turning time per ball", formatMs(turning))
        ValueRow("Fastest rate", "${(60000 / turning).roundToInt()} balls/min")
        Spacer(Modifier.height(4.dp))
        InfoRow(
            "100 mm/s keeps the motor near full torque. Faster saves little time: each ball is a short move that's mostly speeding up.",
        )
        if (speed.roundToInt() != Geometry.DEFAULT_TURRET_SPEED.roundToInt()) {
            TextButton(onClick = { actions.setMaxSpeed(Axis.TURRET, Geometry.DEFAULT_TURRET_SPEED) }, enabled = state.connected) {
                Text("Back to 100 mm/s")
            }
        }
    }
}

@Composable
private fun PanTiltSpeedCard(state: UiState, actions: PongbotActions) {
    SectionCard(title = "Pan and tilt speed", subtitle = "2000 °/s means as fast as the Nano can step", icon = PongIcons.Aim) {
        SpeedSlider("Pan", state.robot.status.panMaxSpeed ?: 2000.0, state.connected) { actions.setMaxSpeed(Axis.PAN, it) }
        SpeedSlider("Tilt", state.robot.status.tiltMaxSpeed ?: 2000.0, state.connected) { actions.setMaxSpeed(Axis.TILT, it) }
    }
}

@Composable
private fun SpeedSlider(label: String, current: Double, enabled: Boolean, onSet: (Double) -> Unit) {
    var value by remember(current) { mutableFloatStateOf(current.toFloat().coerceIn(10f, 2000f)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Text("${value.roundToInt()} °/s", style = MaterialTheme.typography.bodyMedium, color = Pong.TextMuted)
    }
    Slider(
        value = value,
        onValueChange = { value = (it / 10).roundToInt() * 10f },
        onValueChangeFinished = { if (value.toDouble() != current) onSet(value.toDouble()) },
        valueRange = 10f..2000f,
        enabled = enabled,
        colors = SliderDefaults.colors(thumbColor = Pong.Orange, activeTrackColor = Pong.Orange, inactiveTrackColor = Pong.CardHighest),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StepModeCard(state: UiState, actions: PongbotActions) {
    SectionCard(title = "Pan and tilt step mode", subtitle = "Finer steps are smoother; the turret always uses full steps", icon = PongIcons.Aim) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            Commands.STEP_MODES.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = state.robot.stepMode == mode,
                    onClick = { actions.setStepMode(mode) },
                    enabled = state.connected,
                    shape = SegmentedButtonDefaults.itemShape(index, Commands.STEP_MODES.size),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = Pong.Orange.copy(alpha = 0.22f),
                        activeContentColor = Pong.OrangeSoft,
                    ),
                ) {
                    Text(if (mode == 1) "Full" else "1/$mode")
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        InfoRow("1/8 is the default. Change it while pan and tilt are still.")
    }
}

@Composable
private fun DirectionsCard(state: UiState, actions: PongbotActions) {
    val status = state.robot.status
    SectionCard(title = "Directions", subtitle = "Turn one on if a motor goes the wrong way", icon = PongIcons.Swap) {
        DirectionSwitch("Reverse pan", "Swaps left and right", status.invertPan ?: false, state.connected) { actions.setInverted(Axis.PAN, it) }
        DirectionSwitch("Reverse tilt", "Swaps up and down", status.invertTilt ?: false, state.connected) { actions.setInverted(Axis.TILT, it) }
        DirectionSwitch("Reverse turret", "If the turret turns the wrong way", status.invertTurret ?: false, state.connected) { actions.setInverted(Axis.TURRET, it) }
    }
}

@Composable
private fun DirectionSwitch(title: String, detail: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled, colors = SwitchDefaults.colors(checkedTrackColor = Pong.Orange))
    }
}

@Composable
private fun SaveCard(state: UiState, actions: PongbotActions) {
    SectionCard(
        title = "Keep these settings",
        subtitle = "Speeds, step mode and directions are lost at power-off unless you save them on the robot",
        icon = PongIcons.Save,
    ) {
        Button(
            onClick = actions::saveSettings,
            enabled = state.connected,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Pong.Orange),
        ) {
            Icon(PongIcons.Save, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Save on the robot")
        }
    }
}
