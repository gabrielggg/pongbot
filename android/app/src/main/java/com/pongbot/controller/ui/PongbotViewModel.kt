package com.pongbot.controller.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pongbot.controller.model.BuiltInPresets
import com.pongbot.controller.model.DrillPreset
import com.pongbot.controller.model.PresetStore
import com.pongbot.controller.model.ShotPreset
import com.pongbot.controller.robot.Axis
import com.pongbot.controller.robot.BluetoothAccess
import com.pongbot.controller.robot.Commands
import com.pongbot.controller.robot.DemoRobotLink
import com.pongbot.controller.robot.FeedingMode
import com.pongbot.controller.robot.PairedDevice
import com.pongbot.controller.robot.ProgramSpec
import com.pongbot.controller.robot.ReplyParser
import com.pongbot.controller.robot.RobotEvent
import com.pongbot.controller.robot.RobotLink
import com.pongbot.controller.robot.Side
import com.pongbot.controller.robot.Wheel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class PongbotViewModel(application: Application) : AndroidViewModel(application), PongbotActions {
    private val bluetooth = BluetoothAccess(application)
    private val store = PresetStore(application)
    private val parser = ReplyParser()

    /** Commands go out one at a time, in order. */
    private val outbox = Channel<String>(Channel.UNLIMITED)

    private val _state = MutableStateFlow(
        UiState(
            link = LinkState(lastDevice = store.lastDevice()),
            drillPresets = BuiltInPresets.drills + store.loadDrills(),
            shotPresets = BuiltInPresets.shots + store.loadShots(),
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** Short messages for a snackbar. */
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var link: RobotLink? = null
    private var linkJob: Job? = null
    private var spinUpJob: Job? = null
    private var nextLogId = 0L
    private val throttledJobs = mutableMapOf<String, Job>()
    private val lastThrottledSend = mutableMapOf<String, Long>()

    init {
        viewModelScope.launch {
            for (command in outbox) {
                val current = link ?: continue
                try {
                    current.send(command)
                    log(LogKind.SENT, command)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lost(current, "Couldn't send \"$command\": the connection was lost")
                }
            }
        }
        refreshBluetooth()
    }

    override fun onCleared() {
        closeLink()
    }

    // region Connection

    override fun refreshBluetooth() {
        _state.update {
            it.copy(
                bluetooth = BluetoothInfo(
                    supported = bluetooth.isSupported,
                    enabled = bluetooth.isEnabled,
                    permission = bluetooth.hasPermission(),
                    paired = bluetooth.pairedDevices(),
                ),
            )
        }
    }

    override fun connect(device: PairedDevice) {
        closeLink()
        _state.update { it.copy(link = LinkState(LinkStatus.CONNECTING, device.name, lastDevice = device)) }
        linkJob = viewModelScope.launch {
            val opened = try {
                bluetooth.connect(device)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = e.message ?: "Couldn't connect to ${device.name}"
                _state.update { it.copy(link = LinkState(error = reason, lastDevice = device)) }
                log(LogKind.ERROR, reason)
                message(reason)
                return@launch
            }
            store.saveLastDevice(device)
            runLink(opened)
        }
    }

    override fun connectDemo() {
        closeLink()
        linkJob = viewModelScope.launch { runLink(DemoRobotLink(viewModelScope)) }
    }

    override fun disconnect() {
        closeLink()
        _state.update { it.copy(link = LinkState(lastDevice = it.link.lastDevice), spinningUp = false) }
    }

    private suspend fun runLink(opened: RobotLink) {
        link = opened
        parser.reset()
        _state.update {
            it.copy(
                link = LinkState(LinkStatus.CONNECTED, opened.name, opened.isDemo, lastDevice = it.link.lastDevice),
                robot = RobotState(),
                spinningUp = false,
            )
        }
        log(LogKind.INFO, "Connected to ${opened.name}")
        send(Commands.STATUS)
        try {
            opened.lines.collect(::onLine)
            lost(opened, "${opened.name} disconnected")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lost(opened, "The connection to ${opened.name} was lost")
        }
    }

    private fun lost(which: RobotLink, reason: String) {
        if (link !== which) return
        link = null
        which.close()
        spinUpJob?.cancel()
        _state.update { it.copy(link = it.link.copy(status = LinkStatus.DISCONNECTED, error = reason), spinningUp = false) }
        log(LogKind.ERROR, reason)
        message(reason)
    }

    private fun closeLink() {
        val current = link
        link = null
        linkJob?.cancel()
        linkJob = null
        spinUpJob?.cancel()
        throttledJobs.values.forEach { it.cancel() }
        throttledJobs.clear()
        if (current != null) {
            current.close()
            log(LogKind.INFO, "Disconnected from ${current.name}")
        }
    }

    private fun onLine(line: String) {
        log(LogKind.RECEIVED, line)
        val event = parser.parse(line) ?: return
        _state.update { it.copy(robot = RobotReducer.reduce(it.robot, event)) }
        when (event) {
            is RobotEvent.Rejected -> message(event.message)
            is RobotEvent.Saved -> message("Settings saved on the robot")
            is RobotEvent.Restarted -> {
                message("The robot restarted")
                send(Commands.STATUS)
            }
            else -> Unit
        }
    }

    // endregion

    // region Drill

    override fun setCount(side: Side, count: Int) = updateDrill { it.withCount(side, count.coerceIn(0, 9)) }

    override fun cycleCount(side: Side) = updateDrill { it.withCount(side, (it.count(side) + 1) % 10) }

    override fun setSecondsPerBall(seconds: Double) {
        val rounded = ((seconds * 10).roundToInt() / 10.0).coerceIn(MIN_SECONDS_PER_BALL, Commands.MAX_SECONDS_PER_BALL)
        updateDrill { it.copy(secondsPerBall = rounded) }
        val current = _state.value
        // Same balls with a new rate: the robot changes the rate without starting over
        if (current.robot.run.mode == FeedingMode.PROGRAM && current.drill.sameBalls(current.robot.run.program)) {
            sendThrottled("rate", Commands.ballProgram(current.drill), 400)
        }
    }

    override fun setDrillShot(name: String?) = _state.update { it.copy(drillShot = name) }

    override fun startDrill() {
        val current = _state.value
        if (current.drill.total == 0) {
            message("Put at least one ball on the table first")
            return
        }
        if (link == null) {
            message("Connect to the robot first")
            return
        }
        spinUpJob?.cancel()
        val shot = current.shotPresets.firstOrNull { it.name == current.drillShot }
        if (shot == null) {
            send(Commands.ballProgram(current.drill))
            return
        }
        val wheelsChange = shot.top != current.robot.topWheel || shot.bottom != current.robot.bottomWheel
        applyShot(shot)
        if (!wheelsChange) {
            send(Commands.ballProgram(current.drill))
            return
        }
        _state.update { it.copy(spinningUp = true) }
        spinUpJob = viewModelScope.launch {
            delay(SPIN_UP_MS)
            _state.update { it.copy(spinningUp = false) }
            val drill = _state.value.drill
            if (drill.total > 0) send(Commands.ballProgram(drill))
        }
    }

    override fun stopDrill() {
        spinUpJob?.cancel()
        _state.update { it.copy(spinningUp = false) }
        send(Commands.STOP_PROGRAM)
    }

    override fun applyDrillChanges() {
        val drill = _state.value.drill
        if (drill.total > 0) send(Commands.ballProgram(drill))
    }

    override fun loadDrillPreset(preset: DrillPreset) = _state.update { it.copy(drill = preset.program) }

    override fun saveDrillPreset(name: String) {
        val clean = name.trim().ifEmpty { return }
        val preset = DrillPreset(clean, _state.value.drill)
        _state.update { st -> st.copy(drillPresets = st.drillPresets.filterNot { !it.builtIn && it.name == clean } + preset) }
        store.saveDrills(_state.value.drillPresets)
        message("Saved drill \"$clean\"")
    }

    override fun deleteDrillPreset(preset: DrillPreset) {
        if (preset.builtIn) return
        _state.update { st -> st.copy(drillPresets = st.drillPresets - preset) }
        store.saveDrills(_state.value.drillPresets)
    }

    override fun dismissOutOfBalls() = _state.update { it.copy(robot = it.robot.copy(outOfBalls = false)) }

    private fun updateDrill(change: (ProgramSpec) -> ProgramSpec) = _state.update { it.copy(drill = change(it.drill)) }

    // endregion

    // region Shots

    override fun setWheel(wheel: Wheel, pwm: Int, finished: Boolean) {
        val speed = if (_state.value.robot.status.supportsReverseWheels) {
            pwm.coerceIn(-Commands.PWM_MAX, Commands.PWM_MAX)
        } else {
            pwm.coerceIn(0, Commands.PWM_MAX)
        }
        _state.update { it.copy(robot = it.robot.withWheel(wheel, speed)) }
        val key = "wheel-$wheel"
        val command = Commands.wheel(wheel, speed)
        if (finished) {
            throttledJobs.remove(key)?.cancel()
            lastThrottledSend[key] = SystemClock.uptimeMillis()
            send(command)
        } else {
            sendThrottled(key, command, 150)
        }
    }

    override fun stopWheels() {
        setWheel(Wheel.TOP, 0, finished = true)
        setWheel(Wheel.BOTTOM, 0, finished = true)
    }

    override fun swapWheels() {
        val robot = _state.value.robot
        setWheel(Wheel.TOP, robot.bottomWheel, finished = true)
        setWheel(Wheel.BOTTOM, robot.topWheel, finished = true)
    }

    override fun applyShot(shot: ShotPreset) {
        if (link == null) {
            message("Connect to the robot first")
            return
        }
        setWheel(Wheel.TOP, shot.top, finished = true)
        setWheel(Wheel.BOTTOM, shot.bottom, finished = true)
        shot.tilt?.let { target -> moveTiltBy(target - _state.value.robot.tiltSteps) }
    }

    override fun saveShotPreset(name: String) {
        val clean = name.trim().ifEmpty { return }
        val robot = _state.value.robot
        val shot = ShotPreset(clean, robot.topWheel, robot.bottomWheel, robot.tiltSteps.toInt())
        _state.update { st -> st.copy(shotPresets = st.shotPresets.filterNot { !it.builtIn && it.name == clean } + shot) }
        store.saveShots(_state.value.shotPresets)
        message("Saved shot \"$clean\"")
    }

    override fun deleteShotPreset(shot: ShotPreset) {
        if (shot.builtIn) return
        _state.update { st ->
            st.copy(
                shotPresets = st.shotPresets - shot,
                drillShot = if (st.drillShot == shot.name) null else st.drillShot,
            )
        }
        store.saveShots(_state.value.shotPresets)
    }

    // endregion

    // region Aim

    override fun jogPan(direction: Int) {
        val steps = direction * _state.value.panJog
        if (steps != 0) send(Commands.pan(steps))
    }

    override fun jogTilt(direction: Int) = moveTiltBy((direction * _state.value.tiltJog).toLong())

    override fun setPanJog(steps: Int) = _state.update { it.copy(panJog = steps) }

    override fun setTiltJog(steps: Int) = _state.update { it.copy(tiltJog = steps) }

    override fun panToHome() {
        val steps = _state.value.robot.panSteps
        if (steps != 0L) send(Commands.pan((-steps).toInt()))
    }

    override fun tiltToHome() = moveTiltBy(-_state.value.robot.tiltSteps)

    override fun setHome() {
        if (send(Commands.SET_HOME)) _state.update { it.copy(robot = it.robot.copy(panSteps = 0, tiltSteps = 0)) }
    }

    override fun setFeedPause(ms: Int) {
        val pause = ms.coerceIn(100, Commands.MAX_FEED_PAUSE_MS)
        _state.update { it.copy(feedPauseMs = pause) }
        if (_state.value.robot.run.mode == FeedingMode.AT_POSITION) sendThrottled("feed", Commands.feedHere(pause), 300)
    }

    override fun startFeeding() {
        send(Commands.feedHere(_state.value.feedPauseMs))
    }

    override fun stopFeeding() {
        send(Commands.STOP_FEEDING)
    }

    /** The firmware doesn't answer 't', so the app keeps count of the tilt itself. */
    private fun moveTiltBy(steps: Long) {
        if (steps == 0L) return
        if (send(Commands.tilt(steps.toInt()))) {
            _state.update { it.copy(robot = it.robot.copy(tiltSteps = it.robot.tiltSteps + steps)) }
        }
    }

    // endregion

    // region Robot settings

    override fun refreshStatus() {
        send(Commands.STATUS)
    }

    override fun setMaxSpeed(axis: Axis, value: Double) {
        send(Commands.maxSpeed(axis, value))
    }

    override fun setStepMode(mode: Int) {
        send(Commands.stepMode(mode))
    }

    override fun setInverted(axis: Axis, inverted: Boolean) {
        send(Commands.invert(axis, inverted))
    }

    override fun setDriversEnabled(enabled: Boolean) {
        val current = _state.value.robot.status.driversEnabled ?: true
        if (current != enabled) send(Commands.TOGGLE_DRIVERS)
    }

    override fun saveSettings() {
        send(Commands.SAVE)
    }

    // endregion

    // region Console

    override fun sendRaw(command: String) {
        val text = command.trim()
        if (text.isEmpty() || !send(text)) return
        // Keep the app's tilt position right for typed commands too
        when (text[0]) {
            't' -> text.substring(1).trim().toLongOrNull()?.let { steps ->
                _state.update { it.copy(robot = it.robot.copy(tiltSteps = it.robot.tiltSteps + steps)) }
            }
            'h' -> _state.update { it.copy(robot = it.robot.copy(panSteps = 0, tiltSteps = 0)) }
        }
    }

    override fun clearLog() = _state.update { it.copy(log = emptyList()) }

    // endregion

    private fun send(command: String): Boolean {
        if (link == null) {
            message("Connect to the robot first")
            return false
        }
        outbox.trySend(command)
        return true
    }

    /** Sends at most one [command] per [key] every [intervalMs]. The last one always goes out. */
    private fun sendThrottled(key: String, command: String, intervalMs: Long) {
        throttledJobs.remove(key)?.cancel()
        val now = SystemClock.uptimeMillis()
        val wait = (lastThrottledSend[key] ?: 0L) + intervalMs - now
        if (wait <= 0) {
            lastThrottledSend[key] = now
            send(command)
        } else {
            throttledJobs[key] = viewModelScope.launch {
                delay(wait)
                throttledJobs.remove(key)
                lastThrottledSend[key] = SystemClock.uptimeMillis()
                send(command)
            }
        }
    }

    private fun log(kind: LogKind, text: String) {
        val entry = LogEntry(nextLogId++, kind, text)
        _state.update { it.copy(log = (it.log + entry).takeLast(MAX_LOG_LINES)) }
    }

    private fun message(text: String) {
        _messages.tryEmit(text)
    }

    private companion object {
        const val SPIN_UP_MS = 1500L
        const val MIN_SECONDS_PER_BALL = 0.3
        const val MAX_LOG_LINES = 400
    }
}
