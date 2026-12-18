package com.clipear.plus

import org.junit.Assert.*
import org.junit.Test

class StreamElementsTest {
    @Test fun boundariesAndEncoding() {
        val input = "Hola, esto es una prueba. ".repeat(50).trim()
        val parts = StreamElements.chunks(input)
        assertEquals(input, parts.joinToString(" "))
        assertTrue(parts.all { it.length <= 280 })
        assertEquals(listOf(280, 280, 1), StreamElements.chunks("a".repeat(561)).map { it.length })
        val text = "Mañana & café + 10%"
        val request = StreamElements.request(text, "Enrique")
        assertEquals(text, request.url.queryParameter("text"))
        assertEquals("Enrique", request.url.queryParameter("voice"))
        assertNotNull(request.header("User-Agent"))
    }

    @Test fun liveProbe() {
        for (voice in StreamElements.voices) {
            val result = runCatching { StreamElements().mp3("Hola, esta es una prueba de voz.", voice) }
            println("StreamElements $voice " + result.fold(
                { "HTTP 200 MP3 ${it.size} bytes" }, { it.message ?: it.javaClass.simpleName }))
        }
    }
}
