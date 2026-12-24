package com.pongbot.controller.robot

/**
 * Turns the bytes the robot sends, in whatever pieces they arrive (a BLE notification carries up to 20), into the
 * lines it printed: split at '\n', without the '\r' before it. A line only becomes text once it's whole, so a
 * character split between two pieces comes out right. A line longer than [maxLineBytes] is cut there.
 */
class LineFramer(private val maxLineBytes: Int = 512) {
    private var buffer = ByteArray(64)
    private var size = 0

    fun feed(bytes: ByteArray): List<String> {
        var lines: MutableList<String>? = null
        for (byte in bytes) {
            if (byte == NEWLINE) {
                (lines ?: mutableListOf<String>().also { lines = it }).add(take())
                continue
            }
            if (size == buffer.size) buffer = buffer.copyOf(buffer.size * 2)
            buffer[size++] = byte
            if (size >= maxLineBytes) (lines ?: mutableListOf<String>().also { lines = it }).add(take())
        }
        return lines ?: emptyList()
    }

    private fun take(): String {
        val line = buffer.decodeToString(0, size).trimEnd('\r')
        size = 0
        return line
    }

    private companion object {
        const val NEWLINE = '\n'.code.toByte()
    }
}
