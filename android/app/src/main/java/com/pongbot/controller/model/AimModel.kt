package com.pongbot.controller.model

import com.pongbot.controller.robot.Commands
import com.pongbot.controller.robot.Geometry
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Where a test ball ended up. */
sealed interface Landing {
    /** The spot the player marked. It can be a little off the table. */
    data class Spot(val point: TablePoint) : Landing

    data object Net : Landing

    /** Flew past the end line. */
    data object Long : Landing
}

/** A test ball: the wheels and aim it was fired with and where it landed. */
data class TestBall(
    val wheels: Wheels,
    /** Pan angle from home. */
    val panDeg: Double,
    /** Tilt steps from home at 1/8 step: what the robot really did, whatever the angle settings say later. */
    val tilt8: Double,
    val landing: Landing,
    /** What it was aimed at. */
    val aimedAt: TablePoint? = null,
)

/**
 * How the gun's angle follows the tilt steps. Angles are counted as on pongbot: 0° points the gun straight down and
 * 90° is level. The gun rests below level when the robot is switched on (home), and [levelSteps] from there it's level.
 */
data class TiltGeometry(
    /** Tilt steps from home, at 1/8 step, that make the gun level: t500 on pongbot. */
    val levelSteps: Int = DEFAULT_LEVEL_STEPS,
    /** The gun's angle at home, if measured. Null: worked out from the firmware's tilt gear ratio. */
    val restAngle: Double? = null,
) {
    /** Tilt steps per degree at 1/8 step: from rest to level is 90° − the rest angle, in [levelSteps] steps. */
    val stepsPerDegree8: Double
        get() = restAngle?.let { levelSteps / (LEVEL_ANGLE - it) } ?: Geometry.tiltStepsPerDegree(8)

    /** The gun's angle at home: measured, or from the gear ratio (about 53° for t500 at 64/21). */
    val restAngleShown: Double get() = restAngle ?: (LEVEL_ANGLE - levelSteps / Geometry.tiltStepsPerDegree(8))

    fun stepsPerDegree(stepMode: Int): Double = stepsPerDegree8 * stepMode / 8.0

    /** Degrees above level (negative: below) for a tilt position in steps from home at [stepMode]. */
    fun aboveLevel(tiltSteps: Double, stepMode: Int): Double = (tiltSteps * 8.0 / stepMode - levelSteps) / stepsPerDegree8

    companion object {
        const val LEVEL_ANGLE = 90.0
        const val DEFAULT_LEVEL_STEPS = 500
        const val MAX_REST_ANGLE = 85.0
    }
}

/** Everything the app has learned about where the robot's balls go. */
data class Calibration(
    /** How far behind its own end line the robot launches the ball, in metres. */
    val behindEndLine: Double = DEFAULT_BEHIND_END_LINE,
    val tilt: TiltGeometry = TiltGeometry(),
    val tests: List<TestBall> = emptyList(),
) {
    fun testsWith(wheels: Wheels): List<TestBall> = tests.filter { it.wheels == wheels }

    fun plus(test: TestBall) = copy(tests = (tests + test).takeLast(MAX_TESTS))

    companion object {
        const val DEFAULT_BEHIND_END_LINE = 0.10
        const val MAX_TESTS = 200
    }
}

enum class AimWarning(val message: String) {
    VERY_SHORT("Short for these wheels: tilting down may put the ball in the net. Slower wheels reach shorter."),
    NET("A test ball this low hit the net."),
    LONG("A test ball this high went long."),
    OUT_OF_REACH("Out of the robot's reach: aimed as close as it can."),
}

/** How to fire at a target: angles from home and the same in pan/tilt steps for the current step mode. */
data class Aim(
    val panDeg: Double,
    val tiltDeg: Double,
    val panSteps: Int,
    val tiltSteps: Int,
    /** Landed test balls with these wheels behind the height. 0: worked out from the tested shots alone. */
    val depthTests: Int,
    val warnings: List<AimWarning> = emptyList(),
    /** The gun's angle above level (negative: below). */
    val aboveLevelDeg: Double = 0.0,
)

