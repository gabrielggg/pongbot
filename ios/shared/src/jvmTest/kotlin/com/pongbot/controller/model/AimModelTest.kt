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
        val topStyle = ShotStyle(SpinKind.TOPSPIN, Level.INTERMEDIATE)
        val backStyle = ShotStyle(SpinKind.BACKSPIN, Level.INTERMEDIATE)
        val program = TargetProgram(
            listOf(
                Target(1, TablePoint(2.5, 0.0), topStyle, spin = top),
                Target(2, TablePoint(2.5, 0.5), topStyle, spin = top),
                Target(3, TablePoint(2.0, 0.0), backStyle, spin = back),
            ),
        )
        assertEquals(2, program.spinChanges) // top -> back, and back -> top when it starts over
        assertEquals(3, program.ballsPerRound)
    }
}

class AimModelTest {
    private val topspin = SpinChoice("Topspin", 750, 0, 500)
    private val backspin = SpinChoice("Backspin", 500, 600, 450)
    private val shortBackspin = SpinChoice("Short backspin", 0, 600, 500)
    private val noSpin = SpinChoice("No spin", 600, 600, null)
    private val longCenter = TablePoint(Table.LONG, 0.0)

    /** Where Topspin's tested t500 is, in degrees from home: about 37° (t406 is level, 30° up from rest). */
    private val t500 = 500 / Geometry.tiltStepsPerDegree(8)

    /** Where the gun is level, in degrees from home: 30°, at t406. */
    private val level = TiltGeometry.DEFAULT_LEVEL_STEPS / Geometry.tiltStepsPerDegree(8)

    /** Test balls keep their tilt in steps at 1/8 step. */
    private fun tilt8(degreesFromHome: Double) = degreesFromHome * Geometry.tiltStepsPerDegree(8)

    /** Where the video's topspin ball bounced: 2.03 m from the robot's end line, 0.47 m right of center. */
    private val videoSpot = AimModel.TESTED[0].landing

    /** Where the videos' backspin balls bounced: the long one (t450) and the short one (t500). */
    private val backSpot = AimModel.TESTED[1].landing
    private val shortBackSpot = AimModel.TESTED[2].landing

    @Test
    fun theTestedShotsAimWhereTheyWereTested() {
        val model = AimModel(Calibration())
        val top = model.aim(videoSpot, topspin, 8)
        val back = model.aim(backSpot, backspin, 8)
        val short = model.aim(shortBackSpot, shortBackspin, 8)
        assertEquals(500, top.tiltSteps)
        assertEquals(450, back.tiltSteps)
        assertEquals(500, short.tiltSteps)
        assertTrue(back.warnings.isEmpty() && short.warnings.isEmpty())
        assertEquals(0, top.depthTests)
        assertTrue(top.warnings.isEmpty())
        // All three went out at p400: 10.6° right of the center line, from a home pointing straight down it, with the
        // 144:17 gears. Aiming at their bounces comes back to p400, and p-400 aims as far the other way
        assertEquals(10.625, 400 / Geometry.panStepsPerDegree(8), 0.001)
        for ((aim, spot) in listOf(top to videoSpot, back to backSpot, short to shortBackSpot)) {
            assertEquals("pan at $spot", 400.0, aim.panSteps.toDouble(), 1.0)
            assertEquals(10.625, Math.toDegrees(atan2(spot.lateral, spot.depth - 0.25)), 0.01)
            val mirrored = model.aim(TablePoint(spot.depth, -spot.lateral), topspin, 8)
            assertEquals(-400.0, mirrored.panSteps.toDouble(), 1.0)
        }
        // The center line is p0
        assertEquals(0, model.aim(TablePoint(2.2, 0.0), backspin, 8).panSteps)
    }

    @Test
    fun theLongTopspinPresetReachesTheFarEndNearItsTilt() {
        val model = AimModel(Calibration())
        val longTopspin = SpinChoice.of(BuiltInPresets.shots.first { it.name == "Long topspin" })
        // Not tested: its ball speed comes from its wheels, about 8.8 m/s, which reaches the far end at about t495, near
        // its t480
        val far = model.aim(longCenter, longTopspin, 8)
        assertFalse(far.tested)
        assertEquals(8.78, far.speed!!, 0.1)
        assertTrue("far end at ${far.tiltSteps}", far.tiltSteps in 480..505)
        val mid = model.aim(TablePoint(Table.MID, 0.0), longTopspin, 8).tiltSteps
        assertTrue("mid-table at $mid", mid in 420..445)
    }

