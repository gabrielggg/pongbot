@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.pongbot.controller.ios

import com.pongbot.controller.robot.BluetoothAccess
import com.pongbot.controller.robot.BluetoothInfo
import com.pongbot.controller.robot.BluetoothPermission
import com.pongbot.controller.robot.RobotDevice
import com.pongbot.controller.robot.RobotLink
import com.pongbot.controller.robot.RobotLinkException
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import platform.CoreBluetooth.CBAdvertisementDataLocalNameKey
import platform.CoreBluetooth.CBAdvertisementDataServiceUUIDsKey
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBCentralManagerDelegateProtocol
import platform.CoreBluetooth.CBCentralManagerOptionShowPowerAlertKey
import platform.CoreBluetooth.CBCharacteristic
import platform.CoreBluetooth.CBCharacteristicPropertyIndicate
import platform.CoreBluetooth.CBCharacteristicPropertyNotify
import platform.CoreBluetooth.CBCharacteristicPropertyWrite
import platform.CoreBluetooth.CBCharacteristicPropertyWriteWithoutResponse
import platform.CoreBluetooth.CBCharacteristicWriteWithResponse
import platform.CoreBluetooth.CBCharacteristicWriteWithoutResponse
import platform.CoreBluetooth.CBManager
import platform.CoreBluetooth.CBManagerAuthorizationAllowedAlways
import platform.CoreBluetooth.CBManagerAuthorizationDenied
import platform.CoreBluetooth.CBManagerAuthorizationRestricted
import platform.CoreBluetooth.CBManagerStatePoweredOff
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBManagerStateResetting
import platform.CoreBluetooth.CBManagerStateUnauthorized
import platform.CoreBluetooth.CBManagerStateUnknown
import platform.CoreBluetooth.CBManagerStateUnsupported
import platform.CoreBluetooth.CBPeripheral
import platform.CoreBluetooth.CBPeripheralDelegateProtocol
import platform.CoreBluetooth.CBService
import platform.CoreBluetooth.CBUUID
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSNumber
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.darwin.NSObject
import platform.posix.memcpy

/**
 * The iPhone's Bluetooth Low Energy, for the robot's dual-mode JDY-33. Its BLE side is a serial port: service FFE0,
 * characteristic FFE1, which notifies what the Arduino prints and takes what the app writes, passed on at 9600 baud.
 * Everything runs on the main thread, where CoreBluetooth calls back.
 */
class IosBluetooth : BluetoothAccess {
    private val _info = MutableStateFlow(BluetoothInfo(permission = permission()))
    override val info: StateFlow<BluetoothInfo> = _info.asStateFlow()

    private val scope = MainScope()
    private val centralDelegate = CentralDelegate(this)
    private var central: CBCentralManager? = null
    private var wantScan = false
    private var scanTimeout: Job? = null

    /** Devices seen while looking, by identifier, with the peripheral to connect to. */
    private val seen = LinkedHashMap<String, Pair<CBPeripheral, RobotDevice>>()

    /** Connections being made or open, by peripheral identifier. */
    private val links = mutableMapOf<String, BleLink>()

    override fun startScan() {
        wantScan = true
        val manager = central ?: createCentral()
        if (manager.state == CBManagerStatePoweredOn) beginScan(manager)
    }

    override fun stopScan() {
        wantScan = false
        scanTimeout?.cancel()
        central?.let { if (it.isScanning()) it.stopScan() }
        _info.update { it.copy(scanning = false) }
    }

    override suspend fun connect(device: RobotDevice): RobotLink {
        val manager = central ?: createCentral()
        // Right after start, CoreBluetooth takes a moment to say whether Bluetooth is on
        withTimeoutOrNull(STARTUP_WAIT_MS) { info.first { !it.starting } }
        when {
            manager.state == CBManagerStateUnauthorized -> throw RobotLinkException("Bluetooth isn't allowed for Pongbot. Allow it in Settings.")
            manager.state == CBManagerStateUnsupported -> throw RobotLinkException("This device has no Bluetooth Low Energy")
            manager.state != CBManagerStatePoweredOn -> throw RobotLinkException("Bluetooth is off. Turn it on in Control Center.")
        }
        val peripheral = seen[device.id]?.first
            ?: manager.retrievePeripheralsWithIdentifiers(listOf(NSUUID(uUIDString = device.id))).firstOrNull() as? CBPeripheral
            ?: throw RobotLinkException("Couldn't find ${device.name}. Is the robot on and nearby?")
        stopScan()
        links.remove(device.id)?.close()
        val link = BleLink(manager, peripheral, device.name, onGone = { links.remove(device.id) })
        links[device.id] = link
        try {
            link.open()
        } catch (e: Throwable) {
            link.close()
            throw e
        }
        return link
    }

