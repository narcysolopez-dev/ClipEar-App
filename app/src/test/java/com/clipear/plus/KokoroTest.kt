package com.clipear.plus

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class KokoroTest {
    @Test fun pcm() {
        val bytes = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(40).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(24000).putInt(48000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(4).putInt(1).array()
        assertArrayEquals(byteArrayOf(1,0,0,0), Kokoro.wav(bytes).bytes)
        assertTrue(runCatching { Kokoro.wav(bytes.copyOf(46)) }.isFailure)
    }

    @Test fun spanishLive() {
        for (voice in Kokoro.voices) {
            val block = try {
                Kokoro().speak("Buenos días, hoy vamos a escuchar una frase en español.", voice) {
                    println("Kokoro $voice $it")
                }
            } catch (e: Kokoro.Failure) {
                println("Kokoro $voice sin servicio en ambos servidores")
                continue
            }
            assertTrue(block.bytes.size > 24000 && block.bytes.any { it.toInt() != 0 })
        }
    }
}
