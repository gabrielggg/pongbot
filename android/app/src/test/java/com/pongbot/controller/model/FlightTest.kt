package com.pongbot.controller.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The numbers come from a Python version of the same model (scratch reference), for pongbot: gun 34 cm up, 10 cm behind. */
class FlightTest {
    private val net = Table.NET + 0.10
    private val height = 0.34

    @Test
    fun spinComesFromTheWheels() {
        assertEquals(0.3, Flight.spinFor(750, 0), 1e-12)
        assertEquals(-0.3 / 11, Flight.spinFor(500, 600), 1e-12)
        assertEquals(0.0, Flight.spinFor(600, 600), 0.0)
    }

    @Test
    fun theTestedTopspinShot() {
        // B750 b0 at t500: 9.25° above level (t400 is level, 10.8 steps per degree), landing 15 cm before the end line
        val speed = Flight.speedFor(0.3, 9.25, height, net, 2.69)
        assertNotNull(speed)
        assertEquals(9.1709, speed!!, 0.01)
        assertEquals(2.4937, Flight.landing(speed, 0.3, 7.25, height, net)!!, 0.003)
        // Level, it goes into the net
        assertNull(Flight.landing(speed, 0.3, 0.0, height, net))

        val curve = FlightCurve.through(0.3, 9.25, 2.69, height, net, 9.25 - 25, 9.25 + 15)!!
        assertEquals(1.45, curve.netLimitDeg, 0.051)
        assertEquals(1.9450, curve.rangeAt(curve.netLimitDeg), 0.003)
        assertEquals(2.69, curve.rangeAt(9.25), 0.003)
        assertEquals(0.0982, curve.slopeAt(9.25), 0.005) // about 10 cm per degree
        // Below the net limit the curve carries on as a line, still rising with the angle
        assertTrue(curve.rangeAt(0.0) < curve.rangeAt(curve.netLimitDeg))
    }

    @Test
    fun theTestedBackspinShot() {
        val speed = Flight.speedFor(-0.3 / 11, 4.625, height, net, 2.69)!!
        assertEquals(8.9366, speed, 0.01)
        val curve = FlightCurve.through(-0.3 / 11, 4.625, 2.69, height, net, 4.625 - 25, 4.625 + 15)!!
        assertEquals(-0.975, curve.netLimitDeg, 0.051)
        assertEquals(2.0305, curve.rangeAt(curve.netLimitDeg), 0.005)
    }

    @Test
    fun theMeasuredShortBackspinShot() {
        // B0 b600 at t500 (9.25° up) from the gun as it stands now, 25 cm over the table: the video's balls bounced
        // 1.96 m from the robot's end line, 1.71 m from the gun
        val netNow = Table.NET - 0.25
        assertEquals(-0.3, Flight.spinFor(0, 600), 1e-12)
        val speed = Flight.speedFor(-0.3, 9.25, height, netNow, 1.71)!!
        assertEquals(5.0010, speed, 0.01)
        // Strong backspin floats: 2° less tilt is only 9 cm shorter, and 3° up still finds the net
        assertEquals(1.6208, Flight.landing(speed, -0.3, 7.25, height, netNow)!!, 0.003)
        assertEquals(1.7975, Flight.landing(speed, -0.3, 11.25, height, netNow)!!, 0.003)
        assertNull(Flight.landing(speed, -0.3, 3.0, height, netNow))
    }

    @Test
    fun noSpeedLandsAShotAimedIntoTheTable() {
        assertNull(Flight.speedFor(0.3, -30.0, height, net, 2.69))
    }
}
