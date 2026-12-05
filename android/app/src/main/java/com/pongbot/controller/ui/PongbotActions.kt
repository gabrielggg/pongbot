package com.pongbot.controller.ui

import com.pongbot.controller.model.DrillPreset
import com.pongbot.controller.model.ShotPreset
import com.pongbot.controller.model.ShotStyle
import com.pongbot.controller.model.TablePoint
import com.pongbot.controller.model.TargetPreset
import com.pongbot.controller.robot.Axis
import com.pongbot.controller.robot.PairedDevice
import com.pongbot.controller.robot.Side
import com.pongbot.controller.robot.Wheel

/** Everything the screens can ask for. All methods do nothing by default, for previews and screenshots. */
interface PongbotActions {
    // Connection
    fun refreshBluetooth() {}
    fun connect(device: PairedDevice) {}
    fun connectDemo() {}
    fun disconnect() {}

    // Drill: targets anywhere on the table (shot program)
    fun setDrillMode(mode: DrillMode) {}
    fun addTarget(point: TablePoint) {}
    fun selectTarget(id: Long?) {}
    fun moveTarget(id: Long, point: TablePoint, finished: Boolean) {}
    fun setTargetSpin(id: Long, spin: ShotPreset) {}
    fun setTargetStyle(id: Long, style: ShotStyle) {}
    fun setTargetManual(id: Long) {}
    fun setTargetBalls(id: Long, balls: Int) {}
    fun reorderTarget(id: Long, delta: Int) {}
    fun deleteTarget(id: Long) {}
    fun clearTargets() {}
    fun setSnapToGrid(enabled: Boolean) {}
    fun setTargetSecondsPerBall(seconds: Double) {}
    fun startTargets() {}
    fun stopProgram() {}
    fun applyTargetChanges() {}
    fun loadTargetPreset(preset: TargetPreset) {}
    fun saveTargetPreset(name: String) {}
    fun deleteTargetPreset(preset: TargetPreset) {}

    // Test balls and aim calibration
    fun testTarget(id: Long) {}
    fun markLanding(point: TablePoint) {}
    fun markNet() {}
    fun markLong() {}
    fun cancelTest() {}
    fun undoLastTest() {}
    fun resetCalibration() {}
    fun setBehindEndLine(metres: Double) {}
    fun setGunHeight(metres: Double) {}
    fun setGunLateral(metres: Double) {}

    /** Pan's home points at the middle of the far end (true) or straight down the table (false). */
    fun setHomeAtCenter(atCenter: Boolean) {}
    fun setLevelTilt(steps: Int) {}

    /** The gun's measured angle at rest (0° straight down, 90° level), or null to use the gear ratio. */
    fun setRestAngle(degrees: Double?) {}

    // Drill: three zones (ball program)
    fun setCount(side: Side, count: Int) {}
    fun cycleCount(side: Side) {}
    fun setSecondsPerBall(seconds: Double) {}
    fun setDrillShot(name: String?) {}
    fun startDrill() {}
    fun stopDrill() {}
    fun applyDrillChanges() {}
    fun loadDrillPreset(preset: DrillPreset) {}
    fun saveDrillPreset(name: String) {}
    fun deleteDrillPreset(preset: DrillPreset) {}
    fun dismissOutOfBalls() {}

    // Shots: wheels and height
    fun setWheel(wheel: Wheel, pwm: Int, finished: Boolean) {}
    fun stopWheels() {}
    fun swapWheels() {}
    fun applyShot(shot: ShotPreset) {}
    fun saveShotPreset(name: String) {}
    fun deleteShotPreset(shot: ShotPreset) {}

    // Aim
    fun jogPan(direction: Int) {}
    fun jogTilt(direction: Int) {}
    fun setPanJog(steps: Int) {}
    fun setTiltJog(steps: Int) {}
    fun panToHome() {}
    fun tiltToHome() {}

    /** Tilt to where the gun is level (t500 on pongbot). */
    fun tiltToLevel() {}
    /** The robot has been put at home by hand: pan and tilt count from here, and from now on it may move. */
    fun calibrate() {}
    fun setFeedPause(ms: Int) {}
    fun startFeeding() {}
    fun stopFeeding() {}

    // Robot settings
    fun refreshStatus() {}
    fun setMaxSpeed(axis: Axis, value: Double) {}
    fun setStepMode(mode: Int) {}
    fun setInverted(axis: Axis, inverted: Boolean) {}
    fun setDriversEnabled(enabled: Boolean) {}
    fun saveSettings() {}

    // Console
    fun sendRaw(command: String) {}
    fun clearLog() {}
}
