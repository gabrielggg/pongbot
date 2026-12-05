package com.pongbot.controller.model

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A spot on the table, in metres. [depth] is measured from the robot's end line towards the player (the net is at
 * 1.37, the player's end line at 2.74). [lateral] is measured from the centre line, positive to the right as the
 * player sees it, which is the right of the table drawing and positive pan.
 */
data class TablePoint(val depth: Double, val lateral: Double)

/** A regulation table and the spots the app offers on the player's half. */
object Table {
    const val LENGTH = 2.74
    const val WIDTH = 1.525
    const val NET = 1.37
    const val HALF_WIDTH = WIDTH / 2

    /**
     * The band past the net where no target can go, in metres. The robot's slowest training ball comes down 22 to 26 cm
     * past the net at the shortest, and a ball shorter than this would be unrealistic anyway. The table shows the band.
     */
    const val NO_TARGET_ZONE = 0.30

    /** Targets stay out of that band, and a little inside the rest of the player's half. */
    const val MIN_TARGET_DEPTH = NET + NO_TARGET_ZONE
    const val MAX_TARGET_DEPTH = LENGTH - 0.03
    const val MAX_TARGET_LATERAL = HALF_WIDTH - 0.03

    /** Landings can be marked a little past the edges too. */
    const val MARK_MARGIN = 0.25

    /** The 3 x 3 grid: short, mid and long, by left, center and right. */
    const val SHORT = NET + 0.45
    const val MID = 2.20
    const val LONG = LENGTH - 0.15
    const val SIDE = 0.50
    val DEPTHS = listOf(SHORT, MID, LONG)
    val LATERALS = listOf(-SIDE, 0.0, SIDE)

    fun clampTarget(point: TablePoint) = TablePoint(
        point.depth.coerceIn(MIN_TARGET_DEPTH, MAX_TARGET_DEPTH),
        point.lateral.coerceIn(-MAX_TARGET_LATERAL, MAX_TARGET_LATERAL),
    )

    fun clampMark(point: TablePoint) = TablePoint(
        point.depth.coerceIn(NET, LENGTH + MARK_MARGIN),
        point.lateral.coerceIn(-HALF_WIDTH - MARK_MARGIN, HALF_WIDTH + MARK_MARGIN),
    )

    /** The nearest of the nine grid spots. */
    fun snap(point: TablePoint) = TablePoint(
        DEPTHS.minBy { abs(it - point.depth) },
        LATERALS.minBy { abs(it - point.lateral) },
    )

    fun isOnTable(point: TablePoint) =
        point.depth in NET..LENGTH && abs(point.lateral) <= HALF_WIDTH

    /** "Long left", "Short center", ... from the nearest grid spot. */
    fun name(point: TablePoint): String {
        val row = when (DEPTHS.minBy { abs(it - point.depth) }) {
            SHORT -> "Short"
            MID -> "Mid"
            else -> "Long"
        }
        val column = when (LATERALS.minBy { abs(it - point.lateral) }) {
            -SIDE -> "left"
            0.0 -> "center"
            else -> "right"
        }
        return "$row $column"
    }

    /** "45 cm past the net · 20 cm left" */
    fun describe(point: TablePoint): String {
        val past = ((point.depth - NET) * 100).roundToInt()
        val side = (point.lateral * 100).roundToInt()
        val across = when {
            side == 0 -> "on the center line"
            side < 0 -> "${-side} cm left"
            else -> "$side cm right"
        }
        return "$past cm past the net · $across"
    }
}

/** The wheels a target is fired with, copied from a shot preset so later changes to the preset don't move it. */
data class SpinChoice(val name: String, val top: Int, val bottom: Int, val tilt: Int? = null) {
    val kind: SpinKind get() = SpinInfo.of(top, bottom).kind
    val wheels: Wheels get() = Wheels(top, bottom)

    companion object {
        fun of(preset: ShotPreset) = SpinChoice(preset.name, preset.top, preset.bottom, preset.tilt)
    }
}

/** A pair of wheel speeds. Test balls are kept per pair: each spin and speed flies its own way. */
data class Wheels(val top: Int, val bottom: Int)

/**
 * One spot in a program: where, with which spin, and how many balls in a row. With a training [style] the wheels in
 * [spin] are the ones the style needs at this spot, worked out again whenever the spot or the aim changes
 * ([restyled]); without one, [spin] is a shot picked by hand.
 */
