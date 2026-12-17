package com.clipear.plus

import org.json.JSONArray
import org.json.JSONObject

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

internal data class PcmBlock(val bytes: ByteArray, val rate: Int = 24000)

internal object GeminiProtocol {
    val voices = listOf("Orus", "Puck", "Charon", "Fenrir", "Enceladus", "Iapetus", "Algenib", "Alnilam")
    val labels = voices.map { if (it == "Orus") "Orus · Perfil Orion" else it }

    const val MODEL = "gemini-3.8-flash-tts"

    fun request(text: String, voice: String): String {
        require(voice in voices)
        val part = JSONObject().put("text", text)
        val content = JSONObject().put("role", "user").put("parts", JSONArray().put(part))
        val preset = JSONObject().put("voiceName", voice)
        val config = JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", preset))
        val generation = JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
            .put("speechConfig", config)
        return JSONObject().put("contents", JSONArray().put(content))
            .put("generationConfig", generation).toString()
    }

    private val frequency = Regex("""(?:^|;)\s*rate\s*=\s*(\d+)""", RegexOption.IGNORE_CASE)

    fun parse(json: String): PcmBlock {
        val parts = JSONObject(json).optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: error("Sin respuesta de audio")
        for (i in 0 until parts.length()) {
            val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
            val mime = inline.optString("mimeType").lowercase()
            if (!mime.startsWith("audio/")) continue
            val bytes = Base64.getMimeDecoder().decode(inline.getString("data"))
            if (bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF") return wav(bytes)
            require("l16" in mime || "pcm" in mime)
            val rate = frequency.find(mime)?.groupValues?.get(1)?.toInt() ?: 24000
            return checked(bytes, rate)
        }
        error("Sin datos de audio")
    }

    private fun checked(bytes: ByteArray, rate: Int): PcmBlock {
        require(rate in 8000..96000 && bytes.isNotEmpty() && bytes.size % 2 == 0)
        return PcmBlock(bytes, rate)
    }

    private fun wav(bytes: ByteArray): PcmBlock {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(buf.getInt(8) == 0x45564157)
        var offset = 12
        var rate = 0
        while (offset <= bytes.size - 8) {
            val tag = String(bytes, offset, 4, Charsets.US_ASCII)
            val length = buf.getInt(offset + 4)
            offset += 8
            require(length in 0..bytes.size - offset)
            when (tag) {
                "fmt " -> {
                    require(length >= 16 && buf.getShort(offset).toInt() == 1 &&
                        buf.getShort(offset + 2).toInt() == 1 && buf.getShort(offset + 14).toInt() == 16)
                    rate = buf.getInt(offset + 4)
                }
                "data" -> return checked(bytes.copyOfRange(offset, offset + length), rate)
            }
            offset += length + length % 2
        }
        error("WAV sin audio")
    }
}
