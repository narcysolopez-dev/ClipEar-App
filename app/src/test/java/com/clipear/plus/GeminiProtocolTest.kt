package com.clipear.plus

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GeminiProtocolTest {
    @Test fun selectedVoiceAndStreaming() {
        assertEquals("Orus", GeminiProtocol.voices.first())
        for (voice in GeminiProtocol.voices) {
            val request = JSONObject(GeminiProtocol.request("Texto", voice))
            assertTrue(request.getBoolean("stream"))
            assertFalse(request.getBoolean("store"))
            assertEquals("audio/l16", request.getJSONObject("response_format").getString("mime_type"))
            val entry = request.getJSONObject("generation_config").getJSONArray("speech_config").getJSONObject(0)
            assertEquals(voice, entry.getString("voice"))
        }
    }

    @Test fun parsesOnlyAudio() {
        assertNull(GeminiProtocol.data("event: step.delta"))
        assertNull(GeminiProtocol.data("data: [DONE]"))
        assertEquals("AQI=", GeminiProtocol.data(
            """data: {"event_type":"step.delta","delta":{"type":"audio","data":"AQI="}}"""))
    }

    @Test fun shortStartAndCleanLines() {
        val text = cleanSpeechLines("Hola 🔥\n\n " + "palabra ".repeat(220))
        val parts = speechChunks(text, 76)
        assertEquals("Hola", parts.first())
        assertTrue(parts.drop(1).all { it.length <= 320 })
        assertTrue(speechChunks("palabra ".repeat(40), 76).first().length in 50..76)
    }
}
