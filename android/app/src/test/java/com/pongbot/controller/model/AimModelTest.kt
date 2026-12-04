package com.pongbot.controller.model

import com.pongbot.controller.robot.Geometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class TableTest {
    @Test
    fun snapsToTheNearestOfNineSpots() {
        assertEquals(TablePoint(Table.LONG, -Table.SIDE), Table.snap(TablePoint(2.70, -0.70)))
        assertEquals(TablePoint(Table.SHORT, 0.0), Table.snap(TablePoint(1.50, 0.10)))
        assertEquals(TablePoint(Table.MID, Table.SIDE), Table.snap(TablePoint(2.25, 0.30)))
    }

    @Test
    fun namesAndLimits() {
        assertEquals("Long left", Table.name(TablePoint(Table.LONG, -Table.SIDE)))
        assertEquals("Short center", Table.name(TablePoint(1.6, 0.05)))
        assertEquals("45 cm past the net · 50 cm right", Table.describe(TablePoint(Table.SHORT, 0.5)))
        val clamped = Table.clampTarget(TablePoint(3.5, -2.0))
        assertEquals(Table.MAX_TARGET_DEPTH, clamped.depth, 1e-9)
        assertEquals(-Table.MAX_TARGET_LATERAL, clamped.lateral, 1e-9)
        assertTrue(Table.isOnTable(TablePoint(2.0, 0.7)))
        assertFalse(Table.isOnTable(TablePoint(2.8, 0.0)))
    }

    @Test
    fun spinChangesCountTheWayRound() {
        val top = SpinChoice("Topspin", 750, 0, 500)
        val back = SpinChoice("Backspin", 500, 600, 450)
        val program = TargetProgram(
            listOf(Target(1, TablePoint(2.5, 0.0), top), Target(2, TablePoint(2.5, 0.5), top), Target(3, TablePoint(2.0, 0.0), back)),
        )
        assertEquals(2, program.spinChanges) // top -> back, and back -> top when it starts over
        assertEquals(3, program.ballsPerRound)
    }
}

class AimModelTest {
    private val topspin = SpinChoice("Topspin", 750, 0, 500)
    private val backspin = SpinChoice("Backspin", 500, 600, 450)
    private val noSpin = SpinChoice("No spin", 600, 600, null)
    private val longCenter = TablePoint(Table.LONG, 0.0)

    /** Where Topspin's tested t500 is, in degrees from home with the gear ratio: about 37°. */
    private val t500 = 500 / Geometry.tiltStepsPerDegree(8)

    /** Test balls keep their tilt in steps at 1/8 step. */
    private fun tilt8(degreesFromHome: Double) = degreesFromHome * Geometry.tiltStepsPerDegree(8)

    @Test
    fun theTestedShotsAimWhereTheyWereTested() {
        val model = AimModel(Calibration())
        val top = model.aim(longCenter, topspin, 8)
        val back = model.aim(longCenter, backspin, 8)
        assertEquals(500, top.tiltSteps)
        assertEquals(450, back.tiltSteps)
        assertEquals(0, top.panSteps)
        assertEquals(0, top.depthTests)
        assertTrue(top.warnings.isEmpty())
    }

    @Test
    fun wheelsWithoutATiltStartBetweenTheTestedShots() {
        val tilt = AimModel(Calibration()).aim(longCenter, noSpin, 8).tiltSteps
        assertTrue("no spin starts at $tilt", tilt in 451..499)
    }

    @Test
    fun panPointsAtTheSpot() {
        val aim = AimModel(Calibration()).aim(TablePoint(Table.LONG, -Table.SIDE), topspin, 8)
        assertEquals(Math.toDegrees(atan2(-0.5, Table.LONG + 0.10)), aim.panDeg, 0.03)
        // About the firmware's left side of a ball program (-400 steps)
        assertTrue("pan ${aim.panSteps}", aim.panSteps in -410..-385)
    }