    private fun createCentral(): CBCentralManager {
        _info.update { it.copy(starting = true) }
        // The first time, creating the manager makes iOS ask the user to allow Bluetooth
        val manager = CBCentralManager(centralDelegate, null, mapOf<Any?, Any?>(CBCentralManagerOptionShowPowerAlertKey to true))
        central = manager
        return manager
    }

    private fun beginScan(manager: CBCentralManager) {
        // A robot connected to this phone by another app doesn't advertise: list it too
        manager.retrieveConnectedPeripheralsWithServices(listOf(SERIAL_SERVICE)).forEach { item ->
            (item as? CBPeripheral)?.let { remember(it, it.name, rssi = null, serial = true) }
        }
        if (!manager.isScanning()) manager.scanForPeripheralsWithServices(null, null)
        _info.update { it.copy(scanning = true) }
        scanTimeout?.cancel()
        scanTimeout = scope.launch {
            delay(SCAN_MS)
            stopScan()
        }
    }

    internal fun stateChanged(manager: CBCentralManager) {
        val state = manager.state
        _info.update {
            it.copy(
                supported = state != CBManagerStateUnsupported,
                enabled = state == CBManagerStatePoweredOn,
                permission = permission(),
                starting = state == CBManagerStateUnknown || state == CBManagerStateResetting,
                scanning = it.scanning && state == CBManagerStatePoweredOn,
            )
        }
        if (state == CBManagerStatePoweredOn) {
            if (wantScan) beginScan(manager)
        } else {
            scanTimeout?.cancel()
            // Bluetooth went off (or away): CoreBluetooth drops connections without saying so one by one
            if (state == CBManagerStatePoweredOff || state == CBManagerStateUnauthorized || state == CBManagerStateResetting) {
                links.values.toList().forEach { it.lost(RobotLinkException("Bluetooth was turned off")) }
            }
        }
    }

    internal fun discovered(peripheral: CBPeripheral, advertisement: Map<Any?, *>, rssi: NSNumber) {
        val services = advertisement[CBAdvertisementDataServiceUUIDsKey] as? List<*>
        val serial = services?.any { it == SERIAL_SERVICE } == true
        val name = advertisement[CBAdvertisementDataLocalNameKey] as? String ?: peripheral.name
        remember(peripheral, name, rssi.intValue.takeIf { it != RSSI_UNAVAILABLE && it < 0 }, serial)
    }

    private fun remember(peripheral: CBPeripheral, name: String?, rssi: Int?, serial: Boolean) {
        // Devices without a name are phones, watches and trackers, never the robot's module
        val shown = name?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val id = peripheral.identifier.UUIDString
        val before = seen[id]?.second
        val device = RobotDevice(id, shown, rssi ?: before?.rssi, serial || before?.hasSerialService == true)
        seen[id] = peripheral to device
        if (device != before) {
            val devices = seen.values.map { it.second }
                .sortedWith(compareByDescending<RobotDevice> { it.looksLikeRobot }.thenByDescending { it.rssi ?: -200 }.thenBy { it.name.lowercase() })
                .take(MAX_DEVICES)
            _info.update { it.copy(devices = devices) }
        }
    }

    internal fun linkFor(peripheral: CBPeripheral): BleLink? = links[peripheral.identifier.UUIDString]

