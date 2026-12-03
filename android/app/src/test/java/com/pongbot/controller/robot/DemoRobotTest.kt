package com.pongbot.controller.robot

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DemoRobotTest {
    @Test
    fun ballProgramRunsLikeTheFirmwareUntilTheTurretIsEmpty() = runTest {
        val robot = DemoRobotLink(backgroundScope, turretCapacity = 15)
        val lines = mutableListOf<String>()
        backgroundScope.launch { robot.lines.collect { lines += it } }

        robot.send("p353-2")
        runCurrent()
        assertEquals("Ball program: left 3, center 5, right 3, 2.00 s per ball.", lines[0])
        assertEquals("Turret per ball: about 391 ms turning, 1609 ms stopped.", lines[1])

        advanceTimeBy(60_000)
        runCurrent()
        val balls = lines.filter { it.contains(". Turret stop: ") }
        assertEquals(15, balls.size)
        assertEquals("Left 1/3. Turret stop: 1609 ms", balls[0])
        assertEquals("Center 1/5. Turret stop: 1609 ms", balls[3])
        assertEquals("Right 3/3. Turret stop: 1609 ms", balls[10])
        assertEquals("Left 1/3. Turret stop: 1609 ms", balls[11])
        assertEquals("No ball reached the switch: feeding stopped.", lines.last())
        robot.close()
    }

    @Test
    fun repliesParseIntoTheRightEvents() = runTest {
        val robot = DemoRobotLink(backgroundScope)
        val parser = ReplyParser()
        val events = mutableListOf<RobotEvent>()
        backgroundScope.launch { robot.lines.collect { line -> parser.parse(line)?.let { events += it } } }

        robot.send("B750")
        robot.send("b-300")
        robot.send("p000-2")
        robot.send("X150")
        robot.send("R")
        runCurrent()

        assertEquals(RobotEvent.WheelSet(Wheel.TOP, 750, braking = false), events[0])
        assertEquals(RobotEvent.WheelSet(Wheel.BOTTOM, -300, braking = false), events[1])
        assertEquals(RobotEvent.Rejected("Invalid ball program."), events[2])
        assertEquals(RobotEvent.MaxSpeedSet(Axis.TURRET, 150.0), events[3])
        val status = (events[4] as RobotEvent.StatusReport).status
        assertEquals("3.5.0", status.firmwareVersion)
        assertEquals(750, status.topWheel)
        assertEquals(-300, status.bottomWheel)
        assertEquals(150.0, status.turretSpeed!!, 1e-9)
        assertEquals(FeedingMode.OFF, status.feeding)
        assertTrue(status.supportsReverseWheels)
        robot.close()
    }
}
