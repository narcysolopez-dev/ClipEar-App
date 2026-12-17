package com.clipear.plus

import org.junit.Assert.*
import org.junit.Test

class EdgeProtocolTest {
    @Test fun threeVoicesAndProsody() {
        assertEquals(listOf("es-US-AlonsoNeural","es-MX-JorgeNeural","es-AR-TomasNeural"), EdgeProtocol.voices)
        for (voice in EdgeProtocol.voices) {
            val xml = EdgeProtocol.ssml("a & <b>", voice, 1.25f, 0.8f)
            assertTrue(xml.contains("rate='+25%'"))
            assertTrue(xml.contains("pitch='-20Hz'"))
            assertTrue(xml.contains("a &amp; &lt;b&gt;"))
            assertTrue(xml.contains(voice.substring(6)))
        }
    }

    @Test fun splitPackets() {
        val header = "Path:audio\r\nContent-Type:audio/mpeg\r\n".toByteArray()
        val frame = byteArrayOf(-1, -13, 100, -64) + ByteArray(140)
        val packet = byteArrayOf(0, header.size.toByte()) + header + frame
        assertArrayEquals(frame, EdgeProtocol.audio(packet))
        val parser = EdgeProtocol.Frames()
        assertTrue(parser.append(frame.copyOfRange(0, 90)).isEmpty())
        val result = parser.append(frame.copyOfRange(90, 144) + frame)
        assertEquals(2, result.size)
        assertArrayEquals(frame, result.first())
    }

    @Test(expected = IllegalArgumentException::class)
    fun malformedHeader() { EdgeProtocol.audio(byteArrayOf(0, 50, 0)) }
}
