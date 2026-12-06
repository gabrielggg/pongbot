package com.pongbot.controller.model

import com.pongbot.controller.robot.Commands
import com.pongbot.controller.robot.Geometry
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.tan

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
    /** Tilt steps from home, at 1/8 step, that make the gun level: t406 on pongbot, 30° up from its rest. */
    val levelSteps: Int = DEFAULT_LEVEL_STEPS,
    /** The gun's angle at home, if measured. Null: worked out from the firmware's tilt gear ratio. */
    val restAngle: Double? = null,
) {
    /** Tilt steps per degree at 1/8 step: from rest to level is 90° − the rest angle, in [levelSteps] steps. */
    val stepsPerDegree8: Double
        get() = restAngle?.let { levelSteps / (LEVEL_ANGLE - it) } ?: Geometry.tiltStepsPerDegree(8)

    /** The gun's angle at home: measured, or from the gear ratio (60° on pongbot: t406 turns it 30° to level). */
    val restAngleShown: Double get() = restAngle ?: (LEVEL_ANGLE - levelSteps / Geometry.tiltStepsPerDegree(8))

    fun stepsPerDegree(stepMode: Int): Double = stepsPerDegree8 * stepMode / 8.0

    /** Degrees above level (negative: below) for a tilt position in steps from home at [stepMode]. */
    fun aboveLevel(tiltSteps: Double, stepMode: Int): Double = (tiltSteps * 8.0 / stepMode - levelSteps) / stepsPerDegree8

    companion object {
        const val LEVEL_ANGLE = 90.0
        const val DEFAULT_LEVEL_STEPS = 406
        const val MAX_REST_ANGLE = 85.0

        /** How far the level setting's − and + move it, in steps at 1/8 step. */
        const val LEVEL_SETTING_STEP = 10

        /** The lowest level setting, in steps at 1/8 step. The highest is the firmware's t700. */
        const val MIN_LEVEL_STEPS = 10

        /**
         * Where the level setting goes from [current] with − or +: the next whole [LEVEL_SETTING_STEP] steps, stopping at
         * pongbot's t406 on the way past, so it can always be set back.
         */
        fun levelSettingAfter(current: Int, up: Boolean): Int {
            val next = if (up) {
                (current / LEVEL_SETTING_STEP + 1) * LEVEL_SETTING_STEP
            } else {
                ((current + LEVEL_SETTING_STEP - 1) / LEVEL_SETTING_STEP - 1) * LEVEL_SETTING_STEP
            }
            val passesDefault = if (up) current < DEFAULT_LEVEL_STEPS && next > DEFAULT_LEVEL_STEPS else current > DEFAULT_LEVEL_STEPS && next < DEFAULT_LEVEL_STEPS
            return if (passesDefault) DEFAULT_LEVEL_STEPS else next
        }
    }
}

/** Everything the app has learned about where the robot's balls go, and where the robot stands. */
data class Calibration(
    /** How far behind its own end line the gun launches the ball, in metres. Negative: over the table. */
    val behindEndLine: Double = DEFAULT_BEHIND_END_LINE,
    /** Where the gun is across the table, from the center line, in metres: positive to the player's right. */
    val gunLateral: Double = DEFAULT_GUN_LATERAL,
    /** The gun's height above the table, in metres. */
    val gunHeight: Double = DEFAULT_GUN_HEIGHT,
    /** Pan's home points at the middle of the far end (true) or straight down the table (false). */
    val homeAtCenter: Boolean = true,
    val tilt: TiltGeometry = TiltGeometry(),
    val tests: List<TestBall> = emptyList(),
) {
    fun testsWith(wheels: Wheels): List<TestBall> = tests.filter { it.wheels == wheels }

    /** Flat distance from the gun to a spot on the table. */
    fun rangeTo(point: TablePoint): Double = hypot(point.depth + behindEndLine, point.lateral - gunLateral)

    /** The direction from the gun to a spot, in degrees from straight down the table, positive to the right. */
    fun directionTo(point: TablePoint): Double = Math.toDegrees(atan2(point.lateral - gunLateral, point.depth + behindEndLine))

    /** The direction pan's home points in. */
    val homeDirection: Double
        get() = if (homeAtCenter) directionTo(TablePoint(Table.LENGTH, 0.0)) else 0.0

    fun plus(test: TestBall) = copy(tests = (tests + test).takeLast(MAX_TESTS))

    /**
     * Pongbot's robot settings, keeping the test balls: gun level at t406 with the rest angle from the gear ratio, the
     * gun 34 cm above the table on the center line, 25 cm in from the end line, and pan's home at the far end's middle.
     */
    fun withPongbotRobot(): Calibration = Calibration(tests = tests)

    /** The robot settings are pongbot's ([withPongbotRobot]). */
    val robotIsPongbot: Boolean get() = this == withPongbotRobot()

    companion object {
        /**
         * Pongbot sits on the table at its end: the gun's mouth is about 25 cm over the table, on the center line. The gun
         * isn't centered on the robot's body, so the body sits a little to one side.
         */
        const val DEFAULT_BEHIND_END_LINE = -0.25
        const val DEFAULT_GUN_LATERAL = 0.0
        const val DEFAULT_GUN_HEIGHT = 0.34
        const val MAX_TESTS = 200
    }
}

