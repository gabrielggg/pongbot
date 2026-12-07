package com.pongbot.controller.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.pongbot.controller.model.AimModel
import com.pongbot.controller.model.BuiltInTargets
import com.pongbot.controller.model.Calibration
import com.pongbot.controller.model.Landing
import com.pongbot.controller.model.TablePoint
import com.pongbot.controller.model.TestBall
import com.pongbot.controller.model.Wheels
import com.pongbot.controller.model.restyled
import com.pongbot.controller.robot.FeedingMode
import com.pongbot.controller.robot.PairedDevice
import com.pongbot.controller.robot.ProgramSpec
import com.pongbot.controller.robot.RobotStatus
import com.pongbot.controller.robot.ShotProgramInfo
import com.pongbot.controller.robot.Side
import com.pongbot.controller.ui.theme.Pong
import com.pongbot.controller.ui.theme.PongbotTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the screens on the JVM with Robolectric and Roborazzi (no emulator).
 * `./gradlew recordRoborazziDebug` writes the images to app/screenshots.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel6)
class ScreenshotTest {
    @Test
    fun targets() = shoot("targets", SampleStates.targets, Tab.DRILL)

    @Test
    fun targetsFull() = shoot("targets-full", SampleStates.targets, Tab.DRILL, tall = true, heightDp = 3400)

    @Test
    fun targetsRunning() = shoot("targets-running", SampleStates.targetsRunning, Tab.DRILL)

    @Test
    fun targetsMarking() = shoot("targets-marking", SampleStates.marking, Tab.DRILL)

    @Test
    fun drillRunning() = shoot("drill-running", SampleStates.running, Tab.DRILL)

    @Test
    fun drillReadyFull() = shoot("drill-ready-full", SampleStates.ready, Tab.DRILL, tall = true)

    @Test
    fun spin() = shoot("spin", SampleStates.ready, Tab.SPIN)

    @Test
    fun spinFull() = shoot("spin-full", SampleStates.ready, Tab.SPIN, tall = true)

    @Test
    fun aimFull() = shoot("aim-full", SampleStates.ready, Tab.AIM, tall = true)

    @Test
    fun robotFull() = shoot("robot-full", SampleStates.ready, Tab.ROBOT, tall = true)

    @Test
    fun console() = shoot("console", SampleStates.ready, Tab.CONSOLE)

    @Test
    fun notConnected() = shoot("not-connected", UiState(), Tab.DRILL)

    @Test
    fun calibrate() = shoot("calibrate", SampleStates.notCalibrated, Tab.DRILL)

    @Test
    fun connectSheet() {
        captureRoboImage("screenshots/connect-sheet.png") {
            Still {
                Surface(color = Pong.Card) {
                    ConnectionSheetContent(SampleStates.choosing, object : PongbotActions {}, {}, {}, {}, {})
                }
            }
        }
    }

    private fun shoot(name: String, state: UiState, tab: Tab, tall: Boolean = false, heightDp: Int = 2100) {
        if (tall) RuntimeEnvironment.setQualifiers("+h${heightDp}dp")
        captureRoboImage("screenshots/$name.png") { Screen(state, tab) }
    }

    /** Inspection mode holds the endless animations (spinning wheels, pulsing dots) still. */
    @Composable
    private fun Still(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalInspectionMode provides true) {
            PongbotTheme(content = content)
        }
    }

    @Composable
    private fun Screen(state: UiState, tab: Tab) {
        Still {
            PongbotScreen(
                state = state,
                actions = object : PongbotActions {},
                snackbarHostState = remember { SnackbarHostState() },
                onRequestPermission = {},
                onEnableBluetooth = {},
                onOpenBluetoothSettings = {},
                initialTab = tab,
            )
        }
    }
}

object SampleStates {
    private val program = ProgramSpec(3, 5, 3, 2.0)

