package com.pongbot.controller.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pongbot.controller.model.DrillPreset
import com.pongbot.controller.model.SpinKind
import com.pongbot.controller.model.Table
import com.pongbot.controller.robot.FeedingMode
import com.pongbot.controller.robot.Geometry
import com.pongbot.controller.robot.Side
import com.pongbot.controller.ui.DrillMode
import com.pongbot.controller.ui.PongbotActions
import com.pongbot.controller.ui.TestPhase
import com.pongbot.controller.ui.UiState
import com.pongbot.controller.ui.components.CountStepper
import com.pongbot.controller.ui.components.InfoRow
import com.pongbot.controller.ui.components.SectionCard
import com.pongbot.controller.ui.components.SectionLabel
import com.pongbot.controller.ui.components.StatusDot
import com.pongbot.controller.ui.components.TableView
import com.pongbot.controller.ui.components.formatMs
import com.pongbot.controller.ui.components.formatSeconds
import com.pongbot.controller.ui.components.pongChipColors
import com.pongbot.controller.ui.theme.Pong
import com.pongbot.controller.ui.theme.PongIcons
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun DrillScreen(state: UiState, actions: PongbotActions, padding: PaddingValues, onConnect: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(padding)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ModeSwitch(state.drillMode, actions::setDrillMode)
            when (state.drillMode) {
                DrillMode.TARGETS -> TargetsContent(state, actions)
                DrillMode.ZONES -> {
                    TableCard(state, actions)
                    RhythmCard(
                        seconds = state.drill.secondsPerBall,
                        turningMs = state.robot.run.turningMs?.toDouble() ?: Geometry.turningMs(state.robot.turretSpeed),
                        onChange = actions::setSecondsPerBall,
                    )
                    ShotChoiceCard(state, actions)
                    DrillPresetsCard(state, actions)
                }
            }
        }
        RunBar(state, actions, onConnect, Modifier.align(Alignment.BottomCenter))
    }
}

/** Targets anywhere on the table (shot program) or the three zones (ball program). */
@Composable
private fun ModeSwitch(mode: DrillMode, onChange: (DrillMode) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        DrillMode.entries.forEachIndexed { index, item ->
            SegmentedButton(
                selected = mode == item,
                onClick = { onChange(item) },
                shape = SegmentedButtonDefaults.itemShape(index, DrillMode.entries.size),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = Pong.Orange.copy(alpha = 0.22f),
                    activeContentColor = Pong.OrangeSoft,
                    activeBorderColor = Pong.Orange.copy(alpha = 0.6f),
                    inactiveContainerColor = Pong.Card,
                    inactiveContentColor = Pong.TextMuted,
                    inactiveBorderColor = Pong.Outline,
                ),
                icon = {},
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(item.label, style = MaterialTheme.typography.labelLarge)
                    Text(
                        if (item == DrillMode.TARGETS) "Anywhere, any spin" else "Left, center, right",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (mode == item) Pong.OrangeSoft.copy(alpha = 0.8f) else Pong.TextMuted.copy(alpha = 0.8f),
                    )
                }
            }
        }
    }
}