enum class AimWarning(val message: String) {
    TOO_SHORT("Shorter than these wheels reach: tilted this low, the ball should hit the net. Slower wheels reach shorter."),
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
    /** These wheels have a tested shot. False: their flight starts from the ball speed worked out from the wheels. */
    val tested: Boolean = true,
    /** The ball speed the flight model gives these wheels, in m/s, if it has one. */
    val speed: Double? = null,
)

/** Pan correction learned from test balls: pan angle = scale × direction to the target + offset. */
data class PanFit(val scale: Double, val offsetDeg: Double, val tests: Int, val mirrored: Boolean)

/**
 * How far a ball flies with one pair of wheels, near a target, against tilt in degrees from home. Range is the flat
 * distance from the gun to the first bounce.
 *
 * With the flight model: range = curve(angle above level) + [a] + [k] × (tilt − anchor), the line being what test
 * balls say the flight model gets wrong. Without it: range = [a] + [k] × (tilt − anchor).
 */
class DepthFit(
    /** The tilt of the shot this starts from: the tested or preset tilt, in degrees from home. */
    val anchorDeg: Double,
    /** Landed test balls with these wheels. */
    val tests: Int,
    private val levelDeg: Double,
    private val curve: FlightCurve?,
    private val a: Double,
    private val k: Double,
    /** The start is a tested shot with these wheels. False: worked out from their wheel speeds, or a guess. */
    val fromTestedShot: Boolean = true,
) {
    val usesFlightModel: Boolean get() = curve != null

    /** The ball speed the flight model gives these wheels, in m/s. */
    val speed: Double? get() = curve?.speed

    fun rangeAt(tiltDeg: Double): Double =
        (curve?.rangeAt(tiltDeg - levelDeg) ?: 0.0) + a + k * (tiltDeg - anchorDeg)

    /** Metres further per degree more tilt, at the anchor. */
    val metresPerDegree: Double get() = (curve?.slopeAt(anchorDeg - levelDeg) ?: 0.0) + k

    /** The lowest tilt (degrees from home) whose ball clears the net, if the flight model knows it. */
    val netLimitDeg: Double? get() = curve?.let { it.netLimitDeg + levelDeg }

    /** The tilt in [lowDeg]..[highDeg] that sends the ball [range] away, or the nearer end if none does. */
    fun tiltFor(range: Double, lowDeg: Double, highDeg: Double): Double {
        if (range <= rangeAt(lowDeg)) return lowDeg
        if (range >= rangeAt(highDeg)) return highDeg
        var lo = lowDeg
        var hi = highDeg
        repeat(50) {
            val mid = (lo + hi) / 2
            if (rangeAt(mid) >= range) hi = mid else lo = mid
        }
        return (lo + hi) / 2
    }
}

/**
 * Ball speed from the launcher wheels: [fast] m/s per wheel unit of the faster wheel, plus [slow] per unit of the slower
 * one (negative when it turns backwards, which slows the ball).
 */
data class WheelSpeed(val fast: Double, val slow: Double) {
    /** The ball speed for these wheels, or null if they can't launch a ball worth working out. */
    fun speedOf(top: Int, bottom: Int): Double? {
        val faster = maxOf(top, bottom)
        if (faster <= 0) return null
        val speed = fast * faster + slow * minOf(top, bottom)
        return speed.takeIf { it >= Flight.MIN_SPEED }
    }

    /**
     * Wheels, neither turning backwards, that give the ball [speed] with spin [ratio] (-1 bottom wheel only, 1 top wheel
     * only), rounded to [WHEEL_ROUNDING].
     */
    fun wheelsFor(speed: Double, ratio: Double): Pair<Int, Int> {
        val r = ratio.coerceIn(-1.0, 1.0)
        fun round(x: Double) = ((x / WHEEL_ROUNDING).roundToInt() * WHEEL_ROUNDING).coerceIn(0, Commands.PWM_MAX)
        return if (r >= 0) {
            val k = (1 - r) / (1 + r) // bottom = k × top
            val top = speed / (fast + slow * k)
            round(top) to round(k * top)
        } else {
            val k = (1 + r) / (1 - r) // top = k × bottom
            val bottom = speed / (fast + slow * k)
            round(k * bottom) to round(bottom)
        }
    }

