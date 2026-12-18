package com.clipear.plus

import org.junit.Assert.*
import org.junit.Test

class SpanishVoiceTest {
    private val names = listOf("es-us-x-esd", "es-us-x-esf", "es-es-x-eed", "es-es-x-eef")
    private val ids = names.map { "$it-local" } + names.map { "$it-network" }
    private val excluded = listOf("es-US-language", "es-ES-language", "es-us-x-esc-local",
        "es-us-x-sfb-network", "es-es-x-eea-local", "es-es-x-eec-network", "es-mx-other")

    @Test fun catalog() {
        val voices = systemVoices(ids.reversed() + excluded + ids)
        assertEquals(ids, voices.map { it.name })
        assertEquals(listOf("Luis (EE. UU. · Local)", "Mateo (EE. UU. · Local)",
            "Carlos (España · Local)", "Pablo (España · Local)", "Luis (EE. UU. · Online)",
            "Mateo (EE. UU. · Online)", "Carlos (España · Online)", "Pablo (España · Online)"),
            voices.map { it.label })
    }

    @Test fun selection() {
        val voices = systemVoices(ids)
        for (id in ids) assertEquals(id, voices.preferred(id)?.name)
        for (id in excluded + "") assertEquals(ids.first(), voices.preferred(id)?.name)
        assertEquals(ids[1], systemVoices(ids.drop(1)).preferred(ids.first())?.name)
        assertNull(systemVoices(excluded).preferred(""))
    }

    @Test fun speed() {
        assertEquals(0.85f, systemSpeechRate(1f), 0.0001f)
        assertEquals(0.5f, systemSpeechRate(0.5f), 0.0001f)
        assertEquals(1.7f, systemSpeechRate(2f), 0.0001f)
    }
}
