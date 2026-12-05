package com.pongbot.controller.model

/** How hard a training ball is. */
enum class Level(val label: String) {
    BEGINNER("Beginner"),
    INTERMEDIATE("Intermediate"),
    ADVANCED("Advanced"),
}

/**
 * A training ball: topspin or backspin at a level. Where it should bounce decides its wheels and height. The level keeps
 * the amount of spin and the arc (beginner balls fly higher and slower, advanced ones lower and faster), and the ball
 * goes faster the further it has to fly, so every length gets its own wheels. A spot too short for the arc gets the
 * slowest ball ([MIN_SPEED]), lifted just enough to clear the net.
 */
data class ShotStyle(val kind: SpinKind, val level: Level) {
    init {
        require(kind != SpinKind.NONE) { "A training ball has topspin or backspin" }
    }

    val name: String get() = "${level.label} ${kind.label.lowercase()}"

    /** The wheels' spin ratio, from -1 (bottom wheel only) to 1 (top wheel only), as [AimModel.spinRatio] counts it. */
    val spinRatio: Double
        get() = when (kind) {
            SpinKind.TOPSPIN -> when (level) {
                Level.BEGINNER -> 0.5
                Level.INTERMEDIATE, Level.ADVANCED -> 1.0
            }
            else -> when (level) {
                Level.BEGINNER -> -0.3
                Level.INTERMEDIATE -> -0.6
                Level.ADVANCED -> -1.0
            }
        }

    /** The launch angle above level the ball keeps while it's fast enough. */
    val launchDeg: Double
        get() = when (kind) {
            SpinKind.TOPSPIN -> when (level) {
                Level.BEGINNER -> 12.0
                Level.INTERMEDIATE -> 8.0
                Level.ADVANCED -> 4.0
            }
            else -> when (level) {
                Level.BEGINNER -> 12.0
                Level.INTERMEDIATE -> 9.0
                Level.ADVANCED -> 6.0
            }
        }

    companion object {
        val ALL: List<ShotStyle> = listOf(SpinKind.TOPSPIN, SpinKind.BACKSPIN).flatMap { kind -> Level.entries.map { ShotStyle(kind, it) } }

        /** The slowest training ball, m/s: about 480 on one wheel. Slower is outside what the robot was tested at. */
        const val MIN_SPEED = 4.0

        /** The fastest, m/s: about 1300 on one wheel. */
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

/** A target with a training style takes the wheels its spot needs, as [model] sees it now. Manual targets stay. */
fun Target.restyled(model: AimModel): Target {
    val style = style ?: return this
    val shot = model.styleShot(style, point) ?: return this
    return if (spin == shot.choice) this else copy(spin = shot.choice)
}

fun TargetProgram.restyled(model: AimModel): TargetProgram {
    val targets = targets.map { it.restyled(model) }
    return if (targets == this.targets) this else copy(targets = targets)
}
