package com.pongbot.controller.robot

import java.util.Locale

/** The three pan positions of a ball program, as the firmware names them. */
enum class Side(val label: String, val panSteps: Int) {
    LEFT("Left", -Geometry.SIDE_STEPS),
    CENTER("Center", 0),
    RIGHT("Right", Geometry.SIDE_STEPS);

    companion object {
        fun fromLabel(label: String): Side? = entries.firstOrNull { it.label == label }
    }
}

enum class Axis(val label: String) { PAN("Pan"), TILT("Tilt"), TURRET("Turret") }

/** The two launcher wheels. The firmware's 'B' is the top wheel and 'b' the bottom one. */
enum class Wheel(val label: String, val letter: Char) { TOP("Top", 'B'), BOTTOM("Bottom", 'b') }

enum class FeedingMode { OFF, AT_POSITION, PROGRAM }

/** A ball program: balls at the left, center and right (0 to 9 each) and the time per ball. */
data class ProgramSpec(val left: Int, val center: Int, val right: Int, val secondsPerBall: Double) {
    val total: Int get() = left + center + right

    fun count(side: Side): Int = when (side) {
        Side.LEFT -> left
        Side.CENTER -> center
        Side.RIGHT -> right
    }

    fun withCount(side: Side, value: Int): ProgramSpec = when (side) {
        Side.LEFT -> copy(left = value)
        Side.CENTER -> copy(center = value)
        Side.RIGHT -> copy(right = value)
    }

    fun sameBalls(other: ProgramSpec?): Boolean =
        other != null && left == other.left && center == other.center && right == other.right

    fun firstSide(): Side? = Side.entries.firstOrNull { count(it) > 0 }

    /** The side after [side] that has balls, going left, center, right and back to the left (like the firmware). */
    fun nextSide(side: Side): Side {
        for (i in 1..3) {
            val next = Side.entries[(side.ordinal + i) % 3]
            if (count(next) > 0) return next
        }
        return side
    }

    /** One round, in firing order. */
    fun round(): List<Side> = Side.entries.flatMap { side -> List(count(side)) { side } }
}

/** One shot of a shot program, as the firmware takes it ('a'): pan and tilt in steps from home, wheel speeds, balls. */
data class ShotCommand(val pan: Int, val tilt: Int, val top: Int, val bottom: Int, val balls: Int)

/** What the robot says about the shot program it runs. */
data class ShotProgramInfo(val shots: Int, val ballsPerRound: Int, val secondsPerBall: Double)

/** Builds the firmware's serial commands. Each one is sent followed by a newline. */
object Commands {
    const val MAX_SECONDS_PER_BALL = 60.0
    const val MAX_FEED_PAUSE_MS = 30000
    /** The motors' full power (the PCA9685's 4095), for showing power as a percentage. */
    const val PWM_FULL = 4095

    /** The highest wheel speed the firmware allows (DC_MOTOR_MAX_PWM): half power, as stronger makes the robot vibrate. */
    const val PWM_MAX = 2048

    /** About the least that starts a wheel turning by itself. Training balls keep every wheel off or at this or more. */
    const val START_PWM = 500

    /** From standstill, the firmware starts a wheel asked for [KICK_UP_TO] or less at [KICK_PWM] for [KICK_MS] first. */
    const val KICK_UP_TO = 650
    const val KICK_PWM = 800
    const val KICK_MS = 200
    val STEP_MODES = listOf(1, 2, 4, 8, 16)

    /** The firmware's MAX_SHOT_POSITION and MAX_PROGRAM_STEPS. */
    const val MAX_SHOT_POSITION = 3000
    const val MAX_SHOTS = 16

    /** The firmware's TILT_MAX_EIGHTH_STEPS: the highest tilt, in steps from home at 1/8 step (firmware 3.6.3). */
    const val MAX_TILT_EIGHTH_STEPS = 700

    /** The highest tilt in steps from home at [stepMode]: t700 at 1/8 step. */
    fun maxTiltSteps(stepMode: Int): Int = MAX_TILT_EIGHTH_STEPS * stepMode / 8

