package com.clipear.plus

import org.junit.Assert.*
import org.junit.Test

class SpanishVoiceTest {
    private val voices = listOf(
        SpanishVoice("red", "es-US", true, 500, 100),
        SpanishVoice("mx", "es-MX", false, 500, 100),
        SpanishVoice("normal", "es-US", false, 300, 100),
        SpanishVoice("alta", "es-US", false, 400, 200)
    ).prioritized()

    @Test fun catalog() {
        assertEquals(listOf("alta", "normal", "mx", "red"), voices.map { it.name })
        assertEquals("es-US (Online) — red", voices.last().label)
        assertEquals("es-MX (Local / Offline) — mx", voices[2].label)
    }

    @Test fun selection() {
        for (v in voices) assertEquals(v, voices.candidates(v.name).first())
        for (key in listOf("", "retirada")) assertEquals("alta", voices.candidates(key).first().name)
        assertEquals("mx", voices.filterNot { it.us }.candidates("").first().name)
        assertTrue(voices.filter { it.network }.candidates("").isEmpty())
    }
}