    @Test
    fun shorterBallsAimLowerAndCornersHigher() {
        val model = AimModel(Calibration())
        val short = model.aim(TablePoint(Table.SHORT, 0.0), topspin, 8).tiltSteps
        val mid = model.aim(TablePoint(Table.MID, 0.0), topspin, 8).tiltSteps
        val long = model.aim(longCenter, topspin, 8).tiltSteps
        assertTrue("short $short < mid $mid < long $long", short < mid && mid < long)
        // The corner is further from the robot than the middle of the end line
        assertTrue(model.aim(TablePoint(Table.LONG, 0.6), topspin, 8).tiltSteps > long)
        // Topspin dives, so it needs a bigger change of tilt than backspin for the same change of length
        val topDrop = long - short
        val backDrop = model.aim(longCenter, backspin, 8).tiltSteps - model.aim(TablePoint(Table.SHORT, 0.0), backspin, 8).tiltSteps
        assertTrue("topspin drop $topDrop > backspin drop $backDrop", topDrop > backDrop)
    }

    @Test
    fun startingHeightsForFastLevelShots() {
        val model = AimModel(Calibration())
        // About 14 cm per degree for topspin and 13.5 steps per degree: a few degrees between long and short
        assertEquals(462.0, model.aim(TablePoint(Table.MID, 0.0), topspin, 8).tiltSteps.toDouble(), 2.0)
        assertEquals(426.0, model.aim(TablePoint(Table.SHORT, 0.0), topspin, 8).tiltSteps.toDouble(), 2.0)
        assertEquals(417.0, model.aim(TablePoint(Table.MID, 0.0), backspin, 8).tiltSteps.toDouble(), 2.0)
    }

    @Test
    fun tiltAnglesCountFromLevel() {
        val gearing = TiltGeometry()
        assertEquals(53.1, gearing.restAngleShown, 0.1) // 90° − 500 steps at 64/21
        assertEquals(0.0, gearing.aboveLevel(500.0, 8), 1e-9)
        assertEquals(-3.69, gearing.aboveLevel(450.0, 8), 0.01)
        assertEquals(0.0, gearing.aboveLevel(1000.0, 16), 1e-9)
        val measured = TiltGeometry(restAngle = 37.5) // 500 steps turn the gun 52.5°
        assertEquals(500 / 52.5, measured.stepsPerDegree8, 1e-9)
        assertEquals(-5.25, measured.aboveLevel(450.0, 8), 0.01)
    }

    @Test
    fun aMeasuredRestAngleChangesHowManyStepsADegreeIs() {
        val short = TablePoint(Table.SHORT, 0.0)
        val gearing = AimModel(Calibration()).aim(short, topspin, 8)
        val measured = AimModel(Calibration(tilt = TiltGeometry(restAngle = 37.5))).aim(short, topspin, 8)
        // The same 5.5° lower is fewer steps when a step is a bigger angle
        assertEquals(426.0, gearing.tiltSteps.toDouble(), 2.0)
        assertEquals(448.0, measured.tiltSteps.toDouble(), 2.0)
        assertEquals(gearing.aboveLevelDeg, measured.aboveLevelDeg, 0.1)
    }

    @Test
    fun testBallsInStepsHoldWhateverTheAngleSettings() {
        // Three balls at t470 landed mid-table: aiming there again uses t470, whatever a degree is
        var tests = Calibration()
        repeat(3) { tests = tests.plus(TestBall(topspin.wheels, 0.0, 470.0, Landing.Spot(TablePoint(Table.MID, 0.0)))) }
        val mid = TablePoint(Table.MID, 0.0)
        for (tilt in listOf(TiltGeometry(), TiltGeometry(restAngle = 37.5), TiltGeometry(levelSteps = 520, restAngle = 30.0))) {
            assertEquals(470.0, AimModel(tests.copy(tilt = tilt)).aim(mid, topspin, 8).tiltSteps.toDouble(), 3.0)
        }
    }

