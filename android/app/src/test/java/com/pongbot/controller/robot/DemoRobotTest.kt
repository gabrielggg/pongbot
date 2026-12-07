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
    /** Like the robot after power-on, the demo moves only once it's calibrated at home. */
    private fun kotlinx.coroutines.test.TestScope.calibrate(robot: DemoRobotLink, lines: MutableList<String>) {
        launch { robot.send("h") }
        runCurrent()
        assertEquals(listOf("Motors enabled.", "Home set: pan and tilt count from here."), lines.toList())
        lines.clear()
    }

    @Test
    fun nothingMovesUntilCalibratedAndMotorsOffForgetHome() = runTest {
        val robot = DemoRobotLink(backgroundScope)
        val parser = ReplyParser()
        val lines = mutableListOf<String>()
        backgroundScope.launch { robot.lines.collect { lines += it } }
        val refusal = "Not calibrated: put the robot at home and send h."
        for (command in listOf("p100", "p353-2", "t100", "x2000", "B500", "b-500", "g2")) robot.send(command)
        robot.send("B0")
        robot.send("p0")
        robot.send("R")
        runCurrent()
        assertEquals(List(7) { refusal } + listOf("Top motor: 0", "Ball program stopped."), lines.take(9))
        assertEquals(RobotEvent.NotCalibrated(refusal), parser.parse(refusal))
        val status = lines.mapNotNull { parser.parse(it) }.filterIsInstance<RobotEvent.StatusReport>().single().status
        assertEquals(false, status.calibrated)
        assertEquals(false, status.driversEnabled)
        assertEquals(0.0, status.panAngle!!, 1e-9)
        lines.clear()
        // Calibrated, it moves; motors off forget home again, and stop the wheels
        calibrate(robot, lines)
        robot.send("B800")
        robot.send("p100")
        robot.send("e")
        robot.send("p100")
        robot.send("e")
        robot.send("t50")
        runCurrent()
        assertEquals(
            listOf("Top motor: 800", "Manual pan movement: 100 steps", "Motors disabled.", "Top motor: 0", refusal, refusal, "Motors enabled.", refusal),
            lines.toList(),
        )
        robot.close()
    }
    @Test
    fun ballProgramRunsLikeTheFirmwareUntilTheTurretIsEmpty() = runTest {
        val robot = DemoRobotLink(backgroundScope, turretCapacity = 15)
        val lines = mutableListOf<String>()
        backgroundScope.launch { robot.lines.collect { lines += it } }
        calibrate(robot, lines)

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
        // The turret is empty after 15 balls: like the firmware from 3.8.0, it keeps turning until the program is stopped
        assertEquals(balls.last(), lines.last())
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(balls.last(), lines.last())
        robot.send("p0")
        runCurrent()
        assertEquals("Ball program stopped.", lines.last())
        robot.close()
    }

    @Test
    fun shotProgramFiresEachShotWithItsOwnAimAndWheels() = runTest {
        val robot = DemoRobotLink(backgroundScope, turretCapacity = 8)
        val lines = mutableListOf<String>()
        backgroundScope.launch { robot.lines.collect { lines += it } }
        calibrate(robot, lines)

        robot.send("g2")
        robot.send("n")
        robot.send("a-400,500,750,0,2")
        robot.send("a0,450,500,600,1")
        robot.send("a1,2")
        robot.send("a400,300,600,-300,3")
        runCurrent()
        assertEquals(
            listOf(
                "Invalid shot program: add shots with 'a' first.",
                "Shot program cleared.",
                "Shot 1: pan -400, tilt 500, top 750, bottom 0, 2 balls",
                "Shot 2: pan 0, tilt 450, top 500, bottom 600, 1 ball",
                "Invalid shot.",
                "Shot 3: pan 400, tilt 300, top 600, bottom -300, 3 balls",
            ),
            lines.toList(),
        )
        lines.clear()

        robot.send("g2")
        robot.send("a0,0,0,0,1")
        runCurrent()
        assertEquals("Shot program: 3 shots, 6 balls per round, 2.00 s per ball.", lines[0])
        assertEquals("Turret per ball: about 391 ms turning, 1609 ms stopped.", lines[1])
        assertEquals("Invalid shot: stop the program first.", lines[2])

        advanceTimeBy(60_000)
        runCurrent()
        val balls = lines.filter { it.contains(". Turret stop: ") }
        assertEquals(
            listOf("Shot 1 1/2", "Shot 1 2/2", "Shot 2 1/1", "Shot 3 1/3", "Shot 3 2/3", "Shot 3 3/3", "Shot 1 1/2", "Shot 1 2/2"),
            balls.map { it.substringBefore(". Turret") },
        )
        // Empty after 8 balls: the turret keeps turning, and nothing more comes, until g0
        assertEquals(balls.last(), lines.last())
        robot.send("g0")
        runCurrent()
        assertEquals("Ball program stopped.", lines.last())
        robot.close()
    }

    @Test
    fun shotProgramRateChangeStopAndFullList() = runTest {
        val robot = DemoRobotLink(backgroundScope)
        val lines = mutableListOf<String>()
        backgroundScope.launch { robot.lines.collect { lines += it } }
        calibrate(robot, lines)
        robot.send("n")
        repeat(17) { robot.send("a0,0,0,0,1") }
        runCurrent()
        assertEquals("Shot 16: pan 0, tilt 0, top 0, bottom 0, 1 ball", lines[16])
        assertEquals("Invalid shot: the program is full.", lines[17])
        lines.clear()

        robot.send("g2")
        advanceTimeBy(5_000)
        robot.send("g1.5")
        runCurrent()
        assertTrue(lines.contains("Shot program: 16 shots, 16 balls per round, 1.50 s per ball."))
        robot.send("g0")
        runCurrent()
        assertEquals("Ball program stopped.", lines.last())
        val fired = lines.count { it.contains(". Turret stop: ") }
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(fired, lines.count { it.contains(". Turret stop: ") })

        robot.send("p353-2") // A ball program replaces the shot list
        robot.send("p0")
        robot.send("g2")
        runCurrent()
        assertEquals("Invalid shot program: add shots with 'a' first.", lines.last())
        robot.close()
    }

    @Test
    fun tiltStopsAtHomeAndShotsCantGoBelowIt() = runTest {
        val robot = DemoRobotLink(backgroundScope)
        val parser = ReplyParser()
        val lines = mutableListOf<String>()
        backgroundScope.launch { robot.lines.collect { lines += it } }
        calibrate(robot, lines)
        robot.send("t200")
        robot.send("t-500")
        robot.send("R")
        robot.send("n")
        robot.send("a0,-1,0,0,1")
        runCurrent()
        val status = lines.mapNotNull { parser.parse(it) }.filterIsInstance<RobotEvent.StatusReport>().single().status
        assertEquals(0.0, status.tiltAngle!!, 1e-9)
        assertEquals("Invalid shot.", lines.last())
        robot.close()
    }

    @Test
    fun tiltStopsAtT700AndShotsCantGoAboveIt() = runTest {
        val robot = DemoRobotLink(backgroundScope)
        val parser = ReplyParser()
        val lines = mutableListOf<String>()
        backgroundScope.launch { robot.lines.collect { lines += it } }
        calibrate(robot, lines)
        robot.send("t900")
        robot.send("R")
        robot.send("n")
        robot.send("a0,701,600,600,1")
        runCurrent()
        val status = lines.mapNotNull { parser.parse(it) }.filterIsInstance<RobotEvent.StatusReport>().single().status
        // t700 at 1/8 step is 65° up from home
        assertEquals(-700 / Geometry.tiltStepsPerDegree(8), status.tiltAngle!!, 1e-3) // reported the robot's way round, like the firmware
        assertEquals("Invalid shot.", lines.last())
        robot.close()
    }

    @Test
    fun repliesParseIntoTheRightEvents() = runTest {
        val robot = DemoRobotLink(backgroundScope)
        val parser = ReplyParser()
        val events = mutableListOf<RobotEvent>()
        backgroundScope.launch { robot.lines.collect { line -> parser.parse(line)?.let { events += it } } }
        robot.send("h")
        runCurrent()
        assertEquals(listOf(RobotEvent.DriversEnabled(true), RobotEvent.HomeSet), events.toList())
        events.clear()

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
        assertEquals("3.9.0", status.firmwareVersion)
        assertEquals(true, status.calibrated)
        assertEquals(true, status.driversEnabled)
        assertEquals(750, status.topWheel)
        assertEquals(-300, status.bottomWheel)
        assertEquals(150.0, status.turretSpeed!!, 1e-9)
        assertEquals(FeedingMode.OFF, status.feeding)
        assertTrue(status.supportsReverseWheels)
        robot.close()
    }
}
