package com.pongbot.controller.ui

import com.pongbot.controller.robot.FeedingMode
import com.pongbot.controller.robot.ProgramSpec
import com.pongbot.controller.robot.RobotEvent
import com.pongbot.controller.robot.RobotStatus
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
            feeding = FeedingMode.OFF,
            topWheel = 750,
            bottomWheel = 0,
        )
        val state = RobotState().after(RobotEvent.StatusReport(report))
        assertEquals(400L, state.panSteps)
        // The robot counts tilt the opposite way to the 't' command
        assertEquals(500L, state.tiltSteps)
        assertEquals(750, state.wheel(Wheel.TOP))
        assertEquals(0, state.wheel(Wheel.BOTTOM))
    }

    @Test
    fun stepModeChangeKeepsTheAngle() {
        val state = RobotState(panSteps = 400, tiltSteps = 100).after(RobotEvent.StepModeSet(16))
        assertEquals(800L, state.panSteps)
        assertEquals(200L, state.tiltSteps)
        assertEquals(10.625, state.panDegrees, 0.001)
    }
}
