package com.pongbot.controller.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pongbot.controller.model.AimModel
import com.pongbot.controller.model.BuiltInPresets
import com.pongbot.controller.model.BuiltInTargets
import com.pongbot.controller.model.DrillPreset
import com.pongbot.controller.model.Landing
import com.pongbot.controller.model.PresetStore
import com.pongbot.controller.model.ShotPreset
import com.pongbot.controller.model.ShotStyle
import com.pongbot.controller.model.SpinChoice
import com.pongbot.controller.model.Table
import com.pongbot.controller.model.TablePoint
import com.pongbot.controller.model.Target
import com.pongbot.controller.model.TargetPreset
import com.pongbot.controller.model.TargetProgram
import com.pongbot.controller.model.TestBall
import com.pongbot.controller.model.TiltGeometry
import com.pongbot.controller.model.restyled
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
import com.pongbot.controller.robot.ShotCommand
import com.pongbot.controller.robot.Side
import com.pongbot.controller.robot.Wheel
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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
            targets = store.loadTargets() ?: BuiltInTargets.programs.first().program,
            targetPresets = BuiltInTargets.programs + store.loadTargetPresets(),
            calibration = store.loadCalibration(),
        ).let { it.copy(targets = it.targets.restyled(it.aimModel)) },
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** Short messages for a snackbar. */
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /** Every reply the robot sends, for commands that wait for theirs. */
    private val events = MutableSharedFlow<RobotEvent>(extraBufferCapacity = 64)

    private var link: RobotLink? = null
    private var linkJob: Job? = null
    private var spinUpJob: Job? = null
    private var uploadJob: Job? = null
    private var refreshJob: Job? = null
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
        _state.update { it.copy(link = LinkState(lastDevice = it.link.lastDevice), spinningUp = false, upload = null, test = null) }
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
        uploadJob?.cancel()
        refreshJob?.cancel()
        _state.update {
            it.copy(link = it.link.copy(status = LinkStatus.DISCONNECTED, error = reason), spinningUp = false, upload = null, test = null)
        }
        log(LogKind.ERROR, reason)
        message(reason)
    }

    private fun closeLink() {
        val current = link
        link = null
        linkJob?.cancel()
        linkJob = null
        spinUpJob?.cancel()
        uploadJob?.cancel()
        refreshJob?.cancel()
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
        val wasShotProgram = _state.value.robot.run.isShotProgram
        _state.update { it.copy(robot = RobotReducer.reduce(it.robot, event)) }
        events.tryEmit(event)
        when (event) {
            // While a program is being sent, the sending reports what went wrong
            is RobotEvent.Rejected -> if (uploadJob?.isActive != true) message(event.message)
            is RobotEvent.NotCalibrated -> if (uploadJob?.isActive != true) message(CALIBRATE_FIRST)
            is RobotEvent.ShotBall -> onTestBallFired()
            RobotEvent.ProgramStopped, RobotEvent.OutOfBalls -> {
                val test = _state.value.test
                if (test != null && test.phase != TestPhase.MARKING) _state.update { it.copy(test = null) }
                if (wasShotProgram) refreshAfterProgram()
            }
            is RobotEvent.Saved -> message("Settings saved on the robot")
            is RobotEvent.Restarted -> {
                message("The robot restarted")
                send(Commands.STATUS)
            }
            else -> Unit
        }
    }

    // endregion

    // region Targets

    override fun setDrillMode(mode: DrillMode) = _state.update { it.copy(drillMode = mode) }

    override fun addTarget(point: TablePoint) {
        val current = _state.value
        if (point.depth < Table.MIN_TARGET_DEPTH) {
            message("Too close to the net: targets start ${(Table.NO_TARGET_ZONE * 100).roundToInt()} cm past it")
            return
        }
        if (current.targets.targets.size >= TargetProgram.MAX_TARGETS) {
            message("A program can have up to ${TargetProgram.MAX_TARGETS} targets")
            return
        }
        // New targets take the picked target's ball, or else the last one chosen
        val picked = current.selected
        val style = if (picked != null) picked.style else current.newTargetStyle
        val target = Target(current.targets.nextId(), place(point, current.snapToGrid), picked?.spin ?: current.newTargetSpin, style = style)
        updateTargets { it.copy(targets = it.targets + target) }
        _state.update { it.copy(selectedTarget = target.id) }
    }

    override fun selectTarget(id: Long?) = _state.update { it.copy(selectedTarget = id) }

    override fun moveTarget(id: Long, point: TablePoint, finished: Boolean) {
        val placed = if (finished) place(point, _state.value.snapToGrid) else Table.clampTarget(point)
        updateTargets(save = finished) { program -> program.update(id) { it.copy(point = placed) } }
    }

    /** A shot picked by hand: the target leaves its training style, and new targets follow. */
    override fun setTargetSpin(id: Long, spin: ShotPreset) {
        val choice = SpinChoice.of(spin)
        updateTargets { program -> program.update(id) { it.copy(spin = choice, style = null) } }
        _state.update { it.copy(newTargetSpin = choice, newTargetStyle = null) }
    }

    /** A training style: the wheels and height come from the target's spot. New targets follow. */
    override fun setTargetStyle(id: Long, style: ShotStyle) {
        updateTargets { program -> program.update(id) { it.copy(style = style) } }
        _state.update { it.copy(newTargetStyle = style) }
    }

    /** Manual: the target keeps the wheels its style gave it and stops following its spot. */
    override fun setTargetManual(id: Long) {
        val target = _state.value.targets.target(id) ?: return
        updateTargets { program -> program.update(id) { it.copy(style = null) } }
        _state.update { it.copy(newTargetSpin = target.spin, newTargetStyle = null) }
    }

    override fun setTargetBalls(id: Long, balls: Int) =
        updateTargets { program -> program.update(id) { it.copy(balls = balls.coerceIn(1, Target.MAX_BALLS)) } }

    override fun reorderTarget(id: Long, delta: Int) = updateTargets { program ->
        val from = program.targets.indexOfFirst { it.id == id }
        val to = from + delta
        if (from < 0 || to !in program.targets.indices) {
            program
        } else {
            program.copy(targets = program.targets.toMutableList().apply { add(to, removeAt(from)) })
        }
    }

    override fun deleteTarget(id: Long) {
        updateTargets { program -> program.copy(targets = program.targets.filterNot { it.id == id }) }
        _state.update { if (it.selectedTarget == id) it.copy(selectedTarget = null) else it }
    }

    override fun clearTargets() {
        updateTargets { it.copy(targets = emptyList()) }
        _state.update { it.copy(selectedTarget = null) }
    }

    override fun setSnapToGrid(enabled: Boolean) = _state.update { it.copy(snapToGrid = enabled) }

    override fun setTargetSecondsPerBall(seconds: Double) {
        val rounded = ((seconds * 10).roundToInt() / 10.0).coerceIn(MIN_SECONDS_PER_BALL, Commands.MAX_SECONDS_PER_BALL)
        updateTargets { it.copy(secondsPerBall = rounded) }
        val current = _state.value
        // Same targets with a new rate: the robot changes the rate without starting over
        if (current.robot.run.isShotProgram && current.test == null && current.upload == null && !current.targetsChangedWhileRunning) {
            sendThrottled("shotRate", Commands.runShotProgram(rounded), 400)
        }
    }

    override fun startTargets() {
        val current = _state.value
        if (!readyForShots(current)) return
        if (current.targets.targets.isEmpty()) {
            message("Tap the table to add a target first")
            return
        }
        launchUpload(current.shotCommands(), current.targets.secondsPerBall)
    }

    override fun applyTargetChanges() = startTargets()

    override fun stopProgram() {
        val sending = uploadJob?.isActive == true
        uploadJob?.cancel()
        spinUpJob?.cancel()
        _state.update { it.copy(spinningUp = false, upload = null, test = it.test?.takeIf { t -> t.phase == TestPhase.MARKING }) }
        // Both stop any program on firmware 3.6.0; p0 also works on older firmware
        send(if (sending || _state.value.robot.run.isShotProgram) Commands.STOP_SHOT_PROGRAM else Commands.STOP_PROGRAM)
    }

    override fun loadTargetPreset(preset: TargetPreset) {
        updateTargets { preset.program }
        _state.update { it.copy(selectedTarget = null) }
    }

    override fun saveTargetPreset(name: String) {
        val clean = name.trim().ifEmpty { return }
        val preset = TargetPreset(clean, _state.value.targets)
        _state.update { st -> st.copy(targetPresets = st.targetPresets.filterNot { !it.builtIn && it.name == clean } + preset) }
        store.saveTargetPresets(_state.value.targetPresets)
        message("Saved \"$clean\"")
    }

    override fun deleteTargetPreset(preset: TargetPreset) {
        if (preset.builtIn) return
        _state.update { st -> st.copy(targetPresets = st.targetPresets - preset) }
        store.saveTargetPresets(_state.value.targetPresets)
    }

    private fun place(point: TablePoint, snap: Boolean): TablePoint = Table.clampTarget(if (snap) Table.snap(point) else point)

    /** Changes the targets; those with a training style take the wheels their spots need. */
    private fun updateTargets(save: Boolean = true, change: (TargetProgram) -> TargetProgram) {
        _state.update { it.copy(targets = change(it.targets).restyled(it.aimModel)) }
        if (save) store.saveTargets(_state.value.targets)
    }

    private fun readyForShots(current: UiState): Boolean {
        when {
            link == null -> message("Connect to the robot first")
            !current.robot.homeSet -> message(CALIBRATE_FIRST)
            !current.robot.status.supportsShotPrograms ->
                message("Targets need firmware 3.6.0 or newer. Upload the new firmware to the robot.")
            current.upload != null -> Unit // Already sending
            else -> return true
        }
        return false
    }

    // endregion

    // region Test balls

    override fun testTarget(id: Long) {
        val current = _state.value
        val target = current.targets.target(id) ?: return
        if (!readyForShots(current)) return
        val spin = current.spinFor(target)
        val aim = current.aimModel.aim(target.point, spin, current.robot.stepMode)
        val shot = ShotCommand(aim.panSteps, aim.tiltSteps, spin.top, spin.bottom, balls = 1)
        _state.update {
            it.copy(
                selectedTarget = id,
                test = TestState(id, target.point, spin, aim.panDeg, aim.tiltSteps * 8.0 / current.robot.stepMode, TestPhase.SENDING),
            )
        }
        launchUpload(
            listOf(shot),
            TEST_SECONDS_PER_BALL,
            onSent = { _state.update { st -> if (st.test?.phase == TestPhase.SENDING) st.copy(test = st.test.copy(phase = TestPhase.FIRING)) else st } },
            onFailed = { _state.update { it.copy(test = null) } },
        )
    }

    /** The test ball is out: stop before the next one and ask where it landed. */
    private fun onTestBallFired() {
        val test = _state.value.test ?: return
        if (test.phase == TestPhase.MARKING) return
        send(Commands.STOP_SHOT_PROGRAM)
        _state.update { it.copy(test = it.test?.copy(phase = TestPhase.MARKING)) }
    }

    override fun markLanding(point: TablePoint) = recordTest(Landing.Spot(Table.clampMark(point)))

    override fun markNet() = recordTest(Landing.Net)

    override fun markLong() = recordTest(Landing.Long)

    override fun cancelTest() {
        val test = _state.value.test ?: return
        if (test.phase != TestPhase.MARKING) {
            uploadJob?.cancel()
            send(Commands.STOP_SHOT_PROGRAM)
        }
        _state.update { it.copy(test = null, upload = null) }
    }

    override fun undoLastTest() {
        val calibration = _state.value.calibration
        if (calibration.tests.isEmpty()) return
        saveCalibration(calibration.copy(tests = calibration.tests.dropLast(1)))
        message("Removed the last test ball")
    }

    override fun resetCalibration() {
        saveCalibration(_state.value.calibration.copy(tests = emptyList()))
        message("Aim reset to the tested shots")
    }

    override fun setLevelTilt(steps: Int) {
        val calibration = _state.value.calibration
        saveCalibration(calibration.copy(tilt = calibration.tilt.copy(levelSteps = steps.coerceIn(MIN_LEVEL_TILT, Commands.MAX_TILT_EIGHTH_STEPS))))
    }

    override fun setRestAngle(degrees: Double?) {
        val calibration = _state.value.calibration
        val angle = degrees?.coerceIn(0.0, TiltGeometry.MAX_REST_ANGLE)
        saveCalibration(calibration.copy(tilt = calibration.tilt.copy(restAngle = angle)))
    }

    override fun setBehindEndLine(metres: Double) = saveCalibration(
        _state.value.calibration.copy(behindEndLine = ((metres * 100).roundToInt() / 100.0).coerceIn(MIN_BEHIND_END_LINE, MAX_BEHIND_END_LINE)),
    )

    override fun setGunLateral(metres: Double) = saveCalibration(
        _state.value.calibration.copy(gunLateral = ((metres * 100).roundToInt() / 100.0).coerceIn(-Table.HALF_WIDTH, Table.HALF_WIDTH)),
    )

    override fun setHomeAtCenter(atCenter: Boolean) = saveCalibration(_state.value.calibration.copy(homeAtCenter = atCenter))

    override fun setGunHeight(metres: Double) = saveCalibration(
        _state.value.calibration.copy(gunHeight = ((metres * 100).roundToInt() / 100.0).coerceIn(MIN_GUN_HEIGHT, MAX_GUN_HEIGHT)),
    )

    private fun recordTest(landing: Landing) {
        val current = _state.value
        val test = current.test ?: return
        if (test.phase != TestPhase.MARKING) return
        _state.update { it.copy(test = null) }
        saveCalibration(current.calibration.plus(TestBall(test.spin.wheels, test.panDeg, test.tilt8, landing, test.point)))
        message(describeLanding(test.point, landing))
    }

    /** New aim settings or test balls: styled targets may need other wheels now. */
    private fun saveCalibration(calibration: com.pongbot.controller.model.Calibration) {
        val before = _state.value.targets
        _state.update { it.copy(calibration = calibration, targets = it.targets.restyled(AimModel(calibration))) }
        store.saveCalibration(calibration)
        if (_state.value.targets != before) store.saveTargets(_state.value.targets)
    }

    private fun describeLanding(aimedAt: TablePoint, landing: Landing): String = when (landing) {
        Landing.Net -> "Into the net: balls with this spin will fly higher"
        Landing.Long -> "Too long: balls with this spin will fly lower"
        is Landing.Spot -> {
            val deep = ((landing.point.depth - aimedAt.depth) * 100).roundToInt()
            val side = ((landing.point.lateral - aimedAt.lateral) * 100).roundToInt()
            val parts = buildList {
                if (abs(deep) >= ON_TARGET_CM) add("${abs(deep)} cm ${if (deep > 0) "long" else "short"}")
                if (abs(side) >= ON_TARGET_CM) add("${abs(side)} cm ${if (side > 0) "right" else "left"}")
            }
            if (parts.isEmpty()) "On target. Aim confirmed" else "Landed ${parts.joinToString(", ")}. Aim corrected"
        }
    }

    // endregion

    // region Sending programs

    private class ProgramRefused(message: String) : Exception(message)

    /** Sends a shot program and starts it, one command at a time, each after the robot has answered the last. */
    private fun launchUpload(
        shots: List<ShotCommand>,
        secondsPerBall: Double,
        onSent: () -> Unit = {},
        onFailed: () -> Unit = {},
    ) {
        uploadJob?.cancel()
        spinUpJob?.cancel()
        refreshJob?.cancel()
        val total = shots.size + 2
        _state.update { it.copy(spinningUp = false, upload = UploadState(0, total)) }
        uploadJob = viewModelScope.launch {
            try {
                request(Commands.NEW_SHOT_PROGRAM) { it as? RobotEvent.ShotProgramCleared }
                shots.forEachIndexed { i, shot ->
                    _state.update { it.copy(upload = UploadState(i + 1, total)) }
                    val added = request(Commands.addShot(shot, _state.value.robot.stepMode)) { it as? RobotEvent.ShotAdded }
                    if (added.index != i + 1 || added.shot != shot) throw ProgramRefused("The robot got shot ${i + 1} wrong. Try again.")
                }
                _state.update { it.copy(upload = UploadState(total - 1, total)) }
                request(Commands.runShotProgram(secondsPerBall)) { it as? RobotEvent.ShotProgramStarted }
                _state.update { it.copy(upload = null) }
                onSent()
            } catch (e: ProgramRefused) {
                _state.update { it.copy(upload = null) }
                message(e.message ?: "Couldn't send the program")
                onFailed()
            }
        }
    }

    /** Sends [command] and waits for the reply [match] picks out, or a refusal. */
    private suspend fun <T : RobotEvent> request(command: String, match: (RobotEvent) -> T?): T {
        val reply = coroutineScope {
            // Listen before sending, so a quick reply isn't missed
            val waiting = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(REPLY_TIMEOUT_MS) {
                    events.mapNotNull { event -> if (event is RobotEvent.Rejected || event is RobotEvent.NotCalibrated) event else match(event) }.first()
                }
            }
            if (!send(command)) {
                waiting.cancel()
                throw ProgramRefused("Connect to the robot first")
            }
            waiting.await()
        }
        @Suppress("UNCHECKED_CAST")
        return when (reply) {
            null -> throw ProgramRefused("The robot didn't answer \"$command\". Check the connection and try again.")
            is RobotEvent.Rejected -> throw ProgramRefused("The robot refused \"$command\": ${reply.message}")
            is RobotEvent.NotCalibrated -> throw ProgramRefused(CALIBRATE_FIRST)
            else -> reply as T
        }
    }

    /**
     * After a shot program, the robot may already have turned to the next shot. Its status report says where pan, tilt
     * and the wheels really are, so the app's own moves count from the right place.
     */
    private fun refreshAfterProgram() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            delay(REFRESH_AFTER_PROGRAM_MS)
            val current = _state.value
            if (link != null && !current.robot.run.isRunning && current.upload == null) send(Commands.STATUS)
        }
    }

    // endregion

    // region Drill: zones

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
        if (!mayMove()) return
        spinUpJob?.cancel()
        uploadJob?.cancel()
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

    override fun stopDrill() = stopProgram()

    override fun applyDrillChanges() {
        val drill = _state.value.drill
        if (drill.total > 0 && mayMove()) send(Commands.ballProgram(drill))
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
        if (pwm != 0 && !mayMove()) return // Stopping a wheel always works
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
        if (!mayMove()) return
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
        if (steps != 0 && mayMove()) send(Commands.pan(steps))
    }

    override fun jogTilt(direction: Int) = moveTiltBy((direction * _state.value.tiltJog).toLong())

    override fun setPanJog(steps: Int) = _state.update { it.copy(panJog = steps) }

    override fun setTiltJog(steps: Int) = _state.update { it.copy(tiltJog = steps) }

    override fun panToHome() {
        val steps = _state.value.robot.panSteps
        if (steps != 0L && mayMove()) send(Commands.pan((-steps).toInt()))
    }

    override fun tiltToHome() = moveTiltBy(-_state.value.robot.tiltSteps)

    override fun tiltToLevel() {
        val current = _state.value
        val level = (current.calibration.tilt.levelSteps * current.robot.stepMode / 8.0).roundToLong()
        moveTiltBy(level - current.robot.tiltSteps)
    }

    override fun calibrate() {
        if (link == null) {
            message("Connect to the robot first")
            return
        }
        // The robot stops a program too: it would carry on from a home that moved
        uploadJob?.cancel()
        spinUpJob?.cancel()
        _state.update { it.copy(spinningUp = false, upload = null, test = it.test?.takeIf { t -> t.phase == TestPhase.MARKING }) }
        if (send(Commands.SET_HOME)) markHomeSet()
    }

    /** Firmware 3.7.0 confirms 'h' with "Home set"; older firmware says nothing, so the app counts it done once sent. */
    private fun markHomeSet() = _state.update { it.copy(robot = it.robot.copy(homeSet = true, panSteps = 0, tiltSteps = 0)) }

    override fun setFeedPause(ms: Int) {
        val pause = ms.coerceIn(100, Commands.MAX_FEED_PAUSE_MS)
        _state.update { it.copy(feedPauseMs = pause) }
        if (_state.value.robot.run.mode == FeedingMode.AT_POSITION) sendThrottled("feed", Commands.feedHere(pause), 300)
    }

    override fun startFeeding() {
        if (mayMove()) send(Commands.feedHere(_state.value.feedPauseMs))
    }

    override fun stopFeeding() {
        send(Commands.STOP_FEEDING)
    }

    /**
     * The firmware doesn't answer 't', so the app keeps count of the tilt itself. Never below home, where the gun rests on
     * a stop, nor above t700 (at 1/8 step): the firmware stops at both too.
     */
    private fun moveTiltBy(steps: Long) {
        val robot = _state.value.robot
        val move = steps.coerceIn(-robot.tiltSteps, Commands.maxTiltSteps(robot.stepMode) - robot.tiltSteps)
        if (move == 0L || !mayMove()) return
        if (send(Commands.tilt(move.toInt()))) {
            _state.update { it.copy(robot = it.robot.copy(tiltSteps = it.robot.tiltSteps + move)) }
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
                // Firmware 3.7.0 refuses it until calibrated; older firmware moves anyway
                _state.update {
                    if (it.robot.homeSet || it.robot.status.calibrated == null) it.copy(robot = it.robot.copy(tiltSteps = maxOf(0L, it.robot.tiltSteps + steps))) else it
                }
            }
            'h' -> markHomeSet()
        }
    }

    override fun clearLog() = _state.update { it.copy(log = emptyList()) }

    // endregion

    /** The robot may move: connected and calibrated. If not, says why. */
    private fun mayMove(): Boolean {
        when {
            link == null -> message("Connect to the robot first")
            !_state.value.robot.homeSet -> message(CALIBRATE_FIRST)
            else -> return true
        }
        return false
    }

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
        const val REPLY_TIMEOUT_MS = 3000L

        const val CALIBRATE_FIRST = "Calibrate first: put the robot at home by hand, then press Calibrate"

        const val REFRESH_AFTER_PROGRAM_MS = 1500L
        const val TEST_SECONDS_PER_BALL = 3.0
        const val ON_TARGET_CM = 4
        const val MAX_BEHIND_END_LINE = 1.5
        const val MIN_BEHIND_END_LINE = -0.5
        const val MIN_GUN_HEIGHT = 0.10
        const val MAX_GUN_HEIGHT = 0.80
        const val MIN_LEVEL_TILT = 10
    }
}
