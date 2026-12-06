package com.pongbot.controller.model

import com.pongbot.controller.robot.Commands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Training balls: topspin or backspin at a level, with the wheels and height worked out for every spot. */
class TrainingTest {
    private val model = AimModel(Calibration())
    private val styles = ShotStyle.ALL

    private fun shot(style: ShotStyle, depth: Double, lateral: Double = 0.0) = model.styleShot(style, TablePoint(depth, lateral))!!

    /** Topspin and backspin, which turn one wheel. */
    private val spinning = styles.filter { it.kind != SpinKind.NONE }

    @Test
    fun nineStylesWithTheirSpinAndArc() {
        assertEquals(9, styles.size)
        for (style in styles) {
            val s = shot(style, 2.2)
            when (style.kind) {
                // One wheel each for spin: the top one for topspin, the bottom one for backspin
                SpinKind.TOPSPIN -> assertTrue("$style top wheel only", s.top > 0 && s.bottom == 0)
                SpinKind.BACKSPIN -> assertTrue("$style bottom wheel only", s.bottom > 0 && s.top == 0)
                // No spin: both wheels at the same speed
                SpinKind.NONE -> assertTrue("$style both wheels alike: B${s.top} b${s.bottom}", s.top > 0 && s.top == s.bottom)
            }
            assertEquals(style.spinRatio, AimModel.spinRatio(s.top, s.bottom), 1e-9)
            // Mid-table every spinning style keeps its own arc
            if (style.kind != SpinKind.NONE) assertEquals(style.launchDeg, s.launchDeg, 0.01)
        }
        assertEquals("Beginner topspin", styles.first().name)
        assertEquals("Advanced no spin", styles.last().name)
    }

    @Test
    fun noSpinBallsTurnBothWheelsAtFiveHundredOrMore() {
        // Both wheels at 500, the least that starts them, already fire a ball at about 6.3 m/s
        assertEquals(6.3, model.wheelSpeed()!!.minSpeed(0.0), 0.1)
        for (level in Level.entries) {
            val style = ShotStyle(SpinKind.NONE, level)
            // That slowest ball, launched about level, comes down about 1.77 m out, 40 cm past the net: the first 10 cm
            // past the band by the net are out of its reach
            assertEquals(1.77, model.styleShortestDepth(style)!!, 0.02)
            assertFalse(shot(style, Table.MIN_TARGET_DEPTH).reachable)
            val short = shot(style, 1.8)
            assertTrue(short.reachable)
            assertEquals(Commands.START_PWM, short.top)
            assertEquals(Commands.START_PWM, short.bottom)
            assertTrue("${short.launchDeg}", short.launchDeg < style.launchDeg)
        }
        // Further out the intermediate and advanced balls keep their arc and go faster the further they fly
        for (level in listOf(Level.INTERMEDIATE, Level.ADVANCED)) {
            val style = ShotStyle(SpinKind.NONE, level)
            val shots = listOf(2.35, 2.5, 2.69).map { shot(style, it) }
            assertTrue("$style ${shots.map { it.launchDeg }}", shots.all { abs(it.launchDeg - style.launchDeg) < 0.01 })
            assertTrue("$style ${shots.map { it.top }}", shots.zipWithNext().all { (a, b) -> b.speed > a.speed + 0.1 && b.top > a.top })
        }
        // ... the advanced ball fastest and lowest
        val beginner = shot(ShotStyle(SpinKind.NONE, Level.BEGINNER), 2.6)
        val advanced = shot(ShotStyle(SpinKind.NONE, Level.ADVANCED), 2.6)
        assertTrue(beginner.speed < advanced.speed && beginner.launchDeg > advanced.launchDeg)
    }

