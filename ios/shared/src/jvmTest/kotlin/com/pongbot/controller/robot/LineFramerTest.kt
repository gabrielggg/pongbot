package com.pongbot.controller.robot

import org.junit.Assert.assertEquals
import org.junit.Test

class LineFramerTest {
    /** The robot's output cut into BLE-sized pieces at every possible offset comes out as the same lines. */
    @Test
    fun linesSurviveAnySplit() {
        val text = "Version: 3.9.4\r\nBall switch: released\r\nTurret per ball: about 391 ms turning, 1609 ms stopped.\r\n" +
            "Pan 10.6° left\n\nLast"
        val bytes = text.encodeToByteArray()
        val expected = listOf("Version: 3.9.4", "Ball switch: released", "Turret per ball: about 391 ms turning, 1609 ms stopped.", "Pan 10.6° left", "")
        for (piece in 1..25) {
            for (offset in 0 until piece) {
                val framer = LineFramer()
                val lines = mutableListOf<String>()
                lines += framer.feed(bytes.copyOfRange(0, offset))
                var at = offset
                while (at < bytes.size) {
                    val end = minOf(bytes.size, at + piece)
                    lines += framer.feed(bytes.copyOfRange(at, end))
                    at = end
                }
                assertEquals("pieces of $piece from $offset", expected, lines)
                // The unfinished last line comes out once its newline arrives
                assertEquals(listOf("Last"), framer.feed("\r\n".encodeToByteArray()))
            }
        }
    }

    @Test
    fun overlongLinesAreCut() {
        val framer = LineFramer(maxLineBytes = 8)
        assertEquals(listOf("12345678"), framer.feed("123456789".encodeToByteArray()))
        assertEquals(listOf("9"), framer.feed("\n".encodeToByteArray()))
    }
}
