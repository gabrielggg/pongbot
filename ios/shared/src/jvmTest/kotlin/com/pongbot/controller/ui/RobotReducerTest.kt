package com.pongbot.controller.ui

import com.pongbot.controller.robot.FeedingMode
import com.pongbot.controller.robot.Geometry
import com.pongbot.controller.robot.ProgramSpec
import com.pongbot.controller.robot.RobotEvent
import com.pongbot.controller.robot.RobotStatus
import com.pongbot.controller.robot.ShotCommand
import com.pongbot.controller.robot.ShotProgramInfo
import com.pongbot.controller.robot.Side
import com.pongbot.controller.robot.Wheel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RobotReducerTest {
    private fun RobotState.after(vararg events: RobotEvent) = events.fold(this) { state, event -> RobotReducer.reduce(state, event) }

    @Test
    fun followsABallProgram() {
        val program = ProgramSpec(3, 5, 3, 2.0)
        val state = RobotState().after(
            RobotEvent.ProgramStarted(program),
            RobotEvent.TurretTiming(391, 1609),
            RobotEvent.ProgramBall(Side.LEFT, 1, 3, 1609),
            RobotEvent.ProgramBall(Side.LEFT, 2, 3, 1610),
            RobotEvent.ProgramBall(Side.LEFT, 3, 3, 1610),
        )
        val run = state.run
        assertEquals(FeedingMode.PROGRAM, run.mode)
        assertEquals(3, run.balls)
        assertEquals(3, run.shotCount)
        assertEquals(Side.LEFT, run.side)
        assertEquals(Side.CENTER, run.nextSide)
        assertEquals(1610, run.stopMs)
        assertEquals(391, run.turningMs)
        assertEquals(-400L, state.panSteps)
    }

    @Test
    fun followsAShotProgram() {
        val first = ShotCommand(-400, 500, 750, 0, 2)
        val second = ShotCommand(300, 420, 500, 600, 1)
        val loaded = RobotState().after(
            RobotEvent.ShotProgramCleared,
            RobotEvent.ShotAdded(1, first),
            RobotEvent.ShotAdded(2, second),
            RobotEvent.ShotProgramStarted(ShotProgramInfo(2, 3, 2.0)),
        )
        assertEquals(listOf(first, second), loaded.shots)
        assertTrue(loaded.run.isShotProgram)
        assertEquals(1, loaded.run.shot)
        assertEquals(-400L, loaded.panSteps)
        assertEquals(500L, loaded.tiltSteps)
        assertEquals(750, loaded.topWheel)

        val atSecond = loaded.after(
            RobotEvent.ShotBall(1, 1, 2, 1609),
            RobotEvent.ShotBall(1, 2, 2, 1609),
            RobotEvent.ShotBall(2, 1, 1, 1609),
        )
        assertEquals(2, atSecond.run.shot)
        assertEquals(3, atSecond.run.balls)
        assertEquals(300L, atSecond.panSteps)
        assertEquals(420L, atSecond.tiltSteps)
        assertEquals(600, atSecond.bottomWheel)

        // 'g' again with the same program only changes the rate
        val faster = atSecond.after(RobotEvent.ShotProgramStarted(ShotProgramInfo(2, 3, 1.5)))
        assertEquals(2, faster.run.shot)
        assertEquals(1.5, faster.run.shotProgram!!.secondsPerBall, 0.0)

        val stopped = faster.after(RobotEvent.ProgramStopped)
        assertFalse(stopped.run.isRunning)
        assertEquals(2, stopped.shots.size)
        // A ball program replaces the robot's shot list
        assertTrue(stopped.after(RobotEvent.ProgramStarted(ProgramSpec(1, 1, 1, 2.0))).shots.isEmpty())
        // Clearing stops a running program
        assertFalse(faster.after(RobotEvent.ShotProgramCleared).run.isRunning)
    }

    @Test
    fun aNewRateKeepsTheProgramGoing() {
        val state = RobotState().after(
            RobotEvent.ProgramStarted(ProgramSpec(3, 5, 3, 2.0)),
            RobotEvent.ProgramBall(Side.LEFT, 1, 3, 1609),
            RobotEvent.ProgramStarted(ProgramSpec(3, 5, 3, 1.0)),
        )
        assertEquals(1, state.run.balls)
        assertEquals(1.0, state.run.program!!.secondsPerBall, 0.0)
    }

    @Test
    fun outOfBallsStopsAndAsks() {
        val state = RobotState().after(RobotEvent.ProgramStarted(ProgramSpec(0, 2, 0, 2.0)), RobotEvent.OutOfBalls)
        assertFalse(state.run.isRunning)
        assertTrue(state.outOfBalls)
    }

    @Test
    fun aManualPanMoveEndsTheProgram() {
        val state = RobotState().after(RobotEvent.ProgramStarted(ProgramSpec(1, 1, 1, 2.0)), RobotEvent.PanMoved(100))
        assertFalse(state.run.isRunning)
        assertEquals(100L, state.panSteps)
    }

    @Test
    fun statusReportSetsPositionsAndWheels() {
        val report = RobotStatus(
            stepMode = 8,
            panAngle = 10.625,
            tiltAngle = -36.914,
            panStepsPerDegree = 37.647,
            tiltStepsPerDegree = 13.545,
            feeding = FeedingMode.OFF,
            topWheel = 750,
            bottomWheel = 0,
        )
        val state = RobotState().after(RobotEvent.StatusReport(report))
        assertEquals(400L, state.panSteps)
        // The robot counts tilt the opposite way to the 't' command
        assertEquals(500L, state.tiltSteps)
        assertEquals(500 / Geometry.tiltStepsPerDegree(8), state.tiltDegrees, 0.01)
        assertEquals(750, state.wheel(Wheel.TOP))
        assertEquals(0, state.wheel(Wheel.BOTTOM))
    }

    @Test
    fun anglesAreReadWithTheFirmwaresOwnRatio() {
        // Firmware built with another tilt gear ratio (here 5/4) reports other angles for the same steps
        val report = RobotStatus(stepMode = 8, tiltAngle = -90.0, tiltStepsPerDegree = 5.5556)
        assertEquals(500L, RobotState().after(RobotEvent.StatusReport(report)).tiltSteps)
    }

    @Test
    fun calibratingSetsHomeAndMotorsOffForgetIt() {
        val moved = RobotState(panSteps = 400, tiltSteps = 100)
        assertFalse(moved.homeSet)
        val calibrated = moved.after(RobotEvent.DriversEnabled(true), RobotEvent.HomeSet)
        assertTrue(calibrated.homeSet)
        assertEquals(0L, calibrated.panSteps)
        assertEquals(0L, calibrated.tiltSteps)
        assertEquals(true, calibrated.status.calibrated)
        // Motors off: it can be turned by hand
        assertFalse(calibrated.after(RobotEvent.DriversEnabled(false)).homeSet)
        // A refusal, or the robot saying so at power-on
        assertFalse(calibrated.after(RobotEvent.NotCalibrated("Not calibrated: put the robot at home and send h.")).homeSet)
        // Firmware 3.7.0 reports it; older firmware doesn't, and then the app's own 'h' counts
        assertFalse(calibrated.after(RobotEvent.StatusReport(RobotStatus(calibrated = false))).homeSet)
        assertTrue(RobotState().after(RobotEvent.StatusReport(RobotStatus(calibrated = true))).homeSet)
        assertTrue(calibrated.after(RobotEvent.StatusReport(RobotStatus(firmwareVersion = "3.6.4"))).homeSet)
        // A restart forgets it
        assertFalse(calibrated.after(RobotEvent.Restarted(defaultsRestored = false)).homeSet)
    }

    @Test
    fun stepModeChangeKeepsTheAngle() {
        val state = RobotState(panSteps = 400, tiltSteps = 100).after(RobotEvent.StepModeSet(16))
        assertEquals(800L, state.panSteps)
        assertEquals(200L, state.tiltSteps)
        assertEquals(10.625, state.panDegrees, 0.001)
    }
}