    const val NEW_SHOT_PROGRAM = "n"
    const val STOP_SHOT_PROGRAM = "g0"
    const val STOP_PROGRAM = "p0"
    const val STOP_FEEDING = "x0"
    const val SET_HOME = "h"
    const val TOGGLE_DRIVERS = "e"
    const val SAVE = "U"
    const val STATUS = "R"

    fun ballProgram(program: ProgramSpec): String {
        require(program.left in 0..9 && program.center in 0..9 && program.right in 0..9) { "0 to 9 balls per side" }
        require(program.total > 0) { "A program needs at least one ball" }
        require(program.secondsPerBall > 0 && program.secondsPerBall <= MAX_SECONDS_PER_BALL) { "0 to 60 seconds per ball" }
        return "p${program.left}${program.center}${program.right}-${number(program.secondsPerBall)}"
    }

    fun addShot(shot: ShotCommand, stepMode: Int = Geometry.DEFAULT_STEP_MODE): String {
        val maxTilt = maxTiltSteps(stepMode)
        require(shot.pan in -MAX_SHOT_POSITION..MAX_SHOT_POSITION && shot.tilt in 0..maxTilt) {
            "Pan within $MAX_SHOT_POSITION steps of home, tilt 0 to $maxTilt (never below home, never above t700 at 1/8 step)"
        }
        require(shot.top in -PWM_MAX..PWM_MAX && shot.bottom in -PWM_MAX..PWM_MAX) { "Wheel speeds are -$PWM_MAX to $PWM_MAX (half power)" }
        require(shot.balls in 1..9) { "1 to 9 balls per shot" }
        return "a${shot.pan},${shot.tilt},${shot.top},${shot.bottom},${shot.balls}"
    }

    /** Runs the shot program, or changes its rate if it's running. */
    fun runShotProgram(secondsPerBall: Double): String {
        require(secondsPerBall >= 0.01 && secondsPerBall <= MAX_SECONDS_PER_BALL) { "0.01 to 60 seconds per ball" }
        return "g${number(secondsPerBall)}"
    }

    /** A relative pan move. Never 0 steps: "p0" means "stop the ball program". */
    fun pan(steps: Int): String {
        require(steps != 0) { "p0 would stop the ball program" }
        return "p$steps"
    }

    fun tilt(steps: Int): String = "t$steps"

    fun feedHere(pauseMs: Int): String = "x${pauseMs.coerceIn(1, MAX_FEED_PAUSE_MS)}"

    fun stepMode(mode: Int): String {
        require(mode in STEP_MODES) { "Step mode must be 1, 2, 4, 8 or 16" }
        return "m$mode"
    }

    fun maxSpeed(axis: Axis, value: Double): String = when (axis) {
        Axis.PAN -> "s"
        Axis.TILT -> "S"
        Axis.TURRET -> "X"
    } + number(value)

    fun invert(axis: Axis, inverted: Boolean): String = when (axis) {
        Axis.PAN -> "i"
        Axis.TILT -> "I"
        Axis.TURRET -> "j"
    } + if (inverted) "1" else "0"

    fun wheel(wheel: Wheel, pwm: Int): String = "${wheel.letter}${pwm.coerceIn(-PWM_MAX, PWM_MAX)}"

    /** Shortest form with at most two decimals: 2.0 -> "2", 1.5 -> "1.5", 0.25 -> "0.25". */
    fun number(value: Double): String = String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
}

