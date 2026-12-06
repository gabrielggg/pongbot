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
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pongbot.controller.robot.FeedingMode
import com.pongbot.controller.robot.Geometry
import com.pongbot.controller.ui.PongbotActions
import com.pongbot.controller.ui.UiState
import com.pongbot.controller.ui.components.InfoRow
import com.pongbot.controller.ui.components.SectionCard
import com.pongbot.controller.ui.components.StatusDot
import com.pongbot.controller.ui.components.formatDegrees
import com.pongbot.controller.ui.components.levelWord
import com.pongbot.controller.ui.components.formatSeconds
import com.pongbot.controller.ui.components.formatSteps
import com.pongbot.controller.ui.components.pongChipColors
import com.pongbot.controller.ui.theme.Pong
import com.pongbot.controller.ui.theme.PongIcons
import java.util.Locale

@Composable
fun AimScreen(state: UiState, actions: PongbotActions, padding: PaddingValues) {
    var confirmHome by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (state.robot.run.mode == FeedingMode.PROGRAM) {
            InfoRow("A drill is running: moving pan here ends it.", icon = Icons.Default.Warning, color = Pong.Amber)
        }
        val stepsPerDegree = Geometry.panStepsPerDegree(state.robot.stepMode)
        AxisCard(
            title = "Pan",
            subtitle = String.format(
                Locale.US,
                "Left and right of home, the table's center line. The drill's sides are ±%d steps (±%.1f°).",
                Geometry.SIDE_STEPS,
                Geometry.SIDE_STEPS / stepsPerDegree,
            ),
            icon = PongIcons.Aim,
            steps = state.robot.panSteps,
            headline = formatDegrees(state.robot.panDegrees),
            detail = "${formatSteps(state.robot.panSteps)} steps from home",
            decreaseIcon = PongIcons.ChevronLeft,
            increaseIcon = PongIcons.ChevronRight,
            decreaseLabel = "Pan left",
            increaseLabel = "Pan right",
            jog = state.panJog,
            jogChoices = PAN_STEPS,
            stepNote = String.format(Locale.US, "1 step ≈ %.3f°", 1 / stepsPerDegree),
            onJog = actions::jogPan,
            onJogSize = actions::setPanJog,
            onHome = actions::panToHome,
            enabled = !state.needsCalibration,
        )
        AxisCard(
            title = "Tilt",
            subtitle = "Up and down: sets how high the ball flies. 0° is level, at t${state.calibration.tilt.levelSteps}.",
            icon = PongIcons.Aim,
            steps = state.robot.tiltSteps,
            headline = formatDegrees(state.tiltAboveLevel),
            detail = "${formatSteps(state.robot.tiltSteps)} steps from home · ${levelWord(state.tiltAboveLevel)}",
            decreaseIcon = Icons.Default.KeyboardArrowDown,
            increaseIcon = Icons.Default.KeyboardArrowUp,
            decreaseLabel = "Tilt down",
            increaseLabel = "Tilt up",
            jog = state.tiltJog,
            jogChoices = TILT_JOG_STEPS,
            stepNote = String.format(Locale.US, "1 step ≈ %.3f°", 1 / state.tiltStepsPerDegree),
            onJog = actions::jogTilt,
            onJogSize = actions::setTiltJog,
            onHome = actions::tiltToHome,
            enabled = !state.needsCalibration,
        )
        SectionCard(
            title = "Home",
            subtitle = if (state.robot.homeSet) {
                "Calibrated: pan and tilt count from home"
            } else {
                "Not calibrated: nothing moves until the robot is put at home and calibrated"
            },
            icon = PongIcons.Home,
        ) {
            OutlinedButton(onClick = { confirmHome = true }, enabled = state.connected, modifier = Modifier.fillMaxWidth()) {
                Text(if (state.robot.homeSet) "Calibrate again" else "Calibrate")
            }
        }
        FeedHereCard(state, actions)
    }
    if (confirmHome) {
        AlertDialog(
            onDismissRequest = { confirmHome = false },
            title = { Text("Is the robot at home?") },
            text = {
                Text(
                    "Put it there by hand first: the gun resting on its stop, pointing straight down the middle of the table. " +
                        "Pan and tilt then count from there, and anything running stops.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    actions.calibrate()
                    confirmHome = false
                }) { Text("Calibrate") }
            },
            dismissButton = { TextButton(onClick = { confirmHome = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AxisCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    steps: Long,
    headline: String,
    detail: String,
    decreaseIcon: ImageVector,
    increaseIcon: ImageVector,
    decreaseLabel: String,
    increaseLabel: String,
    jog: Int,
    jogChoices: List<Int>,
    stepNote: String,
    onJog: (Int) -> Unit,
    onJogSize: (Int) -> Unit,
    onHome: () -> Unit,
    enabled: Boolean,
) {
    SectionCard(title = title, subtitle = subtitle, icon = icon) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            JogButton(decreaseIcon, decreaseLabel, size = 64, enabled = enabled) { onJog(-1) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(headline, style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted, textAlign = TextAlign.Center)
            }
            JogButton(increaseIcon, increaseLabel, size = 64, enabled = enabled) { onJog(1) }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            jogChoices.forEach { choice ->
                FilterChip(selected = jog == choice, onClick = { onJogSize(choice) }, label = { Text("$choice") }, colors = pongChipColors())
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onHome, enabled = enabled && steps != 0L) { Text("To home") }
        }
        Text(stepNote, style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
    }
}

@Composable
private fun FeedHereCard(state: UiState, actions: PongbotActions) {
    val run = state.robot.run
    val feeding = run.mode == FeedingMode.AT_POSITION
    val turningMs = Geometry.turningMs(state.robot.turretSpeed)
    val seconds = state.feedPauseMs / 1000.0
    SectionCard(
        title = "Feed here",
        subtitle = "Balls at this position, with a pause after each one",
        icon = PongIcons.Speed,
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(String.format(Locale.US, "%.1f", seconds), style = MaterialTheme.typography.displaySmall)
            Text(" s pause", style = MaterialTheme.typography.titleMedium, color = Pong.TextMuted, modifier = Modifier.padding(bottom = 6.dp))
            Spacer(Modifier.weight(1f))
            Text(
                "a ball every ${formatSeconds(seconds + turningMs / 1000)}",
                style = MaterialTheme.typography.bodyMedium,
                color = Pong.OrangeSoft,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        Slider(
            value = seconds.toFloat().coerceIn(0.1f, 10f),
            onValueChange = { actions.setFeedPause((it * 1000).toInt()) },
            valueRange = 0.1f..10f,
            colors = SliderDefaults.colors(thumbColor = Pong.Orange, activeTrackColor = Pong.Orange, inactiveTrackColor = Pong.CardHighest),
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (feeding) {
                StatusDot(Pong.Green, pulsing = true)
                Spacer(Modifier.width(8.dp))
                Text("${run.balls} ${if (run.balls == 1) "ball" else "balls"} fired", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Button(
                    onClick = actions::stopFeeding,
                    colors = ButtonDefaults.buttonColors(containerColor = Pong.Red, contentColor = Color(0xFF3B0000)),
                ) {
                    Icon(PongIcons.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Stop")
                }
            } else {
                Text(
                    if (run.mode == FeedingMode.PROGRAM) "Stops the drill and feeds here" else "Uses the wheels as they are set",
                    style = MaterialTheme.typography.bodySmall,
                    color = Pong.TextMuted,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = actions::startFeeding, enabled = state.canMove, colors = ButtonDefaults.buttonColors(containerColor = Pong.Orange)) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Feed")
                }
            }
        }
    }
}

private val PAN_STEPS = listOf(10, 50, 100, 400)
private val TILT_JOG_STEPS = listOf(10, 50, 100)