    @Test
    fun everyLengthGetsItsOwnWheels() {
        for (style in spinning) {
            // From 1.9 m: shorter, the high-arc beginner backspin is already the slowest ball (its wheel at 500)
            val depths = listOf(1.9, 2.05, 2.2, 2.35, 2.5, 2.69)
            val speeds = depths.map { shot(style, it).speed }
            // Further needs faster, a little more every time: many shorts and many longs, not two settings
            assertTrue("$style speeds $speeds", speeds.zipWithNext().all { (a, b) -> b > a + 0.1 })
            val wheels = depths.map { shot(style, it).let { s -> maxOf(s.top, s.bottom) } }
            assertEquals("$style wheels $wheels", depths.size, wheels.distinct().size)
        }
    }

    @Test
    fun beginnerBallsAreSlowerHigherAndSpinLessThanAdvancedOnes() {
        for (kind in listOf(SpinKind.TOPSPIN, SpinKind.BACKSPIN)) {
            val beginner = shot(ShotStyle(kind, Level.BEGINNER), 2.4)
            val intermediate = shot(ShotStyle(kind, Level.INTERMEDIATE), 2.4)
            val advanced = shot(ShotStyle(kind, Level.ADVANCED), 2.4)
            assertTrue("$kind speeds", beginner.speed < intermediate.speed && intermediate.speed < advanced.speed)
            assertTrue("$kind arcs", beginner.launchDeg > intermediate.launchDeg && intermediate.launchDeg > advanced.launchDeg)
            // The spin comes from the one wheel: the slower it turns, the less the ball spins
            fun wheel(s: StyleShot) = maxOf(s.top, s.bottom)
            assertTrue("$kind wheels", wheel(beginner) < wheel(intermediate) && wheel(intermediate) < wheel(advanced))
            assertTrue("$kind beginner ${wheel(beginner)}, advanced ${wheel(advanced)}", wheel(beginner) < 0.9 * wheel(advanced))
        }
        // Intermediate backspin at 1.96 m flies a little higher than the tested short backspin there (9° up against 6.9°
        // at t500), so its bottom wheel turns a little slower than that shot's b600
        assertTrue(shot(ShotStyle(SpinKind.BACKSPIN, Level.INTERMEDIATE), 1.96).bottom in 540..595)
    }

    @Test
    fun everyWheelIsOffOrFastEnoughToStart() {
        // About 500 starts a wheel by itself: no training ball asks for less, even when test balls say the wheels are
        // faster or slower than thought
        var strong = Calibration()
        repeat(20) { strong = strong.plus(TestBall(Wheels(600, 0), 0.0, 450.0, Landing.Spot(TablePoint(2.6, 0.0)))) }
        var weak = Calibration()
        repeat(20) { weak = weak.plus(TestBall(Wheels(1500, 0), 0.0, 450.0, Landing.Spot(TablePoint(1.9, 0.0)))) }
        val strongModel = AimModel(strong)
        assertTrue(strongModel.wheelSpeed()!!.fast > model.wheelSpeed()!!.fast * 1.15)
        for (m in listOf(model, strongModel, AimModel(weak))) {
            for (style in styles) {
                for (depth in listOf(1.45, 1.6, 1.7, 1.8, 2.0, 2.3, Table.MAX_TARGET_DEPTH)) {
                    for (lateral in listOf(-0.7, 0.0, 0.7)) {
                        val s = m.styleShot(style, TablePoint(depth, lateral))!!
                        if (style.kind == SpinKind.NONE) {
                            assertEquals("$style at $depth, $lateral", s.top, s.bottom)
                        } else {
                            assertTrue("$style at $depth, $lateral: B${s.top} b${s.bottom}", s.top == 0 || s.bottom == 0)
                        }
                        assertTrue("$style at $depth, $lateral: B${s.top} b${s.bottom}", maxOf(s.top, s.bottom) >= Commands.START_PWM)
                    }
                }
            }
        }
        // With faster wheels a short beginner ball keeps its wheel at 500 and is launched flatter, to come down on the spot
        val style = ShotStyle(SpinKind.TOPSPIN, Level.BEGINNER)
        val point = TablePoint(1.9, 0.0)
        val short = strongModel.styleShot(style, point)!!
        assertEquals(Commands.START_PWM, short.top)
        assertTrue("${short.launchDeg}", short.launchDeg < style.launchDeg && short.reachable)
        val aim = strongModel.aim(point, short.choice, 8)
        assertEquals(short.launchDeg, aim.aboveLevelDeg, 0.3)
        assertTrue("${aim.warnings}", aim.warnings.isEmpty())
    }

