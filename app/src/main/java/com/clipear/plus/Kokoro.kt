package com.clipear.plus

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

internal class Kokoro {
    class Failure(message: String) : IOException(message)
    companion object {
        val voices = listOf("em_alex", "em_santa")
        private val spaces = listOf("leonelhs-kokoro-tts-spanish", "igortamara-kokoro-es-tts")
        private val http = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS).followRedirects(false).build()

        fun wav(bytes: ByteArray): PcmBlock {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(bytes.size >= 44 && b.getInt(0) == 0x46464952 && b.getInt(8) == 0x45564157)
            var offset = 12
            var rate = 0
            while (offset <= bytes.size - 8) {
                val tag = b.getInt(offset)
                val size = b.getInt(offset + 4)
                offset += 8
                require(size in 0..bytes.size - offset)
                when (tag) {
                    0x20746d66 -> {
                        require(size >= 16 && b.getShort(offset).toInt() == 1 &&
                            b.getShort(offset + 2).toInt() == 1 && b.getShort(offset + 14).toInt() == 16)
                        rate = b.getInt(offset + 4)
                    }
                    0x61746164 -> {
                        require(rate == 24000 && size > 0 && size % 2 == 0)
                        return PcmBlock(bytes.copyOfRange(offset, offset + size), rate)
                    }
                }
                offset += size + size % 2
            }
            throw Failure("WAV vacío")
        }
    }

    @Volatile private var active: Call? = null
    @Volatile private var stopped = false
    fun cancel() { stopped = true; active?.cancel() }

    private fun <T> request(req: Request, read: (okio.BufferedSource) -> T): T {
        val call = http.newCall(req)
        active = call
        if (stopped) throw CancellationException()
        call.execute().use { response ->
            if (response.code != 200) throw Failure("HTTP " + response.code)
            return read(requireNotNull(response.body).source())
        }
    }

    fun speak(text: String, voice: String, report: (String) -> Unit = {}): PcmBlock {
        require(voice in voices)
        val errors = mutableListOf<String>()
        for (space in spaces) {
            val base = "https://$space.hf.space/gradio_api"
            val api = "$base/call/predict"
            var stage = "POST"
            try {
                val payload = JSONObject().put("data", JSONArray().put(text).put(voice).put(1.0))
                val post = Request.Builder().url(api).post(payload.toString()
                    .toRequestBody("application/json".toMediaType())).build()
                val id = request(post) { JSONObject(it.readUtf8()).getString("event_id") }
                require(id.matches(Regex("[a-zA-Z0-9_-]+")))
                stage = "cola"
                val file = request(Request.Builder().url("$api/$id").build()) { input ->
                    var event = ""
                    var result: JSONObject? = null
                    while (result == null) {
                        val line = input.readUtf8LineStrict(65536)
                        if (line.startsWith("event:")) event = line.substringAfter(':').trim()
                        if (event == "error") throw Failure("Error Gradio")
                        if (event == "complete" && line.startsWith("data:"))
                            result = JSONArray(line.substringAfter(':').trim()).getJSONObject(0)
                    }
                    requireNotNull(result)
                }
                stage = "WAV"
                val url = file.optString("url").takeIf { it.startsWith("https://") }
                    ?: "$base/file=" + file.getString("path")
                require(url.toHttpUrl().host == "$space.hf.space")
                val block = request(Request.Builder().url(url).build()) {
                    require(!it.request(8000000L))
                    wav(it.readByteArray())
                }
                report("$space HTTP 200 WAV ${block.rate} Hz ${block.bytes.size} bytes PCM")
                return block
            } catch (e: Exception) {
                if (stopped) throw CancellationException()
                val detail = "$space $stage " + if (e is Failure) e.message else e.javaClass.simpleName
                report(detail)
                errors.add(detail)
            }
        }
        throw Failure(errors.joinToString())
    }
}