/** Pan correction learned from test balls: pan angle = scale × direction to the target + offset. */
data class PanFit(val scale: Double, val offsetDeg: Double, val tests: Int, val mirrored: Boolean)

/**
 * How far a ball flies with one pair of wheels, near a target: range = rangeAtAnchor + metresPerDegree × (tilt − anchor).
 * Range is the flat distance from the launch point to where the ball lands.
 */
data class DepthFit(val anchorDeg: Double, val rangeAtAnchor: Double, val metresPerDegree: Double, val tests: Int) {
    fun tiltFor(range: Double): Double = anchorDeg + (range - rangeAtAnchor) / metresPerDegree
    fun rangeAt(tiltDeg: Double): Double = rangeAtAnchor + metresPerDegree * (tiltDeg - anchorDeg)
}

/**
 * Works out pan and tilt for any spot on the player's half.
 *
 * Pan points the robot at the spot. Tilt sets how far the ball flies. That distance depends on the wheels, so each
 * pair of wheel speeds gets its own line of distance against tilt:
 *  - It starts at the tested shots: Topspin (B750 b0) at t500 and Backspin (B500 b600) at t450 both land about 15 cm
 *    before the far end line. Other wheels start from their preset's tilt, or from a tilt between those two.
 *  - Its slope (how much further a degree of tilt sends the ball) comes from a flight model with drag and spin.
 *    At t500 the gun is about level and the tested shots still land long, so the balls are fast (10 to 19 m/s,
 *    depending on how high the gun is): a degree of tilt moves them about 14 cm with strong topspin, 16 with none
 *    and 20 with strong backspin. Degrees become steps through [TiltGeometry]: about 13.5 steps per degree from
 *    the gear ratio, or what a measured rest angle says.
 *  - A fast ball can't come down steeply: lowering the tilt sends it into the net before it lands much short of
 *    mid-table. Short balls need slower wheels, which get their own line from their own test balls.
 *  - Every test ball marked on the table pulls the line through what really happened, the nearest ones most.
 *    Test balls also correct pan, for all wheels together.
 */
class AimModel(private val calibration: Calibration) {
    private val panFit: PanFit by lazy { fitPan() }

    /** Tilt degrees in this model are degrees from home, at this many steps per degree (1/8 step). */
    private val tiltPerDeg8 = calibration.tilt.stepsPerDegree8

    private val TestBall.tiltDeg: Double get() = tilt8 / tiltPerDeg8

    fun panFit(): PanFit = panFit

    fun aim(target: TablePoint, spin: SpinChoice, stepMode: Int): Aim {
        val forward = target.depth + calibration.behindEndLine
        val range = hypot(forward, target.lateral)
        val direction = Math.toDegrees(atan2(target.lateral, forward))
        val pan = panFit
        val panDeg = pan.scale * direction + pan.offsetDeg

        val depth = depthFit(spin, range, stepMode)
        val rawTilt = depth.tiltFor(range)
        var tiltDeg = rawTilt.coerceIn(depth.anchorDeg - MAX_TILT_BELOW_ANCHOR, depth.anchorDeg + MAX_TILT_ABOVE_ANCHOR)
        var outOfReach = tiltDeg != rawTilt

        val panPerDeg = Geometry.panStepsPerDegree(stepMode)
        val tiltPerDeg = calibration.tilt.stepsPerDegree(stepMode)
        val panSteps = (panDeg * panPerDeg).roundToInt().coerceIn(-Commands.MAX_SHOT_POSITION, Commands.MAX_SHOT_POSITION)
        val tiltSteps = (tiltDeg * tiltPerDeg).roundToInt().coerceIn(-Commands.MAX_SHOT_POSITION, Commands.MAX_SHOT_POSITION)
        if (abs(panSteps / panPerDeg - panDeg) > 0.5 || abs(tiltSteps / tiltPerDeg - tiltDeg) > 0.5) outOfReach = true
        tiltDeg = tiltSteps / tiltPerDeg

        val warnings = mutableListOf<AimWarning>()
        val tests = calibration.testsWith(spin.wheels)
        if (target.depth < VERY_SHORT_DEPTH && tests.none { it.landedDepth()?.let { d -> abs(d - target.depth) < 0.15 } == true }) {
            warnings += AimWarning.VERY_SHORT
        }
        if (tests.any { it.landing == Landing.Net && it.tiltDeg >= tiltDeg - SAME_HEIGHT_DEG }) warnings += AimWarning.NET
        if (tests.any { it.landing == Landing.Long && it.tiltDeg <= tiltDeg + SAME_HEIGHT_DEG }) warnings += AimWarning.LONG
        if (outOfReach) warnings += AimWarning.OUT_OF_REACH
        return Aim(
            panSteps / panPerDeg,
            tiltDeg,
            panSteps,
            tiltSteps,
            depth.tests,
            warnings,
            aboveLevelDeg = calibration.tilt.aboveLevel(tiltSteps.toDouble(), stepMode),
        )
    }

