package com.pongbot.controller.ui

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pongbot.controller.model.BuiltInTargets
import com.pongbot.controller.model.Landing
import com.pongbot.controller.model.Level
import com.pongbot.controller.model.ShotStyle
import com.pongbot.controller.model.SpinKind
import com.pongbot.controller.model.Table
import com.pongbot.controller.model.TablePoint
import com.pongbot.controller.model.PresetStore
import com.pongbot.controller.model.Target
import com.pongbot.controller.model.TargetProgram
import com.pongbot.controller.robot.Wheel
import java.time.Duration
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
        assertEquals("3.9.4", state.robot.status.firmwareVersion)
        // Like the robot at power-on: nothing moves until it's calibrated at home
        assertEquals(false, state.robot.status.calibrated)
        assertTrue(state.needsCalibration)
        vm.calibrate()
        idle(500)
        assertTrue(state.canMove)
    }

    @Test
    fun targetsStayOutOfTheBandByTheNet() {
        vm.clearTargets()
        vm.setSnapToGrid(false)
        // A tap in the band adds nothing
        vm.addTarget(TablePoint(Table.NET + 0.10, 0.0))
        assertTrue(state.targets.targets.isEmpty())
        // A target dragged into it stops at its edge
        vm.addTarget(TablePoint(1.9, 0.3))
        val id = state.selectedTarget!!
        vm.moveTarget(id, TablePoint(1.45, 0.3), finished = false)
        assertEquals(Table.MIN_TARGET_DEPTH, state.selected!!.point.depth, 1e-9)
        vm.moveTarget(id, TablePoint(1.45, 0.3), finished = true)
        assertEquals(TablePoint(Table.MIN_TARGET_DEPTH, 0.3), state.selected!!.point)
        // A program saved with a target in the band, before it was off limits, comes back with it at the edge
        val app = ApplicationProvider.getApplicationContext<Application>()
        val topspin = ShotStyle(SpinKind.TOPSPIN, Level.INTERMEDIATE)
        PresetStore(app).saveTargets(TargetProgram(listOf(Target(1, TablePoint(1.45, -0.2), topspin))))
        assertEquals(TablePoint(Table.MIN_TARGET_DEPTH, -0.2), PongbotViewModel(app).state.value.targets.targets.single().point)
    }

    @Test
    fun nothingMovesUntilTheRobotIsCalibratedAtHome() {
        vm.selectTarget(null)
        // Motors off: the robot can be turned by hand, so it forgets home
        vm.setDriversEnabled(false)
        idle(500)
        assertTrue(state.needsCalibration)
        assertEquals(false, state.robot.status.driversEnabled)
        val before = sent().size
        vm.jogPan(1)
        vm.jogTilt(1)
        vm.tiltToLevel()
        vm.setWheel(Wheel.TOP, 800, finished = true)
        vm.applyShot(state.shotPresets.first())
        vm.startTargets()
        vm.startDrill()
        vm.startFeeding()
        vm.testTarget(state.targets.targets.first().id)
        idle(2000)
        assertEquals("nothing sent: ${sent().drop(before)}", before, sent().size)
        assertNull(state.test)
        assertEquals(0, state.robot.topWheel)
        // Stopping always works
        vm.stopWheels()
        idle(200)
        assertEquals(listOf("B0", "b0"), sent().drop(before))
        // Calibrate: home is here, the motors come back on, and the robot moves again
        vm.calibrate()
        idle(500)
        assertTrue(state.canMove)
        assertEquals(true, state.robot.status.driversEnabled)
        assertEquals(true, state.robot.status.calibrated)
        assertEquals(0L, state.robot.panSteps)
        vm.jogPan(1)
        idle(200)
        assertEquals("p${state.panJog}", sent().last())
        assertTrue(state.log.any { it.text == "Manual pan movement: ${state.panJog} steps" })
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
    fun savedTestBallsComeBackInSteps() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = app.getSharedPreferences("pongbot", 0)
        fun reload(json: String) = run {
            prefs.edit().putString("calibration", json).commit()
            PongbotViewModel(app).state.value.calibration
        }
        // App 1.1 kept tilt in degrees from home at 64/21 and didn't say so: 36.914° was t500
        val old = reload("""{"behind":0.1,"tests":[{"top":750,"bottom":0,"pan":0,"tilt":36.914,"landing":"spot","depth":2.5,"lateral":0}]}""")
        assertEquals(500.0, old.tests.single().tilt8, 0.05)
        // A save that names its ratio: 90° at 5/4 was t500 too
        val named = reload("""{"behind":0.1,"tiltGearRatio":1.25,"tests":[{"top":750,"bottom":0,"pan":0,"tilt":90.0,"landing":"spot","depth":2.5,"lateral":0}]}""")
        assertEquals(500.0, named.tests.single().tilt8, 0.05)
        // Saves from before the tilt was measured carry the old default (level at t500): today's t406 replaces it
        assertEquals(406, reload("""{"behind":0.1,"levelTilt":500,"tests":[]}""").tilt.levelSteps)
        // So do saves from before the gun's rest was measured (level at t400, the rest at 53°)
        val beforeRest = reload("""{"version":4,"behind":-0.25,"levelTilt":400,"restAngle":53.0,"tests":[]}""")
        assertEquals(406, beforeRest.tilt.levelSteps)
        assertEquals(null, beforeRest.tilt.restAngle)
        assertEquals(60.0, beforeRest.tilt.restAngleShown, 0.05)
        // ... while a t400 or 53° chosen in today's app stays
        val chosen = reload("""{"version":5,"behind":-0.25,"levelTilt":400,"restAngle":53.0,"tests":[]}""")
        assertEquals(400, chosen.tilt.levelSteps)
        assertEquals(53.0, chosen.tilt.restAngle!!, 0.0)
        // A t500 chosen in today's app stays
        assertEquals(500, reload("""{"version":2,"behind":0.1,"levelTilt":500,"tests":[]}""").tilt.levelSteps)
        // ... and the old default robot place (10 cm behind the end line) moves to the measured one, 25 cm over the table
        assertEquals(-0.25, reload("""{"version":2,"behind":0.1,"levelTilt":400,"tests":[]}""").behindEndLine, 1e-9)
        assertEquals(0.1, reload("""{"version":3,"behind":0.1,"levelTilt":400,"tests":[]}""").behindEndLine, 1e-9)
        // ... and the old default gun place, 38 cm right of center, moves to the center line, where the gun really is
        assertEquals(0.0, reload("""{"version":3,"behind":-0.25,"gunLateral":0.38,"levelTilt":400,"tests":[]}""").gunLateral, 1e-9)
        assertEquals(0.38, reload("""{"version":4,"behind":-0.25,"gunLateral":0.38,"levelTilt":400,"tests":[]}""").gunLateral, 1e-9)
        assertEquals(0.2, reload("""{"version":3,"behind":-0.25,"gunLateral":0.2,"levelTilt":400,"tests":[]}""").gunLateral, 1e-9)
        // Today's saves keep steps, and the tilt settings
        vm.setLevelTilt(480)
        vm.setRestAngle(40.0)
        val saved = PongbotViewModel(app).state.value.calibration
        assertEquals(480, saved.tilt.levelSteps)
        assertEquals(40.0, saved.tilt.restAngle!!, 0.0)
        vm.setRestAngle(null)
        assertEquals(null, PongbotViewModel(app).state.value.calibration.tilt.restAngle)
    }

    @Test
    fun usePongbotsValuesPutsTheRobotSettingsBack() {
        assertTrue(state.calibration.robotIsPongbot)
        vm.setBehindEndLine(0.0)
        vm.setGunHeight(0.30)
        vm.setLevelTilt(410)
        vm.setRestAngle(58.0)
        vm.setGunLateral(0.10)
        vm.setHomeAtCenter(false)
        assertFalse(state.calibration.robotIsPongbot)
        vm.usePongbotRobot()
        assertTrue(state.calibration.robotIsPongbot)
        assertEquals(-0.25, state.calibration.behindEndLine, 0.0)
        assertEquals(406, state.calibration.tilt.levelSteps)
        // Saved, so they stay after a restart
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(PongbotViewModel(app).state.value.calibration.robotIsPongbot)
    }

    @Test
    fun targetsSavedWithAShotPickedByHandBecomeTrainingBalls() {
        // Before 2.5 a target could fire a shot picked by hand: it comes back as an intermediate training ball with the
        // same spin, and a target that already had a training ball keeps it
        val app = ApplicationProvider.getApplicationContext<Application>()
        val saved = """{"seconds":2.0,"targets":[
            {"id":1,"depth":2.4,"lateral":0.3,"balls":2,"spin":{"name":"No spin","top":600,"bottom":600}},
            {"id":2,"depth":2.2,"lateral":-0.3,"balls":1,"spin":{"name":"Short backspin","top":0,"bottom":600,"tilt":500}},
            {"id":3,"depth":2.6,"lateral":0.0,"balls":1,"spin":{"name":"Advanced topspin","top":1150,"bottom":0},
             "style":{"kind":"TOPSPIN","level":"ADVANCED"}}]}"""
        app.getSharedPreferences("pongbot", Context.MODE_PRIVATE).edit().putString("targets", saved).commit()
        val targets = PongbotViewModel(app).state.value.targets.targets
        assertEquals(
            listOf(ShotStyle(SpinKind.NONE, Level.INTERMEDIATE), ShotStyle(SpinKind.BACKSPIN, Level.INTERMEDIATE), ShotStyle(SpinKind.TOPSPIN, Level.ADVANCED)),
            targets.map { it.style },
        )
        assertEquals(2, targets.first().balls)
        // ... with the wheels worked out for their spot
        assertEquals("Intermediate no spin", targets.first().spin.name)
        assertEquals(targets.first().spin.top, targets.first().spin.bottom)
        assertEquals(0, targets[1].spin.top)
    }

    @Test
    fun trainingTargetsTakeTheWheelsTheirSpotNeeds() {
        vm.clearTargets()
        vm.setSnapToGrid(false)
        // New targets start as intermediate topspin, with wheels worked out for the spot
        vm.addTarget(TablePoint(1.9, 0.2))
        val id = state.selectedTarget!!
        val style = ShotStyle(SpinKind.TOPSPIN, Level.INTERMEDIATE)
        assertEquals(style, state.selected!!.style)
        assertEquals(state.aimModel.styleShot(style, TablePoint(1.9, 0.2))!!.choice, state.selected!!.spin)
        val nearWheels = state.selected!!.spin.top
        // Further away: faster wheels
        vm.moveTarget(id, TablePoint(2.6, 0.2), finished = true)
        assertTrue(state.selected!!.spin.top > nearWheels)
        // Advanced backspin: bottom wheel only, and new targets follow
        val back = ShotStyle(SpinKind.BACKSPIN, Level.ADVANCED)
        vm.setTargetStyle(id, back)
        assertEquals(0, state.selected!!.spin.top)
        vm.selectTarget(null)
        vm.addTarget(TablePoint(2.2, -0.4))
        assertEquals(back, state.selected!!.style)
        // The shots sent use those wheels
        val shots = state.shotCommands()
        assertEquals(state.targets.targets.map { it.spin.bottom }, shots.map { it.bottom })
        // No spin: both wheels at the same speed, worked out for the spot too
        val noSpinId = state.selectedTarget!!
        vm.setTargetStyle(noSpinId, ShotStyle(SpinKind.NONE, Level.INTERMEDIATE))
        val none = state.selected!!.spin
        assertEquals(none.top, none.bottom)
        vm.moveTarget(noSpinId, TablePoint(2.6, -0.4), finished = true)
        assertTrue(state.selected!!.spin.top > none.top)
        assertEquals(state.selected!!.spin.top, state.selected!!.spin.bottom)
        // Styles come back after a restart
        val app = ApplicationProvider.getApplicationContext<Application>()
        val again = PongbotViewModel(app).state.value
        assertEquals(state.targets.targets.map { it.style }, again.targets.targets.map { it.style })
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
        val backspin = ShotStyle(SpinKind.BACKSPIN, Level.BEGINNER)
        vm.setTargetStyle(state.selectedTarget!!, backspin)
        vm.setTargetBalls(state.selectedTarget!!, 3)
        vm.reorderTarget(state.selectedTarget!!, -1)
        assertEquals(backspin, state.targets.targets.first().style)
        assertEquals("Beginner backspin", state.targets.targets.first().spin.name)
        assertEquals(3, state.targets.targets.first().balls)
        // New targets take the last ball chosen
        vm.selectTarget(null)
        vm.addTarget(TablePoint(2.4, 0.5))
        assertEquals(backspin, state.selected!!.style)
        vm.deleteTarget(id)
        assertEquals(2, state.targets.targets.size)
        repeat(20) { vm.addTarget(TablePoint(2.3, 0.0)) }
        assertEquals(16, state.targets.targets.size)
    }
}
