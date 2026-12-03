package com.pongbot.controller.ui

import com.pongbot.controller.model.BuiltInPresets
import com.pongbot.controller.model.DrillPreset
import com.pongbot.controller.model.ShotPreset
import com.pongbot.controller.robot.Axis
import com.pongbot.controller.robot.FeedingMode
import com.pongbot.controller.robot.Geometry
import com.pongbot.controller.robot.PairedDevice
import com.pongbot.controller.robot.ProgramSpec
import com.pongbot.controller.robot.RobotEvent
import com.pongbot.controller.robot.RobotStatus
import com.pongbot.controller.robot.Side
import com.pongbot.controller.robot.Wheel
import kotlin.math.roundToLong

enum class LinkStatus { DISCONNECTED, CONNECTING, CONNECTED }

data class LinkState(
    val status: LinkStatus = LinkStatus.DISCONNECTED,
    val name: String? = null,
    val isDemo: Boolean = false,
    val error: String? = null,
    val lastDevice: PairedDevice? = null,
)

data class BluetoothInfo(
    val supported: Boolean = true,
    val enabled: Boolean = true,
    val permission: Boolean = true,
    val paired: List<PairedDevice> = emptyList(),
)

enum class LogKind { SENT, RECEIVED, INFO, ERROR }

data class LogEntry(val id: Long, val kind: LogKind, val text: String)

/** What the robot is feeding right now, as far as its replies tell. */
data class RunState(
    val mode: FeedingMode = FeedingMode.OFF,
    val program: ProgramSpec? = null,
    val side: Side? = null,
    val sideBall: Int = 0,
    val sideTotal: Int = 0,
    val balls: Int = 0,
    val stopMs: Int? = null,
    val turningMs: Int? = null,
    val tooFastSeconds: Double? = null,
    val pauseMs: Int? = null,
    /** Goes up by one for every ball fired: drives the shot animation. */
    val shotCount: Int = 0,
) {
    val isRunning: Boolean get() = mode != FeedingMode.OFF

    /** The side pan goes to after this one, when the current side is done. */
    val nextSide: Side?
        get() {
            val current = side ?: return program?.firstSide()
            return if (sideBall >= sideTotal) program?.nextSide(current) else current
        }
}

/** Everything known about the robot. Positions are in pan/tilt command steps from home. */
data class RobotState(
    val status: RobotStatus = RobotStatus(),
    val run: RunState = RunState(),
    val panSteps: Long = 0,
    val tiltSteps: Long = 0,
    val topWheel: Int = 0,
    val bottomWheel: Int = 0,
    val outOfBalls: Boolean = false,
) {
    val stepMode: Int get() = status.stepMode ?: Geometry.DEFAULT_STEP_MODE
    val turretSpeed: Double get() = status.turretSpeed ?: Geometry.DEFAULT_TURRET_SPEED
    val panDegrees: Double get() = panSteps / Geometry.panStepsPerDegree(stepMode)
    val tiltDegrees: Double get() = tiltSteps / Geometry.tiltStepsPerDegree(stepMode)
    val wheelsOff: Boolean get() = topWheel == 0 && bottomWheel == 0

    fun wheel(wheel: Wheel): Int = if (wheel == Wheel.TOP) topWheel else bottomWheel

    fun withWheel(wheel: Wheel, speed: Int): RobotState =
        if (wheel == Wheel.TOP) copy(topWheel = speed) else copy(bottomWheel = speed)
}

data class UiState(
    val link: LinkState = LinkState(),
    val robot: RobotState = RobotState(),
    val drill: ProgramSpec = BuiltInPresets.drills.first().program,
    /** Shot to set up when a drill starts, by name. Null leaves the wheels as they are. */
    val drillShot: String? = null,
    val spinningUp: Boolean = false,
    val drillPresets: List<DrillPreset> = BuiltInPresets.drills,
    val shotPresets: List<ShotPreset> = BuiltInPresets.shots,
    val feedPauseMs: Int = 1500,
    val panJog: Int = 50,
    val tiltJog: Int = 50,
    val log: List<LogEntry> = emptyList(),
    val bluetooth: BluetoothInfo = BluetoothInfo(),
) {
    val connected: Boolean get() = link.status == LinkStatus.CONNECTED

    /** The drill on screen differs from the program the robot is running. */
    val drillChangedWhileRunning: Boolean
        get() = robot.run.mode == FeedingMode.PROGRAM && !drill.sameBalls(robot.run.program)
}