/** What the robot reported in its status report ('R'). Null means "not reported". */
data class RobotStatus(
    val firmwareVersion: String? = null,
    val driversEnabled: Boolean? = null,
    /** The robot was told it's at home ('h'), so it may move. Reported since firmware 3.7.0, which won't move until then. */
    val calibrated: Boolean? = null,
    val stepMode: Int? = null,
    val panAngle: Double? = null,
    val tiltAngle: Double? = null,
    val panMaxSpeed: Double? = null,
    val tiltMaxSpeed: Double? = null,
    /** Steps per degree the firmware itself uses, at the report's step mode (its max steps/s over its max speed). */
    val panStepsPerDegree: Double? = null,
    val tiltStepsPerDegree: Double? = null,
    val turretSpeed: Double? = null,
    val feeding: FeedingMode? = null,
    val program: ProgramSpec? = null,
    val shotProgram: ShotProgramInfo? = null,
    val turningMs: Int? = null,
    val ballsFired: Int? = null,
    val switchPressed: Boolean? = null,
    /** The level the ball switch rests at, as the firmware learned it (3.9.0 and newer): true for HIGH. */
    val switchRestsHigh: Boolean? = null,
    /** Ball switch presses counted since power-on (3.9.0 and newer). */
    val switchPresses: Long? = null,
    val topWheel: Int? = null,
    val bottomWheel: Int? = null,
    val invertPan: Boolean? = null,
    val invertTilt: Boolean? = null,
    val invertTurret: Boolean? = null,
    val hasSavedSettings: Boolean? = null,
) {
    /** Reversing wheels came with firmware 3.5.0. Unknown versions are assumed to have it. */
    val supportsReverseWheels: Boolean get() = atLeast(3, 5)

    /** Shot programs ('n', 'a', 'g') came with firmware 3.6.0. */
    val supportsShotPrograms: Boolean get() = atLeast(3, 6)

    private fun atLeast(major: Int, minor: Int): Boolean {
        val parts = firmwareVersion?.split('.')?.mapNotNull { it.trim().toIntOrNull() } ?: return true
        if (parts.size < 2) return true
        return parts[0] > major || (parts[0] == major && parts[1] >= minor)
    }

    /** Values this report has replace the ones in [previous]. */
    fun mergedOver(previous: RobotStatus): RobotStatus = RobotStatus(
        firmwareVersion = firmwareVersion ?: previous.firmwareVersion,
        driversEnabled = driversEnabled ?: previous.driversEnabled,
        calibrated = calibrated ?: previous.calibrated,
        stepMode = stepMode ?: previous.stepMode,
        panAngle = panAngle ?: previous.panAngle,
        tiltAngle = tiltAngle ?: previous.tiltAngle,
        panMaxSpeed = panMaxSpeed ?: previous.panMaxSpeed,
        tiltMaxSpeed = tiltMaxSpeed ?: previous.tiltMaxSpeed,
        panStepsPerDegree = panStepsPerDegree ?: previous.panStepsPerDegree,
        tiltStepsPerDegree = tiltStepsPerDegree ?: previous.tiltStepsPerDegree,
        turretSpeed = turretSpeed ?: previous.turretSpeed,
        feeding = feeding ?: previous.feeding,
        program = program ?: previous.program,
        shotProgram = shotProgram ?: previous.shotProgram,
        turningMs = turningMs ?: previous.turningMs,
        ballsFired = ballsFired ?: previous.ballsFired,
        switchPressed = switchPressed ?: previous.switchPressed,
        switchRestsHigh = switchRestsHigh ?: previous.switchRestsHigh,
        switchPresses = switchPresses ?: previous.switchPresses,
        topWheel = topWheel ?: previous.topWheel,
        bottomWheel = bottomWheel ?: previous.bottomWheel,
        invertPan = invertPan ?: previous.invertPan,
        invertTilt = invertTilt ?: previous.invertTilt,
        invertTurret = invertTurret ?: previous.invertTurret,
        hasSavedSettings = hasSavedSettings ?: previous.hasSavedSettings,
    )
}

/** Something the robot said, decoded from one line (or, for the status report, from a block of lines). */
sealed interface RobotEvent {
    data class ProgramStarted(val program: ProgramSpec) : RobotEvent
    data class TurretTiming(val turningMs: Int, val stoppedMs: Int?) : RobotEvent
    data class TooFast(val fastestSeconds: Double) : RobotEvent
    data class ProgramBall(val side: Side, val number: Int, val total: Int, val stopMs: Int) : RobotEvent
    data object ShotProgramCleared : RobotEvent

