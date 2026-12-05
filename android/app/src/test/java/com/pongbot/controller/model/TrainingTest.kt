package com.pongbot.controller.model

import com.pongbot.controller.robot.Commands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Training balls: topspin or backspin at a level, with the wheels and height worked out for every spot. */
class TrainingTest {
    private val model = AimModel(Calibration())
    private val styles = ShotStyle.ALL

    private fun shot(style: ShotStyle, depth: Double, lateral: Double = 0.0) = model.styleShot(style, TablePoint(depth, lateral))!!

    @Test
    fun sixStylesWithTheirSpinAndArc() {
        assertEquals(6, styles.size)
        for (style in styles) {
            val s = shot(style, 2.2)
            if (style.kind == SpinKind.TOPSPIN) assertTrue("$style top wheel faster", s.top > s.bottom) else assertTrue("$style bottom wheel faster", s.bottom > s.top)
            assertEquals(style.spinRatio, AimModel.spinRatio(s.top, s.bottom), 0.03)
            // Mid-table every style keeps its own arc
            assertEquals(style.launchDeg, s.launchDeg, 0.01)
        }
        assertEquals("Beginner topspin", styles.first().name)
    }

    @Test
    fun everyLengthGetsItsOwnWheels() {
        for (style in styles) {
            val depths = listOf(1.75, 1.9, 2.05, 2.2, 2.35, 2.5, 2.69)
            val speeds = depths.map { shot(style, it).speed }
            // Further needs faster, a little more every time: many shorts and many longs, not two settings
            assertTrue("$style speeds $speeds", speeds.zipWithNext().all { (a, b) -> b > a + 0.1 })
            val wheels = depths.map { shot(style, it).let { s -> maxOf(s.top, s.bottom) } }
            assertEquals("$style wheels $wheels", depths.size, wheels.distinct().size)
        }
    }

    @Test
    fun beginnerBallsAreSlowerAndHigherThanAdvancedOnes() {
        for (kind in listOf(SpinKind.TOPSPIN, SpinKind.BACKSPIN)) {
            val beginner = shot(ShotStyle(kind, Level.BEGINNER), 2.4)
            val intermediate = shot(ShotStyle(kind, Level.INTERMEDIATE), 2.4)
            val advanced = shot(ShotStyle(kind, Level.ADVANCED), 2.4)
            assertTrue("$kind speeds", beginner.speed < intermediate.speed && intermediate.speed < advanced.speed)
            assertTrue("$kind arcs", beginner.launchDeg > intermediate.launchDeg && intermediate.launchDeg > advanced.launchDeg)
        }
        // Advanced backspin is bottom wheel only, like the tested short backspin
        assertEquals(0, shot(ShotStyle(SpinKind.BACKSPIN, Level.ADVANCED), 2.0).top)
    }

    @Test
    fun theWheelsAndHeightLandTheBallOnTheSpot() {
        // The aim model, given the style's wheels, comes back with the style's launch angle
        for (style in styles) {
            for (point in listOf(TablePoint(1.85, -0.3), TablePoint(2.3, 0.4), TablePoint(2.6, 0.0))) {
                val s = model.styleShot(style, point)!!
                val aim = model.aim(point, s.choice, 8)
                assertEquals("$style at $point", s.launchDeg, aim.aboveLevelDeg, 0.3)
                assertTrue("$style at $point: ${aim.warnings}", aim.warnings.isEmpty())
            }
        }
    }

    @Test
    fun shortSpotsGetTheSlowestBallLiftedOverTheNet() {
        val style = ShotStyle(SpinKind.TOPSPIN, Level.ADVANCED)
        val short = shot(style, 1.62)
        assertEquals(ShotStyle.MIN_SPEED, short.speed, 1e-9)
        assertTrue("lifted: ${short.launchDeg}", short.launchDeg > style.launchDeg)
        assertTrue(short.reachable)
        // Every style comes down about 20 to 25 cm past the net at the shortest; closer to the net is out of reach
        for (s in styles) {
            val shortest = model.styleShortestDepth(s)!!
            assertTrue("$s shortest $shortest", shortest in 1.55..1.63)
            val tooShort = model.styleShot(s, TablePoint(1.50, 0.0))!!
            assertFalse(tooShort.reachable)
            assertTrue(AimWarning.TOO_SHORT in model.aim(TablePoint(1.50, 0.0), tooShort.choice, 8).warnings)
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
        val near = Target(1, TablePoint(1.8, 0.0), SpinChoice("x", 0, 0, null), style = style).restyled(model)
        val far = near.copy(point = TablePoint(2.6, 0.0)).restyled(model)
        assertEquals(shot(style, 1.8).choice, near.spin)
        assertTrue(far.spin.bottom > near.spin.bottom)
        // A manual target keeps its shot
        val manual = Target(2, TablePoint(2.6, 0.0), SpinChoice("Mine", 640, 0, 500))
        assertEquals(manual, manual.restyled(model))
    }
}