    @Test
    fun wheelsWithoutATestedShotGetTheirSpeedFromTheWheels() {
        val model = AimModel(Calibration())
        // Fitted to the three tested shots: the faster wheel gives about 0.0088 m/s per unit, the slower about 0.0038
        val wheels = model.wheelSpeed()!!
        assertEquals(0.0088, wheels.fast, 0.0003)
        assertEquals(0.0038, wheels.slow, 0.0003)
        // ... which gives the tested shots' own speeds back, near enough
        assertEquals(model.depthFit(topspin, 2.0, 8).speed!!, wheels.speedOf(750, 0)!!, 0.15)
        assertEquals(model.depthFit(backspin, 2.0, 8).speed!!, wheels.speedOf(500, 600)!!, 0.15)
        assertEquals(model.depthFit(shortBackspin, 2.0, 8).speed!!, wheels.speedOf(0, 600)!!, 0.15)
        // No spin with both wheels at 600: about 7.5 m/s
        val none = model.aim(TablePoint(Table.MID, 0.0), noSpin, 8)
        assertFalse(none.tested)
        assertEquals(7.54, none.speed!!, 0.1)
        assertEquals(432.0, none.tiltSteps.toDouble(), 3.0)
        // A wheel turned backwards slows the ball; a ball too slow to work out has no speed
        assertTrue(wheels.speedOf(750, -300)!! < wheels.speedOf(750, 0)!!)
        assertEquals(null, wheels.speedOf(200, 0))
        // Faster wheels need less tilt for the same spot
        val faster = SpinChoice("Faster topspin", 900, 0, null)
        assertTrue(model.aim(longCenter, faster, 8).tiltSteps < model.aim(longCenter, topspin, 8).tiltSteps)
    }

    @Test
    fun panPointsAtTheSpot() {
        val calibration = Calibration()
        val target = TablePoint(Table.LONG, -Table.SIDE)
        val aim = AimModel(calibration).aim(target, topspin, 8)
        // Home points straight down the middle of the table: before any test ball, no correction
        val pan = AimModel(calibration).panFit()
        assertEquals(0.0, pan.offsetDeg, 1e-9)
        assertEquals(1.0, pan.scale, 1e-9)
        // From the gun, 25 cm over the table on the center line
        val direction = Math.toDegrees(atan2(-0.5, Table.LONG - 0.25))
        assertEquals(direction, aim.panDeg, 0.05)
        assertEquals(direction * Geometry.panStepsPerDegree(8), aim.panSteps.toDouble(), 1.0)
        // The center line is straight ahead
        assertEquals(0, AimModel(calibration).aim(TablePoint(Table.MID, 0.0), topspin, 8).panSteps)
        // A robot in a corner turns from home, which points at the far end's middle
        val corner = calibration.copy(gunLateral = 0.38)
        val fromCorner = Math.toDegrees(atan2(-0.5 - 0.38, Table.LONG - 0.25))
        val home = Math.toDegrees(atan2(-0.38, Table.LENGTH - 0.25))
        assertEquals(fromCorner - home, AimModel(corner).aim(target, topspin, 8).panDeg, 0.05)
        // Home straight down the table instead: the whole direction
        val straight = AimModel(corner.copy(homeAtCenter = false)).aim(target, topspin, 8)
        assertEquals(fromCorner, straight.panDeg, 0.05)
    }

    @Test
    fun shorterBallsAimLowerAndCornersHigher() {
        val model = AimModel(Calibration())
        val short = model.aim(TablePoint(Table.SHORT, 0.0), topspin, 8).tiltSteps
        val mid = model.aim(TablePoint(Table.MID, 0.0), topspin, 8).tiltSteps
        val long = model.aim(longCenter, topspin, 8).tiltSteps
        assertTrue("short $short < mid $mid < long $long", short < mid && mid < long)
        // A far corner is further from the gun than the middle of the end line
        assertTrue(model.aim(TablePoint(Table.LONG, -0.6), topspin, 8).tiltSteps > long)
        // The topspin ball is slower (6.2 m/s against 6.9) and dives, so it needs a bigger change of tilt for the same
        // change of length
        val topDrop = long - short
        val backDrop = model.aim(longCenter, backspin, 8).tiltSteps - model.aim(TablePoint(Table.SHORT, 0.0), backspin, 8).tiltSteps
        assertTrue("topspin drop $topDrop > backspin drop $backDrop", topDrop > backDrop)
    }