/** Applies what the robot said to what the app knows about it. */
object RobotReducer {
    fun reduce(state: RobotState, event: RobotEvent): RobotState = when (event) {
        is RobotEvent.ProgramStarted -> {
            val run = state.run
            if (run.mode == FeedingMode.PROGRAM && event.program.sameBalls(run.program)) {
                state.copy(run = run.copy(program = event.program), outOfBalls = false)
            } else {
                val first = event.program.firstSide()
                state.copy(
                    run = RunState(
                        mode = FeedingMode.PROGRAM,
                        program = event.program,
                        side = first,
                        sideTotal = first?.let { event.program.count(it) } ?: 0,
                    ),
                    outOfBalls = false,
                )
            }
        }
        is RobotEvent.TurretTiming -> state.copy(
            run = state.run.copy(turningMs = event.turningMs, stopMs = event.stoppedMs ?: state.run.stopMs),
            status = state.status.copy(turningMs = event.turningMs),
        )
        is RobotEvent.TooFast -> state.copy(run = state.run.copy(tooFastSeconds = event.fastestSeconds))
        is RobotEvent.ProgramBall -> state.copy(
            run = state.run.copy(
                mode = FeedingMode.PROGRAM,
                side = event.side,
                sideBall = event.number,
                sideTotal = event.total,
                balls = state.run.balls + 1,
                stopMs = event.stopMs,
                shotCount = state.run.shotCount + 1,
            ),
            panSteps = event.side.panSteps.toLong(),
        )
        is RobotEvent.FeedBall -> state.copy(
            run = state.run.copy(
                mode = FeedingMode.AT_POSITION,
                balls = state.run.balls + 1,
                stopMs = event.stopMs,
                shotCount = state.run.shotCount + 1,
            ),
        )
        RobotEvent.OutOfBalls -> state.copy(run = RunState(), outOfBalls = true)
        RobotEvent.ProgramStopped -> if (state.run.mode == FeedingMode.PROGRAM) state.copy(run = RunState()) else state
        is RobotEvent.FeedStarted -> state.copy(
            run = if (state.run.mode == FeedingMode.AT_POSITION) {
                state.run.copy(pauseMs = event.pauseMs, stopMs = event.pauseMs)
            } else {
                RunState(mode = FeedingMode.AT_POSITION, pauseMs = event.pauseMs, stopMs = event.pauseMs)
            },
            outOfBalls = false,
        )
        RobotEvent.FeedStopped -> state.copy(run = RunState())
        is RobotEvent.PanMoved -> state.copy(
            panSteps = state.panSteps + event.steps,
            run = if (state.run.mode == FeedingMode.PROGRAM) RunState() else state.run,
        )
        is RobotEvent.DriversEnabled -> state.copy(status = state.status.copy(driversEnabled = event.enabled))
        is RobotEvent.StepModeSet -> {
            val ratio = event.mode.toDouble() / state.stepMode
            state.copy(
                status = state.status.copy(stepMode = event.mode),
                panSteps = (state.panSteps * ratio).roundToLong(),
                tiltSteps = (state.tiltSteps * ratio).roundToLong(),
            )
        }
        is RobotEvent.MaxSpeedSet -> state.copy(
            status = when (event.axis) {
                Axis.PAN -> state.status.copy(panMaxSpeed = event.value)
                Axis.TILT -> state.status.copy(tiltMaxSpeed = event.value)
                Axis.TURRET -> state.status.copy(turretSpeed = event.value)
            },
        )
        is RobotEvent.InversionSet -> state.copy(
            status = when (event.axis) {
                Axis.PAN -> state.status.copy(invertPan = event.inverted)
                Axis.TILT -> state.status.copy(invertTilt = event.inverted)
                Axis.TURRET -> state.status.copy(invertTurret = event.inverted)
            },
        )
        is RobotEvent.WheelSet -> state.withWheel(event.wheel, event.speed)
        is RobotEvent.StatusReport -> applyReport(state, event.status)
        is RobotEvent.Restarted -> RobotState()
        RobotEvent.Saved, is RobotEvent.Rejected -> state
    }

    private fun applyReport(state: RobotState, report: RobotStatus): RobotState {
        val status = report.mergedOver(state.status)
        val stepMode = status.stepMode ?: Geometry.DEFAULT_STEP_MODE
        val run = when (report.feeding) {
            FeedingMode.OFF -> RunState()
            FeedingMode.PROGRAM -> if (state.run.mode == FeedingMode.PROGRAM) {
                state.run.copy(program = report.program ?: state.run.program)
            } else {
                RunState(mode = FeedingMode.PROGRAM, program = report.program, turningMs = report.turningMs)
            }
            FeedingMode.AT_POSITION -> if (state.run.mode == FeedingMode.AT_POSITION) state.run else RunState(mode = FeedingMode.AT_POSITION)
            null -> state.run
        }
        return state.copy(
            status = status,
            run = run,
            // The robot counts tilt the other way round from the 't' command, see the firmware's tiltMoveSteps()
            panSteps = report.panAngle?.let { (it * Geometry.panStepsPerDegree(stepMode)).roundToLong() } ?: state.panSteps,
            tiltSteps = report.tiltAngle?.let { (-it * Geometry.tiltStepsPerDegree(stepMode)).roundToLong() } ?: state.tiltSteps,
            topWheel = report.topWheel ?: state.topWheel,
            bottomWheel = report.bottomWheel ?: state.bottomWheel,
        )
    }
}
