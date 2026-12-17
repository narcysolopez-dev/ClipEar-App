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
        val text = "x".repeat(83) + "🎧" + "z".repeat(900)
        val pieces = speechChunks(text)
        assertEquals(text, pieces.joinToString(""))
        assertEquals(83, pieces.first().length)
        assertTrue(pieces.all { it.length <= 320 && !it.last().isHighSurrogate() })
    }

    @Test fun fastStart() {
        val pieces = speechChunks("Hola, esta es otra frase. " + "palabra ".repeat(200))
        assertEquals("Hola,", pieces.first())
        assertTrue(pieces.drop(1).all { it.length <= 320 })
        assertTrue(speechChunks("palabra ".repeat(200)).first().length in 60..84)
    }

    @Test fun blankAndShort() {
        assertTrue(speechChunks(" \n ").isEmpty())
        assertEquals(listOf("Hola."), speechChunks(" Hola. "))
    }
}