data class Target(val id: Long, val point: TablePoint, val spin: SpinChoice, val balls: Int = 1, val style: ShotStyle? = null) {
    init {
        require(balls in 1..MAX_BALLS) { "1 to 9 balls" }
    }

    companion object {
        const val MAX_BALLS = 9
    }
}

/** A list of targets fired in turn, round after round. */
data class TargetProgram(val targets: List<Target> = emptyList(), val secondsPerBall: Double = 2.0) {
    val ballsPerRound: Int get() = targets.sumOf { it.balls }

    /** Places where the wheels change, each costing the robot about a second. */
    val spinChanges: Int
        get() = if (targets.size < 2) 0 else targets.indices.count { i -> targets[i].spin.wheels != targets[(i + 1) % targets.size].spin.wheels }

    fun target(id: Long?): Target? = targets.firstOrNull { it.id == id }

    fun update(id: Long, change: (Target) -> Target) = copy(targets = targets.map { if (it.id == id) change(it) else it })

    fun nextId(): Long = (targets.maxOfOrNull { it.id } ?: 0L) + 1

    /** Same targets, ignoring the rate. */
    fun sameTargets(other: TargetProgram?): Boolean = other != null && targets == other.targets

    companion object {
        /** The firmware's MAX_PROGRAM_STEPS. */
        const val MAX_TARGETS = 16
    }
}

data class TargetPreset(val name: String, val program: TargetProgram, val builtIn: Boolean = false)

object BuiltInTargets {
    private val model by lazy { AimModel(Calibration()) }

    private fun style(kind: SpinKind, level: Level) = ShotStyle(kind, level)

    private val topspin = style(SpinKind.TOPSPIN, Level.INTERMEDIATE)
    private val backspin = style(SpinKind.BACKSPIN, Level.INTERMEDIATE)

    private fun program(seconds: Double, vararg spots: Triple<TablePoint, ShotStyle, Int>) = TargetProgram(
        spots.mapIndexed { i, (point, style, balls) ->
            Target(i + 1L, point, SpinChoice(style.name, 0, 0, null), balls, style).restyled(model)
        },
        seconds,
    )

    private fun at(depth: Double, lateral: Double) = TablePoint(depth, lateral)

    val programs: List<TargetPreset> by lazy {
        listOf(
            TargetPreset(
                "Long corners",
                program(2.0, Triple(at(Table.LONG, -Table.SIDE), topspin, 2), Triple(at(Table.LONG, Table.SIDE), topspin, 2)),
                builtIn = true,
            ),
            TargetPreset(
                "Short, then long",
                program(
                    2.5,
                    // 38 cm past the net
                    Triple(at(1.75, 0.0), backspin, 1),
                    Triple(at(Table.LONG, Table.SIDE), topspin, 1),
                    Triple(at(Table.LONG, -Table.SIDE), topspin, 1),
                ),
                builtIn = true,
            ),
            TargetPreset(
                "Falkenberg",
                program(
                    1.5,
                    Triple(at(Table.LONG, -Table.SIDE), topspin, 1),
                    Triple(at(Table.MID, -0.15), topspin, 1),
                    Triple(at(Table.LONG, Table.SIDE), topspin, 1),
                ),
                builtIn = true,
            ),
            TargetPreset(
                "Mixed spin",
                program(
                    2.5,
                    Triple(at(Table.LONG, 0.0), topspin, 1),
                    Triple(at(Table.MID, 0.0), backspin, 1),
                    Triple(at(Table.LONG, 0.3), style(SpinKind.TOPSPIN, Level.ADVANCED), 1),
                ),
                builtIn = true,
            ),
            TargetPreset(
                "Beginner rally",
                program(
                    2.5,
                    Triple(at(Table.MID, -0.3), style(SpinKind.TOPSPIN, Level.BEGINNER), 1),
                    Triple(at(Table.MID, 0.3), style(SpinKind.TOPSPIN, Level.BEGINNER), 1),
                    Triple(at(1.85, 0.0), style(SpinKind.BACKSPIN, Level.BEGINNER), 1),
                ),
                builtIn = true,
            ),
            TargetPreset(
                "Advanced pressure",
                program(
                    1.5,
                    Triple(at(Table.LONG, -Table.SIDE), style(SpinKind.TOPSPIN, Level.ADVANCED), 1),
                    Triple(at(1.75, 0.2), style(SpinKind.BACKSPIN, Level.ADVANCED), 1),
                    Triple(at(Table.LONG, Table.SIDE), style(SpinKind.TOPSPIN, Level.ADVANCED), 1),
                ),
                builtIn = true,
            ),
        )
    }
}
