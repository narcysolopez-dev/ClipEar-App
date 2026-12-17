package com.clipear.plus

import org.json.JSONArray
import org.json.JSONObject

internal object GeminiProtocol {
    val voices = listOf("Orus", "Puck", "Charon", "Fenrir", "Enceladus", "Iapetus", "Algenib", "Alnilam")
    val labels = voices.map { if (it == "Orus") "Orus · Perfil Orion" else it }

    fun request(text: String, voice: String): String {
        require(voice in voices)
        val style = if (voice == "Orus") "Warm, clear, steady narration in US Spanish." else "Natural US Spanish."
        val meta = JSONObject().put("type", "speech_metadata").put("style", style)
        val part = JSONObject().put("type", "text").put("text", text)
            .put("annotations", JSONArray().put(meta))
        val input = JSONObject().put("type", "user_input").put("content", JSONArray().put(part))
        val speech = JSONArray().put(JSONObject().put("voice", voice))
        return JSONObject().put("model", "gemini-3.8-flash-tts")
            .put("input", JSONArray().put(input)).put("store", false).put("stream", true)
            .put("response_format", JSONObject().put("type", "audio").put("mime_type", "audio/l16").put("sample_rate", 24000))
            .put("generation_config", JSONObject().put("speech_config", speech)).toString()
    }

    fun data(line: String): String? {
        if (!line.startsWith("data:")) return null
        val payload = line.substring(5).trim()
        if (payload.isEmpty() || payload == "[DONE]") return null
        val event = JSONObject(payload)
        when (event.optString("event_type")) {
            "error", "interaction.failed" -> error("Error de generación")
            "step.delta" -> {
                val delta = event.optJSONObject("delta") ?: return null
                if (delta.optString("type") == "audio") return delta.optString("data").takeIf { it.isNotBlank() }
            }
        }
        return null
    }
}