    /** The fastest ball these wheel speeds allow with spin [ratio], the faster wheel at the firmware's limit. */
    fun maxSpeed(ratio: Double): Double = Commands.PWM_MAX * perFasterUnit(ratio)

    /** The slowest ball with spin [ratio] whose faster wheel still starts by itself: at [Commands.START_PWM]. */
    fun minSpeed(ratio: Double): Double = Commands.START_PWM * perFasterUnit(ratio)

    /** Ball speed per unit of the faster wheel, the slower one keeping spin [ratio]. */
    private fun perFasterUnit(ratio: Double): Double {
        val r = ratio.coerceIn(-1.0, 1.0)
        val k = if (r >= 0) (1 - r) / (1 + r) else (1 + r) / (1 - r)
        return fast + slow * k
    }

    companion object {
        const val WHEEL_ROUNDING = 5
    }
}

/**
 * Works out pan and tilt for any spot on the player's half.
 *
 * Pan points the robot at the spot. Tilt sets how far the ball flies. That distance depends on the wheels, so each
 * pair of wheel speeds gets its own line of distance against tilt:
 *  - It starts at the shots measured from video, as metres from the robot's end line: Topspin (B750 b0) at t500
 *    bounced 2.03 m out, Backspin (B500 b600) at t450 2.2 m and Short backspin (B0 b600) at t500 1.96 m, all three
 *    fired at p400, 10.6° right of the center line, so they're taken on that line.
 *  - Any other wheels get a ball speed from their wheel speeds ([wheelSpeed]): fitted to the tested shots, the faster
 *    wheel gives about 0.0088 m/s per unit and the slower one about 0.0038 (B1000 b0 about 8.8 m/s, B600 b600 about
 *    7.5). They start from the tilt that sends that ball mid-table. Wheels too slow for that start from their preset's
 *    tilt (taken to land long), or between the two tested shots nearest in spin.
 *  - The flight model ([Flight]) fills in the rest. From the gun's height (34 cm) and the shot's launch angle (t406
 *    is level, 30° up from the gun's rest, so t500 is 6.9° up and t450 3.2° up), it finds the ball speed that lands
 *    the tested shot there (about 6.5 m/s for the topspin, 7.2 for the backspin, 5.3 for the short backspin), then
 *    how far that ball flies at every other angle: about 5 to 6 cm further per degree of tilt (13.5 steps) for the
 *    topspin and the short backspin, 8 cm for the backspin. The net stops balls aimed shorter than about 1.74 m from
 *    the robot's end line with the topspin, 1.83 m with the backspin and 1.73 m with the short backspin. Shorter balls
 *    need slower wheels.
 *  - If the flight model can't make a shot land at its tested spot, a straight line with a typical slope stands in.
 *  - Every test ball marked on the table pulls the line through what really happened, the nearest ones most.
 *    Test balls also correct pan, for all wheels together. Before any, pan is the plain angle from the gear ratio
 *    (p400 is 10.6° right, p-400 10.6° left), from a home pointing straight down the center line: the gun is centered
 *    on the table.
 */
class AimModel(private val calibration: Calibration) {
    private val panFit: PanFit by lazy { fitPan() }

    /** Tilt degrees in this model are degrees from home, at this many steps per degree (1/8 step). */
    private val tiltPerDeg8 = calibration.tilt.stepsPerDegree8

    /** Where the gun is level, in degrees from home. */
    private val levelDeg = calibration.tilt.levelSteps / tiltPerDeg8

    private val TestBall.tiltDeg: Double get() = tilt8 / tiltPerDeg8

    fun panFit(): PanFit = panFit

