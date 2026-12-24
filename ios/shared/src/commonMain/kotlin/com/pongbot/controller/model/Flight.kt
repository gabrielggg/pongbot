package com.pongbot.controller.model

import com.pongbot.controller.util.toRadians
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A table tennis ball's flight from the robot's gun: gravity, air drag and the Magnus force of its spin, in the upright
 * plane of the shot. Distances are flat along the table from the gun; angles are degrees above level.
 */
object Flight {
    private const val G = 9.81
    private const val BALL_RADIUS = 0.02
    private const val BALL_MASS = 0.0027
    private const val AIR_DENSITY = 1.2
    private const val DRAG_COEFFICIENT = 0.45
    private const val NET_HEIGHT = 0.1525
    private const val DT = 0.0005
    private const val MAX_STEPS = 10000
    private const val AREA = PI * BALL_RADIUS * BALL_RADIUS
    private const val K_DRAG = 0.5 * AIR_DENSITY * DRAG_COEFFICIENT * AREA / BALL_MASS
    private const val K_LIFT = 0.5 * AIR_DENSITY * AREA / BALL_MASS

    /**
     * How much of the two wheels' speed difference becomes spin. All of it would need impossible ball speeds for the
     * tested shots; half keeps them believable. Lengths and heights barely depend on it, only the speeds do.
     */
    const val SPIN_EFFICIENCY = 0.3
    const val MIN_SPEED = 2.0
    const val MAX_SPEED = 60.0

    /** Spin at launch as r·ω/v, positive for topspin, from the wheel speeds. */
    fun spinFor(top: Int, bottom: Int): Double = SPIN_EFFICIENCY * AimModel.spinRatio(top, bottom)

    /**
     * How far a ball flies before its first bounce, flat from the gun, or null if it doesn't get over the net.
     * [height] is the gun's height above the table and [netDistance] the flat distance from the gun to the net.
     */
    fun landing(speed: Double, spin: Double, angleDeg: Double, height: Double, netDistance: Double): Double? {
        val spinSpeed = spin * speed // r·ω, taken as constant over a flight of a fraction of a second
        val sign = if (spinSpeed >= 0) 1.0 else -1.0
        val angle = toRadians(angleDeg)
        var x = 0.0
        var y = height
        var vx = speed * cos(angle)
        var vy = speed * sin(angle)
        repeat(MAX_STEPS) {
            val v = hypot(vx, vy)
            val s = abs(spinSpeed) / v
            val drag = K_DRAG * v
            val lift = K_LIFT * s / (2 * s + 1) * v
            // Topspin pushes the ball down relative to its flight, backspin up
            val ax = -drag * vx + sign * lift * vy
            val ay = -G - drag * vy - sign * lift * vx
            val nx = x + vx * DT
            val ny = y + vy * DT
            // Where exactly in this step the ball passes the net and meets the table, so lengths change smoothly
            if (x < netDistance && nx >= netDistance) {
                val atNet = y + (ny - y) * (netDistance - x) / (nx - x)
                if (atNet < NET_HEIGHT + BALL_RADIUS) return null
            }
            if (ny <= BALL_RADIUS) {
                val landed = x + (nx - x) * (y - BALL_RADIUS) / (y - ny)
                return if (landed >= netDistance) landed else null
            }
            x = nx
            y = ny
            vx += ax * DT
            vy += ay * DT
        }
        return null
    }

    /** The ball speed that lands a ball [range] from the gun when launched at [angleDeg], or null if none can. */
    fun speedFor(spin: Double, angleDeg: Double, height: Double, netDistance: Double, range: Double): Double? {
        fun reaches(speed: Double) = landing(speed, spin, angleDeg, height, netDistance)?.let { it >= range } == true
        if (!reaches(MAX_SPEED)) return null
        var lo = MIN_SPEED
        var hi = MAX_SPEED
        repeat(50) {
            val mid = (lo + hi) / 2
            if (reaches(mid)) hi = mid else lo = mid
        }
        return hi
    }
}

/**
 * How far one ball speed and spin flies against the gun's angle, every [STEP_DEG] degrees. Below [netLimitDeg] the
 * ball doesn't clear the net; the curve carries on there as a straight line, so test balls that did land lower can
 * still pull the aim through it.
 */
class FlightCurve private constructor(
    private val firstDeg: Double,
    private val ranges: DoubleArray,
    private val limitIndex: Int,
    val speed: Double,
) {
    /** The lowest angle above level whose ball clears the net. */
    val netLimitDeg: Double get() = firstDeg + limitIndex * STEP_DEG

    private val lastDeg: Double get() = firstDeg + (ranges.size - 1) * STEP_DEG

    fun rangeAt(angleDeg: Double): Double = when {
        angleDeg <= netLimitDeg -> ranges[limitIndex] + slopeBetween(limitIndex, limitIndex + 1) * (angleDeg - netLimitDeg)
        angleDeg >= lastDeg -> ranges.last() + slopeBetween(ranges.size - 2, ranges.size - 1) * (angleDeg - lastDeg)
        else -> {
            val position = (angleDeg - firstDeg) / STEP_DEG
            val i = position.toInt().coerceIn(limitIndex, ranges.size - 2)
            val f = position - i
            ranges[i] + (ranges[i + 1] - ranges[i]) * f
        }
    }

    /** Metres further per degree more, around [angleDeg]. */
    fun slopeAt(angleDeg: Double): Double {
        val i = ((angleDeg - firstDeg) / STEP_DEG).roundToInt().coerceIn(limitIndex, ranges.size - 2)
        return slopeBetween(i, i + 1)
    }

    private fun slopeBetween(i: Int, j: Int): Double {
        if (j >= ranges.size || i < limitIndex) return MIN_SLOPE
        return ((ranges[j] - ranges[i]) / ((j - i) * STEP_DEG)).coerceAtLeast(MIN_SLOPE)
    }

    companion object {
        const val STEP_DEG = 0.1
        private const val MIN_SLOPE = 0.005

        /**
         * The curve for the speed that sends a ball launched at [anchorDeg] to [anchorRange], from [fromDeg] to
         * [toDeg] above level, or null if no speed lands it there.
         */
        fun through(
            spin: Double,
            anchorDeg: Double,
            anchorRange: Double,
            height: Double,
            netDistance: Double,
            fromDeg: Double,
            toDeg: Double,
        ): FlightCurve? {
            val speed = Flight.speedFor(spin, anchorDeg, height, netDistance, anchorRange) ?: return null
            val count = ((toDeg - fromDeg) / STEP_DEG).roundToInt() + 1
            val anchorIndex = ((anchorDeg - fromDeg) / STEP_DEG).roundToInt().coerceIn(0, count - 1)
            val ranges = DoubleArray(count) { Double.NaN }
            // Upwards from the anchor to the top, then down until the net stops the ball: every lower angle does too
            for (i in anchorIndex until count) {
                ranges[i] = Flight.landing(speed, spin, fromDeg + i * STEP_DEG, height, netDistance) ?: Double.NaN
            }
            var limit = anchorIndex
            for (i in anchorIndex - 1 downTo 0) {
                val range = Flight.landing(speed, spin, fromDeg + i * STEP_DEG, height, netDistance) ?: break
                ranges[i] = range
                limit = i
            }
            if (ranges[limit].isNaN() || (limit until count).any { ranges[it].isNaN() } || count - limit < 2) return null
            return FlightCurve(fromDeg, ranges, limit, speed)
        }
    }
}
