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

    /** Where Topspin's tested t500 is, in degrees from home: about 46° (t400 is level, 37° up from rest). */
    private val t500 = 500 / Geometry.tiltStepsPerDegree(8)

    /** Where the gun is level, in degrees from home: 37°. */
    private val level = 400 / Geometry.tiltStepsPerDegree(8)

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
    fun startingHeightsFromTheFlightModel() {
        val model = AimModel(Calibration())
        // Gun 34 cm up; the tested shots leave 9.25° (t500) and 4.6° (t450) above level at about 9 m/s
        assertEquals(457.0, model.aim(TablePoint(Table.MID, 0.0), topspin, 8).tiltSteps.toDouble(), 2.0)
        assertEquals(415.0, model.aim(TablePoint(Table.MID, 0.0), backspin, 8).tiltSteps.toDouble(), 2.0)
        assertEquals(9.17, model.depthFit(topspin, 2.3, 8).speed!!, 0.05)
        // The net stops shorter balls: topspin reaches down to about 1.85 m from the robot's end line, backspin 1.93 m
        assertEquals(1.845, model.shortestDepth(topspin, 8)!!, 0.01)
        assertEquals(1.93, model.shortestDepth(backspin, 8)!!, 0.01)
    }

    @Test
    fun tiltAnglesCountFromLevel() {
        val measured = TiltGeometry() // t400 is level, 37° up from the rest at 53°
        assertEquals(53.0, measured.restAngleShown, 1e-9)
        assertEquals(400 / 37.0, measured.stepsPerDegree8, 1e-9)
        assertEquals(0.0, measured.aboveLevel(400.0, 8), 1e-9)
        assertEquals(9.25, measured.aboveLevel(500.0, 8), 1e-9)
        assertEquals(4.625, measured.aboveLevel(450.0, 8), 1e-9)
        assertEquals(0.0, measured.aboveLevel(800.0, 16), 1e-9)
        val other = TiltGeometry(restAngle = 37.5) // the same 400 steps would turn the gun 52.5°
        assertEquals(400 / 52.5, other.stepsPerDegree8, 1e-9)
        assertEquals(6.5625, other.aboveLevel(450.0, 8), 1e-9)
    }

    @Test
    fun aDifferentRestAngleChangesTheHeightsBetweenTheTestedShots() {
        val mid = TablePoint(Table.MID, 0.0)
        val measured = AimModel(Calibration())
        val other = AimModel(Calibration(tilt = TiltGeometry(restAngle = 37.5)))
        // The tested shot stays where it was tested; how far each step moves the ball changes
        assertEquals(500, measured.aim(longCenter, topspin, 8).tiltSteps)
        assertEquals(500, other.aim(longCenter, topspin, 8).tiltSteps)
        val a = measured.aim(mid, topspin, 8).tiltSteps
        val b = other.aim(mid, topspin, 8).tiltSteps
        assertTrue("$a and $b", a != b && a in 400..499 && b in 400..499)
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
        // Shorter than the net lets topspin reach (about 1.85 m): a warning until a test ball lands that short
        assertTrue(AimWarning.TOO_SHORT in model.aim(TablePoint(1.75, 0.0), topspin, 8).warnings)
        assertFalse(AimWarning.TOO_SHORT in model.aim(TablePoint(Table.MID, 0.0), topspin, 8).warnings)
        assertTrue(AimWarning.TOO_SHORT in model.aim(TablePoint(1.88, 0.0), backspin, 8).warnings)
        val landedShort = Calibration().plus(TestBall(topspin.wheels, 0.0, tilt8(level + 1), Landing.Spot(TablePoint(1.78, 0.0))))
        assertFalse(AimWarning.TOO_SHORT in AimModel(landedShort).aim(TablePoint(1.75, 0.0), topspin, 8).warnings)

        // Three balls 1° above level landed 1.9 m out, but one a little higher hit the net: aiming there again gets a warning
        var calibration = Calibration()
        repeat(3) { calibration = calibration.plus(TestBall(topspin.wheels, 0.0, tilt8(level + 1), Landing.Spot(TablePoint(1.9, 0.0)))) }
        val netAbove = calibration.plus(TestBall(topspin.wheels, 0.0, tilt8(level + 1.5), Landing.Net))
        val aim = AimModel(netAbove).aim(TablePoint(1.9, 0.0), topspin, 8)
        assertEquals(level + 1, aim.tiltDeg, 0.5)
        assertTrue(AimWarning.NET in aim.warnings)
        // The same net ball with other wheels: no warning
        val otherWheels = calibration.plus(TestBall(backspin.wheels, 0.0, tilt8(level + 1.5), Landing.Net))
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