    @Test
    fun theWheelsAndHeightLandTheBallOnTheSpot() {
        // The aim model, given the style's wheels, comes back with the style's launch angle, also for the slowest balls
        // just past the net, which fly lower than their longest ball by 25° or more
        for (style in styles) {
            for (point in listOf(TablePoint(Table.MIN_TARGET_DEPTH, 0.0), TablePoint(1.85, -0.3), TablePoint(2.3, 0.4), TablePoint(2.6, 0.0))) {
                val s = model.styleShot(style, point)!!
                // No spin can't come down as short as the band's edge (see noSpinBallsTurnBothWheelsAtFiveHundredOrMore)
                if (!s.reachable) {
                    assertTrue("$style at $point", style.kind == SpinKind.NONE && point.depth < 1.77)
                    continue
                }
                val aim = model.aim(point, s.choice, 8)
                // The wheels are rounded to steps of 5, which moves the angle a little: half a degree is a centimetre or two
                // on the table, most just past the net, where a slow ball goes only a few cm further per degree
                assertEquals("$style at $point", s.launchDeg, aim.aboveLevelDeg, 0.5)
                assertTrue("$style at $point: ${aim.warnings}", aim.warnings.isEmpty())
            }
        }
    }

    @Test
    fun shortSpotsGetTheSlowestBallLiftedOverTheNet() {
        val style = ShotStyle(SpinKind.TOPSPIN, Level.ADVANCED)
        val short = shot(style, 1.62)
        // The slowest ball: its wheel at 500, the least that starts it, about 4.4 m/s
        assertEquals(Commands.START_PWM, short.top)
        assertEquals(model.wheelSpeed()!!.minSpeed(style.spinRatio), short.speed, 1e-9)
        assertEquals(4.4, short.speed, 0.1)
        assertTrue("lifted: ${short.launchDeg}", short.launchDeg > style.launchDeg)
        assertTrue(short.reachable)
        // Every spinning style comes down about 24 to 28 cm past the net at the shortest; closer to the net is out of reach
        for (s in spinning) {
            val shortest = model.styleShortestDepth(s)!!
            assertTrue("$s shortest $shortest", shortest in 1.57..1.66)
            val tooShort = model.styleShot(s, TablePoint(1.50, 0.0))!!
            assertFalse(tooShort.reachable)
            assertTrue(AimWarning.TOO_SHORT in model.aim(TablePoint(1.50, 0.0), tooShort.choice, 8).warnings)
        }
    }

    @Test
    fun everyTrainingBallReachesTheEdgeOfTheBandByTheNet() {
        // No target goes closer than 30 cm past the net
        assertEquals(Table.NET + 0.30, Table.MIN_TARGET_DEPTH, 1e-9)
        assertEquals(Table.MIN_TARGET_DEPTH, Table.clampTarget(TablePoint(1.40, 0.0)).depth, 1e-9)
        // ... and every topspin and backspin ball comes down that short, so every spot a target can take is in reach of
        // all of them. No spin can't: it's never slower than both wheels at 500 (see noSpinBallsTurnBothWheels...)
        for (style in spinning) {
            assertTrue("$style", model.styleShortestDepth(style)!! < Table.MIN_TARGET_DEPTH)
            for (lateral in listOf(-0.7, 0.0, 0.7)) {
                val point = TablePoint(Table.MIN_TARGET_DEPTH, lateral)
                val s = model.styleShot(style, point)!!
                assertTrue("$style at $point", s.reachable)
                assertTrue("$style at $point: ${model.aim(point, s.choice, 8).warnings}", model.aim(point, s.choice, 8).warnings.isEmpty())
            }
        }
    }