    /** [index] counts from 1. */
    data class ShotAdded(val index: Int, val shot: ShotCommand) : RobotEvent
    data class ShotProgramStarted(val info: ShotProgramInfo) : RobotEvent

    /** Ball [number] of [total] at shot [shot] (from 1). */
    data class ShotBall(val shot: Int, val number: Int, val total: Int, val stopMs: Int) : RobotEvent
    data class FeedBall(val stopMs: Int) : RobotEvent
    data object OutOfBalls : RobotEvent
    data object ProgramStopped : RobotEvent
    data class FeedStarted(val pauseMs: Int) : RobotEvent
    data object FeedStopped : RobotEvent
    data class PanMoved(val steps: Long) : RobotEvent
    data class DriversEnabled(val enabled: Boolean) : RobotEvent

    /** 'h': the robot is at home, and pan and tilt count from there. */
    data object HomeSet : RobotEvent

    /** The robot refused to move, or said at power-on or with its motors off, that it needs calibrating first ('h'). */
    data class NotCalibrated(val message: String) : RobotEvent
    data class StepModeSet(val mode: Int) : RobotEvent
    data class MaxSpeedSet(val axis: Axis, val value: Double) : RobotEvent
    data class InversionSet(val axis: Axis, val inverted: Boolean) : RobotEvent
    data class WheelSet(val wheel: Wheel, val speed: Int, val braking: Boolean) : RobotEvent
    data object Saved : RobotEvent
    data class Rejected(val message: String) : RobotEvent
    data class StatusReport(val status: RobotStatus) : RobotEvent
    data class Restarted(val defaultsRestored: Boolean) : RobotEvent
}

/**
 * Turns the robot's replies into [RobotEvent]s. Keeps state between lines to collect the status report,
 * which runs from "---Status---" to "-------".
 */
class ReplyParser {
    private var report: MutableMap<String, String>? = null
    private var saved: MutableMap<String, String>? = null
    private var noSavedSettings = false

    fun reset() {
        report = null
        saved = null
        noSavedSettings = false
    }

    fun parse(rawLine: String): RobotEvent? {
        val line = rawLine.trim()
        if (line.isEmpty()) return null

        if (line == "---Status---") {
            report = mutableMapOf()
            saved = null
            noSavedSettings = false
            return null
        }
        val currentReport = report
        if (currentReport != null) {
            when {
                line == "---EEPROM---" -> saved = mutableMapOf()
                line == "-------" -> {
                    report = null
                    return RobotEvent.StatusReport(buildStatus(currentReport, saved, noSavedSettings))
                }
                line == "No valid saved settings." -> noSavedSettings = true
                else -> {
                    val colon = line.indexOf(": ")
                    if (colon > 0) {
                        val key = line.substring(0, colon)
                        val value = line.substring(colon + 2)
                        (saved ?: currentReport)[key] = value
                    }
                }
            }
            return null
        }
        return parseLine(line)
    }