    private companion object {
        val SERIAL_SERVICE: CBUUID = CBUUID.UUIDWithString("FFE0")
        const val STARTUP_WAIT_MS = 3000L
        const val SCAN_MS = 30_000L
        const val RSSI_UNAVAILABLE = 127
        const val MAX_DEVICES = 30

        fun permission(): BluetoothPermission = when (CBManager.authorization) {
            CBManagerAuthorizationAllowedAlways -> BluetoothPermission.ALLOWED
            CBManagerAuthorizationDenied -> BluetoothPermission.DENIED
            CBManagerAuthorizationRestricted -> BluetoothPermission.RESTRICTED
            else -> BluetoothPermission.NOT_ASKED
        }
    }
}

private class CentralDelegate(private val owner: IosBluetooth) : NSObject(), CBCentralManagerDelegateProtocol {
    override fun centralManagerDidUpdateState(central: CBCentralManager) = owner.stateChanged(central)

    override fun centralManager(
        central: CBCentralManager,
        didDiscoverPeripheral: CBPeripheral,
        advertisementData: Map<Any?, *>,
        RSSI: NSNumber,
    ) = owner.discovered(didDiscoverPeripheral, advertisementData, RSSI)

    override fun centralManager(central: CBCentralManager, didConnectPeripheral: CBPeripheral) {
        owner.linkFor(didConnectPeripheral)?.connected()
    }

    @ObjCSignatureOverride
    override fun centralManager(central: CBCentralManager, didFailToConnectPeripheral: CBPeripheral, error: NSError?) {
        owner.linkFor(didFailToConnectPeripheral)?.failedToConnect(error)
    }

    @ObjCSignatureOverride
    override fun centralManager(central: CBCentralManager, didDisconnectPeripheral: CBPeripheral, error: NSError?) {
        owner.linkFor(didDisconnectPeripheral)?.disconnected(error)
    }
}