@Composable
private fun TableCard(state: UiState, actions: PongbotActions) {
    val drill = state.drill
    SectionCard(
        title = "Where the balls go",
        subtitle = "Tap a zone to add a ball. Repeats until the turret is empty.",
        icon = PongIcons.Table,
    ) {
        TableView(
            drill = drill,
            run = state.robot.run,
            onZoneTap = actions::cycleCount,
            modifier = Modifier.fillMaxWidth().aspectRatio(1.05f),
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            Side.entries.forEach { side ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    SectionLabel(side.label)
                    Spacer(Modifier.height(4.dp))
                    CountStepper(value = drill.count(side), onChange = { actions.setCount(side, it) })
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        RoundPreview(state)
    }
}

/** One round in firing order, as small colored balls. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoundPreview(state: UiState) {
    val round = state.drill.round()
    Surface(shape = RoundedCornerShape(16.dp), color = Pong.CardHigh) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (round.isEmpty()) "No balls yet" else "${round.size} balls per round",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                if (round.isNotEmpty()) {
                    Text(
                        "about ${formatSeconds(round.size * state.drill.secondsPerBall)} a round",
                        style = MaterialTheme.typography.bodySmall,
                        color = Pong.TextMuted,
                    )
                }
            }
            if (round.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    round.forEach { side -> SideBall(side) }
                }
            }
        }
    }
}

@Composable
private fun SideBall(side: Side) {
    val color = when (side) {
        Side.LEFT -> Pong.Blue
        Side.CENTER -> Pong.Orange
        Side.RIGHT -> Pong.Green
    }
    Box(
        Modifier.size(22.dp).clip(CircleShape).background(color.copy(alpha = 0.22f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(side.label.take(1), style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun RhythmCard(seconds: Double, turningMs: Double, onChange: (Double) -> Unit) {
    val stopMs = Geometry.stopMs(seconds, turningMs)
    SectionCard(title = "Rhythm", subtitle = "How often a ball comes out", icon = PongIcons.Speed) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                String.format(Locale.US, "%.1f", seconds),
                style = MaterialTheme.typography.displaySmall,
                color = Pong.Text,
            )
            Text(" s per ball", style = MaterialTheme.typography.titleMedium, color = Pong.TextMuted, modifier = Modifier.padding(bottom = 6.dp))
            Spacer(Modifier.weight(1f))
            Text(
                "${Geometry.ballsPerMinute(seconds).roundToInt()} balls/min",
                style = MaterialTheme.typography.titleMedium,
                color = Pong.OrangeSoft,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        Slider(
            value = seconds.toFloat().coerceIn(SLIDER_MIN, SLIDER_MAX),
            onValueChange = { onChange(it.toDouble()) },
            valueRange = SLIDER_MIN..SLIDER_MAX,
            colors = SliderDefaults.colors(thumbColor = Pong.Orange, activeTrackColor = Pong.Orange, inactiveTrackColor = Pong.CardHighest),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RHYTHMS.forEach { (label, value) ->
                FilterChip(
                    selected = kotlin.math.abs(seconds - value) < 0.05,
                    onClick = { onChange(value) },
                    label = { Text(label) },
                    colors = pongChipColors(),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        TurretTiming(turningMs, stopMs, seconds)
    }
}

@Composable
private fun TurretTiming(turningMs: Double, stopMs: Double, seconds: Double) {
    Surface(shape = RoundedCornerShape(16.dp), color = Pong.CardHigh) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel("Each ball")
            // A bar split into the turret's turning time and its stop
            val total = (turningMs + stopMs).coerceAtLeast(1.0)
            Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))) {
                Box(Modifier.weight((turningMs / total).toFloat().coerceAtLeast(0.02f)).height(12.dp).background(Pong.Orange))
                if (stopMs > 0) Box(Modifier.weight((stopMs / total).toFloat()).height(12.dp).background(Pong.Blue.copy(alpha = 0.55f)))
            }
            Row {
                LegendDot(Pong.Orange, "Turret turns ${formatMs(turningMs)}", Modifier.weight(1f))
                LegendDot(Pong.Blue, "then waits ${formatMs(stopMs)}", Modifier.weight(1f))
            }
            if (seconds * 1000 < turningMs) {
                InfoRow(
                    "Faster than the turret can go: about ${formatMs(turningMs)} per ball is the fastest.",
                    icon = Icons.Default.Warning,
                    color = Pong.Amber,
                )
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        StatusDot(color, size = 8.dp)
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
    }
}

@Composable
private fun ShotChoiceCard(state: UiState, actions: PongbotActions) {
    SectionCard(title = "Spin", subtitle = "Set up the wheels when the drill starts", icon = PongIcons.Spin) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(
                    selected = state.drillShot == null,
                    onClick = { actions.setDrillShot(null) },
                    label = { Text("Keep wheels as they are") },
                    colors = pongChipColors(),
                )
            }
            items(state.shotPresets, key = { it.name }) { shot ->
                val color = when (shot.spin.kind) {
                    SpinKind.TOPSPIN -> Pong.Topspin
                    SpinKind.BACKSPIN -> Pong.Backspin
                    SpinKind.NONE -> Pong.TextMuted
                }
                FilterChip(
                    selected = state.drillShot == shot.name,
                    onClick = { actions.setDrillShot(shot.name) },
                    label = { Text(shot.name) },
                    leadingIcon = { StatusDot(color, size = 8.dp) },
                    colors = pongChipColors(),
                )
            }
        }
        if (state.drillShot == null && state.connected && state.robot.wheelsOff) {
            Spacer(Modifier.height(10.dp))
            InfoRow(
                "The launcher wheels are off. Pick a spin, or start them in the Spin tab, so the balls fly.",
                icon = Icons.Default.Warning,
                color = Pong.Amber,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrillPresetsCard(state: UiState, actions: PongbotActions) {
    var saving by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<DrillPreset?>(null) }
    SectionCard(
        title = "Drills",
        subtitle = "Tap to load. Long-press one of yours to delete it.",
        icon = PongIcons.Save,
        action = { TextButton(onClick = { saving = true }) { Text("Save") } },
    ) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(state.drillPresets, key = { (if (it.builtIn) "b:" else "u:") + it.name }) { preset ->
                val selected = preset.program == state.drill
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (selected) Pong.Orange.copy(alpha = 0.18f) else Pong.CardHigh,
                    border = if (selected) androidx.compose.foundation.BorderStroke(1.5.dp, Pong.Orange) else null,
                    modifier = Modifier
                        .width(128.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .combinedClickable(
                            onClick = { actions.loadDrillPreset(preset) },
                            onLongClick = { if (!preset.builtIn) deleting = preset },
                        ),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(preset.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${preset.program.left} · ${preset.program.center} · ${preset.program.right}",
                            style = MaterialTheme.typography.titleMedium,
                            color = Pong.OrangeSoft,
                        )
                        Text(
                            "every ${formatSeconds(preset.program.secondsPerBall)}",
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
            title = "Save this drill",
            initial = "${state.drill.left}-${state.drill.center}-${state.drill.right} every ${formatSeconds(state.drill.secondsPerBall)}",
            onDismiss = { saving = false },
            onSave = {
                actions.saveDrillPreset(it)
                saving = false
            },
        )
    }
    deleting?.let { preset ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"${preset.name}\"?") },
            confirmButton = {
                TextButton(onClick = {
                    actions.deleteDrillPreset(preset)
                    deleting = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it.take(32) }, label = { Text("Name") }, singleLine = true)
        },
        confirmButton = { TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Start / stop, with what the robot is doing right now. */
@Composable
private fun RunBar(state: UiState, actions: PongbotActions, onConnect: () -> Unit, modifier: Modifier = Modifier) {
    val phase = runPhase(state)
    val targets = state.drillMode == DrillMode.TARGETS
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        shape = RoundedCornerShape(28.dp),
        color = Pong.CardHighest,
        shadowElevation = 12.dp,
    ) {
        Row(Modifier.padding(start = 20.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            AnimatedContent(targetState = phase, label = "runBar", modifier = Modifier.weight(1f)) { shown ->
                Column {
                    val (title, detail) = runText(state, shown)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        runDot(shown)?.let { color ->
                            StatusDot(color, pulsing = true)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val apply = if (targets) state.targetsChangedWhileRunning else state.drillChangedWhileRunning
            if (apply) {
                TextButton(onClick = if (targets) actions::applyTargetChanges else actions::applyDrillChanges) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Apply")
                }
            }
            when (phase) {
                RunPhase.NOT_CONNECTED -> Button(onClick = onConnect) { Text("Connect") }
                RunPhase.NOT_CALIBRATED -> Button(onClick = actions::calibrate, colors = ButtonDefaults.buttonColors(containerColor = Pong.Orange)) {
                    Text("Calibrate")
                }
                RunPhase.READY -> Button(
                    onClick = if (targets) actions::startTargets else actions::startDrill,
                    enabled = if (targets) state.targets.targets.isNotEmpty() else state.drill.total > 0,
                    colors = ButtonDefaults.buttonColors(containerColor = Pong.Orange),
                    contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Start")
                }
                RunPhase.TESTING, RunPhase.MARKING -> OutlinedButton(onClick = actions::cancelTest) {
                    Text(if (phase == RunPhase.MARKING) "Skip" else "Cancel")
                }
                RunPhase.SENDING, RunPhase.SPINNING_UP, RunPhase.PROGRAM, RunPhase.SHOTS -> StopButton(actions::stopProgram)
                RunPhase.FEEDING -> StopButton(actions::stopFeeding)
            }
        }
    }
}

@Composable
private fun StopButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = Pong.Red, contentColor = Color(0xFF3B0000)),
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
    ) {
        Icon(PongIcons.Stop, contentDescription = null)
        Spacer(Modifier.width(6.dp))
        Text("Stop")
    }
}

private enum class RunPhase { NOT_CONNECTED, NOT_CALIBRATED, READY, SENDING, TESTING, MARKING, SPINNING_UP, PROGRAM, SHOTS, FEEDING }

private fun runPhase(state: UiState): RunPhase = when {
    !state.connected -> RunPhase.NOT_CONNECTED
    state.needsCalibration -> RunPhase.NOT_CALIBRATED
    state.test?.phase == TestPhase.MARKING -> RunPhase.MARKING
    state.test != null -> RunPhase.TESTING
    state.upload != null -> RunPhase.SENDING
    state.spinningUp -> RunPhase.SPINNING_UP
    state.robot.run.isShotProgram -> RunPhase.SHOTS
    state.robot.run.mode == FeedingMode.PROGRAM -> RunPhase.PROGRAM
    state.robot.run.mode == FeedingMode.AT_POSITION -> RunPhase.FEEDING
    else -> RunPhase.READY
}

private fun runDot(phase: RunPhase): Color? = when (phase) {
    RunPhase.SENDING, RunPhase.TESTING, RunPhase.SPINNING_UP -> Pong.Amber
    RunPhase.MARKING -> Pong.Amber
    RunPhase.PROGRAM, RunPhase.SHOTS, RunPhase.FEEDING -> Pong.Green
    RunPhase.NOT_CONNECTED, RunPhase.NOT_CALIBRATED, RunPhase.READY -> null
}

private fun runText(state: UiState, phase: RunPhase): Pair<String, String> {
    val run = state.robot.run
    return when (phase) {
        RunPhase.NOT_CONNECTED -> "Not connected" to "Connect to the robot, or try the demo"
        RunPhase.NOT_CALIBRATED -> "Not calibrated" to "Put the robot at home first"
        RunPhase.READY -> if (state.drillMode == DrillMode.TARGETS) {
            val program = state.targets
            if (program.targets.isEmpty()) {
                "Ready" to "Tap the table to add targets"
            } else {
                "Ready" to "${program.targets.size} targets · ${program.ballsPerRound} balls  every ${formatSeconds(program.secondsPerBall)}"
            }
        } else {
            "Ready" to "${state.drill.left} · ${state.drill.center} · ${state.drill.right}  every ${formatSeconds(state.drill.secondsPerBall)}" +
                (state.drillShot?.let { "  ·  $it" } ?: "")
        }
        RunPhase.SENDING -> "Sending the program" to state.upload.let { "Step ${(it?.sent ?: 0) + 1} of ${it?.total ?: 1}" }
        RunPhase.TESTING -> "Test ball" to "Aiming, then firing one ball"
        RunPhase.MARKING -> "Where did it land?" to "Tap the spot on the table"
        RunPhase.SPINNING_UP -> "Spinning up the wheels" to "The drill starts in a moment"
        RunPhase.PROGRAM -> (if (run.balls == 0) "Starting" else ballCount(run.balls)) to programDetail(state)
        RunPhase.SHOTS -> (if (run.balls == 0) "Aiming at target 1" else ballCount(run.balls)) to shotDetail(state)
        RunPhase.FEEDING -> "Feeding at one spot · ${run.balls}" to "Started from the Aim tab"
    }
}

private fun ballCount(balls: Int) = "$balls ${if (balls == 1) "ball" else "balls"}"

private fun programDetail(state: UiState): String {
    val run = state.robot.run
    val side = run.side ?: return "Moving to the first side"
    val next = run.nextSide
    val stop = run.stopMs?.let { "  ·  turret waits ${formatMs(it)}" } ?: ""
    return if (run.sideBall >= run.sideTotal && next != null && next != side) {
        "${side.label} done, next ${next.label}$stop"
    } else {
        "${side.label} ${run.sideBall}/${run.sideTotal}$stop"
    }
}

private fun shotDetail(state: UiState): String {
    val run = state.robot.run
    val shot = run.shot ?: return "Aiming at the first target"
    val name = state.targets.targets.getOrNull(shot - 1)?.let { " · ${Table.name(it.point)}" } ?: ""
    return if (run.balls == 0) "Target $shot$name" else "Target $shot$name · ball ${run.sideBall}/${run.sideTotal}"
}

private const val SLIDER_MIN = 0.4f
private const val SLIDER_MAX = 6f
private val RHYTHMS = listOf("Easy" to 3.0, "Steady" to 2.0, "Quick" to 1.2, "Fast" to 0.8)
