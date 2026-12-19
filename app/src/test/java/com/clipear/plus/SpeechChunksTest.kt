package com.clipear.plus

import org.junit.Assert.*
import org.junit.Test

class SpeechChunksTest {
    @Test fun sentencesAndLines() {
        for (mark in listOf(". ", "! ", "? ", "\n")) {
            val first = "a".repeat(67) + mark
            val second = "b".repeat(270) + mark
            val last = "c".repeat(200)
            assertEquals(listOf(first.trim(), second.trim(), last), speechChunks(first + second + last))
        }
    }

    @Test fun longWordsAndEmoji() {
        val text = "x".repeat(639) + "🎧" + "z".repeat(900)
        val pieces = speechChunks(text)
        assertEquals(text, pieces.joinToString(""))
        assertEquals(320, pieces.first().length)
        assertTrue(pieces.all { it.length <= 320 && !it.last().isHighSurrogate() })
    }

    @Test fun continuousSentences() {
        val raw = "Su expulsión ante el Chelsea fue un punto de inflexión. Araújo decidió alejarse temporalmente del fútbol y buscar ayuda profesional, acompañado de su familia y su fe. Hoy asegura que fue una de las mejores decisiones que pudo tomar."
        val text = cleanTextForSpeech(cleanSpeechLines(raw))
        assertEquals(raw, text)
        assertEquals(listOf(raw), speechChunks(text))
        assertEquals(listOf(raw), speechChunks(text, 3000, 3000))
        val parts = CapCutProtocol.chunks(text)
        assertEquals(2, parts.size)
        assertTrue(parts.first().endsWith("su fe."))
        assertEquals(raw, parts.joinToString(" "))
        val short = "El Dr. López marcó 2.5 puntos. Celebró en casa. Fin."
        assertEquals(listOf(short), CapCutProtocol.chunks(cleanTextForSpeech(short)))
        assertEquals(listOf("Título, Uno. Dos. Fin."), speechChunks(cleanTextForSpeech("Título!\n\nUno. Dos. Fin.")))
    }

    @Test fun packsLongParagraphs() {
        val sentence = "Esta es una frase breve. "
        val text = sentence.repeat(50).trim()
        val pieces = speechChunks(text)
        assertTrue(pieces.first().length in 290..320)
        assertTrue(pieces.all { it.length <= 320 })
        assertEquals(text, pieces.joinToString(" "))
    }

    @Test fun blankAndShort() {
        assertTrue(speechChunks(" \n ").isEmpty())
        assertEquals(listOf("Hola."), speechChunks(" Hola. "))
    }
}
