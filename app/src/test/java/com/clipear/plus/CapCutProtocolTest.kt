package com.clipear.plus

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CapCutProtocolTest {
    @Test fun chunksAndAudio() {
        val phrase = "Esta es una oración de prueba. ".repeat(60).trim()
        val parts = CapCutProtocol.chunks(phrase)
        assertEquals(phrase, parts.joinToString(" "))
        assertTrue(parts.all { it.length <= 230 })
        assertTrue(CapCutProtocol.chunks("x".repeat(501)).all { it.length <= 230 })
        assertTrue(runCatching { CapCutProtocol.audio("""{"success":false}""") }.isFailure)
    }
    @Test fun publicVoiceProbe() {
        for (id in CapCutProtocol.voices) {
            val audio = runCatching { CapCutStream().download("Hola, esto es una prueba.", id) { println("CapCut probe $it") } }
            println("CapCut probe $id: " + (audio.getOrNull()?.size ?: audio.exceptionOrNull()?.message))
        }
    }

    @Test fun cleanupOnlyForOriginalCopy() {
        assertTrue(sameCopy(10, "Hola", 10, "Hola"))
        assertFalse(sameCopy(10, "Hola", 11, "Hola"))
        assertFalse(sameCopy(10, "Hola", 10, "Nuevo"))
        assertFalse(sameCopy(10, "Hola", 10, null))
        assertFalse(sameCopy(10, "", 10, ""))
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
