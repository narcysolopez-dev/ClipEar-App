package com.clipear.plus

import org.junit.Assert.*
import org.junit.Test

class EdgeProtocolTest {
    @Test fun threeVoicesAndProsody() {
        assertEquals(listOf("es-US-AlonsoNeural", "es-MX-JorgeNeural", "es-AR-TomasNeural"), EdgeProtocol.voices)
        assertEquals(3, EdgeProtocol.labels.distinct().size)
        assertEquals("es-US-AlonsoNeural", EdgeProtocol.validVoice(null))
        assertEquals("es-US-AlonsoNeural", EdgeProtocol.validVoice("es-MX-RemovedNeural"))
        for (voice in EdgeProtocol.voices) {
            assertEquals(voice, EdgeProtocol.validVoice(voice))
            val xml = EdgeProtocol.ssml("a & <b>", voice, 1.25f, 0.8f)
            assertTrue(xml.contains("rate='+25%'"))
            assertTrue(xml.contains("pitch='-20Hz'"))
            assertTrue(xml.contains("a &amp; &lt;b&gt;"))
            assertTrue(xml.contains("<voice name='$voice'>"))
            assertTrue(xml.contains("xml:lang='${voice.take(5)}'"))
        }
    }

    @Test fun edgeLive() = kotlinx.coroutines.runBlocking {
        org.junit.Assume.assumeTrue(System.getenv("GITHUB_ACTIONS") == "true")
        println("Edge probe catalog: " + runCatching { EdgeSpeech.catalog().joinToString() }.getOrElse { it.message })
        val hashes = mutableSetOf<Int>()
        for (voice in EdgeProtocol.voices) {
            val body = EdgeProtocol.ssml("Hola, esta es una prueba de lectura.", voice, 1f, 1f)
            val bytes = try { EdgeSpeech.Call().probe(body) } catch (e: Exception) {
                println("Edge probe $voice: ${e.message} ${e.cause?.javaClass?.simpleName}")
                try { EdgeSpeech.Call().probe(EdgeSpeech.fullName(body, voice)) }
                catch (failure: Exception) {
                    println("Edge probe full $voice: ${failure.message}")
                    continue
                }
            }
            val count = EdgeProtocol.Frames().append(bytes).size
            println("Edge probe $voice: ${bytes.size} bytes, $count frames, hash ${bytes.contentHashCode()}")
            if (count > 0) hashes.add(bytes.contentHashCode())
        }
        org.junit.Assume.assumeTrue("Servicio no disponible para todas las voces", hashes.size == EdgeProtocol.voices.size)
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