    @Test
    fun stepsFollowTheStepMode() {
        val model = AimModel(Calibration())
        val target = TablePoint(Table.MID, 0.4)
        val eighth = model.aim(target, topspin.copy(tilt = null), 8)
        val sixteenth = model.aim(target, topspin.copy(tilt = null), 16)
        assertEquals(eighth.panSteps * 2.0, sixteenth.panSteps.toDouble(), 2.0)
        assertEquals(eighth.tiltSteps * 2.0, sixteenth.tiltSteps.toDouble(), 2.0)
    }

    /** A robot whose balls fly differently from the starting guess: test balls must find where they really go. */
    @Test
    fun testBallsTeachItWhereTheBallsReallyGo() {
        val behind = Calibration.DEFAULT_BEHIND_END_LINE
        // The real topspin: lands 25 cm shorter than the tested shot at t500, 12 cm further per degree (a fast ball), and pan is 1.5° off
        fun realRange(tiltDeg: Double) = (Table.LONG + behind - 0.25) + 0.12 * (tiltDeg - t500)
        fun realLanding(aim: Aim): TablePoint {
            val range = realRange(aim.tiltDeg)
            val direction = Math.toRadians(aim.panDeg - 1.5)
            return TablePoint(range * cos(direction) - behind, range * sin(direction))
        }

        var calibration = Calibration()
        val practice = listOf(
            TablePoint(Table.LONG, 0.0), TablePoint(Table.SHORT, -0.4), TablePoint(Table.MID, 0.5),
            TablePoint(Table.LONG, -0.5), TablePoint(Table.SHORT, 0.3), TablePoint(Table.MID, 0.0),
        )
        val before = AimModel(calibration).aim(TablePoint(Table.MID, 0.3), topspin, 8)
        val missBefore = distance(realLanding(before), TablePoint(Table.MID, 0.3))
        for (target in practice) {
            val aim = AimModel(calibration).aim(target, topspin, 8)
            calibration = calibration.plus(TestBall(topspin.wheels, aim.panDeg, aim.tiltSteps.toDouble(), Landing.Spot(realLanding(aim)), target))
        }
        val model = AimModel(calibration)
        for (target in listOf(TablePoint(Table.MID, 0.3), TablePoint(2.45, -0.6), TablePoint(1.95, 0.0))) {
            val aim = model.aim(target, topspin, 8)
            val landed = realLanding(aim)
            assertEquals("depth at $target", target.depth, landed.depth, 0.05)
            assertEquals("side at $target", target.lateral, landed.lateral, 0.03)
            assertEquals(6, aim.depthTests)
        }
        assertTrue("missed by $missBefore m before", missBefore > 0.2)
        // The robot turns 1.5° short, so pan learns to add 1.5°
        assertEquals(1.5, model.panFit().offsetDeg, 0.4)
        // Other wheels keep their own line
        assertEquals(450, model.aim(longCenter, backspin, 8).tiltSteps)
    }

    @Test
    fun netAndLongMarksMoveTheAim() {
        val target = TablePoint(Table.SHORT, 0.0)
        val start = AimModel(Calibration()).aim(target, topspin, 8)
        val afterNet = AimModel(Calibration().plus(TestBall(topspin.wheels, start.panDeg, start.tiltSteps.toDouble(), Landing.Net, target)))
            .aim(target, topspin, 8)
        assertTrue("net: ${afterNet.tiltSteps} > ${start.tiltSteps}", afterNet.tiltSteps > start.tiltSteps)

        val long = AimModel(Calibration()).aim(longCenter, topspin, 8)
        val afterLong = AimModel(Calibration().plus(TestBall(topspin.wheels, long.panDeg, long.tiltSteps.toDouble(), Landing.Long, longCenter)))
            .aim(longCenter, topspin, 8)
        assertTrue("long: ${afterLong.tiltSteps} < ${long.tiltSteps}", afterLong.tiltSteps < long.tiltSteps)
    }

