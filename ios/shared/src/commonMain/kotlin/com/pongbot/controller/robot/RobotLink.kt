package com.pongbot.controller.robot

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** A connection to the robot: lines in, commands out. */
interface RobotLink {
    val name: String
    val isDemo: Boolean

    /** Every line the robot sends, without its line ending. Ends, or fails, when the connection drops. */
    val lines: Flow<String>

    /** Sends one command followed by a newline. */
    suspend fun send(command: String)

    fun close()
}

/** Why a connection couldn't be made or was lost, in words for the user. */
class RobotLinkException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * A Bluetooth Low Energy device the phone can see. An iPhone can't use the JDY-31 (Bluetooth Classic only): the
 * robot needs a dual-mode JDY-33, whose BLE side shows up here, usually as "JDY-33-BLE".
 */
data class RobotDevice(
    /** The phone's own id for the device (CoreBluetooth's identifier), the same every time on this phone. */
    val id: String,
    val name: String,
    /** Signal strength in dBm, when it was last seen advertising. */
    val rssi: Int? = null,
    /** It advertises the serial service (FFE0) that the JDY-33 uses. */
    val hasSerialService: Boolean = false,
) {
    /** Names Bluetooth serial modules usually have, such as the robot's JDY-33. */
    val looksLikeRobot: Boolean
        get() = hasSerialService || ROBOT_NAME_HINTS.any { name.contains(it, ignoreCase = true) }

    private companion object {
        val ROBOT_NAME_HINTS = listOf("JDY", "HC-0", "HC0", "HM-1", "HM1", "BT04", "BT05", "PONG", "ROBOT", "SPP", "BLE")
    }
}

enum class BluetoothPermission {
    /** Not asked yet: iOS asks the first time the app uses Bluetooth. */
    NOT_ASKED,
    ALLOWED,
    /** Turned off for this app in Settings. */
    DENIED,
    /** Not allowed on this phone, for example by Screen Time or a profile. */
    RESTRICTED,
}

data class BluetoothInfo(
    val supported: Boolean = true,
    val enabled: Boolean = true,
    val permission: BluetoothPermission = BluetoothPermission.NOT_ASKED,
    /** Bluetooth is still starting up, so it's not known yet whether it's on. */
    val starting: Boolean = false,
    val scanning: Boolean = false,
    /** Devices seen while looking, the robot-like ones first. */
    val devices: List<RobotDevice> = emptyList(),
)

/** The phone's Bluetooth: permission, on/off, finding the robot and connecting. */
interface BluetoothAccess {
    val info: StateFlow<BluetoothInfo>

    /** Starts Bluetooth if needed (the first time, iOS asks the user to allow it) and looks for devices. */
    fun startScan()

    fun stopScan()

    /** Connects to [device], ready to send and receive lines, or throws a [RobotLinkException] that says why not. */
    suspend fun connect(device: RobotDevice): RobotLink
}

/** For tests and screenshots, and phones without Bluetooth: only the demo robot. */
class NoBluetooth(info: BluetoothInfo = BluetoothInfo(supported = false)) : BluetoothAccess {
    override val info: StateFlow<BluetoothInfo> = kotlinx.coroutines.flow.MutableStateFlow(info)

    override fun startScan() = Unit

    override fun stopScan() = Unit

    override suspend fun connect(device: RobotDevice): RobotLink =
        throw RobotLinkException("This phone has no Bluetooth")
}
