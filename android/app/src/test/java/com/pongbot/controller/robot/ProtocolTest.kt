package com.pongbot.controller.robot

import com.pongbot.controller.model.SpinInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandsTest {
    @Test
    fun ballPrograms() {
        assertEquals("p353-2", Commands.ballProgram(ProgramSpec(3, 5, 3, 2.0)))
        assertEquals("p132-1.5", Commands.ballProgram(ProgramSpec(1, 3, 2, 1.5)))
        assertEquals("p050-0.25", Commands.ballProgram(ProgramSpec(0, 5, 0, 0.25)))
        assertEquals("p999-60", Commands.ballProgram(ProgramSpec(9, 9, 9, 60.0)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun programNeedsBalls() {
        Commands.ballProgram(ProgramSpec(0, 0, 0, 2.0))
    }

    @Test
    fun shotPrograms() {
        assertEquals("a-400,500,750,0,2", Commands.addShot(ShotCommand(-400, 500, 750, 0, 2)))
        assertEquals("a3000,700,-2048,2048,9", Commands.addShot(ShotCommand(3000, 700, -2048, 2048, 9)))
        assertEquals("a-400,0,750,0,1", Commands.addShot(ShotCommand(-400, 0, 750, 0, 1)))
        assertEquals("g2", Commands.runShotProgram(2.0))
        assertEquals("g1.5", Commands.runShotProgram(1.5))
        assertEquals("g0.01", Commands.runShotProgram(0.01))
        assertEquals("n", Commands.NEW_SHOT_PROGRAM)
        assertEquals("g0", Commands.STOP_SHOT_PROGRAM)
        // The longest shot still fits the firmware's 32 characters
        assertTrue(Commands.addShot(ShotCommand(-3000, 1400, -2048, -2048, 9), 16).length - 1 <= 32)
        // Wheels at most half power
        assertTrue(runCatching { Commands.addShot(ShotCommand(0, 500, 2049, 0, 1)) }.isFailure)
        assertTrue(runCatching { Commands.addShot(ShotCommand(0, 500, 0, -2049, 1)) }.isFailure)
    }

    @Test(expected = IllegalArgumentException::class)
    fun shotOutOfReachIsRefused() {
        Commands.addShot(ShotCommand(3001, 0, 0, 0, 1))
    }

    @Test
    fun tiltNeverAboveT700() {
        assertEquals(700, Commands.maxTiltSteps(8))
        assertEquals(1400, Commands.maxTiltSteps(16))
        assertEquals("a0,1400,600,600,1", Commands.addShot(ShotCommand(0, 1400, 600, 600, 1), 16))
        val refused = runCatching { Commands.addShot(ShotCommand(0, 701, 600, 600, 1)) }
        assertTrue(refused.isFailure)
        assertTrue(runCatching { Commands.addShot(ShotCommand(0, 1401, 600, 600, 1), 16) }.isFailure)
    }

    @Test
    fun wheelLimitsAndStarts() {
        // At most half power. About 500 starts a wheel by itself; from standstill the firmware kicks anything up to 650 at 800
        assertEquals(2048, Commands.PWM_MAX)
        assertEquals(500, Commands.START_PWM)
        assertTrue(Commands.START_PWM < Commands.KICK_UP_TO && Commands.KICK_UP_TO < Commands.KICK_PWM)
        // Spin and speed count against full power, as the wheels' own percentages do: B750 b0 is 18 % and 9 %
        val spin = SpinInfo.of(750, 0)
        assertEquals(0.183, spin.spin, 0.001)
        assertEquals(0.092, spin.speed, 0.001)
        assertEquals(0.5, SpinInfo.of(2048, 2048).speed, 0.001)
    }

    @Test(expected = IllegalArgumentException::class)
    fun tiltBelowHomeIsRefused() {
        Commands.addShot(ShotCommand(0, -1, 0, 0, 1))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aRateThatWouldReadAsStopIsRefused() {
        Commands.runShotProgram(0.001)
    }

    @Test(expected = IllegalArgumentException::class)
    fun panMoveOfZeroWouldStopTheProgram() {
        Commands.pan(0)
    }

    @Test
    fun otherCommands() {
        assertEquals("p400", Commands.pan(400))
        assertEquals("p-400", Commands.pan(-400))
        assertEquals("t500", Commands.tilt(500))
        assertEquals("B750", Commands.wheel(Wheel.TOP, 750))
        assertEquals("b-300", Commands.wheel(Wheel.BOTTOM, -300))
        assertEquals("B2048", Commands.wheel(Wheel.TOP, 9999))
        assertEquals("X150", Commands.maxSpeed(Axis.TURRET, 150.0))
        assertEquals("s90.5", Commands.maxSpeed(Axis.PAN, 90.5))
        assertEquals("S2000", Commands.maxSpeed(Axis.TILT, 2000.0))
        assertEquals("I1", Commands.invert(Axis.TILT, true))
        assertEquals("j0", Commands.invert(Axis.TURRET, false))
        assertEquals("m16", Commands.stepMode(16))
        assertEquals("x1500", Commands.feedHere(1500))
        assertEquals("x30000", Commands.feedHere(99999))
    }

    @Test
    fun programOrder() {
        val program = ProgramSpec(3, 0, 2, 2.0)
        assertEquals(listOf(Side.LEFT, Side.LEFT, Side.LEFT, Side.RIGHT, Side.RIGHT), program.round())
        assertEquals(Side.RIGHT, program.nextSide(Side.LEFT))
        assertEquals(Side.LEFT, program.nextSide(Side.RIGHT))
        assertEquals(Side.CENTER, ProgramSpec(0, 4, 0, 1.0).nextSide(Side.CENTER))
    }
}

/** The lines here are what the firmware prints, captured from the firmware running in simulation. */
class ReplyParserTest {
    private val parser = ReplyParser()

    @Test
    fun ballProgramReplies() {
        assertEquals(
            RobotEvent.ProgramStarted(ProgramSpec(3, 5, 3, 2.0)),
            parser.parse("Ball program: left 3, center 5, right 3, 2.00 s per ball."),
        )
        assertEquals(RobotEvent.TurretTiming(391, 1609), parser.parse("Turret per ball: about 391 ms turning, 1609 ms stopped."))
        assertEquals(RobotEvent.TooFast(0.39), parser.parse("Too fast for the turret: the fastest is about 0.39 s per ball."))
        assertEquals(RobotEvent.ProgramBall(Side.LEFT, 1, 3, 1609), parser.parse("Left 1/3. Turret stop: 1609 ms"))
        assertEquals(RobotEvent.ProgramBall(Side.CENTER, 5, 5, 1610), parser.parse("Center 5/5. Turret stop: 1610 ms"))
        assertEquals(RobotEvent.OutOfBalls, parser.parse("No ball reached the switch: feeding stopped."))
        assertEquals(RobotEvent.ProgramStopped, parser.parse("Ball program stopped."))
        assertEquals(RobotEvent.Rejected("Invalid ball program."), parser.parse("Invalid ball program."))
        assertEquals(RobotEvent.Rejected("Invalid pan command."), parser.parse("Invalid pan command."))
    }

    @Test
    fun otherReplies() {
        assertEquals(RobotEvent.FeedStarted(1500), parser.parse("Slider pause: 1500 ms"))
        assertEquals(RobotEvent.FeedBall(1500), parser.parse("Ball fired. Turret stop: 1500 ms"))
        assertEquals(RobotEvent.FeedStopped, parser.parse("Slider stopped."))
        assertEquals(RobotEvent.PanMoved(-353), parser.parse("Manual pan movement: -353 steps"))
        assertEquals(RobotEvent.DriversEnabled(false), parser.parse("Motors disabled."))
        assertEquals(RobotEvent.HomeSet, parser.parse("Home set: pan and tilt count from here."))
        assertEquals(
            RobotEvent.NotCalibrated("Not calibrated: put the robot at home and send h."),
            parser.parse("Not calibrated: put the robot at home and send h."),
        )
        assertEquals(RobotEvent.StepModeSet(16), parser.parse("Set to 16 step mode."))
        assertEquals(RobotEvent.MaxSpeedSet(Axis.PAN, 90.0), parser.parse("Max pan speed: 90.0 º/s."))
        assertEquals(RobotEvent.MaxSpeedSet(Axis.TURRET, 150.0), parser.parse("Max slider speed: 150.0 mm/s."))
        assertEquals(RobotEvent.InversionSet(Axis.TURRET, true), parser.parse("Slider inversion: 1"))
        assertEquals(RobotEvent.WheelSet(Wheel.TOP, -1000, braking = true), parser.parse("Top motor: -1000 (braking first)"))
        assertEquals(RobotEvent.WheelSet(Wheel.BOTTOM, 2048, braking = false), parser.parse("Bottom motor: 2048"))
        assertEquals(RobotEvent.Saved, parser.parse("Saved to EEPROM."))
        assertEquals(RobotEvent.Restarted(defaultsRestored = true), parser.parse("EEPROM set to the firmware defaults."))
        assertNull(parser.parse("Pan inversion was something else"))
        assertNull(parser.parse(""))
    }

    @Test
    fun statusReportSaysWhetherTheRobotIsCalibrated() {
        for ((line, calibrated) in listOf("Calibrated: 0" to false, "Calibrated: 1" to true)) {
            val parser = ReplyParser()
            val events = listOf("---Status---", "Enable state: 0", line, "Version: 3.9.0", "-------").mapNotNull { parser.parse(it) }
            val status = (events.single() as RobotEvent.StatusReport).status
            assertEquals(calibrated, status.calibrated)
            assertEquals(false, status.driversEnabled)
        }
    }

    @Test
    fun statusReport() {
        val lines = """
            ---Status---
            Enable state: 1
            Pan/tilt step mode: 8
            Slider step mode: 1
            Pan angle: 10.625º
            Tilt angle: -36.914º
            Slider position: 0.000mm
            Pan max steps/s: 75294.117
            Tilt max steps/s: 27089.947
            Slider max steps/s: 34.412
            Pan max speed: 2000.000º/s
            Tilt max speed: 2000.000º/s
            Slider max speed: 100.000mm/s
            Feeding: ball program
            Ball program: left 3, center 5, right 3, 2.00 s per ball.
            Turret per ball: about 391 ms turning, 1609 ms stopped.
            Balls fired: 14
            Ball switch: released
            Top motor: 750
            Bottom motor: 0
            Version: 3.5.0
            ---EEPROM---
            Pan/tilt step mode: 8
            Pan max speed: 2000.000º/s
            Tilt max speed: 2000.000º/s
            Slider max speed: 100.000mm/s
            Pan invert: 0
            Tilt invert: 1
            Slider invert: 0
            -------
        """.trimIndent().lines()
        val events = lines.mapNotNull { parser.parse(it) }
        assertEquals(1, events.size)
        val status = (events.single() as RobotEvent.StatusReport).status
        assertEquals("3.5.0", status.firmwareVersion)
        assertEquals(true, status.driversEnabled)
        // Firmware before 3.7.0 doesn't say whether it's calibrated
        assertNull(status.calibrated)
        assertEquals(8, status.stepMode)
        assertEquals(10.625, status.panAngle!!, 1e-9)
        assertEquals(-36.914, status.tiltAngle!!, 1e-9)
        // The firmware's own steps per degree come with the report, so angles can be turned back into steps exactly
        assertEquals(37.647, status.panStepsPerDegree!!, 0.001)
        assertEquals(13.545, status.tiltStepsPerDegree!!, 0.001)
        assertEquals(100.0, status.turretSpeed!!, 1e-9)
        assertEquals(FeedingMode.PROGRAM, status.feeding)
        assertEquals(ProgramSpec(3, 5, 3, 2.0), status.program)
        assertEquals(391, status.turningMs)
        assertEquals(14, status.ballsFired)
        assertEquals(false, status.switchPressed)
        // Firmware before 3.9.0 doesn't say how the switch rests or how often it was pressed
        assertNull(status.switchRestsHigh)
        assertNull(status.switchPresses)
        assertEquals(750, status.topWheel)
        assertEquals(0, status.bottomWheel)
        assertEquals(false, status.invertPan)
        assertEquals(true, status.invertTilt)
        assertEquals(true, status.hasSavedSettings)
        assertTrue(status.supportsReverseWheels)
    }

    @Test
    fun theBallSwitchsRestLevelAndPresses() {
        val parser = ReplyParser()
        val lines = listOf("---Status---", "Ball switch: released", "Ball switch rests: LOW", "Ball switch presses: 12", "Version: 3.9.0", "-------")
        val status = (lines.mapNotNull { parser.parse(it) }.single() as RobotEvent.StatusReport).status
        assertEquals(false, status.switchPressed)
        assertEquals(false, status.switchRestsHigh)
        assertEquals(12L, status.switchPresses)
    }

    @Test
    fun shotProgramReplies() {
        val parser = ReplyParser()
        assertEquals(RobotEvent.ShotProgramCleared, parser.parse("Shot program cleared."))
        assertEquals(
            RobotEvent.ShotAdded(1, ShotCommand(-400, 500, 750, 0, 2)),
            parser.parse("Shot 1: pan -400, tilt 500, top 750, bottom 0, 2 balls"),
        )
        assertEquals(
            RobotEvent.ShotAdded(2, ShotCommand(0, 450, 500, 600, 1)),
            parser.parse("Shot 2: pan 0, tilt 450, top 500, bottom 600, 1 ball"),
        )
        assertEquals(
            RobotEvent.ShotProgramStarted(ShotProgramInfo(3, 6, 2.0)),
            parser.parse("Shot program: 3 shots, 6 balls per round, 2.00 s per ball."),
        )
        assertEquals(RobotEvent.ShotBall(3, 2, 3, 1609), parser.parse("Shot 3 2/3. Turret stop: 1609 ms"))
        assertEquals(RobotEvent.Rejected("Invalid shot: the program is full."), parser.parse("Invalid shot: the program is full."))
        assertEquals(RobotEvent.Rejected("Invalid command: longer than 32 characters."), parser.parse("Invalid command: longer than 32 characters."))

        val report = listOf(
            "---Status---", "Feeding: ball program", "Shot program: 2 shots, 3 balls per round, 1.50 s per ball.",
            "Turret per ball: about 391 ms turning, 1109 ms stopped.", "Version: 3.6.0", "-------",
        ).mapNotNull { parser.parse(it) }
        val status = (report.single() as RobotEvent.StatusReport).status
        assertEquals(ShotProgramInfo(2, 3, 1.5), status.shotProgram)
        assertEquals(null, status.program)
        assertTrue(status.supportsShotPrograms)
    }

    @Test
    fun shotProgramsNeedFirmware36() {
        assertFalse(RobotStatus(firmwareVersion = "3.5.0").supportsShotPrograms)
        assertTrue(RobotStatus(firmwareVersion = "3.6.0").supportsShotPrograms)
        assertTrue(RobotStatus(firmwareVersion = "4.1.0").supportsShotPrograms)
        assertTrue(RobotStatus().supportsShotPrograms)
    }

    @Test
    fun olderFirmwareCantReverseWheels() {
        assertFalse(RobotStatus(firmwareVersion = "3.4.0").supportsReverseWheels)
        assertTrue(RobotStatus(firmwareVersion = "3.5.0").supportsReverseWheels)
        assertTrue(RobotStatus(firmwareVersion = "4.0.0").supportsReverseWheels)
        assertTrue(RobotStatus().supportsReverseWheels)
    }
}

/** The numbers here come from the firmware's own calculation (nominalBallMoveMs) in simulation. */
class GeometryTest {
    @Test
    fun turretTurningTimeMatchesTheFirmware() {
        assertEquals(390.6, Geometry.turningMs(100.0), 1.0)
        assertEquals(756.0, Geometry.turningMs(50.0), 2.0)
        assertEquals(505.0, Geometry.turningMs(75.0), 2.0)
        assertEquals(296.0, Geometry.turningMs(150.0), 2.0)
        assertEquals(270.0, Geometry.turningMs(200.0), 2.0)
    }

    @Test
    fun stopTimeAndAngles() {
        assertEquals(1609.4, Geometry.stopMs(2.0, 390.6), 0.01)
        assertEquals(0.0, Geometry.stopMs(0.3, 390.6), 0.0)
        assertEquals(37.647, Geometry.panStepsPerDegree(8), 0.001)
        // 64/21 tilt gears: t400 turns the gun 29.5°
        assertEquals(400 / 29.53, Geometry.tiltStepsPerDegree(8), 0.01)
        assertEquals(0.172, Geometry.turretTurnsPerSecond(100.0), 0.001)
    }
}