/** One connection to the robot's module: lines in from its notifications, commands out by writes. */
internal class BleLink(
    private val central: CBCentralManager,
    private val peripheral: CBPeripheral,
    override val name: String,
    private val onGone: () -> Unit,
) : RobotLink {
    override val isDemo = false

    private val incoming = Channel<String>(Channel.UNLIMITED)
    override val lines: Flow<String> = incoming.receiveAsFlow()

    private val delegate = PeripheralDelegate(this)
    private val sending = Mutex()
    private val pending = mutableListOf<Byte>()
    private var step: CompletableDeferred<Unit>? = null
    private var servicesLeft = 0
    private var notifyCharacteristic: CBCharacteristic? = null
    private var writeCharacteristic: CBCharacteristic? = null
    private var withoutResponse = true
    private var writeReady: CompletableDeferred<Unit>? = null
    private var writeDone: CompletableDeferred<Unit>? = null
    private var open = false
    private var gone = false

    /** Connects, finds the serial characteristics and turns notifications on, or throws saying why not. */
    suspend fun open() {
        peripheral.delegate = delegate
        withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
            await { central.connectPeripheral(peripheral, null) }
            // Every service and characteristic: some modules put the serial port elsewhere than FFE0/FFE1
            await { peripheral.discoverServices(null) }
            val services = peripheral.services.orEmpty().filterIsInstance<CBService>()
            if (services.isNotEmpty()) {
                servicesLeft = services.size
                await { services.forEach { peripheral.discoverCharacteristics(null, it) } }
            }
            chooseCharacteristics()
            await { peripheral.setNotifyValue(true, notifyCharacteristic!!) }
            open = true
        } ?: throw RobotLinkException("Couldn't reach $name. Is the robot on and nearby?")
    }

    private fun chooseCharacteristics() {
        val all = peripheral.services.orEmpty().filterIsInstance<CBService>()
            .flatMap { service -> service.characteristics.orEmpty().filterIsInstance<CBCharacteristic>() }
        val custom = all.filter { it.service?.UUID?.let { uuid -> uuid !in STANDARD_SERVICES } ?: true }
        val serial = all.firstOrNull { it.UUID == SERIAL_CHARACTERISTIC }
        val notify = serial?.takeIf { it.canNotify() }
            ?: custom.firstOrNull { it.service?.UUID == SERIAL_SERVICE && it.canNotify() }
            ?: custom.firstOrNull { it.canNotify() }
        val write = serial?.takeIf { it.canWrite() }
            ?: custom.firstOrNull { it.UUID == SECOND_CHARACTERISTIC && it.canWrite() }
            ?: custom.firstOrNull { it.service == notify?.service && it.canWrite() }
            ?: custom.firstOrNull { it.canWrite() }
        if (notify == null || write == null) {
            throw RobotLinkException("$name has no serial port like the JDY-33's (FFE0/FFE1). Is it the robot's module?")
        }
        notifyCharacteristic = notify
        writeCharacteristic = write
        withoutResponse = (write.properties and CBCharacteristicPropertyWriteWithoutResponse) != 0uL
    }

    override suspend fun send(command: String) {
        val bytes = "$command\n".encodeToByteArray()
        sending.withLock {
            var offset = 0
            while (offset < bytes.size) {
                if (!open) throw RobotLinkException("$name is not connected")
                val characteristic = writeCharacteristic!!
                val end = minOf(bytes.size, offset + CHUNK_BYTES)
                val data = bytes.copyOfRange(offset, end).toNSData()
                if (withoutResponse) {
                    // iOS drops writes while its queue is full: wait until it says there's room
                    while (!peripheral.canSendWriteWithoutResponse) {
                        val ready = CompletableDeferred<Unit>()
                        writeReady = ready
                        withTimeoutOrNull(WRITE_TIMEOUT_MS) { ready.await() }
                            ?: if (!peripheral.canSendWriteWithoutResponse) throw RobotLinkException("$name stopped taking commands") else Unit
                    }
                    peripheral.writeValue(data, characteristic, CBCharacteristicWriteWithoutResponse)
                } else {
                    val done = CompletableDeferred<Unit>()
                    writeDone = done
                    peripheral.writeValue(data, characteristic, CBCharacteristicWriteWithResponse)
                    withTimeoutOrNull(WRITE_TIMEOUT_MS) { done.await() } ?: throw RobotLinkException("$name stopped taking commands")
                }
                // The module passes bytes on to the Arduino at 9600 baud, about 1 ms each, and the Arduino keeps only
                // 64 of them: don't send faster than that
                delay((end - offset) * SERIAL_US_PER_BYTE / 1000L + 1)
                offset = end
            }
        }
    }

    override fun close() {
        if (gone) return
        gone = true
        open = false
        failSteps(RobotLinkException("Disconnected"))
        central.cancelPeripheralConnection(peripheral)
        incoming.close()
        onGone()
    }

    /** The connection dropped without being asked to: the lines end with [reason]. */
    fun lost(reason: Throwable) {
        if (gone) return
        gone = true
        open = false
        failSteps(reason)
        incoming.close(reason)
        onGone()
    }

    // Steps of opening: each call waits for its delegate callback

    private suspend fun await(start: () -> Unit) {
        val next = CompletableDeferred<Unit>()
        step = next
        start()
        next.await()
    }

    private fun stepDone(error: NSError?, what: String) {
        val current = step ?: return
        if (error != null) {
            current.completeExceptionally(RobotLinkException("Couldn't $what on $name: ${error.localizedDescription}"))
        } else {
            current.complete(Unit)
        }
    }

    private fun failSteps(reason: Throwable) {
        step?.completeExceptionally(reason)
        writeReady?.completeExceptionally(reason)
        writeDone?.completeExceptionally(reason)
    }

    // Central callbacks

    fun connected() = stepDone(null, "connect")

    fun failedToConnect(error: NSError?) {
        step?.completeExceptionally(
            RobotLinkException("Couldn't connect to $name" + (error?.localizedDescription?.let { ": $it" } ?: "")),
        )
    }

    fun disconnected(error: NSError?) {
        if (gone) return
        if (!open) {
            step?.completeExceptionally(RobotLinkException("$name disconnected while connecting"))
            return
        }
        if (error != null) lost(RobotLinkException("The connection to $name was lost: ${error.localizedDescription}")) else close()
    }

    // Peripheral callbacks

    fun servicesDiscovered(error: NSError?) = stepDone(error, "read the services")

    fun characteristicsDiscovered(error: NSError?) {
        if (error != null) return stepDone(error, "read the characteristics")
        servicesLeft--
        if (servicesLeft <= 0) stepDone(null, "read the characteristics")
    }

    fun notificationStateChanged(characteristic: CBCharacteristic, error: NSError?) {
        if (characteristic == notifyCharacteristic) stepDone(error, "turn on notifications")
    }

    fun valueChanged(characteristic: CBCharacteristic, error: NSError?) {
        if (error != null || characteristic != notifyCharacteristic) return
        val data = characteristic.value ?: return
        for (byte in data.toByteArray()) {
            if (byte == NEWLINE) {
                emitLine()
            } else {
                pending.add(byte)
                if (pending.size >= MAX_LINE_BYTES) emitLine()
            }
        }
    }

    private fun emitLine() {
        val line = pending.toByteArray().decodeToString().trimEnd('\r')
        pending.clear()
        incoming.trySend(line)
    }

    fun wrote(characteristic: CBCharacteristic, error: NSError?) {
        if (characteristic != writeCharacteristic) return
        val done = writeDone ?: return
        if (error != null) done.completeExceptionally(RobotLinkException("Couldn't send to $name: ${error.localizedDescription}")) else done.complete(Unit)
    }

    fun readyToWrite() {
        writeReady?.complete(Unit)
    }

    private companion object {
        val SERIAL_SERVICE: CBUUID = CBUUID.UUIDWithString("FFE0")
        val SERIAL_CHARACTERISTIC: CBUUID = CBUUID.UUIDWithString("FFE1")
        val SECOND_CHARACTERISTIC: CBUUID = CBUUID.UUIDWithString("FFE2")

        /** Generic Access, Generic Attribute, Device Information and Battery: never the serial port. */
        val STANDARD_SERVICES = listOf("1800", "1801", "180A", "180F").map { CBUUID.UUIDWithString(it) }

        const val CONNECT_TIMEOUT_MS = 12_000L
        const val WRITE_TIMEOUT_MS = 3_000L

        /** A BLE write without a bigger MTU carries 20 bytes. */
        const val CHUNK_BYTES = 20
        const val SERIAL_US_PER_BYTE = 1100
        const val MAX_LINE_BYTES = 512
        const val NEWLINE = '\n'.code.toByte()
    }
}