    /** The distance line for these wheels near [range], from the tested shots, the flight model and test balls. */
    fun depthFit(spin: SpinChoice, range: Double, stepMode: Int): DepthFit {
        // A preset's tilt is in steps of the current step mode, like the 't' moves that apply it
        val anchor = (spin.tilt?.let { it * 8.0 / stepMode } ?: defaultAnchorSteps8(spin.top, spin.bottom)) / tiltPerDeg8
        val rangeAtAnchor = TESTED_DEPTH + calibration.behindEndLine
        val slope = priorMetresPerDegree(spin.top, spin.bottom)

        // Weighted least squares for (range at anchor, slope) with the prior as two extra observations
        val priorA = 1.0 / (PRIOR_RANGE_SD * PRIOR_RANGE_SD)
        val slopeSd = PRIOR_SLOPE_RELATIVE_SD * slope
        val priorK = 1.0 / (slopeSd * slopeSd)
        var s00 = priorA
        var s01 = 0.0
        var s11 = priorK
        var r0 = priorA * rangeAtAnchor
        var r1 = priorK * slope
        var landed = 0
        for (test in calibration.testsWith(spin.wheels)) {
            // A ball in the net came down about at the net; one that went long, a little past the end line.
            // Both count for less than a marked spot.
            val (testRange, sd) = when (val landing = test.landing) {
                is Landing.Spot -> hypot(landing.point.depth + calibration.behindEndLine, landing.point.lateral) to LANDING_SD
                Landing.Net -> Table.NET + calibration.behindEndLine to MISSED_SD
                Landing.Long -> Table.LENGTH + LONG_PAST_END + calibration.behindEndLine to MISSED_SD
            }
            val near = (testRange - range) / NEARBY_RANGE
            val w = exp(-0.5 * near * near) / (sd * sd)
            val u = test.tiltDeg - anchor
            s00 += w
            s01 += w * u
            s11 += w * u * u
            r0 += w * testRange
            r1 += w * u * testRange
            if (test.landing is Landing.Spot) landed++
        }
        val det = s00 * s11 - s01 * s01
        var a = (r0 * s11 - r1 * s01) / det
        var k = (s00 * r1 - s01 * r0) / det
        val minK = MIN_SLOPE_FACTOR * slope
        val maxK = MAX_SLOPE_FACTOR * slope
        if (k < minK || k > maxK) {
            // Noisy marks can't turn the line flat or backwards: keep the slope in range and refit the distance
            k = k.coerceIn(minK, maxK)
            a = (r0 - s01 * k) / s00
        }
        return DepthFit(anchor, a, k, landed)
    }