    private fun parseLine(line: String): RobotEvent? {
        PROGRAM.matchEntire(line)?.let { m ->
            val (left, center, right, seconds) = m.destructured
            return RobotEvent.ProgramStarted(ProgramSpec(left.toInt(), center.toInt(), right.toInt(), seconds.toDouble()))
        }
        TIMING.matchEntire(line)?.let { m ->
            return RobotEvent.TurretTiming(m.groupValues[1].toInt(), m.groupValues[2].toIntOrNull())
        }
        TOO_FAST.matchEntire(line)?.let { m -> return RobotEvent.TooFast(m.groupValues[1].toDouble()) }
        PROGRAM_BALL.matchEntire(line)?.let { m ->
            val side = Side.fromLabel(m.groupValues[1]) ?: return null
            return RobotEvent.ProgramBall(side, m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groupValues[4].toInt())
        }
        SHOT_ADDED.matchEntire(line)?.let { m ->
            val v = m.groupValues.drop(1).map { it.toInt() }
            return RobotEvent.ShotAdded(v[0], ShotCommand(v[1], v[2], v[3], v[4], v[5]))
        }
        SHOT_PROGRAM.matchEntire(line)?.let { m -> return RobotEvent.ShotProgramStarted(shotProgramInfo(m)) }
        SHOT_BALL.matchEntire(line)?.let { m ->
            val v = m.groupValues.drop(1).map { it.toInt() }
            return RobotEvent.ShotBall(v[0], v[1], v[2], v[3])
        }
        FEED_BALL.matchEntire(line)?.let { m -> return RobotEvent.FeedBall(m.groupValues[1].toInt()) }
        FEED_STARTED.matchEntire(line)?.let { m -> return RobotEvent.FeedStarted(m.groupValues[1].toInt()) }
        PAN_MOVED.matchEntire(line)?.let { m -> return RobotEvent.PanMoved(m.groupValues[1].toLong()) }
        STEP_MODE.matchEntire(line)?.let { m -> return RobotEvent.StepModeSet(m.groupValues[1].toInt()) }
        MAX_SPEED.matchEntire(line)?.let { m ->
            val axis = when (m.groupValues[1]) {
                "pan" -> Axis.PAN
                "tilt" -> Axis.TILT
                else -> Axis.TURRET
            }
            return RobotEvent.MaxSpeedSet(axis, m.groupValues[2].toDouble())
        }
        INVERSION.matchEntire(line)?.let { m ->
            val axis = when (m.groupValues[1]) {
                "Pan" -> Axis.PAN
                "Tilt" -> Axis.TILT
                else -> Axis.TURRET
            }
            return RobotEvent.InversionSet(axis, m.groupValues[2] == "1")
        }
        WHEEL.matchEntire(line)?.let { m ->
            val wheel = if (m.groupValues[1] == "Top") Wheel.TOP else Wheel.BOTTOM
            return RobotEvent.WheelSet(wheel, m.groupValues[2].toInt(), m.groupValues[3].isNotEmpty())
        }
        return when (line) {
            "No ball reached the switch: feeding stopped." -> RobotEvent.OutOfBalls
            "Ball program stopped." -> RobotEvent.ProgramStopped
            "Shot program cleared." -> RobotEvent.ShotProgramCleared
            "Slider stopped." -> RobotEvent.FeedStopped
            "Motors enabled." -> RobotEvent.DriversEnabled(true)
            "Motors disabled." -> RobotEvent.DriversEnabled(false)
            "Home set: pan and tilt count from here." -> RobotEvent.HomeSet
            "Saved to EEPROM." -> RobotEvent.Saved
            "EEPROM values set." -> RobotEvent.Restarted(defaultsRestored = false)
            "EEPROM set to the firmware defaults." -> RobotEvent.Restarted(defaultsRestored = true)
            else -> when {
                line.startsWith("Invalid ") -> RobotEvent.Rejected(line)
                line.startsWith("Not calibrated") -> RobotEvent.NotCalibrated(line)
                else -> null
            }
        }
    }

