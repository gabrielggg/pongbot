package com.pongbot.controller.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pongbot.controller.model.BuiltInTargets
import com.pongbot.controller.model.Landing
import com.pongbot.controller.model.Table
import com.pongbot.controller.model.TablePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** The view model against the demo robot, on Robolectric's main looper with its clock moved by hand. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PongbotViewModelTest {
    private lateinit var vm: PongbotViewModel

    private val state get() = vm.state.value

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pongbot", 0).edit().clear().commit()
        vm = PongbotViewModel(app)
        vm.connectDemo()
        idle(500)
        assertTrue(state.connected)
        assertEquals("3.6.0", state.robot.status.firmwareVersion)
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun sent() = state.log.filter { it.kind == LogKind.SENT }.map { it.text }

    @Test
    fun sendsAShotProgramOneCommandAtATimeAndRunsIt() {
        val program = BuiltInTargets.programs.first { it.name == "Short, then long" }
        vm.loadTargetPreset(program)
        vm.startTargets()
        idle(1000)

        val shots = state.shotCommands()
        assertEquals(shots, state.robot.shots)
        assertTrue(state.robot.run.isShotProgram)
        assertNull(state.upload)
        // Every command waited for the robot's answer to the one before
        val talk = state.log.filter { it.kind == LogKind.SENT || it.kind == LogKind.RECEIVED }.map { it.kind to it.text }
        val start = talk.indexOfFirst { it == LogKind.SENT to "n" }
        assertEquals(LogKind.RECEIVED to "Shot program cleared.", talk[start + 1])
        for (i in shots.indices) {
            assertEquals(LogKind.SENT, talk[start + 2 + 2 * i].first)
            assertTrue(talk[start + 2 + 2 * i].second.startsWith("a"))
            assertTrue(talk[start + 3 + 2 * i].second.startsWith("Shot ${i + 1}: pan "))
        }
        assertEquals(LogKind.SENT to "g2.5", talk[start + 2 + 2 * shots.size])

        idle(12_000)
        assertTrue(state.robot.run.balls >= 3)
        assertFalse(state.targetsChangedWhileRunning)

        // A new rate goes out as 'g' alone: the program keeps going
        vm.setTargetSecondsPerBall(1.5)
        idle(600)
        assertEquals("g1.5", sent().last())
        assertTrue(state.robot.run.isShotProgram)

        // Moving a target while it runs offers to apply the change
        val first = state.targets.targets.first()
        vm.moveTarget(first.id, TablePoint(Table.LONG, -0.3), finished = true)
        assertTrue(state.targetsChangedWhileRunning)

        vm.stopProgram()
        idle(200)
        assertEquals("g0", sent().last())
        assertFalse(state.robot.run.isRunning)
        // Then it asks where pan and tilt ended up
        idle(2000)
        assertEquals("R", sent().last())
    }

    @Test
    fun aTestBallStopsAfterOneBallAndLearnsFromTheMark() {
        vm.loadTargetPreset(BuiltInTargets.programs.first { it.name == "Long corners" })
        val target = state.targets.targets.first()
        val before = state.aimModel.aim(target.point, target.spin, 8)

        vm.testTarget(target.id)
        assertNotNull(state.test)
        idle(800)
        assertEquals(TestPhase.FIRING, state.test?.phase)
        idle(3000)
        assertEquals(TestPhase.MARKING, state.test?.phase)
        // Stopped straight after the ball, then asked where pan and tilt are
        assertEquals(listOf("g0", "R"), sent().takeLast(2))
        val ballsAfterStop = state.log.count { it.text.contains(". Turret stop: ") }
        assertEquals(1, ballsAfterStop)

        // It landed 30 cm short
        vm.markLanding(TablePoint(target.point.depth - 0.30, target.point.lateral))
        assertNull(state.test)
        val test = state.calibration.tests.single()
        assertEquals(target.spin.wheels, test.wheels)
        assertTrue(test.landing is Landing.Spot)
        val after = state.aimModel.aim(target.point, target.spin, 8)
        assertTrue("tilt ${after.tiltSteps} > ${before.tiltSteps}", after.tiltSteps > before.tiltSteps)

        idle(5000)
        assertEquals(1, state.log.count { it.text.contains(". Turret stop: ") })

        vm.undoLastTest()
        assertTrue(state.calibration.tests.isEmpty())
    }

    @Test
    fun editingTargets() {
        vm.clearTargets()
        vm.addTarget(TablePoint(2.62, -0.45)) // Snaps to long left
        val id = state.selectedTarget!!
        assertEquals(TablePoint(Table.LONG, -Table.SIDE), state.targets.target(id)!!.point)
        vm.setSnapToGrid(false)
        vm.addTarget(TablePoint(2.0, 0.12))
        assertEquals(TablePoint(2.0, 0.12), state.selected!!.point)
        val backspin = state.shotPresets.first { it.name == "Backspin" }
        vm.setTargetSpin(state.selectedTarget!!, backspin)
        vm.setTargetBalls(state.selectedTarget!!, 3)
        vm.reorderTarget(state.selectedTarget!!, -1)
        assertEquals("Backspin", state.targets.targets.first().spin.name)
        assertEquals(3, state.targets.targets.first().balls)
        // New targets take the last spin chosen
        vm.selectTarget(null)
        vm.addTarget(TablePoint(2.4, 0.5))
        assertEquals("Backspin", state.selected!!.spin.name)
        vm.deleteTarget(id)
        assertEquals(2, state.targets.targets.size)
        repeat(20) { vm.addTarget(TablePoint(2.3, 0.0)) }
        assertEquals(16, state.targets.targets.size)
    }
}
