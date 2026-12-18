package com.clipear.plus

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechTextTest {
    @Test fun languages() {
        assertEquals("en", speechLanguage(cleanTextForSpeech("Hello world! 🔥 #hola")))
        assertEquals("es", speechLanguage(cleanTextForSpeech("¡Hola! ¿Cómo estás? #world")))
        assertEquals(null, speechLanguage("Hello hola"))
    }
    @Test fun sequences() {
        assertEquals("Hola mundo", cleanTextForSpeech("  Hola👩🏽‍💻🇳🇮🔥☺️❤️mundo\n "))
        assertEquals("", cleanTextForSpeech("😀👨‍👩‍👧‍👦🎉 1️⃣ #️⃣ *️⃣ ☀️ 😄 🔥 🏳️‍🌈 🫶🏾"))
        assertEquals("", cleanTextForSpeech(" :-) :D <3 XD "))
    }
    @Test fun tagsAndSigns() {
        assertEquals("Qué pasó Hoy", cleanTextForSpeech("¿Qué pasó? #última_hora\n¡Hoy! #Año_25 #humor #AvengersDoomsday"))
        assertEquals("", cleanTextForSpeech("# #123 #__ #cafe\u0301 🔥😂❤✅ ¡!¿? :-) XD"))
        assertEquals("Hola mundo", cleanTextForSpeech("¡Hola!:)🔥  ¿mundo? #"))
        assertEquals("Fin .", cleanTextForSpeech("Fin #."))
        assertEquals("", cleanSpeechLines("#uno\n🔥\n¿?!"))
    }
    @Test fun ordinaryText() {
        assertEquals("Qué tal 123 * 2", cleanTextForSpeech("\n ¡Qué\u00a0 tal!\r\n123\t#5 * 2 "))
        assertEquals("https://ejemplo.com 12:30", cleanTextForSpeech("https://ejemplo.com 12:30"))
    }
}
