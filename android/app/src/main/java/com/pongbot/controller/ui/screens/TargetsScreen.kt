package com.pongbot.controller.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import com.pongbot.controller.model.AimModel
import com.pongbot.controller.model.AimWarning
import com.pongbot.controller.model.Calibration
import com.pongbot.controller.model.Landing
import com.pongbot.controller.model.Level
import com.pongbot.controller.model.SpinInfo
import com.pongbot.controller.model.SpinKind
import com.pongbot.controller.model.Table
import com.pongbot.controller.model.TablePoint
import com.pongbot.controller.model.Target
import com.pongbot.controller.model.TargetPreset
import com.pongbot.controller.model.TiltGeometry
import com.pongbot.controller.model.Wheels
import com.pongbot.controller.robot.Commands
import com.pongbot.controller.robot.Geometry
import com.pongbot.controller.ui.PongbotActions
import com.pongbot.controller.ui.TestPhase
import com.pongbot.controller.ui.UiState
import com.pongbot.controller.ui.components.CountStepper
import com.pongbot.controller.ui.components.InfoRow
import com.pongbot.controller.ui.components.MiniTargets
import com.pongbot.controller.ui.components.SectionCard
import com.pongbot.controller.ui.components.SectionLabel
import com.pongbot.controller.ui.components.StatusDot
import com.pongbot.controller.ui.components.TargetTable
import com.pongbot.controller.ui.components.formatDegrees
import com.pongbot.controller.ui.components.formatLevel
import com.pongbot.controller.ui.components.formatSeconds
import com.pongbot.controller.ui.components.formatSteps
import com.pongbot.controller.ui.components.pongChipColors
import com.pongbot.controller.ui.components.spinColor
import com.pongbot.controller.ui.theme.Pong
import com.pongbot.controller.ui.theme.PongIcons
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Targets anywhere on the player's half, each with its own spin and balls: a shot program. */
@Composable
fun TargetsContent(state: UiState, actions: PongbotActions) {
    TargetTableCard(state, actions)
    state.selected?.let { TargetEditorCard(state, it, actions) }
    SequenceCard(state, actions)
    RhythmCard(
        seconds = state.targets.secondsPerBall,
        turningMs = state.robot.run.turningMs?.toDouble() ?: Geometry.turningMs(state.robot.turretSpeed),
        onChange = actions::setTargetSecondsPerBall,
    )
    AimCard(state, actions)
    TargetPresetsCard(state, actions)
}

@Composable
private fun TargetTableCard(state: UiState, actions: PongbotActions) {
    val test = state.test
    val marking = test?.phase == TestPhase.MARKING
    SectionCard(
        title = if (marking) "Where did it land?" else "Where the balls go",
        subtitle = when {
            marking -> "Tap the spot where the test ball first hit the table"
            test != null -> "Firing a test ball"
            else -> "Tap to add a target, drag to move it"
        },
        icon = PongIcons.Target,
        action = {
            if (!marking) {
                FilterChip(
                    selected = state.snapToGrid,
                    onClick = { actions.setSnapToGrid(!state.snapToGrid) },
                    label = { Text("Grid") },
                    leadingIcon = { Icon(PongIcons.Grid, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    colors = pongChipColors(),
                )
            }
        },
    ) {
        // Test balls fired at the picked target, to show how close they came
        val picked = state.selected
        val landings = if (picked == null) {
            emptyList()
        } else {
            state.calibration.testsWith(picked.spin.wheels)
                .filter { t -> t.aimedAt?.let { hypot(it.depth - picked.point.depth, it.lateral - picked.point.lateral) < SAME_SPOT_M } == true }
                .takeLast(MAX_LANDINGS_SHOWN)
        }
        // How short the picked target's ball can go: its slowest ball just over the net
        val reach = picked?.let { state.aimModel.styleShortestDepth(it.style) }
        TargetTable(
            program = state.targets,
            gun = TablePoint(-state.calibration.behindEndLine, state.calibration.gunLateral),
            shortestReach = reach,
            selectedId = state.selectedTarget,
            showGrid = state.snapToGrid,
            run = state.robot.run,
            test = test,
            landings = landings,
            onAdd = actions::addTarget,
            onSelect = actions::selectTarget,
            onMove = actions::moveTarget,
            onMark = actions::markLanding,
            modifier = Modifier.fillMaxWidth().aspectRatio(0.8f),
        )
        Spacer(Modifier.height(10.dp))
        if (marking) {
            val padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = actions::markNet, contentPadding = padding, modifier = Modifier.weight(1f)) {
                    Text("In the net", maxLines = 1)
                }
                OutlinedButton(onClick = actions::markLong, contentPadding = padding, modifier = Modifier.weight(1f)) {
                    Text("Went long", maxLines = 1)
                }
                TextButton(onClick = actions::cancelTest, contentPadding = padding) { Text("Skip") }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Legend()
                Spacer(Modifier.weight(1f))
                TextButton(onClick = actions::clearTargets, enabled = state.targets.targets.isNotEmpty() && test == null) { Text("Clear") }
            }
        }
    }
}

