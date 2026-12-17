package com.clipear.plus

import org.json.JSONObject
import kotlin.math.log2

data class CloudVoice(val name: String, val code: String) {
    private val rank get() = when {
        name.contains("Chirp3", true) || name.contains("Studio", true) -> 0
        name.contains("Neural2", true) -> 1
        name.contains("WaveNet", true) -> 2
        name.contains("Standard", true) -> 3
        else -> 4
    }
    val adjustable get() = rank in 1..3

    fun body(text: String, rate: Float, pitch: Float): JSONObject {
        val audio = JSONObject().put("audioEncoding", "MP3")
        if (adjustable) {
            audio.put("speakingRate", rate.toDouble().coerceIn(0.25, 2.0))
            audio.put("pitch", (12 * log2(pitch.toDouble())).coerceIn(-20.0, 20.0))
        }
        return JSONObject()
            .put("input", JSONObject().put("text", text))
            .put("voice", JSONObject().put("name", name).put("languageCode", code))
            .put("audioConfig", audio)
    }

    companion object {
        val base = listOf("Neural2", "Wavenet", "Standard").map { CloudVoice("es-US-$it-B", "es-US") }
        private val allowed = listOf("es-US", "es-MX", "es-AR")
        fun parse(json: JSONObject): List<CloudVoice> {
            val entries = json.optJSONArray("voices") ?: return emptyList()
            val result = mutableListOf<CloudVoice>()
            for (i in 0 until entries.length()) {
                val item = entries.getJSONObject(i)
                if (item.optString("ssmlGender") != "MALE") continue
                val languages = item.optJSONArray("languageCodes") ?: continue
                val name = item.optString("name")
                val codes = (0 until languages.length()).map { languages.getString(it) }.filter { it in allowed }
                val code = codes.firstOrNull { name.startsWith("$it-") } ?: codes.firstOrNull() ?: continue
                if (name.isNotBlank()) result.add(CloudVoice(name, code))
            }
            return result.distinctBy { it.name }.sortedWith(compareBy({ it.rank }, { it.name }))
        }
    }
}