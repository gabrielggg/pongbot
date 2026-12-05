package com.pongbot.controller.ui

import com.pongbot.controller.model.AimModel
import com.pongbot.controller.model.BuiltInPresets
import com.pongbot.controller.model.BuiltInTargets
import com.pongbot.controller.model.Calibration
import com.pongbot.controller.model.DrillPreset
import com.pongbot.controller.model.Level
import com.pongbot.controller.model.ShotPreset
import com.pongbot.controller.model.ShotStyle
import com.pongbot.controller.model.SpinChoice
import com.pongbot.controller.model.SpinKind
import com.pongbot.controller.model.TablePoint
import com.pongbot.controller.model.Target
import com.pongbot.controller.model.TargetPreset
import com.pongbot.controller.model.TargetProgram
import com.pongbot.controller.robot.Axis
import com.pongbot.controller.robot.FeedingMode
import com.pongbot.controller.robot.Geometry
import com.pongbot.controller.robot.PairedDevice
import com.pongbot.controller.robot.ProgramSpec
import com.pongbot.controller.robot.RobotEvent
import com.pongbot.controller.robot.RobotStatus
import com.pongbot.controller.robot.ShotCommand
import com.pongbot.controller.robot.ShotProgramInfo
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
    /** A ball program ('p'): balls per side. */
    val program: ProgramSpec? = null,
    /** A shot program ('g'). */
    val shotProgram: ShotProgramInfo? = null,
    val side: Side? = null,
    /** Shot being fired in a shot program, from 1. */
    val shot: Int? = null,
    /** Balls fired at the current side or shot, of [sideTotal]. */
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
    val isShotProgram: Boolean get() = mode == FeedingMode.PROGRAM && shotProgram != null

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
    /** The shot list the robot holds, as it acknowledged each 'a'. */
    val shots: List<ShotCommand> = emptyList(),
    /**
     * Calibrated: the robot was put at home by hand and told so ('h'). Until then the app doesn't move it, and firmware
     * 3.7.0 refuses to. Off again whenever the motors are off, as it can then be moved by hand.
     */
    val homeSet: Boolean = false,
) {
    val stepMode: Int get() = status.stepMode ?: Geometry.DEFAULT_STEP_MODE
    val turretSpeed: Double get() = status.turretSpeed ?: Geometry.DEFAULT_TURRET_SPEED
    val panDegrees: Double get() = panSteps / Geometry.panStepsPerDegree(stepMode)
    val tiltDegrees: Double get() = tiltSteps / Geometry.tiltStepsPerDegree(stepMode)
    val wheelsOff: Boolean get() = topWheel == 0 && bottomWheel == 0

    fun wheel(wheel: Wheel): Int = if (wheel == Wheel.TOP) topWheel else bottomWheel

    fun withWheel(wheel: Wheel, speed: Int): RobotState =
        if (wheel == Wheel.TOP) copy(topWheel = speed) else copy(bottomWheel = speed)

    /** Where a shot sends pan and tilt, and the wheels it sets. Relative moves count from there. */
    fun aimedAt(shot: ShotCommand?): RobotState =
        if (shot == null) this else copy(panSteps = shot.pan.toLong(), tiltSteps = shot.tilt.toLong(), topWheel = shot.top, bottomWheel = shot.bottom)
}

/** The Drill tab plays either targets anywhere on the table (a shot program) or the three zones (a ball program). */
enum class DrillMode(val label: String, val subtitle: String) {
    TARGETS("Targets", "Shot program: any spot, any spin"),
    ZONES("Zones", "Ball program: left, center, right"),
}

/** Sending a program to the robot, one command at a time. */
data class UploadState(val sent: Int, val total: Int)

enum class TestPhase { SENDING, FIRING, MARKING }

/** A test ball: aimed at [point] with [spin], fired, then waiting for the player to mark where it landed. */
data class TestState(
    val targetId: Long?,
    val point: TablePoint,
    val spin: SpinChoice,
    val panDeg: Double,
    /** Tilt steps from home at 1/8 step. */
    val tilt8: Double,
    val phase: TestPhase,
)

/** What a new target starts with: intermediate topspin. */
val DEFAULT_STYLE = ShotStyle(SpinKind.TOPSPIN, Level.INTERMEDIATE)

