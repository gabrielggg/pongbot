package com.pongbot.controller.robot

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/** The robot's mechanics, as set in the firmware's panTiltMount.h. */
object Geometry {
    const val STEPS_PER_REV = 200.0
    /** 144/17 teeth, as counted on pongbot: p400 turns pan 10.6° at 1/8 step. */
    const val PAN_GEAR_RATIO = 144.0 / 17.0
    /**
     * 64/21 teeth, the original pan/tilt head's: 400 steps turn the gun 29.5° at 1/8 step. On pongbot the gun rests 30°
     * below level (measured), so t406 makes it level.
     */
    const val TILT_GEAR_RATIO = 64.0 / 21.0
    const val SIDE_STEPS = 400

    const val TURRET_DIAMETER_MM = 185.0
    const val TURRET_GEAR_RATIO = 1.0
    const val BALL_GAP_MM = 40.0
    const val TURRET_ACCELERATION = 600.0
    const val DEFAULT_TURRET_SPEED = 100.0
    const val DEFAULT_STEP_MODE = 8

    private val turretStepsPerMm = STEPS_PER_REV * TURRET_GEAR_RATIO / (PI * TURRET_DIAMETER_MM)

    fun panStepsPerDegree(stepMode: Int): Double = STEPS_PER_REV * stepMode * PAN_GEAR_RATIO / 360.0

    fun tiltStepsPerDegree(stepMode: Int): Double = STEPS_PER_REV * stepMode * TILT_GEAR_RATIO / 360.0

    fun turretTurnsPerSecond(speedMmPerS: Double): Double = speedMmPerS / (PI * TURRET_DIAMETER_MM)

    fun turretStepsPerSecond(speedMmPerS: Double): Double = speedMmPerS * turretStepsPerMm

    /**
     * How long the turret turns to bring the next ball round, in ms. Same calculation as the firmware's
     * nominalBallMoveMs(): AccelStepper's speed-up from standstill over one 40 mm gap.
     */
    fun turningMs(speedMmPerS: Double): Double {
        val minIntervalMs = 1000.0 / (speedMmPerS * turretStepsPerMm)
        var intervalMs = 0.676 * sqrt(2.0 / (TURRET_ACCELERATION * turretStepsPerMm)) * 1000.0
        val steps = ceil(BALL_GAP_MM * turretStepsPerMm).toLong()
        var totalMs = 0.0
        for (n in 1 until steps) {
            intervalMs -= 2.0 * intervalMs / (4.0 * n + 1.0)
            if (intervalMs < minIntervalMs) intervalMs = minIntervalMs
            totalMs += intervalMs
        }
        return totalMs
    }

    /** The turret's stop after each ball so that one ball comes out every [secondsPerBall] (0 if it can't keep up). */
    fun stopMs(secondsPerBall: Double, turningMs: Double): Double = max(0.0, secondsPerBall * 1000.0 - turningMs)

    fun ballsPerMinute(secondsPerBall: Double): Double = 60.0 / secondsPerBall
}
