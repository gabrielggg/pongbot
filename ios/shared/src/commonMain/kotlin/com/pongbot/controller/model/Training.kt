package com.pongbot.controller.model

import com.pongbot.controller.robot.Commands

/** How hard a training ball is. */
enum class Level(val label: String) {
    BEGINNER("Beginner"),
    INTERMEDIATE("Intermediate"),
    ADVANCED("Advanced"),
}

/**
 * A training ball: topspin, backspin or no spin, at a level. Where it should bounce decides its wheel speeds and height.
 *
 * A spinning ball turns one wheel only: the top one for topspin, the bottom one for backspin. A wheel needs about
 * [Commands.START_PWM] to start turning, and with both wheels at that or more the ball is already fast (about 6.3 m/s)
 * and has almost no spin, so a slow ball can't mix them. A ball with no spin turns both wheels at the same speed, so
 * it's never slower than that: it can't come down shorter than about 1.77 m from the robot's end line.
 *
 * The level sets the arc: beginner balls fly higher and slower, so their wheels turn slower and they spin less; advanced
 * ones fly lower and faster, with more spin. The ball goes faster the further it has to fly, so every length gets its
 * own wheel speeds. A spot too short for the arc gets the slowest ball, its wheels at [Commands.START_PWM], launched to
 * just clear the net and come down there.
 */
data class ShotStyle(val kind: SpinKind, val level: Level) {
    val name: String get() = "${level.label} ${kind.label.lowercase()}"

    /**
     * The wheels' spin ratio, as [AimModel.spinRatio] counts it: 1, top wheel only, -1, bottom wheel only, or 0, both
     * wheels at the same speed.
     */
    val spinRatio: Double
        get() = when (kind) {
            SpinKind.TOPSPIN -> 1.0
            SpinKind.BACKSPIN -> -1.0
            SpinKind.NONE -> 0.0
        }

    /** The launch angle above level the ball keeps while it's fast enough. */
    val launchDeg: Double
        get() = when (kind) {
            SpinKind.TOPSPIN -> when (level) {
                Level.BEGINNER -> 14.0
                Level.INTERMEDIATE -> 8.0
                Level.ADVANCED -> 4.0
            }
            SpinKind.BACKSPIN -> when (level) {
                Level.BEGINNER -> 14.0
                Level.INTERMEDIATE -> 9.0
                Level.ADVANCED -> 6.0
            }
            SpinKind.NONE -> when (level) {
                Level.BEGINNER -> 14.0
                Level.INTERMEDIATE -> 8.0
                Level.ADVANCED -> 5.0
            }
        }

    companion object {
        val ALL: List<ShotStyle> = SpinKind.entries.flatMap { kind -> Level.entries.map { ShotStyle(kind, it) } }

        /**
         * The slowest training ball, m/s, if its wheels at [Commands.START_PWM] would be slower (about 4.4 m/s with one
         * wheel, 6.3 with both): wheels test balls show to be weak still don't fire balls slower than the robot was
         * tested at, which may not clear the net.
         */
        const val MIN_SPEED = 4.0

        /** The fastest, m/s: about 1250 on one wheel. */
        const val MAX_SPEED = 11.0
    }
}

/**
 * What a training ball needs to bounce at a spot: the wheels, its speed and its launch angle above level.
 * [reachable] is false when the spot is shorter than the slowest ball can come down, too close to the net.
 */
data class StyleShot(
    val style: ShotStyle,
    val top: Int,
    val bottom: Int,
    val speed: Double,
    val launchDeg: Double,
    val reachable: Boolean,
) {
    /** The wheels as a target's spin. The height comes from the aim model, so there's no preset tilt. */
    val choice: SpinChoice get() = SpinChoice(style.name, top, bottom, null)
}

/** A target takes the wheels its training ball needs at its spot, as [model] sees it now. */
fun Target.restyled(model: AimModel): Target {
    val shot = model.styleShot(style, point) ?: return this
    return if (spin == shot.choice) this else copy(spin = shot.choice)
}

fun TargetProgram.restyled(model: AimModel): TargetProgram {
    val targets = targets.map { it.restyled(model) }
    return if (targets == this.targets) this else copy(targets = targets)
}