    @Test
    fun startingHeightsFromTheFlightModel() {
        val model = AimModel(Calibration())
        // Gun 34 cm up, 25 cm over the table on the center line, each spin landing where the videos showed, on the p400
        // line: topspin 6.9° up at t500 (about 6.5 m/s), backspin 3.2° up at t450 (7.2 m/s), short backspin 6.9° up at
        // t500 (5.3 m/s)
        assertEquals(624.0, model.aim(TablePoint(Table.LONG, 0.0), topspin, 8).tiltSteps.toDouble(), 2.0)
        assertEquals(532.0, model.aim(TablePoint(Table.MID, 0.0), topspin, 8).tiltSteps.toDouble(), 2.0)
        assertEquals(444.0, model.aim(TablePoint(Table.MID, 0.0), backspin, 8).tiltSteps.toDouble(), 2.0)
        assertEquals(509.0, model.aim(TablePoint(Table.LONG, 0.0), backspin, 8).tiltSteps.toDouble(), 2.0)
        assertEquals(476.0, model.aim(TablePoint(1.90, 0.0), shortBackspin, 8).tiltSteps.toDouble(), 2.0)
        assertEquals(6.54, model.depthFit(topspin, 2.3, 8).speed!!, 0.1)
        assertEquals(7.16, model.depthFit(backspin, 2.3, 8).speed!!, 0.1)
        assertEquals(5.32, model.depthFit(shortBackspin, 1.7, 8).speed!!, 0.1)
        // The net stops shorter balls: topspin reaches down to about 1.74 m from the robot's end line, backspin 1.83 m,
        // and the short backspin 1.73 m
        assertEquals(1.743, model.shortestDepth(topspin, 8)!!, 0.02)
        assertEquals(1.83, model.shortestDepth(backspin, 8)!!, 0.02)
        assertEquals(1.735, model.shortestDepth(shortBackspin, 8)!!, 0.02)
    }

    @Test
    fun pongbotsRobotSettingsComeBackWithTheTestBallsKept() {
        assertTrue(Calibration().robotIsPongbot)
        val ball = TestBall(Wheels(750, 0), 10.0, 500.0, Landing.Spot(TablePoint(2.0, 0.3)))
        // The gun right over the end line, as an early version could leave it, and other settings changed by hand
        val changed = Calibration(behindEndLine = 0.0, gunLateral = 0.1, gunHeight = 0.30, homeAtCenter = false, tilt = TiltGeometry(410, 58.0)).plus(ball)
        assertFalse(changed.robotIsPongbot)
        val back = changed.withPongbotRobot()
        assertTrue(back.robotIsPongbot)
        assertEquals(Calibration().plus(ball), back)
        assertEquals(-0.25, back.behindEndLine, 0.0)
        assertEquals(406, back.tilt.levelSteps)
        assertEquals(60.0, back.tilt.restAngleShown, 0.05)
        // Only test balls added: still pongbot's
        assertTrue(Calibration().plus(ball).robotIsPongbot)
    }

    @Test
    fun theLevelSettingShowsT406AndStepsByTens() {
        // − and + go to the next whole ten, and stop at t406 on the way past it, so it can always be set back
        assertEquals(410, TiltGeometry.levelSettingAfter(406, up = true))
        assertEquals(400, TiltGeometry.levelSettingAfter(406, up = false))
        assertEquals(406, TiltGeometry.levelSettingAfter(400, up = true))
        assertEquals(406, TiltGeometry.levelSettingAfter(410, up = false))
        assertEquals(420, TiltGeometry.levelSettingAfter(410, up = true))
        assertEquals(390, TiltGeometry.levelSettingAfter(400, up = false))
        assertEquals(406, TiltGeometry.levelSettingAfter(403, up = true))
        assertEquals(400, TiltGeometry.levelSettingAfter(403, up = false))
        assertEquals(700, TiltGeometry.levelSettingAfter(695, up = true))
    }

    @Test
    fun tiltAnglesCountFromLevel() {
        // 64/21 gears: 400 steps turn the gun 29.5°. It rests 30° below level, so t406 is level
        val measured = TiltGeometry()
        assertEquals(406, measured.levelSteps)
        assertEquals(60.0, measured.restAngleShown, 0.05)
        assertEquals(200 * 8 * (64.0 / 21.0) / 360, measured.stepsPerDegree8, 1e-9)
        assertEquals(29.5, 400 / measured.stepsPerDegree8, 0.05)
        assertEquals(0.0, measured.aboveLevel(406.0, 8), 1e-9)
        assertEquals(6.94, measured.aboveLevel(500.0, 8), 0.01)
        assertEquals(3.25, measured.aboveLevel(450.0, 8), 0.01)
        assertEquals(0.0, measured.aboveLevel(812.0, 16), 1e-9)
        val other = TiltGeometry(levelSteps = 400, restAngle = 37.5) // the same 400 steps would turn the gun 52.5°
        assertEquals(400 / 52.5, other.stepsPerDegree8, 1e-9)
        assertEquals(6.5625, other.aboveLevel(450.0, 8), 1e-9)
    }

