package com.clipear.plus

import org.junit.Assert.assertEquals
import org.junit.Test

class PostTextTest {
    private fun read(vararg lines: String) = bestScreenText(lines.map { ScreenNode(it) })

    @Test fun skipsHeadersAndControls() {
        for (cue in listOf("2 h", "5 min", "Ayer", "Hace 1 h", "Seguir", "· Seguir")) {
            assertEquals("Ya llegamos", read("Noticias de San Dionisio", cue, "Ya llegamos",
                "ME GUSTA", "Comentar", "Compartir", "Más información"))
        }
        assertEquals("Ya llegamos", read("Foto del perfil de Noticias de San Dionisio",
            "Noticias de San Dionisio", "Ya llegamos"))
    }

    @Test fun prefersTextToDescriptionsAndLongLabels() {
        val body = "Me gusta leer un buen libro cada tarde"
        assertEquals(body, bestScreenText(listOf(
            ScreenNode("", "Abrir la historia de una persona con un nombre muy largo"),
            ScreenNode("", "Imagen con una persona mirando al cielo desde el parque", true),
            ScreenNode("Extraordinariamente impresionante"),
            ScreenNode(body, "Descripción de menú con muchísimas palabras extra que no debe sustituir el texto"))))
    }

    @Test fun combinedAccessiblePost() {
        val description = "Página local · 2 h · Seguir\nHoy nos reunimos en la plaza de nuestra ciudad 🔥 #noticias… Ver más\nCalifica esta TRADUCCIÓN\nVer original"
        assertEquals("Hoy nos reunimos en la plaza de nuestra ciudad",
            bestScreenText(listOf(ScreenNode("", description))))
    }

    @Test fun rejectsInterfaceOnly() {
        assertEquals("", read("Historia no vista", "Historia vista", "Ver historia", "Open story",
            "Unseen story", "Califica esta traduccion", "PUBLICIDAD PAGADA POR Una Empresa",
            "Pagado por una empresa", "Patrocinado", "Sponsored", "Paid partnership with Empresa",
            "Rate this translation", "Siguiendo", "Mostrar más", "Ocultar", "MAS INFORMACION"))
    }

    @Test fun preservesOrdinarySpeech() {
        assertEquals("Me gusta compartir historias", read("Me gusta compartir historias"))
        assertEquals("Compartir", cleanTextForSpeech("Compartir"))
    }
}