private class PeripheralDelegate(private val link: BleLink) : NSObject(), CBPeripheralDelegateProtocol {
    override fun peripheral(peripheral: CBPeripheral, didDiscoverServices: NSError?) = link.servicesDiscovered(didDiscoverServices)

    @ObjCSignatureOverride
    override fun peripheral(peripheral: CBPeripheral, didDiscoverCharacteristicsForService: CBService, error: NSError?) =
        link.characteristicsDiscovered(error)

    @ObjCSignatureOverride
    override fun peripheral(peripheral: CBPeripheral, didUpdateNotificationStateForCharacteristic: CBCharacteristic, error: NSError?) =
        link.notificationStateChanged(didUpdateNotificationStateForCharacteristic, error)

    @ObjCSignatureOverride
    override fun peripheral(peripheral: CBPeripheral, didUpdateValueForCharacteristic: CBCharacteristic, error: NSError?) =
        link.valueChanged(didUpdateValueForCharacteristic, error)

    @ObjCSignatureOverride
    override fun peripheral(peripheral: CBPeripheral, didWriteValueForCharacteristic: CBCharacteristic, error: NSError?) =
        link.wrote(didWriteValueForCharacteristic, error)

    override fun peripheralIsReadyToSendWriteWithoutResponse(peripheral: CBPeripheral) = link.readyToWrite()
}

private fun CBCharacteristic.canNotify(): Boolean =
    (properties and (CBCharacteristicPropertyNotify or CBCharacteristicPropertyIndicate)) != 0uL

private fun CBCharacteristic.canWrite(): Boolean =
    (properties and (CBCharacteristicPropertyWrite or CBCharacteristicPropertyWriteWithoutResponse)) != 0uL

private fun ByteArray.toNSData(): NSData = usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val out = ByteArray(size)
    if (size > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}
