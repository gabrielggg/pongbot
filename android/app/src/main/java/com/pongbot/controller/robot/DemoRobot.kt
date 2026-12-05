package com.pongbot.controller.robot

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * A pretend robot for trying the app without the real one. It answers commands with the same replies as the
 * firmware (version 3.7.0), including ball programs and shot programs with the firmware's timing, and runs out of
 * balls after [turretCapacity] balls. The turret is "refilled" whenever feeding starts. Like the firmware, it doesn't
 * move until it's calibrated ('h').
 */
class DemoRobotLink(
    private val scope: CoroutineScope,
    private val turretCapacity: Int = 60,
) : RobotLink {
    override val name = "Demo robot"
    override val isDemo = true

    private val output = Channel<String>(Channel.UNLIMITED)
    override val lines: Flow<String> = output.receiveAsFlow()

    private var feedJob: Job? = null
    private var stepMode = Geometry.DEFAULT_STEP_MODE
    private var panMaxSpeed = 2000.0
    private var tiltMaxSpeed = 2000.0
    private var turretSpeed = Geometry.DEFAULT_TURRET_SPEED
    private var invertPan = false
    private var invertTilt = false
    private var invertTurret = false
    // Like firmware 3.7.0 at power-on: motors off and not calibrated, so nothing moves until 'h'
    private var driversOn = false
    private var calibrated = false
    private var topWheel = 0
    private var bottomWheel = 0
    private var panSteps = 0L
    private var tiltSteps = 0L
    private var balls = turretCapacity
    private var ballsFired = 0
    private var feeding = FeedingMode.OFF
    private var program: ProgramSpec? = null
    private var pauseMs = 500
    private val shots = mutableListOf<ShotCommand>()
    private var shotsLoaded = false // false once a ball program has replaced the shot list
    private var runningShots = false
    private var shotSeconds = 2.0

    override suspend fun send(command: String) = handle(command.trim())

    override fun close() {
        feedJob?.cancel()
        output.close()
    }

    private fun say(line: String) {
        output.trySend(line)
    }

    private fun handle(command: String) {
        if (command.isEmpty()) return
        val value = command.substring(1).trim()
        when (command[0]) {
            'p' -> handlePan(value)
            'x' -> handleFeed(value)
            // The firmware turns positive tilt values backwards, and never below home (the gun's rest stop)
            't' -> if (calibratedOrRefuse()) tiltSteps = (tiltSteps - leadingLong(value)).coerceIn(-Commands.maxTiltSteps(stepMode).toLong(), 0L)
            'h' -> setHome()
            'e' -> toggleDrivers()
            'm' -> handleStepMode(value)
            's' -> setMaxSpeed(Axis.PAN, value)
            'S' -> setMaxSpeed(Axis.TILT, value)
            'X' -> setMaxSpeed(Axis.TURRET, value)
            'i' -> {
                invertPan = leadingLong(value) != 0L
                say("Pan inversion: ${bit(invertPan)}")
            }
            'I' -> {
                invertTilt = leadingLong(value) != 0L
                say("Tilt inversion: ${bit(invertTilt)}")
            }
            'j' -> {
                invertTurret = leadingLong(value) != 0L
                say("Slider inversion: ${bit(invertTurret)}")
            }
            'b' -> setWheel(Wheel.BOTTOM, value)
            'B' -> setWheel(Wheel.TOP, value)
            'n' -> {
                if (feeding == FeedingMode.PROGRAM) stopFeeding()
                shots.clear()
                shotsLoaded = true
                say("Shot program cleared.")
            }
            'a' -> addShot(value)
            'g' -> handleGo(value)
            'U' -> say("Saved to EEPROM.")
            'R' -> report()
        }
    }

    /** Anything that moves the robot asks first: until 'h' the answer is no, with the reason. */
    private fun calibratedOrRefuse(): Boolean {
        if (!calibrated) say(NOT_CALIBRATED)
        return calibrated
    }

    private fun stopFeedingAndSay() {
        if (feeding == FeedingMode.OFF) return
        stopFeeding()
        say("Slider stopped.")
    }

    private fun setHome() {
        stopFeedingAndSay()
        panSteps = 0
        tiltSteps = 0
        if (!driversOn) {
            driversOn = true
            say("Motors enabled.")
        }
        calibrated = true
        say("Home set: pan and tilt count from here.")
    }

    private fun toggleDrivers() {
        driversOn = !driversOn
        say(if (driversOn) "Motors enabled." else "Motors disabled.")
        if (driversOn) return
        // With the motors off the robot can be turned by hand: everything stops and it needs calibrating again
        stopFeedingAndSay()
        if (topWheel != 0) setWheel(Wheel.TOP, "0")
        if (bottomWheel != 0) setWheel(Wheel.BOTTOM, "0")
        calibrated = false
        say(NOT_CALIBRATED)
    }

    private fun handlePan(value: String) {
        if (value == "0") {
            if (feeding == FeedingMode.PROGRAM) stopFeeding()
            say("Ball program stopped.")
            return
        }
        if (!calibratedOrRefuse()) return
        val match = PROGRAM.matchEntire(value)
        if (match != null) {
            val (left, center, right, seconds) = match.destructured
            val secondsPerBall = seconds.toDoubleOrNull() ?: 0.0
            val spec = ProgramSpec(left.toInt(), center.toInt(), right.toInt(), secondsPerBall)
            if (spec.total == 0 || secondsPerBall <= 0 || secondsPerBall > Commands.MAX_SECONDS_PER_BALL) {
                say("Invalid ball program.")
            } else {
                startProgram(spec)
            }
            return
        }
        val steps = value.toLongOrNull()
        if (steps == null) {
            say("Invalid pan command.")
            return
        }
        if (feeding == FeedingMode.PROGRAM) stopFeeding()
        panSteps += steps
        say("Manual pan movement: $steps steps")
    }

    private fun startProgram(spec: ProgramSpec) {
        if (feeding == FeedingMode.PROGRAM && program?.sameBalls(spec) == true) {
            program = spec // Same balls: only the rate changes
            announceProgram(spec)
            return
        }
        stopFeeding()
        program = spec
        shots.clear()
        shotsLoaded = false
        feeding = FeedingMode.PROGRAM
        ballsFired = 0
        balls = turretCapacity
        announceProgram(spec)
        feedJob = scope.launch { runProgram() }
    }

    private fun addShot(value: String) {
        if (feeding == FeedingMode.PROGRAM) {
            say("Invalid shot: stop the program first.")
            return
        }
        if (!shotsLoaded) {
            shots.clear()
            shotsLoaded = true
        }
        if (shots.size >= Commands.MAX_SHOTS) {
            say("Invalid shot: the program is full.")
            return
        }
        val v = if (SHOT.matches(value)) value.split(',').map { it.toInt() } else null
        val limit = Commands.MAX_SHOT_POSITION
        val pwm = Commands.PWM_MAX
        if (v == null || v[0] !in -limit..limit || v[1] !in 0..Commands.maxTiltSteps(stepMode) || v[2] !in -pwm..pwm || v[3] !in -pwm..pwm || v[4] !in 1..9) {
            say("Invalid shot.")
            return
        }
        val shot = ShotCommand(v[0], v[1], v[2], v[3], v[4])
        shots += shot
        say("Shot ${shots.size}: pan ${shot.pan}, tilt ${shot.tilt}, top ${shot.top}, bottom ${shot.bottom}, ${shot.balls} ${if (shot.balls == 1) "ball" else "balls"}")
    }

    private fun handleGo(value: String) {
        if (value == "0") {
            if (feeding == FeedingMode.PROGRAM) stopFeeding()
            say("Ball program stopped.")
            return
        }
        if (!calibratedOrRefuse()) return
        val seconds = value.toDoubleOrNull()
        if (!DECIMAL.matches(value) || seconds == null || seconds <= 0 || seconds > Commands.MAX_SECONDS_PER_BALL) {
            say("Invalid shot program: the time per ball must be more than 0 and at most 60 seconds.")
            return
        }
        if (!shotsLoaded || shots.isEmpty()) {
            say("Invalid shot program: add shots with 'a' first.")
            return
        }
        shotSeconds = (seconds * 1000).roundToLong() / 1000.0
        if (!runningShots) {
            stopFeeding()
            feeding = FeedingMode.PROGRAM
            runningShots = true
            ballsFired = 0
            balls = turretCapacity
            feedJob = scope.launch { runShots() }
        }
        announceShots()
    }

    private fun announceShots() {
        say("Shot program: ${shots.size} shots, ${shots.sumOf { it.balls }} balls per round, ${f2(shotSeconds)} s per ball.")
        val turning = Geometry.turningMs(turretSpeed)
        val stop = Geometry.stopMs(shotSeconds, turning)
        say("Turret per ball: about ${turning.roundToInt()} ms turning, ${stop.roundToInt()} ms stopped.")
        if (stop <= 0.0) say("Too fast for the turret: the fastest is about ${f2(turning / 1000)} s per ball.")
    }

    /** Points pan and tilt at a shot and sets its wheels. Returns how long the wheels need before the next ball. */
    private fun aimAt(shot: ShotCommand): Long {
        panSteps = shot.pan.toLong()
        tiltSteps = -shot.tilt.toLong() // The firmware counts tilt the other way round from 't'
        var spinUp = 0L
        for ((wheel, speed) in listOf(Wheel.TOP to shot.top, Wheel.BOTTOM to shot.bottom)) {
            val current = if (wheel == Wheel.TOP) topWheel else bottomWheel
            if (current == speed) continue
            val braking = (speed > 0 && current < 0) || (speed < 0 && current > 0)
            if (wheel == Wheel.TOP) topWheel = speed else bottomWheel = speed
            spinUp = maxOf(spinUp, WHEEL_SPIN_UP_MS + if (braking) BRAKE_MS else 0L)
        }
        return spinUp
    }

    private suspend fun runShots() {
        var index = 0
        var ballsHere = 0
        var spinUp = aimAt(shots[0])
        delay(PAN_MOVE_MS)
        if (spinUp > PAN_MOVE_MS) delay(spinUp - PAN_MOVE_MS)
        while (true) {
            val shot = shots[index]
            val turning = Geometry.turningMs(turretSpeed)
            if (balls == 0) {
                outOfBalls()
                return
            }
            delay(turning.toLong())
            balls--
            ballsFired++
            ballsHere++
            val stop = Geometry.stopMs(shotSeconds, turning).roundToLong()
            say("Shot ${index + 1} $ballsHere/${shot.balls}. Turret stop: $stop ms")
            if (ballsHere < shot.balls) {
                delay(stop)
                continue
            }
            ballsHere = 0
            val next = (index + 1) % shots.size
            if (next == index) {
                delay(stop)
                continue
            }
            index = next
            delay(PAN_AFTER_BALL_MS)
            spinUp = aimAt(shots[index])
            delay(PAN_MOVE_MS)
            val wait = maxOf(stop - PAN_AFTER_BALL_MS - PAN_MOVE_MS, spinUp - PAN_MOVE_MS)
            if (wait > 0) delay(wait)
        }
    }

    private fun announceProgram(spec: ProgramSpec) {
        say("Ball program: left ${spec.left}, center ${spec.center}, right ${spec.right}, ${f2(spec.secondsPerBall)} s per ball.")
        val turning = Geometry.turningMs(turretSpeed)
        val stop = Geometry.stopMs(spec.secondsPerBall, turning)
        say("Turret per ball: about ${turning.roundToInt()} ms turning, ${stop.roundToInt()} ms stopped.")
        if (stop <= 0.0) say("Too fast for the turret: the fastest is about ${f2(turning / 1000)} s per ball.")
    }

    private suspend fun runProgram() {
        var side = program?.firstSide() ?: return
        var sideBalls = 0
        delay(PAN_MOVE_MS)
        panSteps = side.panSteps.toLong()
        while (true) {
            val current = program ?: return
            val turning = Geometry.turningMs(turretSpeed)
            if (balls == 0) {
                outOfBalls()
                return
            }
            delay(turning.toLong())
            balls--
            ballsFired++
            sideBalls++
            val stop = Geometry.stopMs(current.secondsPerBall, turning).roundToLong()
            say("${side.label} $sideBalls/${current.count(side)}. Turret stop: $stop ms")
            if (sideBalls < current.count(side)) {
                delay(stop)
                continue
            }
            sideBalls = 0
            val next = current.nextSide(side)
            if (next == side) {
                delay(stop)
                continue
            }
            side = next
            delay(PAN_AFTER_BALL_MS + PAN_MOVE_MS)
            panSteps = side.panSteps.toLong()
            val remaining = stop - PAN_AFTER_BALL_MS - PAN_MOVE_MS
            if (remaining > 0) delay(remaining)
        }
    }

    private fun handleFeed(value: String) {
        val ms = leadingLong(value)
        if (ms <= 0) {
            stopFeeding()
            say("Slider stopped.")
            return
        }
        if (!calibratedOrRefuse()) return
        pauseMs = ms.coerceAtMost(Commands.MAX_FEED_PAUSE_MS.toLong()).toInt()
        say("Slider pause: $pauseMs ms")
        if (feeding == FeedingMode.AT_POSITION) return
        stopFeeding()
        feeding = FeedingMode.AT_POSITION
        ballsFired = 0
        balls = turretCapacity
        feedJob = scope.launch {
            while (true) {
                val turning = Geometry.turningMs(turretSpeed)
                if (balls == 0) {
                    outOfBalls()
                    return@launch
                }
                delay(turning.toLong())
                balls--
                ballsFired++
                say("Ball fired. Turret stop: $pauseMs ms")
                delay(pauseMs.toLong())
            }
        }
    }

    private suspend fun outOfBalls() {
        delay(OUT_OF_BALLS_SEARCH_MS)
        say("No ball reached the switch: feeding stopped.")
        feeding = FeedingMode.OFF
        program = null
        runningShots = false
    }

    private fun stopFeeding() {
        feedJob?.cancel()
        feedJob = null
        feeding = FeedingMode.OFF
        program = null
        runningShots = false
    }

    private fun handleStepMode(value: String) {
        val mode = leadingLong(value).toInt()
        if (mode !in Commands.STEP_MODES) {
            say("Invalid step mode... Enter a 1, 2, 4, 8, 16 for corresponding step mode.")
            return
        }
        panSteps = (panSteps * mode.toDouble() / stepMode).roundToLong()
        tiltSteps = (tiltSteps * mode.toDouble() / stepMode).roundToLong()
        stepMode = mode
        say("Set to $mode step mode.")
    }

    private fun setMaxSpeed(axis: Axis, value: String) {
        val speed = leadingDouble(value)
        if (speed <= 0 || speed >= 100000) {
            say("Invalid ${axisName(axis)} speed.")
            return
        }
        when (axis) {
            Axis.PAN -> panMaxSpeed = speed
            Axis.TILT -> tiltMaxSpeed = speed
            Axis.TURRET -> turretSpeed = speed
        }
        val unit = if (axis == Axis.TURRET) "mm/s" else "º/s"
        say("Max ${axisName(axis)} speed: ${String.format(Locale.US, "%.1f", speed)} $unit.")
    }

    private fun setWheel(wheel: Wheel, value: String) {
        val speed = leadingLong(value).coerceIn(-Commands.PWM_MAX.toLong(), Commands.PWM_MAX.toLong()).toInt()
        if (speed != 0 && !calibratedOrRefuse()) return // Stopping a wheel always works
        val current = if (wheel == Wheel.TOP) topWheel else bottomWheel
        val braking = (speed > 0 && current < 0) || (speed < 0 && current > 0)
        if (wheel == Wheel.TOP) topWheel = speed else bottomWheel = speed
        say("${wheel.label} motor: $speed${if (braking) " (braking first)" else ""}")
    }

    private fun report() {
        val turning = Geometry.turningMs(turretSpeed)
        val lines = mutableListOf(
            "---Status---",
            "Enable state: ${bit(driversOn)}",
            "Calibrated: ${bit(calibrated)}",
            "Pan/tilt step mode: $stepMode",
            "Slider step mode: 1",
            "Pan angle: ${f3(panSteps / Geometry.panStepsPerDegree(stepMode))}º",
            "Tilt angle: ${f3(tiltSteps / Geometry.tiltStepsPerDegree(stepMode))}º",
            "Slider position: 0.000mm",
            "Pan max steps/s: ${f3(panMaxSpeed * Geometry.panStepsPerDegree(stepMode))}",
            "Tilt max steps/s: ${f3(tiltMaxSpeed * Geometry.tiltStepsPerDegree(stepMode))}",
            "Slider max steps/s: ${f3(Geometry.turretStepsPerSecond(turretSpeed))}",
            "Pan max speed: ${f3(panMaxSpeed)}º/s",
            "Tilt max speed: ${f3(tiltMaxSpeed)}º/s",
            "Slider max speed: ${f3(turretSpeed)}mm/s",
        )
        val currentProgram = program
        when {
            feeding == FeedingMode.PROGRAM && runningShots -> {
                lines += "Feeding: ball program"
                lines += "Shot program: ${shots.size} shots, ${shots.sumOf { it.balls }} balls per round, ${f2(shotSeconds)} s per ball."
                lines += "Turret per ball: about ${turning.roundToInt()} ms turning, ${Geometry.stopMs(shotSeconds, turning).roundToInt()} ms stopped."
            }
            feeding == FeedingMode.PROGRAM && currentProgram != null -> {
                lines += "Feeding: ball program"
                lines += "Ball program: left ${currentProgram.left}, center ${currentProgram.center}, right ${currentProgram.right}, ${f2(currentProgram.secondsPerBall)} s per ball."
                lines += "Turret per ball: about ${turning.roundToInt()} ms turning, ${Geometry.stopMs(currentProgram.secondsPerBall, turning).roundToInt()} ms stopped."
            }
            feeding == FeedingMode.AT_POSITION -> {
                lines += "Feeding: x"
                lines += "Turret per ball: about ${turning.roundToInt()} ms turning, $pauseMs ms stopped."
            }
            else -> {
                lines += "Feeding: off"
                lines += "Turret per ball: about ${turning.roundToInt()} ms turning."
            }
        }
        lines += listOf(
            "Balls fired: $ballsFired",
            "Ball switch: released",
            "Top motor: $topWheel",
            "Bottom motor: $bottomWheel",
            "Version: 3.7.0",
            "---EEPROM---",
            "Pan/tilt step mode: $stepMode",
            "Pan max speed: ${f3(panMaxSpeed)}º/s",
            "Tilt max speed: ${f3(tiltMaxSpeed)}º/s",
            "Slider max speed: ${f3(turretSpeed)}mm/s",
            "Pan invert: ${bit(invertPan)}",
            "Tilt invert: ${bit(invertTilt)}",
            "Slider invert: ${bit(invertTurret)}",
            "-------",
        )
        lines.forEach(::say)
    }

    private fun axisName(axis: Axis) = when (axis) {
        Axis.PAN -> "pan"
        Axis.TILT -> "tilt"
        Axis.TURRET -> "slider"
    }

    private fun bit(value: Boolean) = if (value) 1 else 0

    private fun f2(value: Double) = String.format(Locale.US, "%.2f", value)

    private fun f3(value: Double) = String.format(Locale.US, "%.3f", value)

    /** Like C's atol: the number at the start of the text, or 0. */
    private fun leadingLong(value: String): Long = LEADING_LONG.find(value)?.value?.toLongOrNull() ?: 0L

    /** Like C's atof: the number at the start of the text, or 0. */
    private fun leadingDouble(value: String): Double = LEADING_DOUBLE.find(value)?.value?.toDoubleOrNull() ?: 0.0

    private companion object {
        const val NOT_CALIBRATED = "Not calibrated: put the robot at home and send h."
        const val PAN_MOVE_MS = 500L
        const val PAN_AFTER_BALL_MS = 250L
        const val OUT_OF_BALLS_SEARCH_MS = 1200L
        const val WHEEL_SPIN_UP_MS = 1000L
        const val BRAKE_MS = 500L
        val SHOT = Regex("[+-]?\\d{1,9}(,[+-]?\\d{1,9}){4}")
        val DECIMAL = Regex("\\d*\\.?\\d*")
        val PROGRAM = Regex("(\\d)(\\d)(\\d)-(\\d*\\.?\\d*)")
        val LEADING_LONG = Regex("^[+-]?\\d+")
        val LEADING_DOUBLE = Regex("^[+-]?(\\d+\\.?\\d*|\\.\\d+)")
    }
}
