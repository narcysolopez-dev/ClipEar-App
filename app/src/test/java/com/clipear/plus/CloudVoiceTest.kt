package com.clipear.plus

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CloudVoiceTest {
    @Test fun filteredCatalogAndQuality() {
        val list = CloudVoice.parse(JSONObject("""{"voices":[
            {"name":"es-MX-Standard-B","ssmlGender":"MALE","languageCodes":["es-MX"]},
            {"name":"es-US-Wavenet-B","ssmlGender":"MALE","languageCodes":["es-US"]},
            {"name":"es-US-Neural2-B","ssmlGender":"MALE","languageCodes":["es-US"]},
            {"name":"es-AR-Studio-X","ssmlGender":"MALE","languageCodes":["en-US","es-AR"]},
            {"name":"es-US-Chirp3-HD-X","ssmlGender":"MALE","languageCodes":["es-US"]},
            {"name":"es-US-Standard-A","ssmlGender":"FEMALE","languageCodes":["es-US"]},
            {"name":"es-ES-Standard-B","ssmlGender":"MALE","languageCodes":["es-ES"]}
        ]}"""))
        assertEquals(listOf("es-AR-Studio-X","es-US-Chirp3-HD-X","es-US-Neural2-B",
            "es-US-Wavenet-B","es-MX-Standard-B"), list.map { it.name })
        assertEquals("es-AR", list.first().code)
        for (voice in list) {
            val request = voice.body("Prueba", 1.25f, 2f)
            val config = request.getJSONObject("audioConfig")
            assertEquals("MP3", config.getString("audioEncoding"))
            assertEquals(voice.name, request.getJSONObject("voice").getString("name"))
            assertEquals(voice in list.drop(2), config.has("pitch"))
            assertEquals(voice in list.drop(2), config.has("speakingRate"))
        }
        assertEquals(12.0, CloudVoice.base.first().body("a",1f,2f)
            .getJSONObject("audioConfig").getDouble("pitch"), 0.001)
    }
}