    private fun buildStatus(report: Map<String, String>, saved: Map<String, String>?, noSaved: Boolean): RobotStatus {
        val turretTiming = report["Turret per ball"]?.let { NUMBER.find(it)?.value?.toDoubleOrNull()?.toInt() }
        return RobotStatus(
            firmwareVersion = report["Version"]?.trim(),
            driversEnabled = report["Enable state"]?.trim()?.let { it == "1" },
            calibrated = report["Calibrated"]?.trim()?.let { it == "1" },
            stepMode = report["Pan/tilt step mode"]?.trim()?.toIntOrNull(),
            panAngle = number(report["Pan angle"]),
            tiltAngle = number(report["Tilt angle"]),
            panMaxSpeed = number(report["Pan max speed"]),
            tiltMaxSpeed = number(report["Tilt max speed"]),
            panStepsPerDegree = ratio(report["Pan max steps/s"], report["Pan max speed"]),
            tiltStepsPerDegree = ratio(report["Tilt max steps/s"], report["Tilt max speed"]),
            turretSpeed = number(report["Slider max speed"]),
            feeding = when (report["Feeding"]?.trim()) {
                "off" -> FeedingMode.OFF
                "x" -> FeedingMode.AT_POSITION
                "ball program" -> FeedingMode.PROGRAM
                else -> null
            },
            program = report["Ball program"]?.let { PROGRAM_VALUE.matchEntire(it.trim()) }?.let { m ->
                val (left, center, right, seconds) = m.destructured
                ProgramSpec(left.toInt(), center.toInt(), right.toInt(), seconds.toDouble())
            },
            shotProgram = report["Shot program"]?.let { SHOT_PROGRAM_VALUE.matchEntire(it.trim()) }?.let(::shotProgramInfo),
            turningMs = turretTiming,
            ballsFired = report["Balls fired"]?.trim()?.toIntOrNull(),
            switchPressed = report["Ball switch"]?.trim()?.let { it == "pressed" },
            switchRestsHigh = when (report["Ball switch rests"]?.trim()) {
                "HIGH" -> true
                "LOW" -> false
                else -> null
            },
            switchPresses = report["Ball switch presses"]?.trim()?.toLongOrNull(),
            topWheel = report["Top motor"]?.trim()?.toIntOrNull(),
            bottomWheel = report["Bottom motor"]?.trim()?.toIntOrNull(),
            invertPan = saved?.get("Pan invert")?.trim()?.let { it == "1" },
            invertTilt = saved?.get("Tilt invert")?.trim()?.let { it == "1" },
            invertTurret = saved?.get("Slider invert")?.trim()?.let { it == "1" },
            hasSavedSettings = when {
                noSaved -> false
                saved != null && saved.isNotEmpty() -> true
                else -> null
            },
        )
    }

    private fun number(value: String?): Double? = value?.let { NUMBER.find(it)?.value?.toDoubleOrNull() }

    private fun ratio(steps: String?, degrees: String?): Double? {
        val s = number(steps) ?: return null
        val d = number(degrees) ?: return null
        return if (d > 0 && s > 0) s / d else null
    }

    private fun shotProgramInfo(m: MatchResult) =
        ShotProgramInfo(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toDouble())

    private companion object {
        val NUMBER = Regex("-?\\d+(?:\\.\\d+)?")
        val PROGRAM = Regex("Ball program: left (\\d), center (\\d), right (\\d), ([\\d.]+) s per ball\\.")
        val PROGRAM_VALUE = Regex("left (\\d), center (\\d), right (\\d), ([\\d.]+) s per ball\\.")
        val TIMING = Regex("Turret per ball: about (\\d+) ms turning(?:, (\\d+) ms stopped)?\\.")
        val TOO_FAST = Regex("Too fast for the turret: the fastest is about ([\\d.]+) s per ball\\.")
        val PROGRAM_BALL = Regex("(Left|Center|Right) (\\d+)/(\\d+)\\. Turret stop: (\\d+) ms")
        val FEED_BALL = Regex("Ball fired\\. Turret stop: (\\d+) ms")
        val SHOT_ADDED = Regex("Shot (\\d+): pan (-?\\d+), tilt (-?\\d+), top (-?\\d+), bottom (-?\\d+), (\\d+) balls?")
        val SHOT_PROGRAM = Regex("Shot program: (\\d+) shots?, (\\d+) balls? per round, ([\\d.]+) s per ball\\.")
        val SHOT_PROGRAM_VALUE = Regex("(\\d+) shots?, (\\d+) balls? per round, ([\\d.]+) s per ball\\.")
        val SHOT_BALL = Regex("Shot (\\d+) (\\d+)/(\\d+)\\. Turret stop: (\\d+) ms")
        val FEED_STARTED = Regex("Slider pause: (\\d+) ms")
        val PAN_MOVED = Regex("Manual pan movement: (-?\\d+) steps")
        val STEP_MODE = Regex("Set to (\\d+) step mode\\.")
        val MAX_SPEED = Regex("Max (pan|tilt|slider) speed: (-?[\\d.]+) .*")
        val INVERSION = Regex("(Pan|Tilt|Slider) inversion: ([01])")
        val WHEEL = Regex("(Top|Bottom) motor: (-?\\d+)( \\(braking first\\))?")
    }
}