@Composable
private fun Legend() {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(SpinKind.TOPSPIN, SpinKind.BACKSPIN, SpinKind.NONE).forEach { kind ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(spinColor(kind), size = 9.dp)
                Spacer(Modifier.width(5.dp))
                Text(kind.label, style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
            }
        }
    }
}

@Composable
private fun TargetEditorCard(state: UiState, target: Target, actions: PongbotActions) {
    val index = state.targets.targets.indexOf(target)
    val aim = state.aimModel.aim(target.point, state.spinFor(target), state.robot.stepMode)
    val styleShot = state.aimModel.styleShot(target.style, target.point)
    val busy = state.test != null || state.upload != null
    SectionCard(
        title = "Target ${index + 1} · ${Table.name(target.point)}",
        subtitle = Table.describe(target.point),
        action = {
            IconButton(onClick = { actions.selectTarget(null) }) { Icon(Icons.Default.Close, contentDescription = "Close") }
        },
    ) {
        SectionLabel("Ball")
        Spacer(Modifier.height(6.dp))
        val style = target.style
        PongSegments(
            labels = BALL_KINDS.map { it.label },
            selected = BALL_KINDS.indexOf(style.kind),
            onSelect = { actions.setTargetStyle(target.id, style.copy(kind = BALL_KINDS[it])) },
        )
        Spacer(Modifier.height(10.dp))
        SectionLabel("Level")
        Spacer(Modifier.height(6.dp))
        PongSegments(
            labels = Level.entries.map { it.label },
            selected = style.level.ordinal,
            onSelect = { actions.setTargetStyle(target.id, style.copy(level = Level.entries[it])) },
        )
        Spacer(Modifier.height(8.dp))
        styleShot?.let { shot ->
            Text(
                String.format(
                    Locale.US,
                    "For this spot: top wheel %d, bottom wheel %d, about %.1f\u00a0m\u2060/\u2060s, launched %.0f°\u00a0up.",
                    shot.top,
                    shot.bottom,
                    shot.speed,
                    shot.launchDeg,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = Pong.TextMuted,
            )
            if (!shot.reachable) {
                Spacer(Modifier.height(6.dp))
                InfoRow(
                    state.aimModel.styleShortestDepth(style)?.let { shortest ->
                        String.format(
                            Locale.US,
                            "Too close to the net for this ball: even its slowest comes down about %.2f m out, %.0f cm past the net. " +
                                "Move the target back%s.",
                            shortest,
                            (shortest - Table.NET) * 100,
                            if (style.kind == SpinKind.NONE) ", or pick topspin or backspin, which reach shorter" else "",
                        )
                    } ?: "Too close to the net for this ball. Move the target back.",
                    icon = Icons.Default.Warning,
                    color = Pong.Amber,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SectionLabel("Balls in a row")
                Spacer(Modifier.height(4.dp))
                CountStepper(value = target.balls, onChange = { actions.setTargetBalls(target.id, it) }, range = 1..Target.MAX_BALLS)
            }
            Column(horizontalAlignment = Alignment.End) {
                SectionLabel("Order")
                Row {
                    IconButton(onClick = { actions.reorderTarget(target.id, -1) }, enabled = index > 0) {
                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Earlier")
                    }
                    IconButton(onClick = { actions.reorderTarget(target.id, 1) }, enabled = index < state.targets.targets.size - 1) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Later")
                    }
                    IconButton(onClick = { actions.deleteTarget(target.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete target", tint = Pong.Red)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Surface(shape = RoundedCornerShape(16.dp), color = Pong.CardHigh) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row {
                    AimValue("Pan", "${formatSteps(aim.panSteps.toLong())} steps", formatDegrees(aim.panDeg), Modifier.weight(1f))
                    AimValue("Tilt", "${formatSteps(aim.tiltSteps.toLong())} steps", formatLevel(aim.aboveLevelDeg), Modifier.weight(1f))
                }
                Text(
                    if (aim.depthTests == 0) {
                        "Wheels and height worked out for this spot from your tested shots and test balls. A test ball here shows how close it is."
                    } else {
                        "Height learned from ${aim.depthTests} test ${if (aim.depthTests == 1) "ball" else "balls"} with these wheels."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Pong.TextMuted,
                )
                // Too short for the ball is said above, with what to do about it
                aim.warnings.filterNot { it == AimWarning.TOO_SHORT && styleShot?.reachable == false }
                    .forEach { InfoRow(it.message, icon = Icons.Default.Warning, color = Pong.Amber) }
            }
        }
        Spacer(Modifier.height(12.dp))
        FilledTonalButton(onClick = { actions.testTarget(target.id) }, enabled = !busy && !state.needsCalibration, modifier = Modifier.fillMaxWidth()) {
            Icon(PongIcons.Target, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Fire a test ball here")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PongSegments(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { index, label ->
            SegmentedButton(
                selected = index == selected,
                onClick = { onSelect(index) },
                shape = SegmentedButtonDefaults.itemShape(index, labels.size),
                icon = {},
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = Pong.Orange.copy(alpha = 0.22f),
                    activeContentColor = Pong.OrangeSoft,
                ),
            ) {
                Text(label, maxLines = 1, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun AimValue(label: String, value: String, detail: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        SectionLabel(label)
        Text(value, style = MaterialTheme.typography.titleMedium)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
    }
}

@Composable
private fun SequenceCard(state: UiState, actions: PongbotActions) {
    val program = state.targets
    val running = state.robot.run.takeIf { it.isShotProgram && state.test == null }
    SectionCard(title = "Order", subtitle = "Fired from the top, then again from the first", icon = PongIcons.Table) {
        if (program.targets.isEmpty()) {
            InfoRow("No targets yet. Tap the table to add one, or load a program below.")
            return@SectionCard
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            program.targets.forEachIndexed { index, target ->
                SequenceRow(
                    number = index + 1,
                    target = target,
                    selected = target.id == state.selectedTarget,
                    firing = running?.shot == index + 1,
                    onClick = { actions.selectTarget(if (target.id == state.selectedTarget) null else target.id) },
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "${program.ballsPerRound} balls a round · about ${formatSeconds(program.ballsPerRound * program.secondsPerBall)}",
            style = MaterialTheme.typography.labelLarge,
        )
        if (program.spinChanges > 0) {
            Spacer(Modifier.height(4.dp))
            InfoRow(
                "The spin changes ${program.spinChanges} ${if (program.spinChanges == 1) "time" else "times"} a round. " +
                    "Each change waits about 1 s for the wheels.",
            )
        }
    }
}

@Composable
private fun SequenceRow(number: Int, target: Target, selected: Boolean, firing: Boolean, onClick: () -> Unit) {
    val color = spinColor(target.spin.kind)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) Pong.Orange.copy(alpha = 0.14f) else Pong.CardHigh,
        border = when {
            firing -> BorderStroke(1.5.dp, Pong.Green)
            selected -> BorderStroke(1.5.dp, Pong.Orange)
            else -> null
        },
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
                Text(
                    "$number",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (target.spin.kind == SpinKind.NONE) Color(0xFF14203A) else Color.White,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(Table.name(target.point), style = MaterialTheme.typography.titleSmall)
                Text(target.spin.name, style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (firing) {
                StatusDot(Pong.Green, pulsing = true, size = 8.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text("×${target.balls}", style = MaterialTheme.typography.titleMedium, color = Pong.OrangeSoft)
        }
    }
}

@Composable
private fun AimCard(state: UiState, actions: PongbotActions) {
    val calibration = state.calibration
    val pan = AimModel(calibration).panFit()
    var confirmReset by remember { mutableStateOf(false) }
    val landed = calibration.tests.count { it.landing is Landing.Spot }
    SectionCard(title = "Aim", subtitle = "Gets better with every test ball", icon = PongIcons.Aim) {
        Text(
            "The robot starts from the shots measured in your videos, all fired at p400, in metres from the robot's end line: " +
                "Topspin (B750 b0) at t500 bounced 2.03 m out, Backspin (B500 b600) at t450 2.2 m and Short backspin (B0 b600) " +
                "at t500 1.96 m. Left and right start from home, p0, which points straight down the center line: p400 is 10.6° " +
                "right and p-400 10.6° left. A flight model of the gun works out the rest. " +
                "Pick a target, fire a test ball and tap where it landed: each mark corrects the height for that spin, and left " +
                "and right for all spins.",
            style = MaterialTheme.typography.bodySmall,
            color = Pong.TextMuted,
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AimStat("Test balls", "${calibration.tests.size}", if (landed == calibration.tests.size) "all marked on the table" else "$landed on the table", Modifier.weight(1f))
            AimStat(
                "Left / right",
                formatDegrees(pan.offsetDeg),
                when {
                    pan.tests == 0 -> "home points down the middle"
                    abs(pan.scale - 1) < 0.03 -> "added to every aim"
                    else -> String.format(Locale.US, "added, and turns ×%.2f", pan.scale)
                },
                Modifier.weight(1f),
            )
        }
        val bySpin = calibration.tests.groupBy { it.wheels }
        if (bySpin.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                bySpin.entries.joinToString(" · ") { (wheels, tests) -> "${spinName(state, wheels)} ${tests.size}" },
                style = MaterialTheme.typography.bodySmall,
                color = Pong.Text,
            )
        }
        if (pan.mirrored) {
            Spacer(Modifier.height(10.dp))
            InfoRow(
                "Left and right look swapped. Turn on \"Reverse pan\" in the Robot tab, then undo these test balls.",
                icon = Icons.Default.Warning,
                color = Pong.Amber,
            )
        }
        Spacer(Modifier.height(14.dp))
        SectionLabel("The robot")
        Spacer(Modifier.height(6.dp))
        val tilt = calibration.tilt
        Surface(shape = RoundedCornerShape(16.dp), color = Pong.CardHigh) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                MeasureRow("Gun level at", "Tilt steps from home that make the gun level") {
                    // The exact setting (t406 on pongbot); − and + go by whole tens and stop at t406 on the way
                    CountStepper(
                        value = tilt.levelSteps,
                        onChange = { actions.setLevelTilt(TiltGeometry.levelSettingAfter(tilt.levelSteps, up = it > tilt.levelSteps)) },
                        range = TiltGeometry.MIN_LEVEL_STEPS..Commands.MAX_TILT_EIGHTH_STEPS,
                        label = { "t$it" },
                    )
                }
                HorizontalDivider(color = Pong.CardHighest)
                MeasureRow(
                    "Gun at rest",
                    if (tilt.restAngle == null) "At power-on. 0° is straight down, 90° level. From the gear ratio" else "At power-on. 0° is straight down, 90° level. Measured",
                ) {
                    CountStepper(
                        value = tilt.restAngleShown.roundToInt(),
                        onChange = { actions.setRestAngle(it.toDouble()) },
                        range = 0..TiltGeometry.MAX_REST_ANGLE.toInt(),
                        label = { "$it°" },
                    )
                }
                if (tilt.restAngle != null) {
                    TextButton(onClick = { actions.setRestAngle(null) }, modifier = Modifier.align(Alignment.End)) {
                        Text("Use the gear ratio")
                    }
                }
                HorizontalDivider(color = Pong.CardHighest)
                HorizontalDivider(color = Pong.CardHighest)
                MeasureRow("Gun height", "Above the table") {
                    CountStepper(
                        value = (calibration.gunHeight * 100).roundToInt(),
                        onChange = { actions.setGunHeight(it / 100.0) },
                        range = 10..80,
                        label = { "$it cm" },
                    )
                }
                HorizontalDivider(color = Pong.CardHighest)
                MeasureRow("Gun across the table", "From the center line, as the player sees it") {
                    CountStepper(
                        value = (calibration.gunLateral * 100).roundToInt() / ACROSS_STEP_CM,
                        onChange = { actions.setGunLateral(it * ACROSS_STEP_CM / 100.0) },
                        range = (-76 / ACROSS_STEP_CM)..(76 / ACROSS_STEP_CM),
                        label = {
                            val cm = it * ACROSS_STEP_CM
                            when {
                                cm == 0 -> "center"
                                cm > 0 -> "$cm cm right"
                                else -> "${-cm} cm left"
                            }
                        },
                    )
                }
                HorizontalDivider(color = Pong.CardHighest)
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text("Pan's home points at", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = calibration.homeAtCenter,
                            onClick = { actions.setHomeAtCenter(true) },
                            label = { Text("Far end's middle") },
                            colors = pongChipColors(),
                        )
                        FilterChip(
                            selected = !calibration.homeAtCenter,
                            onClick = { actions.setHomeAtCenter(false) },
                            label = { Text("Straight ahead") },
                            colors = pongChipColors(),
                        )
                    }
                }
                HorizontalDivider(color = Pong.CardHighest)
                MeasureRow("Gun behind the end line", "Where the ball leaves the gun. Negative: over the table") {
                    CountStepper(
                        value = (calibration.behindEndLine * 100).roundToInt() / BEHIND_STEP_CM,
                        onChange = { actions.setBehindEndLine(it * BEHIND_STEP_CM / 100.0) },
                        range = (-50 / BEHIND_STEP_CM)..(150 / BEHIND_STEP_CM),
                        label = { "${it * BEHIND_STEP_CM} cm" },
                    )
                }
            }
        }
        if (!calibration.robotIsPongbot) {
            Spacer(Modifier.height(8.dp))
            InfoRow("Not pongbot's: ${robotDifferences(calibration).joinToString("; ")}.", icon = Icons.Default.Warning, color = Pong.Amber)
            Spacer(Modifier.height(6.dp))
            FilledTonalButton(onClick = actions::usePongbotRobot, modifier = Modifier.fillMaxWidth()) {
                Text("Use pongbot's values")
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            String.format(
                Locale.US,
                "So one tilt step is about %.2f° and t%d is level. Test balls are kept in steps, so changing these doesn't lose them.",
                1 / tilt.stepsPerDegree8,
                tilt.levelSteps,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = Pong.TextMuted,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = actions::undoLastTest, enabled = calibration.tests.isNotEmpty(), modifier = Modifier.weight(1f)) {
                Icon(PongIcons.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Undo last")
            }
            OutlinedButton(onClick = { confirmReset = true }, enabled = calibration.tests.isNotEmpty(), modifier = Modifier.weight(1f)) {
                Text("Start over")
            }
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Forget all test balls?") },
            text = { Text("The aim goes back to what the tested shots alone say.") },
            confirmButton = {
                TextButton(onClick = {
                    actions.resetCalibration()
                    confirmReset = false
                }) { Text("Forget them") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun MeasureRow(title: String, detail: String, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
        }
        control()
    }
}

@Composable
private fun AimStat(label: String, value: String, detail: String, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = Pong.CardHigh) {
        Column(Modifier.padding(12.dp)) {
            SectionLabel(label)
            Text(value, style = MaterialTheme.typography.titleLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
        }
    }
}

private fun spinName(state: UiState, wheels: Wheels): String =
    state.shotPresets.firstOrNull { it.top == wheels.top && it.bottom == wheels.bottom }?.name
        ?: "${SpinInfo.of(wheels.top, wheels.bottom).kind.label} ${wheels.top}/${wheels.bottom}"

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TargetPresetsCard(state: UiState, actions: PongbotActions) {
    var saving by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<TargetPreset?>(null) }
    SectionCard(
        title = "Programs",
        subtitle = "Tap to load. Long-press one of yours to delete it.",
        icon = PongIcons.Save,
        action = { TextButton(onClick = { saving = true }, enabled = state.targets.targets.isNotEmpty()) { Text("Save") } },
    ) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(state.targetPresets, key = { (if (it.builtIn) "b:" else "u:") + it.name }) { preset ->
                val selected = preset.program.targets == state.targets.targets
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (selected) Pong.Orange.copy(alpha = 0.18f) else Pong.CardHigh,
                    border = if (selected) BorderStroke(1.5.dp, Pong.Orange) else null,
                    modifier = Modifier
                        .width(132.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .combinedClickable(
                            onClick = { actions.loadTargetPreset(preset) },
                            onLongClick = { if (!preset.builtIn) deleting = preset },
                        ),
                ) {
                    Column(Modifier.padding(10.dp)) {
                        MiniTargets(preset.program, Modifier.fillMaxWidth().aspectRatio(1.1f))
                        Spacer(Modifier.height(8.dp))
                        Text(preset.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${preset.program.targets.size} targets · ${formatSeconds(preset.program.secondsPerBall)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Pong.TextMuted,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
    if (saving) {
        NameDialog(
            title = "Save this program",
            initial = "${state.targets.targets.size} targets every ${formatSeconds(state.targets.secondsPerBall)}",
            onDismiss = { saving = false },
            onSave = {
                actions.saveTargetPreset(it)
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
                    actions.deleteTargetPreset(preset)
                    deleting = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** The robot settings that aren't pongbot's, each with pongbot's value. */
private fun robotDifferences(calibration: Calibration): List<String> {
    val pongbot = calibration.withPongbotRobot()
    fun cm(metres: Double) = (metres * 100).roundToInt()
    fun across(metres: Double) = when {
        cm(metres) == 0 -> "center"
        metres < 0 -> "${-cm(metres)} cm left"
        else -> "${cm(metres)} cm right"
    }
    return buildList {
        if (calibration.tilt.levelSteps != pongbot.tilt.levelSteps) {
            add("gun level at t${calibration.tilt.levelSteps} (pongbot t${pongbot.tilt.levelSteps})")
        }
        calibration.tilt.restAngle?.let { add(String.format(Locale.US, "gun at rest %.0f° by hand (pongbot %.0f° from the gear ratio)", it, pongbot.tilt.restAngleShown)) }
        if (calibration.gunHeight != pongbot.gunHeight) add("gun height ${cm(calibration.gunHeight)} cm (pongbot ${cm(pongbot.gunHeight)} cm)")
        if (calibration.gunLateral != pongbot.gunLateral) add("gun across the table ${across(calibration.gunLateral)} (pongbot ${across(pongbot.gunLateral)})")
        if (calibration.homeAtCenter != pongbot.homeAtCenter) add("pan's home straight ahead (pongbot the far end's middle)")
        if (calibration.behindEndLine != pongbot.behindEndLine) {
            add("gun behind the end line ${cm(calibration.behindEndLine)} cm (pongbot ${cm(pongbot.behindEndLine)} cm)")
        }
    }
}

/** The training balls a target can have, in the order of the Ball buttons. */
private val BALL_KINDS = listOf(SpinKind.TOPSPIN, SpinKind.BACKSPIN, SpinKind.NONE)

private const val MAX_LANDINGS_SHOWN = 8
private const val SAME_SPOT_M = 0.08
private const val BEHIND_STEP_CM = 5
private const val ACROSS_STEP_CM = 2
