package com.clipear.plus

import org.junit.Assert.*
import org.junit.Test

class SpeechChunksTest {
    @Test fun sentencesAndLines() {
        for (mark in listOf(". ", "! ", "? ", "\n")) {
            val first = "a".repeat(150) + mark
            val second = "b".repeat(370) + mark
            val last = "c".repeat(200)
            assertEquals(listOf(first.trim(), second.trim(), last), speechChunks(first + second + last))
        }
    }

    @Test fun longWordsAndEmoji() {
        val text = "x".repeat(199) + "🎧" + "z".repeat(900)
        val pieces = speechChunks(text)
        assertEquals(text, pieces.joinToString(""))
        assertEquals(199, pieces.first().length)
        assertTrue(pieces.all { it.length <= 420 && !it.last().isHighSurrogate() })
    }

    @Test fun blankAndShort() {
        assertTrue(speechChunks(" \n ").isEmpty())
        assertEquals(listOf("Hola."), speechChunks(" Hola. "))
    }
}