    @Test
    fun everyTrainingBallStaysUnderT700() {
        for (style in styles) {
            for (lateral in listOf(-0.7, 0.0, 0.7)) {
                val point = TablePoint(Table.MAX_TARGET_DEPTH, lateral)
                val aim = model.aim(point, model.styleShot(style, point)!!.choice, 8)
                assertTrue("$style at $point: t${aim.tiltSteps}", aim.tiltSteps <= Commands.maxTiltSteps(8))
                assertTrue("$style at $point: ${aim.warnings}", AimWarning.OUT_OF_REACH !in aim.warnings)
            }
        }
    }

    @Test
    fun wheelsNeverGoAboveHalfPower() {
        fun strongest(m: AimModel) = styles.maxOf { style ->
            listOf(1.6, 2.0, 2.4, Table.MAX_TARGET_DEPTH).maxOf { d ->
                listOf(-0.73, 0.0, 0.73).maxOf { lat -> m.styleShot(style, TablePoint(d, lat))!!.let { maxOf(it.top, it.bottom) } }
            }
        }
        // Before any test balls the strongest wheel anywhere is about 1300, for advanced topspin at the far end
        assertTrue(strongest(model) in 1100..1400)
        // Test balls saying the wheels are much weaker than thought still can't push any past 2048
        var weak = Calibration()
        repeat(20) { weak = weak.plus(TestBall(Wheels(1500, 0), 0.0, 450.0, Landing.Spot(TablePoint(1.9, 0.0)))) }
        val weakModel = AimModel(weak)
        assertTrue(weakModel.wheelSpeed()!!.fast < model.wheelSpeed()!!.fast * 0.8)
        assertTrue(strongest(weakModel) <= Commands.PWM_MAX)
        assertEquals(2048, Commands.PWM_MAX)
    }

    @Test
    fun testBallsWithAnyWheelsTeachTheSpeedsOfAll() {
        val style = ShotStyle(SpinKind.TOPSPIN, Level.INTERMEDIATE)
        val spot = TablePoint(2.2, 0.0)
        val before = shot(style, 2.2)
        // A ball with those wheels came down 25 cm further than aimed: they're faster than thought
        val aim = model.aim(spot, before.choice, 8)
        val calibration = Calibration().plus(TestBall(before.choice.wheels, aim.panDeg, aim.tiltSteps.toDouble(), Landing.Spot(TablePoint(2.45, 0.0)), spot))
        val after = AimModel(calibration).styleShot(style, spot)!!
        assertTrue("slower wheels now: ${before.top} -> ${after.top}", after.top < before.top)
        // ... and so are other styles' wheels, which were never tested
        val other = ShotStyle(SpinKind.BACKSPIN, Level.BEGINNER)
        assertTrue(AimModel(calibration).styleShot(other, spot)!!.bottom < shot(other, 2.2).bottom)
    }

    @Test
    fun restyledTargetsFollowTheirSpot() {
        val style = ShotStyle(SpinKind.BACKSPIN, Level.INTERMEDIATE)
        val near = Target(1, TablePoint(1.8, 0.0), style).restyled(model)
        val far = near.copy(point = TablePoint(2.6, 0.0)).restyled(model)
        assertEquals(shot(style, 1.8).choice, near.spin)
        assertTrue(far.spin.bottom > near.spin.bottom)
        // A no-spin target turns both wheels alike wherever it is
        val none = Target(2, TablePoint(2.6, 0.0), ShotStyle(SpinKind.NONE, Level.INTERMEDIATE)).restyled(model)
        assertEquals(none.spin.top, none.spin.bottom)
        assertTrue(none.spin.top > Commands.START_PWM)
    }
}
