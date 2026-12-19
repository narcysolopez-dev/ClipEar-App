package com.clipear.plus

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechTextTest {
    @Test fun translationFlow() = kotlinx.coroutines.runBlocking {
        var calls = 0
        assertEquals("Hola mundo", spanishSpeech("¡Hola mundo! 🔥") { calls++; "error" })
        assertEquals(0, calls)
        assertEquals("Hola mundo", spanishSpeech("Hello world #news") {
            assertEquals("Hello world", it)
            translatedSegments("""[[["¡Hola ","Hello "],["mundo! 🔥 #noticias","world"]]]""")
        })
        assertEquals("Hello world", spanishSpeech("Hello world! 🔥") { throw java.io.IOException() })
        assertEquals("Hello world", spanishSpeech("Hello world") { translatedSegments("[]") })
    }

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
        assertEquals("Qué pasó, Hoy", cleanTextForSpeech("¿Qué pasó? #última_hora\n¡Hoy! #Año_25 #humor #AvengersDoomsday"))
        assertEquals("", cleanTextForSpeech("# #123 #__ #cafe\u0301 🔥😂❤✅ ¡!¿? :-) XD"))
        assertEquals("Hola mundo", cleanTextForSpeech("¡Hola!:)🔥  ¿mundo? #"))
        assertEquals("Fin .", cleanTextForSpeech("Fin #."))
        assertEquals("", cleanSpeechLines("#uno\n🔥\n¿?!"))
    }
    @Test fun ordinaryText() {
        assertEquals("Qué tal, 123 * 2", cleanTextForSpeech("\n ¡Qué\u00a0 tal!\r\n123\t#5 * 2 "))
        assertEquals("12:30", cleanTextForSpeech("https://ejemplo.com 12:30"))
    }

    @Test fun titleAndParagraphs() {
        val raw = "¡MESSI RECUERDA LA TERCERA! 🔥\r\n\r\n¡Hay fechas que quedan marcadas para siempre!\nOtro párrafo"
        val expected = "MESSI RECUERDA LA TERCERA, Hay fechas que quedan marcadas para siempre, Otro párrafo"
        assertEquals(expected, cleanTextForSpeech(raw))
        assertEquals(expected, cleanTextForSpeech(cleanSpeechLines(raw)))
        assertEquals(expected, cleanTextForSpeech("Página local · 2 h\n$raw\nCompartir", fromScreen = true))
        assertEquals(expected, cleanTextForSpeech(expected))
    }

    @Test fun punctuationAndEmptyLines() {
        assertEquals("Título, Texto, Sigue, Otro, Fin",
            cleanTextForSpeech("Título:\nTexto.\rSigue...\nOtro…\nFin"))
        assertEquals("Qué pasó, Seguimos", cleanTextForSpeech("¿Qué pasó?\n#noticias\n🔥\nhttps://ejemplo.com\nSeguimos"))
        assertEquals("Uno. Dos", cleanTextForSpeech("Uno\u2029Dos\n\n"))
        assertEquals("", cleanTextForSpeech("🔥\n#gol\n¡!"))
    }

    @Test fun oneBreathPerBoundary() {
        for (ending in listOf("!", "?", ".", ":", "...", "…", ". .", "—", "?!", ",")) {
            val raw = "Título$ending 🔥 #gol\r\n\nTexto sin signo\nFin."
            val expected = "Título, Texto sin signo. Fin."
            assertEquals(expected, cleanTextForSpeech(raw))
            assertEquals(expected, cleanTextForSpeech(cleanSpeechLines(cleanSpeechLines(raw))))
        }
        assertEquals("Uno. Dos, tres. Fin", cleanTextForSpeech("Uno. Dos, tres\nFin"))
    }
}
