package com.pongbot.controller.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The numbers come from a Python version of the same model (scratch reference). The gun is 34 cm up. The first checks
 * use an early guess of the robot (gun 10 cm behind the end line, balls landing 15 cm before the far end); the
 * measured shots use the gun as it stands, 25 cm over the table on the center line.
 */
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
    fun aLongTopspinShot() {
        // 9.25° above level, landing 2.69 m from a gun 10 cm behind the end line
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
    fun aLongBackspinShot() {
        val speed = Flight.speedFor(-0.3 / 11, 4.625, height, net, 2.69)!!
        assertEquals(8.9366, speed, 0.01)
        val curve = FlightCurve.through(-0.3 / 11, 4.625, 2.69, height, net, 4.625 - 25, 4.625 + 15)!!
        assertEquals(-0.975, curve.netLimitDeg, 0.051)
        assertEquals(2.0305, curve.rangeAt(curve.netLimitDeg), 0.005)
    }

    /** t500 above level: t406 is level, 30° up from the gun's rest, at 13.5 steps per degree (64:21 tilt gears). */
    private val t500 = TiltGeometry().aboveLevel(500.0, 8)

    @Test
    fun theMeasuredTopspinShot() {
        // B750 b0 at t500 (6.94° up) and p400 (10.6° right): the video's balls bounced 2.03 m from the robot's end line,
        // 33 cm right of center, 1.81 m from the gun
        assertEquals(6.94, t500, 0.01)
        val netNow = Table.NET - 0.25
        val speed = Flight.speedFor(0.3, t500, height, netNow, 1.8111)!!
        assertEquals(6.5431, speed, 0.01)
        assertEquals(1.6949, Flight.landing(speed, 0.3, t500 - 2, height, netNow)!!, 0.003)
        assertEquals(1.9285, Flight.landing(speed, 0.3, t500 + 2, height, netNow)!!, 0.003)
        // Level, or 1° up, it goes into the net
        assertNull(Flight.landing(speed, 0.3, 0.0, height, netNow))
        assertNull(Flight.landing(speed, 0.3, 1.0, height, netNow))
    }

    @Test
    fun theMeasuredShortBackspinShot() {
        // B0 b600 at t500 (6.94° up) and p400: the video's balls bounced 1.96 m from the robot's end line, 32 cm right of
        // center, 1.74 m from the gun
        val netNow = Table.NET - 0.25
        assertEquals(-0.3, Flight.spinFor(0, 600), 1e-12)
        val speed = Flight.speedFor(-0.3, t500, height, netNow, 1.7398)!!
        assertEquals(5.3197, speed, 0.01)
        // Strong backspin floats: 2° less tilt is only 10 cm shorter, and 1° up still finds the net
        assertEquals(1.6372, Flight.landing(speed, -0.3, t500 - 2, height, netNow)!!, 0.003)
        assertEquals(1.8418, Flight.landing(speed, -0.3, t500 + 2, height, netNow)!!, 0.003)
        assertNull(Flight.landing(speed, -0.3, 1.0, height, netNow))
    }

    @Test
    fun theTestedShotsLieOnTheP400Line() {
        // From the gun 25 cm over the table, 10.6° right: 33, 37 and 32 cm right of center at their depths
        val gun = Calibration()
        assertEquals(1.8111, gun.rangeTo(AimModel.TESTED[0].landing), 0.001)
        assertEquals(0.334, AimModel.TESTED[0].landing.lateral, 0.001)
        assertEquals(0.366, AimModel.TESTED[1].landing.lateral, 0.001)
        assertEquals(1.7398, gun.rangeTo(AimModel.TESTED[2].landing), 0.001)
    }

    @Test
    fun noSpeedLandsAShotAimedIntoTheTable() {
        assertNull(Flight.speedFor(0.3, -30.0, height, net, 2.69))
    }
}