data class UiState(
    val link: LinkState = LinkState(),
    val robot: RobotState = RobotState(),
    val drillMode: DrillMode = DrillMode.TARGETS,
    val targets: TargetProgram = BuiltInTargets.programs.first().program,
    val selectedTarget: Long? = null,
    val snapToGrid: Boolean = true,
    /** The spin new targets get when they're manual: the last shot picked. */
    val newTargetSpin: SpinChoice = SpinChoice.of(BuiltInPresets.shots.first()),
    /** The training style new targets get: the last one chosen. Null: new targets are manual, with [newTargetSpin]. */
    val newTargetStyle: ShotStyle? = DEFAULT_STYLE,
    val targetPresets: List<TargetPreset> = BuiltInTargets.programs,
    val calibration: Calibration = Calibration(),
    val upload: UploadState? = null,
    val test: TestState? = null,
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

    /** Connected and calibrated: the robot may move. */
    val canMove: Boolean get() = connected && robot.homeSet

    /** Connected, but not calibrated yet: nothing moves until the robot is put at home and Calibrate is pressed. */
    val needsCalibration: Boolean get() = connected && !robot.homeSet

    /** The drill on screen differs from the program the robot is running. */
    val drillChangedWhileRunning: Boolean
        get() = robot.run.mode == FeedingMode.PROGRAM && robot.run.program != null && !drill.sameBalls(robot.run.program)

    val aimModel: AimModel get() = AimModel(calibration)

    /** The gun's angle above level (negative: below) at the robot's tilt. */
    val tiltAboveLevel: Double get() = calibration.tilt.aboveLevel(robot.tiltSteps.toDouble(), robot.stepMode)

    /** Tilt steps per degree in the current step mode, from the tilt settings. */
    val tiltStepsPerDegree: Double get() = calibration.tilt.stepsPerDegree(robot.stepMode)

    val selected: Target? get() = targets.target(selectedTarget)

    /** The wheels a target fires with: for a training style, worked out for its spot with [model] right now. */
    fun spinFor(target: Target, model: AimModel = aimModel): SpinChoice =
        target.style?.let { model.styleShot(it, target.point)?.choice } ?: target.spin

    /** The shots the targets on screen turn into, with the current aim and step mode. */
    fun shotCommands(model: AimModel = aimModel): List<ShotCommand> = targets.targets.map { target ->
        val spin = spinFor(target, model)
        val aim = model.aim(target.point, spin, robot.stepMode)
        ShotCommand(aim.panSteps, aim.tiltSteps, spin.top, spin.bottom, target.balls)
    }

    /** The targets on screen (or their aim) differ from the shot program the robot is running. */
    val targetsChangedWhileRunning: Boolean
        get() = robot.run.isShotProgram && test == null && upload == null && robot.shots != shotCommands()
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
                    shots = emptyList(), // A ball program replaces the robot's shot list
                )
            }
        }
        RobotEvent.ShotProgramCleared -> state.copy(
            shots = emptyList(),
            run = if (state.run.mode == FeedingMode.PROGRAM) RunState() else state.run,
        )
        is RobotEvent.ShotAdded -> state.copy(shots = state.shots.take(event.index - 1) + event.shot)
        is RobotEvent.ShotProgramStarted -> {
            val run = state.run
            val sameProgram = run.isShotProgram && run.shotProgram?.shots == event.info.shots &&
                run.shotProgram.ballsPerRound == event.info.ballsPerRound
            if (sameProgram) {
                state.copy(run = run.copy(shotProgram = event.info), outOfBalls = false) // Only the rate changed
            } else {
                val first = state.shots.firstOrNull()
                state.aimedAt(first).copy(
                    run = RunState(mode = FeedingMode.PROGRAM, shotProgram = event.info, shot = 1, sideTotal = first?.balls ?: 0),
                    outOfBalls = false,
                )
            }
        }
        is RobotEvent.ShotBall -> state.aimedAt(state.shots.getOrNull(event.shot - 1)).copy(
            run = state.run.copy(
                mode = FeedingMode.PROGRAM,
                side = null,
                shot = event.shot,
                sideBall = event.number,
                sideTotal = event.total,
                balls = state.run.balls + 1,
                stopMs = event.stopMs,
                shotCount = state.run.shotCount + 1,
            ),
        )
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
        is RobotEvent.DriversEnabled -> state.copy(
            status = state.status.copy(driversEnabled = event.enabled),
            // With the motors off the robot can be turned by hand: it needs calibrating again
            homeSet = state.homeSet && event.enabled,
        )
        RobotEvent.HomeSet -> state.copy(homeSet = true, panSteps = 0, tiltSteps = 0, status = state.status.copy(calibrated = true))
        is RobotEvent.NotCalibrated -> state.copy(homeSet = false, status = state.status.copy(calibrated = false))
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
                state.run.copy(
                    program = report.program ?: state.run.program.takeIf { report.shotProgram == null },
                    shotProgram = report.shotProgram ?: state.run.shotProgram.takeIf { report.program == null },
                )
            } else {
                RunState(mode = FeedingMode.PROGRAM, program = report.program, shotProgram = report.shotProgram, turningMs = report.turningMs)
            }
            FeedingMode.AT_POSITION -> if (state.run.mode == FeedingMode.AT_POSITION) state.run else RunState(mode = FeedingMode.AT_POSITION)
            null -> state.run
        }
        return state.copy(
            status = status,
            run = run,
            // Angles back to steps with the firmware's own steps per degree, whatever gear ratio it was built with.
            // The robot counts tilt the other way round from the 't' command, see the firmware's tiltMoveSteps().
            panSteps = report.panAngle?.let { (it * (report.panStepsPerDegree ?: Geometry.panStepsPerDegree(stepMode))).roundToLong() }
                ?: state.panSteps,
            tiltSteps = report.tiltAngle?.let { (-it * (report.tiltStepsPerDegree ?: Geometry.tiltStepsPerDegree(stepMode))).roundToLong() }
                ?: state.tiltSteps,
            topWheel = report.topWheel ?: state.topWheel,
            bottomWheel = report.bottomWheel ?: state.bottomWheel,
            // Firmware 3.7.0 says whether it's calibrated; with older firmware only the app's own 'h' counts
            homeSet = report.calibrated ?: state.homeSet,
        )
    }
}