    fun aim(target: TablePoint, spin: SpinChoice, stepMode: Int): Aim {
        val range = calibration.rangeTo(target)
        val pan = panFit
        val panDeg = pan.scale * (calibration.directionTo(target) - calibration.homeDirection) + pan.offsetDeg

        val depth = depthFit(spin, range, stepMode)
        // Never below home: the gun rests on a stop there
        val low = maxOf(0.0, depth.anchorDeg - MAX_TILT_BELOW_ANCHOR)
        // Nor above t700 (at 1/8 step), the highest the firmware lets the gun go
        val high = maxOf(low, minOf(depth.anchorDeg + MAX_TILT_ABOVE_ANCHOR, Commands.MAX_TILT_EIGHTH_STEPS / tiltPerDeg8))
        var tiltDeg = depth.tiltFor(range, low, high)
        var outOfReach = (tiltDeg <= low && depth.rangeAt(low) > range + REACH_SLACK) ||
            (tiltDeg >= high && depth.rangeAt(high) < range - REACH_SLACK)

        val panPerDeg = Geometry.panStepsPerDegree(stepMode)
        val tiltPerDeg = calibration.tilt.stepsPerDegree(stepMode)
        val panSteps = (panDeg * panPerDeg).roundToInt().coerceIn(-Commands.MAX_SHOT_POSITION, Commands.MAX_SHOT_POSITION)
        val tiltSteps = (tiltDeg * tiltPerDeg).roundToInt().coerceIn(0, Commands.maxTiltSteps(stepMode))
        if (abs(panSteps / panPerDeg - panDeg) > 0.5 || abs(tiltSteps / tiltPerDeg - tiltDeg) > 0.5) outOfReach = true
        tiltDeg = tiltSteps / tiltPerDeg

        val warnings = mutableListOf<AimWarning>()
        val tests = calibration.testsWith(spin.wheels)
        val netLimit = depth.netLimitDeg
        val tooShort = if (netLimit != null) {
            // Shorter than the net lets these wheels reach, unless a test ball did land this short
            range < depth.rangeAt(netLimit) - REACH_SLACK &&
                tests.none { it.landedDepth()?.let { d -> d <= target.depth + LANDED_THIS_SHORT } == true }
        } else {
            target.depth < SHORT_DEPTH && tests.none { it.landedDepth()?.let { d -> abs(d - target.depth) < 0.15 } == true }
        }
        if (tooShort) warnings += AimWarning.TOO_SHORT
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
            tested = depth.fromTestedShot,
            speed = depth.speed,
        )
    }

    /** How far these wheels send the ball near [range], from the tested shots, the flight model and test balls. */
    fun depthFit(spin: SpinChoice, range: Double, stepMode: Int): DepthFit {
        val start = anchorFor(spin, stepMode)
        val anchor = start.tiltSteps8 / tiltPerDeg8
        val rangeAtAnchor = calibration.rangeTo(start.landing)
        val curve = flightCurve(spin, anchor - levelDeg, rangeAtAnchor)

        // Weighted least squares for (a, k) with the prior as two extra observations. With the flight model, a and k
        // correct it and start at 0; without it, they're the line itself and start at the tested shot and a typical slope.
        val slope = curve?.slopeAt(anchor - levelDeg) ?: priorMetresPerDegree(spin.top, spin.bottom)
        val a0 = if (curve != null) 0.0 else rangeAtAnchor
        val k0 = if (curve != null) 0.0 else slope
        val aSd = if (curve != null) CORRECTION_RANGE_SD else PRIOR_RANGE_SD
        val kSd = (if (curve != null) CORRECTION_SLOPE_RELATIVE_SD else PRIOR_SLOPE_RELATIVE_SD) * slope
        val priorA = 1.0 / (aSd * aSd)
        val priorK = 1.0 / (kSd * kSd)
        var s00 = priorA
        var s01 = 0.0
        var s11 = priorK
        var r0 = priorA * a0
        var r1 = priorK * k0
        var landed = 0
        for (test in calibration.testsWith(spin.wheels)) {
            // A ball in the net came down about at the net; one that went long, a little past the end line.
            // Both count for less than a marked spot.
            val (testRange, sd) = when (val landing = test.landing) {
                is Landing.Spot -> calibration.rangeTo(landing.point) to LANDING_SD
                Landing.Net -> Table.NET + calibration.behindEndLine to MISSED_SD
                Landing.Long -> Table.LENGTH + LONG_PAST_END + calibration.behindEndLine to MISSED_SD
            }
            val near = (testRange - range) / NEARBY_RANGE
            val w = exp(-0.5 * near * near) / (sd * sd)
            val u = test.tiltDeg - anchor
            // What's left to explain once the flight model has had its say
            val y = testRange - (curve?.rangeAt(test.tiltDeg - levelDeg) ?: 0.0)
            s00 += w
            s01 += w * u
            s11 += w * u * u
            r0 += w * y
            r1 += w * u * y
            if (test.landing is Landing.Spot) landed++
        }
        val det = s00 * s11 - s01 * s01
        var a = (r0 * s11 - r1 * s01) / det
        var k = (s00 * r1 - s01 * r0) / det
        // Noisy marks can't turn the line flat or backwards: keep the slope in range and refit the distance
        val minK = if (curve != null) -MAX_CORRECTION_DOWN * slope else MIN_SLOPE_FACTOR * slope
        val maxK = if (curve != null) MAX_CORRECTION_UP * slope else MAX_SLOPE_FACTOR * slope
        if (k < minK || k > maxK) {
            k = k.coerceIn(minK, maxK)
            a = (r0 - s01 * k) / s00
        }
        return DepthFit(anchor, landed, levelDeg, curve, a, k, start.tested)
    }

    /**
     * The shortest depth (from the robot's end line) these wheels reach by tilting before the net stops the ball,
     * or null if the flight model can't tell. A test ball that landed shorter wins.
     */
    fun shortestDepth(spin: SpinChoice, stepMode: Int): Double? {
        val probe = depthFit(spin, Table.NET + calibration.behindEndLine + SHORT_PROBE, stepMode)
        val limit = probe.netLimitDeg ?: return null
        val model = probe.rangeAt(maxOf(0.0, limit)) - calibration.behindEndLine
        val landed = calibration.testsWith(spin.wheels).mapNotNull { it.landedDepth() }.minOrNull()
        return if (landed != null) minOf(model, landed) else model
    }

    /**
     * How fast the wheels send the ball, fitted to the tested shots as this calibration sees them: the faster wheel
     * counts [WheelSpeed.fast] m/s per wheel unit, the slower one [WheelSpeed.slow]. Null if the tested shots can't say.
     */
    fun wheelSpeed(): WheelSpeed? = synchronized(wheelSpeeds) {
        val key = WheelSpeedKey(geometryKey(), calibration.tests)
        wheelSpeeds.getOrPut(key) { WheelSpeedEntry(fitWheelSpeed()) }.speed
    }

    private fun geometryKey() = GeometryKey(calibration.gunHeight, calibration.behindEndLine, calibration.gunLateral, levelDeg, tiltPerDeg8)

    private fun fitWheelSpeed(): WheelSpeed? {
        val netDistance = Table.NET + calibration.behindEndLine
        if (netDistance <= 0.2) return null
        // The speed each tested shot, and each test ball marked on the table, had to have to land where it did, against
        // its faster and slower wheel: test balls with any wheels teach the speeds of all of them
        data class Row(val faster: Double, val slower: Double, val speed: Double, val weight: Double)
        fun row(top: Int, bottom: Int, tilt8: Double, landing: TablePoint, weight: Double): Row? {
            val angle = tilt8 / tiltPerDeg8 - levelDeg
            val speed = Flight.speedFor(Flight.spinFor(top, bottom), angle, calibration.gunHeight, netDistance, calibration.rangeTo(landing))
            return speed?.let { Row(maxOf(top, bottom).toDouble(), minOf(top, bottom).toDouble(), it, weight) }
        }
        val rows = TESTED.mapNotNull { row(it.top, it.bottom, it.tiltSteps.toDouble(), it.landing, TESTED_SHOT_WEIGHT) } +
            calibration.tests.mapNotNull { test ->
                (test.landing as? Landing.Spot)?.let { row(test.wheels.top, test.wheels.bottom, test.tilt8, it.point, 1.0) }
            }
        if (rows.size < 2) return null
        // Weighted least squares for speed = fast × faster wheel + slow × slower wheel
        var s00 = 0.0
        var s01 = 0.0
        var s11 = 0.0
        var r0 = 0.0
        var r1 = 0.0
        for ((faster, slower, speed, w) in rows) {
            s00 += w * faster * faster
            s01 += w * faster * slower
            s11 += w * slower * slower
            r0 += w * faster * speed
            r1 += w * slower * speed
        }
        val det = s00 * s11 - s01 * s01
        var fast = if (abs(det) > 1e-9) (r0 * s11 - r1 * s01) / det else r0 / s00
        var slow = if (abs(det) > 1e-9) (s00 * r1 - s01 * r0) / det else 0.0
        // The slower wheel can't count for more than the faster one, nor slow the ball down
        if (slow < 0 || slow > fast) {
            slow = slow.coerceIn(0.0, maxOf(0.0, fast))
            fast = (r0 - s01 * slow) / s00
        }
        return if (fast > 0) WheelSpeed(fast, slow) else null
    }

    /**
     * Where a pair of wheels without a tested shot starts: the tilt that sends a ball at [speed] to the middle of the
     * table, or, if it can't fly that far, its longest ball.
     */
    private fun anchorFromSpeed(spin: SpinChoice, speed: Double): Anchor? = synchronized(speedAnchors) {
        val key = SpeedAnchorKey(spin.top, spin.bottom, (speed * 1e4).roundToInt(), geometryKey())
        speedAnchors.getOrPut(key) { SpeedAnchorEntry(searchAnchor(spin, speed)) }.anchor
    }

    private fun searchAnchor(spin: SpinChoice, speed: Double): Anchor? {
        val netDistance = Table.NET + calibration.behindEndLine
        if (netDistance <= 0.2) return null
        val s = Flight.spinFor(spin.top, spin.bottom)
        val mid = TablePoint(Table.MID, 0.0)
        val target = calibration.rangeTo(mid)
        fun range(deg: Double) = Flight.landing(speed, s, deg, calibration.gunHeight, netDistance)
        var longest: Pair<Double, Double>? = null
        var previous = SPEED_SEARCH_FROM_DEG - SPEED_SEARCH_STEP_DEG
        var deg = SPEED_SEARCH_FROM_DEG
        while (deg <= SPEED_SEARCH_TO_DEG) {
            val r = range(deg)
            if (r != null && r >= target) {
                var lo = previous
                var hi = deg
                repeat(30) {
                    val m = (lo + hi) / 2
                    if ((range(m) ?: 0.0) >= target) hi = m else lo = m
                }
                return Anchor((hi + levelDeg) * tiltPerDeg8, mid)
            }
            if (r != null && r > (longest?.second ?: 0.0)) longest = deg to r
            previous = deg
            deg += SPEED_SEARCH_STEP_DEG
        }
        return longest?.let { (d, r) -> Anchor((d + levelDeg) * tiltPerDeg8, TablePoint(r - calibration.behindEndLine, calibration.gunLateral)) }
    }

    /**
     * The wheels and launch angle for a training ball of [style] to bounce at [point]: the speed that lands it there at
     * the style's arc, made into wheels with the style's spin. A spot too short for the arc gets the slowest ball, its
     * wheel at [Commands.START_PWM] (slower may not start) or [ShotStyle.MIN_SPEED] if that's faster, launched to just
     * come down there; one too long for the fastest, a higher arc. Null if the wheel speeds can't be worked out.
     */
    fun styleShot(style: ShotStyle, point: TablePoint): StyleShot? {
        val wheels = wheelSpeed() ?: return null
        val netDistance = Table.NET + calibration.behindEndLine
        if (netDistance <= 0.2) return null
        val spin = Flight.SPIN_EFFICIENCY * style.spinRatio
        val height = calibration.gunHeight
        val range = calibration.rangeTo(point)
        val topDeg = Commands.MAX_TILT_EIGHTH_STEPS / tiltPerDeg8 - levelDeg
        fun landing(speed: Double, deg: Double) = Flight.landing(speed, spin, deg, height, netDistance)
        var speed = Flight.speedFor(spin, style.launchDeg, height, netDistance, range)
            ?.takeIf { v -> landing(v, style.launchDeg)?.let { abs(it - range) < LANDING_MATCH } == true }
        var angle = style.launchDeg
        var reachable = true
        val slowest = maxOf(ShotStyle.MIN_SPEED, wheels.minSpeed(style.spinRatio))
        if (speed == null || speed < slowest) {
            // Too short for this arc: the slowest ball, as high as it takes to clear the net and come down here
            speed = slowest
            val lowest = lowestClearingDeg(speed, spin, height, netDistance, topDeg) ?: return null
            angle = angleFor(speed, spin, range, lowest, topDeg, height, netDistance) ?: lowest
            // Even just over the net it comes down further than the spot: too close to the net for this ball
            reachable = (landing(speed, angle) ?: Double.MAX_VALUE) <= range + REACH_SLACK
        } else if (speed > minOf(ShotStyle.MAX_SPEED, wheels.maxSpeed(style.spinRatio))) {
            // Too long for the fastest ball, or for the wheels at half power: a higher arc
            speed = minOf(ShotStyle.MAX_SPEED, wheels.maxSpeed(style.spinRatio))
            angle = angleFor(speed, spin, range, style.launchDeg, topDeg, height, netDistance) ?: topDeg.also { reachable = false }
        }
        val (top, bottom) = wheels.wheelsFor(speed, style.spinRatio)
        return StyleShot(style, top, bottom, speed, angle, reachable)
    }

    /** How short a training ball of [style] can bounce, from the robot's end line: the slowest ball just over the net. */
    fun styleShortestDepth(style: ShotStyle): Double? {
        val slowest = maxOf(ShotStyle.MIN_SPEED, wheelSpeed()?.minSpeed(style.spinRatio) ?: return null)
        val netDistance = Table.NET + calibration.behindEndLine
        if (netDistance <= 0.2) return null
        val spin = Flight.SPIN_EFFICIENCY * style.spinRatio
        val topDeg = Commands.MAX_TILT_EIGHTH_STEPS / tiltPerDeg8 - levelDeg
        val lowest = lowestClearingDeg(slowest, spin, calibration.gunHeight, netDistance, topDeg) ?: return null
        val range = Flight.landing(slowest, spin, lowest, calibration.gunHeight, netDistance) ?: return null
        return range - calibration.behindEndLine
    }

    /** The lowest launch angle, up to [topDeg], whose ball clears the net. */
    private fun lowestClearingDeg(speed: Double, spin: Double, height: Double, netDistance: Double, topDeg: Double): Double? {
        var previous = SPEED_SEARCH_FROM_DEG
        var deg = SPEED_SEARCH_FROM_DEG
        while (deg <= topDeg) {
            if (Flight.landing(speed, spin, deg, height, netDistance) != null) {
                var lo = previous
                var hi = deg
                repeat(30) {
                    val m = (lo + hi) / 2
                    if (Flight.landing(speed, spin, m, height, netDistance) != null) hi = m else lo = m
                }
                return hi
            }
            previous = deg
            deg += SPEED_SEARCH_STEP_DEG
        }
        return null
    }

    /** The angle in [lowDeg]..[highDeg], where the ball flies further the higher it goes, that lands it [range] away. */
    private fun angleFor(speed: Double, spin: Double, range: Double, lowDeg: Double, highDeg: Double, height: Double, netDistance: Double): Double? {
        fun reaches(deg: Double) = (Flight.landing(speed, spin, deg, height, netDistance) ?: 0.0) >= range
        if (!reaches(highDeg)) return null
        if (reaches(lowDeg)) return lowDeg
        var lo = lowDeg
        var hi = highDeg
        repeat(40) {
            val m = (lo + hi) / 2
            if (reaches(m)) hi = m else lo = m
        }
        return hi
    }

    private fun flightCurve(spin: SpinChoice, anchorAboveLevel: Double, anchorRange: Double): FlightCurve? {
        val netDistance = Table.NET + calibration.behindEndLine
        if (netDistance <= 0.2) return null
        return cachedCurve(
            CurveKey(
                Flight.spinFor(spin.top, spin.bottom),
                anchorAboveLevel,
                anchorRange,
                calibration.gunHeight,
                netDistance,
                anchorAboveLevel - MAX_TILT_BELOW_ANCHOR,
                anchorAboveLevel + MAX_TILT_ABOVE_ANCHOR,
            ),
        )
    }

    private fun fitPan(): PanFit {
        val home = calibration.homeDirection
        val pairs = calibration.tests.mapNotNull { test ->
            val point = (test.landing as? Landing.Spot)?.point ?: return@mapNotNull null
            calibration.directionTo(point) - home to test.panDeg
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
        var r1 = 0.0 // Home points straight down the middle of the table: no correction before test balls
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

    /** The shot a pair of wheels' flight is worked out from: its tilt (steps at 1/8) and where it landed. */
    private data class Anchor(val tiltSteps8: Double, val landing: TablePoint, val tested: Boolean = false)

    private fun anchorFor(spin: SpinChoice, stepMode: Int): Anchor {
        TESTED.firstOrNull { it.top == spin.top && it.bottom == spin.bottom }?.let { return Anchor(it.tiltSteps.toDouble(), it.landing, tested = true) }
        // Other wheels: the ball speed they should give, from the tested shots, and the tilt that sends it mid-table
        wheelSpeed()?.speedOf(spin.top, spin.bottom)?.let { speed -> anchorFromSpeed(spin, speed)?.let { return it } }
        // Wheels too slow for that. A preset's tilt is in steps of the current step mode, like the 't' moves that apply
        // it; taken to land long
        spin.tilt?.let { return Anchor(it * 8.0 / stepMode, TablePoint(Table.LONG, 0.0)) }
        // Between the two tested shots whose spin is either side of this one
        val sorted = TESTED.sortedBy { spinRatio(it.top, it.bottom) }
        val s = spinRatio(spin.top, spin.bottom)
        val i = sorted.indexOfLast { spinRatio(it.top, it.bottom) <= s }.coerceIn(0, sorted.size - 2)
        val a = sorted[i]
        val b = sorted[i + 1]
        val f = ((s - spinRatio(a.top, a.bottom)) / (spinRatio(b.top, b.bottom) - spinRatio(a.top, a.bottom))).coerceIn(0.0, 1.0)
        return Anchor(a.tiltSteps + (b.tiltSteps - a.tiltSteps) * f, TablePoint(a.landing.depth + (b.landing.depth - a.landing.depth) * f, 0.0))
    }

    /** A shot tried on the robot: wheels, tilt and pan (steps from home at 1/8 step) and where it landed. */
    data class TestedShot(val top: Int, val bottom: Int, val tiltSteps: Int, val landing: TablePoint, val panSteps: Int = 400)

    companion object {
        /**
         * Where a ball fired at p400 crosses [depth]: 10.6° right of the center line (144:17 pan gears, home straight down
         * the middle), from the gun 25 cm over the table. The videos saw the player's half almost edge-on and put the
         * tested shots' bounces 39 to 47 cm right of center; balls fired at p400 and p-400 later came down about 11°
         * either side of the center line, so the videos' depths stand but the bounces are on this line.
         */
        private fun onP400Line(depth: Double): TablePoint {
            val gunDepth = -Calibration.DEFAULT_BEHIND_END_LINE
            val p400Deg = Geometry.SIDE_STEPS / Geometry.panStepsPerDegree(8)
            return TablePoint(depth, (depth - gunDepth) * tan(Math.toRadians(p400Deg)))
        }

        val TESTED = listOf(
            // Measured from video: B750 b0 at t500 (6.9° up) and p400, bounced 2.03 m from the robot's end line, 66 cm past
            // the net (33 cm right of center), about 10 frames (0.33 s) after leaving the gun
            TestedShot(750, 0, 500, onP400Line(2.03)),
            // Measured from video: B500 b600 at t450 and p400, seven balls bounced 2.0 to 2.3 m from the robot's end line:
            // 2.2 m, 83 cm past the net (37 cm right of center)
            TestedShot(500, 600, 450, onP400Line(2.20)),
            // Measured from video: B0 b600 at t500 and p400, three balls bounced 1.93 to 1.97 m from the robot's end line:
            // 1.96 m, 59 cm past the net (32 cm right of center)
            TestedShot(0, 600, 500, onP400Line(1.96)),
        )

        /** Without the flight model: shorter than this, a fast ball tilted down may not clear the net. */
        const val SHORT_DEPTH = 2.0
        /**
         * How far below its anchor a pair of wheels is aimed. A slow ball's anchor is its longest ball, about 40° up, and
         * it lands short of the middle launched only 10 to 15° up, so the curve reaches well down; it stops at the net.
         */
        private const val MAX_TILT_BELOW_ANCHOR = 40.0
        private const val MAX_TILT_ABOVE_ANCHOR = 20.0
        private const val SAME_HEIGHT_DEG = 0.25
        private const val REACH_SLACK = 0.02
        private const val LANDED_THIS_SHORT = 0.05
        private const val SHORT_PROBE = 0.6

        private const val CORRECTION_RANGE_SD = 0.20
        private const val CORRECTION_SLOPE_RELATIVE_SD = 0.4
        private const val MAX_CORRECTION_DOWN = 0.7
        private const val MAX_CORRECTION_UP = 2.0

        private data class CurveKey(
            val spin: Double,
            val anchorDeg: Double,
            val anchorRange: Double,
            val height: Double,
            val netDistance: Double,
            val fromDeg: Double,
            val toDeg: Double,
        )

        private class CurveEntry(val curve: FlightCurve?)

        private data class GeometryKey(
            val height: Double,
            val behind: Double,
            val lateral: Double,
            val levelDeg: Double,
            val stepsPerDeg: Double,
        )

        private class WheelSpeedEntry(val speed: WheelSpeed?)

        private data class WheelSpeedKey(val geometry: GeometryKey, val tests: List<TestBall>)

        private val wheelSpeeds = object : LinkedHashMap<WheelSpeedKey, WheelSpeedEntry>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<WheelSpeedKey, WheelSpeedEntry>?) = size > 8
        }

        /** A tested shot counts as much as this many test balls when the wheel speeds are fitted. */
        private const val TESTED_SHOT_WEIGHT = 3.0

        /** How close [styleShot]'s speed must land the ball to the spot, in metres. */
        private const val LANDING_MATCH = 0.01

        private data class SpeedAnchorKey(val top: Int, val bottom: Int, val speed: Int, val geometry: GeometryKey)

        private class SpeedAnchorEntry(val anchor: Anchor?)

        private val speedAnchors = object : LinkedHashMap<SpeedAnchorKey, SpeedAnchorEntry>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SpeedAnchorKey, SpeedAnchorEntry>?) = size > 64
        }

        private const val SPEED_SEARCH_FROM_DEG = -10.0
        private const val SPEED_SEARCH_TO_DEG = 45.0
        private const val SPEED_SEARCH_STEP_DEG = 0.5

        /** Flight curves take a few milliseconds each: keep the recent ones. */
        private val curves = object : LinkedHashMap<CurveKey, CurveEntry>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CurveKey, CurveEntry>?) = size > 48
        }

        private fun cachedCurve(key: CurveKey): FlightCurve? = synchronized(curves) {
            curves.getOrPut(key) {
                CurveEntry(FlightCurve.through(key.spin, key.anchorDeg, key.anchorRange, key.height, key.netDistance, key.fromDeg, key.toDeg))
            }.curve
        }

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

    }
}