    @Test
    fun aDifferentRestAngleChangesTheHeightsBetweenTheTestedShots() {
        val mid = TablePoint(Table.MID, 0.0)
        val measured = AimModel(Calibration())
        val other = AimModel(Calibration(tilt = TiltGeometry(restAngle = 37.5)))
        // The tested shot stays where it was tested; how far each step moves the ball changes
        assertEquals(500, measured.aim(videoSpot, topspin, 8).tiltSteps)
        assertEquals(500, other.aim(videoSpot, topspin, 8).tiltSteps)
        val a = measured.aim(mid, topspin, 8).tiltSteps
        val b = other.aim(mid, topspin, 8).tiltSteps
        assertTrue("$a and $b", a != b && a in 480..580 && b in 480..580)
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
        val start = Calibration()
        // The real topspin: 2.2 m from the gun at t500 and 12 cm further per degree, and pan turns 1.5° short
        fun realRange(tiltDeg: Double) = 2.2 + 0.12 * (tiltDeg - t500)
        fun realLanding(aim: Aim): TablePoint {
            val range = realRange(aim.tiltDeg)
            val direction = Math.toRadians(start.homeDirection + aim.panDeg - 1.5)
            return TablePoint(range * cos(direction) - start.behindEndLine, start.gunLateral + range * sin(direction))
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
        assertEquals(450, model.aim(backSpot, backspin, 8).tiltSteps)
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
        // Shorter than the net lets topspin reach (about 1.72 m): a warning until a test ball lands that short
        assertTrue(AimWarning.TOO_SHORT in model.aim(TablePoint(1.66, 0.0), topspin, 8).warnings)
        assertFalse(AimWarning.TOO_SHORT in model.aim(TablePoint(Table.MID, 0.0), topspin, 8).warnings)
        assertTrue(AimWarning.TOO_SHORT in model.aim(TablePoint(1.72, 0.0), backspin, 8).warnings)
        // The slower short backspin gets there
        assertFalse(AimWarning.TOO_SHORT in model.aim(TablePoint(1.72, 0.0), shortBackspin, 8).warnings)
        val landedShort = Calibration().plus(TestBall(topspin.wheels, 0.0, tilt8(level + 1), Landing.Spot(TablePoint(1.68, 0.0))))
        assertFalse(AimWarning.TOO_SHORT in AimModel(landedShort).aim(TablePoint(1.66, 0.0), topspin, 8).warnings)

        // Three balls 3° above level landed 1.76 m out, but one a little higher hit the net: aiming there again gets a warning
        var calibration = Calibration()
        repeat(3) { calibration = calibration.plus(TestBall(topspin.wheels, 0.0, tilt8(level + 3), Landing.Spot(TablePoint(1.76, 0.0)))) }
        val netAbove = calibration.plus(TestBall(topspin.wheels, 0.0, tilt8(level + 3.5), Landing.Net))
        val aim = AimModel(netAbove).aim(TablePoint(1.76, 0.0), topspin, 8)
        assertEquals(level + 3, aim.tiltDeg, 0.5)
        assertTrue(AimWarning.NET in aim.warnings)
        // The same net ball with other wheels: no warning
        val otherWheels = calibration.plus(TestBall(backspin.wheels, 0.0, tilt8(level + 3.5), Landing.Net))
        assertFalse(AimWarning.NET in AimModel(otherWheels).aim(TablePoint(1.76, 0.0), topspin, 8).warnings)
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
        // Wheels too slow to work out a speed for start from their preset's tilt, here near the top of the range
        val far = SpinChoice("Odd", 200, 0, 2990)
        val aim = AimModel(Calibration()).aim(TablePoint(Table.MAX_TARGET_DEPTH, -0.7), far, 8)
        assertTrue(abs(aim.tiltSteps) <= 3000 && abs(aim.panSteps) <= 3000)
        assertTrue(AimWarning.OUT_OF_REACH in aim.warnings)
    }

    private fun distance(a: TablePoint, b: TablePoint) = hypot(a.depth - b.depth, a.lateral - b.lateral)
}