    @Test
    fun warnings() {
        val model = AimModel(Calibration())
        // A fast ball tilted down soon meets the net: short targets get a warning until a test ball lands there
        assertTrue(AimWarning.VERY_SHORT in model.aim(TablePoint(Table.SHORT, 0.0), topspin, 8).warnings)
        assertFalse(AimWarning.VERY_SHORT in model.aim(TablePoint(Table.MID, 0.0), topspin, 8).warnings)
        val landedShort = Calibration().plus(TestBall(topspin.wheels, 0.0, tilt8(t500 - 5), Landing.Spot(TablePoint(1.85, 0.0))))
        assertFalse(AimWarning.VERY_SHORT in AimModel(landedShort).aim(TablePoint(Table.SHORT, 0.0), topspin, 8).warnings)

        // Three balls 10° below t500 landed 1.9 m out, but one a little higher hit the net: aiming there again gets a warning
        var calibration = Calibration()
        repeat(3) { calibration = calibration.plus(TestBall(topspin.wheels, 0.0, tilt8(t500 - 10), Landing.Spot(TablePoint(1.9, 0.0)))) }
        val netAbove = calibration.plus(TestBall(topspin.wheels, 0.0, tilt8(t500 - 9.5), Landing.Net))
        val aim = AimModel(netAbove).aim(TablePoint(1.9, 0.0), topspin, 8)
        assertEquals(t500 - 10, aim.tiltDeg, 0.5)
        assertTrue(AimWarning.NET in aim.warnings)
        // The same net ball with other wheels: no warning
        val otherWheels = calibration.plus(TestBall(backspin.wheels, 0.0, tilt8(t500 - 9.5), Landing.Net))
        assertFalse(AimWarning.NET in AimModel(otherWheels).aim(TablePoint(1.9, 0.0), topspin, 8).warnings)
    }

    @Test
    fun noisyMarksCantTurnTheLineBackwards() {
        // Two marks that say "more tilt, shorter": the slope stays positive
        var calibration = Calibration()
        calibration = calibration.plus(TestBall(topspin.wheels, 0.0, tilt8(t500 - 5), Landing.Spot(TablePoint(2.6, 0.0))))
        calibration = calibration.plus(TestBall(topspin.wheels, 0.0, tilt8(t500 + 5), Landing.Spot(TablePoint(1.9, 0.0))))
        val fit = AimModel(calibration).depthFit(topspin, 2.4, 8)
        assertTrue(fit.metresPerDegree > 0)
        val model = AimModel(calibration)
        assertTrue(model.aim(TablePoint(1.9, 0.0), topspin, 8).tiltSteps < model.aim(longCenter, topspin, 8).tiltSteps)
    }

    @Test
    fun noticesWhenLeftAndRightAreSwapped() {
        var calibration = Calibration()
        calibration = calibration.plus(TestBall(topspin.wheels, -10.0, tilt8(t500), Landing.Spot(TablePoint(2.5, 0.45))))
        calibration = calibration.plus(TestBall(topspin.wheels, 10.0, tilt8(t500), Landing.Spot(TablePoint(2.5, -0.45))))
        val fit = AimModel(calibration).panFit()
        assertTrue(fit.mirrored)
        assertEquals(1.0, fit.scale, 0.0)
    }

    @Test
    fun staysWithinTheRobotsReach() {
        val far = SpinChoice("Odd", 750, 0, 2990)
        val aim = AimModel(Calibration()).aim(TablePoint(Table.MAX_TARGET_DEPTH, 0.7), far, 8)
        assertTrue(abs(aim.tiltSteps) <= 3000 && abs(aim.panSteps) <= 3000)
        assertTrue(AimWarning.OUT_OF_REACH in aim.warnings)
    }

    private fun distance(a: TablePoint, b: TablePoint) = hypot(a.depth - b.depth, a.lateral - b.lateral)
}