    private fun fitPan(): PanFit {
        val behind = calibration.behindEndLine
        val pairs = calibration.tests.mapNotNull { test ->
            val point = (test.landing as? Landing.Spot)?.point ?: return@mapNotNull null
            Math.toDegrees(atan2(point.lateral, point.depth + behind)) to test.panDeg
        }
        val sideways = pairs.filter { (direction, pan) -> abs(direction) >= 3.0 && abs(pan) >= 3.0 }
        val opposite = sideways.count { (direction, pan) -> direction * pan < 0 }
        if (opposite >= 2 && opposite > sideways.size - opposite) return PanFit(1.0, 0.0, pairs.size, mirrored = true)

        val priorS = 1.0 / (PRIOR_PAN_SCALE_SD * PRIOR_PAN_SCALE_SD)
        val priorO = 1.0 / (PRIOR_PAN_OFFSET_SD * PRIOR_PAN_OFFSET_SD)
        val w = 1.0 / (PAN_SD * PAN_SD)
        var s00 = priorS
        var s01 = 0.0
        var s11 = priorO
        var r0 = priorS * 1.0
        var r1 = 0.0
        for ((direction, pan) in pairs) {
            s00 += w * direction * direction
            s01 += w * direction
            s11 += w
            r0 += w * direction * pan
            r1 += w * pan
        }
        val det = s00 * s11 - s01 * s01
        var scale = (r0 * s11 - r1 * s01) / det
        var offset = (s00 * r1 - s01 * r0) / det
        if (scale !in MIN_PAN_SCALE..MAX_PAN_SCALE) {
            scale = scale.coerceIn(MIN_PAN_SCALE, MAX_PAN_SCALE)
            offset = (r1 - s01 * scale) / s11
        }
        return PanFit(scale, offset, pairs.size, mirrored = false)
    }

    private fun TestBall.landedDepth(): Double? = (landing as? Landing.Spot)?.point?.depth

    /** Tilt steps from home, at 1/8 step, that sent a ball about 15 cm before the far end line. */
    data class TestedShot(val top: Int, val bottom: Int, val tiltSteps: Int)

    companion object {
        /** Where the tested shots landed: "almost at the edge of the table". */
        const val TESTED_DEPTH = Table.LONG
        val TESTED = listOf(TestedShot(750, 0, 500), TestedShot(500, 600, 450))

        /** Shorter than this, a fast ball tilted down may not clear the net (unless a test ball landed there). */
        const val VERY_SHORT_DEPTH = 2.0
        private const val MAX_TILT_BELOW_ANCHOR = 40.0
        private const val MAX_TILT_ABOVE_ANCHOR = 25.0
        private const val SAME_HEIGHT_DEG = 0.25

        private const val PRIOR_RANGE_SD = 0.30
        private const val PRIOR_SLOPE_RELATIVE_SD = 0.5
        private const val LANDING_SD = 0.08
        private const val MISSED_SD = 0.25
        private const val LONG_PAST_END = 0.25
        private const val NEARBY_RANGE = 0.45
        private const val MIN_SLOPE_FACTOR = 0.3
        private const val MAX_SLOPE_FACTOR = 3.0

        private const val PRIOR_PAN_SCALE_SD = 0.15
        private const val PRIOR_PAN_OFFSET_SD = 3.0
        private const val PAN_SD = 1.0
        private const val MIN_PAN_SCALE = 0.7
        private const val MAX_PAN_SCALE = 1.4

        /** -1 (bottom wheel only: strong backspin) to 1 (top wheel only: strong topspin). */
        fun spinRatio(top: Int, bottom: Int): Double {
            val sum = abs(top) + abs(bottom)
            return if (sum == 0) 0.0 else ((top - bottom).toDouble() / sum).coerceIn(-1.0, 1.0)
        }

        /**
         * How much further a degree more tilt sends the ball, from the flight model for the tested shots: launched
         * about level and still landing long, so fast. Topspin dives, backspin floats. Erring towards a steep line
         * makes a first test ball land a little long rather than in the net, and a mark on the table teaches more.
         */
        fun priorMetresPerDegree(top: Int, bottom: Int): Double {
            val s = spinRatio(top, bottom)
            val cmPerDegree = if (s >= 0) 16.0 - 2.0 * s else 16.0 + 4.0 * -s
            return cmPerDegree / 100.0
        }

        /**
         * The tilt (steps from home at 1/8 step) that should land long, for wheels without a tested tilt: in line with
         * the tested shots by their spin.
         */
        fun defaultAnchorSteps8(top: Int, bottom: Int): Double {
            val (a, b) = TESTED.sortedBy { spinRatio(it.top, it.bottom) }
            val sa = spinRatio(a.top, a.bottom)
            val sb = spinRatio(b.top, b.bottom)
            val s = spinRatio(top, bottom)
            return a.tiltSteps + (b.tiltSteps - a.tiltSteps) * (s - sa) / (sb - sa)
        }
    }
}
