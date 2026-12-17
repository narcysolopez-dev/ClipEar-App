package com.clipear.plus

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GeminiProtocolTest {
    @Test fun selectedVoice() {
        assertEquals("Orus", GeminiProtocol.voices.first())
        for (voice in GeminiProtocol.voices) {
            val request = JSONObject(GeminiProtocol.request("Texto", voice))
            val config = request.getJSONObject("generationConfig")
            assertEquals("AUDIO", config.getJSONArray("responseModalities").getString(0))
            assertEquals(voice, config.getJSONObject("speechConfig").getJSONObject("voiceConfig")
                .getJSONObject("prebuiltVoiceConfig").getString("voiceName"))
        }
    }

    private fun parse(mime: String, data: String) = GeminiProtocol.parse(
        """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"$mime","data":"$data"}}]}}]}""")

    @Test fun cleanupOnlyForOriginalCopy() {
        assertTrue(sameCopy(10, "Hola", 10, "Hola"))
        assertFalse(sameCopy(10, "Hola", 11, "Hola"))
        assertFalse(sameCopy(10, "Hola", 10, "Nuevo"))
        assertFalse(sameCopy(10, "Hola", 10, null))
        assertFalse(sameCopy(10, "", 10, ""))
    }

    @Test fun pcm() {
        val audio = parse("audio/L16;codec=pcm;rate=22050", "AQI=")
        assertEquals(22050, audio.rate)
        assertArrayEquals(byteArrayOf(1, 2), audio.bytes)
        assertEquals(24000, parse("audio/pcm", "AQI=").rate)
        assertTrue(runCatching { parse("audio/L16", "AQ==") }.isFailure)
        assertTrue(runCatching { GeminiProtocol.parse("{}") }.isFailure)
    }

    @Test fun wav() {
        val wav = java.nio.ByteBuffer.allocate(48).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(40).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(24000).putInt(48000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(4).putInt(1).array()
        val audio = parse("audio/wav", java.util.Base64.getEncoder().encodeToString(wav))
        assertEquals(24000, audio.rate)
        assertArrayEquals(byteArrayOf(1,0,0,0), audio.bytes)
    }

    @Test fun screenText() {
        assertEquals("", readableBlock("Hace 12 minutos"))
        assertEquals("", readableBlock("Icono de notificaciones"))
        assertEquals("Esta es una publicación", readableBlock("Esta es una publicación 🔥"))
    }

    @Test fun copyNotShade() {
        for (label in listOf("COPIÁR", "CÓPIADO", "Copy", "COPIED", "Portapápeles", "Clipboard"))
            assertTrue(CopySignals.trigger(label))
        assertFalse(CopySignals.trigger("copyright"))
        assertTrue(CopySignals.panel("NotificationShadeWindowView"))
        assertFalse(CopySignals.clipOverlay("NotificationShadeWindowView"))
        assertTrue(CopySignals.clipOverlay("com.android.systemui.clipboardoverlay.ClipboardOverlayView"))
        assertTrue(CopySignals.copyButton("copiar publicación"))
        assertEquals(300L, CopySignals.SETTLE_MS)
        assertEquals(120L, CopySignals.FOCUS_MS)
        assertTrue(CopySignals.copyButton("Botón, Copiar texto de Facebook"))
        assertTrue(CopySignals.copyButton("Copy post"))
        assertFalse(CopySignals.copyButton("Copyright"))
        assertTrue(CopySignals.notice("Texto copiado al portapapeles"))
    }

    @Test fun shortStartAndCleanLines() {
        val text = cleanSpeechLines("Hola 🔥\n\n " + "palabra ".repeat(220))
        val parts = speechChunks(text, 76)
        assertEquals("Hola", parts.first())
        assertTrue(parts.drop(1).all { it.length <= 320 })
        assertTrue(speechChunks("palabra ".repeat(40), 76).first().length in 50..76)
    }
}