    val ready = UiState(
        link = LinkState(LinkStatus.CONNECTED, "JDY-31"),
        robot = RobotState(
            status = RobotStatus(
                firmwareVersion = "3.9.0",
                driversEnabled = true,
                calibrated = true,
                stepMode = 8,
                panMaxSpeed = 2000.0,
                tiltMaxSpeed = 2000.0,
                turretSpeed = 100.0,
                feeding = FeedingMode.OFF,
                switchPressed = false,
                switchRestsHigh = true,
                switchPresses = 14,
                invertPan = false,
                invertTilt = false,
                invertTurret = false,
            ),
            topWheel = 750,
            bottomWheel = 0,
            tiltSteps = 500,
            homeSet = true,
        ),
        drillMode = DrillMode.ZONES,
        drill = program,
        drillShot = "Topspin",
        log = listOf(
            LogEntry(0, LogKind.INFO, "Connected to JDY-31"),
            LogEntry(1, LogKind.SENT, "R"),
            LogEntry(2, LogKind.RECEIVED, "Version: 3.5.0"),
            LogEntry(3, LogKind.SENT, "B750"),
            LogEntry(4, LogKind.RECEIVED, "Top motor: 750"),
            LogEntry(5, LogKind.SENT, "b0"),
            LogEntry(6, LogKind.RECEIVED, "Bottom motor: 0"),
            LogEntry(7, LogKind.SENT, "t500"),
            LogEntry(8, LogKind.SENT, "p353-2"),
            LogEntry(9, LogKind.RECEIVED, "Ball program: left 3, center 5, right 3, 2.00 s per ball."),
            LogEntry(10, LogKind.RECEIVED, "Turret per ball: about 391 ms turning, 1609 ms stopped."),
            LogEntry(11, LogKind.RECEIVED, "Left 1/3. Turret stop: 1609 ms"),
            LogEntry(12, LogKind.RECEIVED, "Left 2/3. Turret stop: 1610 ms"),
            LogEntry(13, LogKind.SENT, "p0"),
            LogEntry(14, LogKind.RECEIVED, "Ball program stopped."),
        ),
    )

    val running = ready.copy(
        robot = ready.robot.copy(
            run = RunState(
                mode = FeedingMode.PROGRAM,
                program = program,
                side = Side.CENTER,
                sideBall = 2,
                sideTotal = 5,
                balls = 5,
                stopMs = 1609,
                turningMs = 391,
                shotCount = 5,
            ),
        ),
    )

    private val shortLong = BuiltInTargets.programs.first { it.name == "Short, then long" }.program

    private val learned = Calibration(
        tests = listOf(
            TestBall(Wheels(750, 0), 10.9, 600.0, Landing.Spot(TablePoint(2.50, 0.62)), TablePoint(2.59, 0.5)),
            TestBall(Wheels(750, 0), 11.4, 612.0, Landing.Spot(TablePoint(2.66, 0.41)), TablePoint(2.59, 0.5)),
            TestBall(Wheels(500, 600), 0.0, 413.0, Landing.Net, TablePoint(1.82, 0.0)),
            TestBall(Wheels(750, 0), -10.6, 605.0, Landing.Spot(TablePoint(2.55, -0.52)), TablePoint(2.59, -0.5)),
        ),
    )

    val targets = ready.copy(
        drillMode = DrillMode.TARGETS,
        targets = shortLong.restyled(AimModel(learned)),
        selectedTarget = shortLong.targets[1].id,
        calibration = learned,
    )

    /** Just connected after power-on: motors off, not calibrated, so nothing may move yet. */
    val notCalibrated = targets.copy(
        robot = targets.robot.copy(
            status = targets.robot.status.copy(driversEnabled = false, calibrated = false),
            homeSet = false,
            topWheel = 0,
            tiltSteps = 0,
        ),
    )

    val targetsRunning = targets.copy(
        selectedTarget = null,
        robot = targets.robot.copy(
            shots = targets.shotCommands(),
            run = RunState(
                mode = FeedingMode.PROGRAM,
                shotProgram = ShotProgramInfo(3, 3, 2.5),
                shot = 2,
                sideBall = 1,
                sideTotal = 1,
                balls = 5,
                stopMs = 2109,
                turningMs = 391,
                shotCount = 5,
            ),
        ),
    )

    val marking = targets.copy(
        test = TestState(
            targetId = shortLong.targets[1].id,
            point = shortLong.targets[1].point,
            spin = shortLong.targets[1].spin,
            panDeg = 10.5,
            tilt8 = 500.0,
            phase = TestPhase.MARKING,
        ),
    )

    val choosing = UiState(
        bluetooth = BluetoothInfo(
            paired = listOf(
                PairedDevice("JDY-31", "98:DA:60:01:2C:4E"),
                PairedDevice("Galaxy Buds", "A8:79:8D:11:52:90"),
            ),
        ),
    )
}
