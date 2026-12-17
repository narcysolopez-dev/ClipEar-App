package com.clipear.plus

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechTextTest {
    @Test fun sequences() {
        assertEquals("Hola mundo", cleanTextForSpeech("  Hola👩🏽‍💻🇳🇮🔥☺️❤️mundo\n "))
        assertEquals("", cleanTextForSpeech("😀👨‍👩‍👧‍👦🎉 1️⃣ #️⃣ *️⃣ ☀️ 😄 🔥 🏳️‍🌈 🫶🏾"))
        assertEquals("", cleanTextForSpeech(" :-) :D <3 XD "))
    }
    @Test fun ordinaryText() {
        assertEquals("¡Qué tal! 123 #5 * 2", cleanTextForSpeech("\n ¡Qué\u00a0 tal!\r\n123\t#5 * 2 "))
        assertEquals("https://ejemplo.com 12:30", cleanTextForSpeech("https://ejemplo.com 12:30"))
    }
}
