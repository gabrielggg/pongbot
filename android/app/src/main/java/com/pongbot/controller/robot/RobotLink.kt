package com.pongbot.controller.robot

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID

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

data class PairedDevice(val name: String, val address: String) {
    /** Names Bluetooth serial modules usually have, such as the robot's JDY-31. */
    val looksLikeRobot: Boolean
        get() = ROBOT_NAME_HINTS.any { name.contains(it, ignoreCase = true) }

    private companion object {
        val ROBOT_NAME_HINTS = listOf("JDY", "HC-0", "HC0", "BT04", "PONG", "ROBOT", "SPP")
    }
}

/** The phone's Bluetooth: permission, on/off, paired devices and connecting. */
class BluetoothAccess(private val context: Context) {
    private val adapter: BluetoothAdapter?
        get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    val isSupported: Boolean get() = adapter != null

    val isEnabled: Boolean get() = adapter?.isEnabled == true

    fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun pairedDevices(): List<PairedDevice> {
        if (!hasPermission()) return emptyList()
        val bonded = try {
            adapter?.bondedDevices.orEmpty()
        } catch (e: SecurityException) {
            emptySet()
        }
        return bonded
            .map { PairedDevice(it.name ?: it.address, it.address) }
            .sortedWith(compareByDescending<PairedDevice> { it.looksLikeRobot }.thenBy { it.name.lowercase() })
    }

    @SuppressLint("MissingPermission")
    suspend fun connect(device: PairedDevice): RobotLink {
        val bluetooth = adapter ?: throw IOException("This phone has no Bluetooth")
        val remote = bluetooth.getRemoteDevice(device.address)
        val socket = try {
            open(remote.createRfcommSocketToServiceRecord(SPP_UUID))
        } catch (first: IOException) {
            try {
                // Some modules only accept an unauthenticated connection
                open(remote.createInsecureRfcommSocketToServiceRecord(SPP_UUID))
            } catch (second: IOException) {
                throw IOException("Couldn't reach ${device.name}. Is the robot on and nearby?", second)
            }
        }
        return BluetoothLink(device.name, socket)
    }

    /** Connects [socket], closing it if that fails or the caller gives up while it's connecting. */
    @SuppressLint("MissingPermission")
    private suspend fun open(socket: BluetoothSocket): BluetoothSocket {
        try {
            withContext(Dispatchers.IO) { socket.connect() }
            return socket
        } catch (e: Throwable) {
            try {
                socket.close()
            } catch (_: IOException) {
            }
            throw e
        }
    }

    private companion object {
        /** Serial Port Profile, used by JDY-31 / HC-05 style modules. */
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}

class BluetoothLink(override val name: String, private val socket: BluetoothSocket) : RobotLink {
    override val isDemo = false

    override val lines: Flow<String> = flow {
        val input = socket.inputStream
        val buffer = ByteArray(256)
        val line = ByteArrayOutputStream()
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            for (i in 0 until read) {
                val byte = buffer[i]
                if (byte == NEWLINE) {
                    emit(line.toString(Charsets.UTF_8.name()).trimEnd('\r'))
                    line.reset()
                } else {
                    line.write(byte.toInt())
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun send(command: String) = withContext(Dispatchers.IO) {
        val output = socket.outputStream
        output.write("$command\n".toByteArray(Charsets.UTF_8))
        output.flush()
    }

    override fun close() {
        try {
            socket.close()
        } catch (_: IOException) {
        }
    }

    private companion object {
        const val NEWLINE = '\n'.code.toByte()
    }
}
