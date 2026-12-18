package com.clipear.plus

import android.media.*
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder

internal data class PcmBlock(val bytes: ByteArray, val rate: Int = 24000)

internal object CapCutProtocol {
    val voices = listOf("es_mx_002", "es_002")
    val labels = listOf("Masculina · México", "Masculina · España")
    fun chunks(text: String): List<String> {
        val result = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            val limit = minOf(text.length, start + 230)
            var end = limit
            if (limit < text.length) {
                val boundary = (limit downTo start + 1).firstOrNull {
                    text[it].isWhitespace() && text[it-1] in ".;:"
                }
                end = boundary ?: (limit downTo start + 1).firstOrNull { text[it].isWhitespace() } ?: limit
                if (text[end-1].isHighSurrogate()) end--
            }
            text.substring(start, end).trim().takeIf { it.isNotEmpty() }?.let { result.add(it) }
            start = end
            while (start < text.length && text[start].isWhitespace()) start++
        }
        return result
    }

    fun audio(body: String): ByteArray {
        val json = JSONObject(body)
        val data = json.optString("audioUrl").ifBlank { json.optString("data") }.ifBlank { json.optString("base64") }
        val bytes = Base64.getDecoder().decode(data.substringAfter("base64,").trim())
        require(bytes.size > 256 && (String(bytes, 0, 3, Charsets.US_ASCII) == "ID3" ||
            (bytes[0].toInt() == -1 && (bytes[1].toInt() and 224) == 224)))
        return bytes
    }
}

internal class CapCutStream : Mp3Speech {
    class Failure(val reason: String) : IOException(reason)
    private companion object {
        val client = OkHttpClient.Builder().followRedirects(false).callTimeout(8, TimeUnit.SECONDS).build()
        val mirrors = listOf("https://ottsy.weilbyte.dev/api/generation",
            "https://gesserit.co/api/tiktok-tts")
    }
    @Volatile private var stopped = false
    @Volatile private var call: Call? = null
    override fun cancel() { stopped = true; call?.cancel() }

    fun download(text: String, voice: String, status: (String) -> Unit = {}): ByteArray {
        require(voice in CapCutProtocol.voices)
        val errors = mutableListOf<String>()
        for (url in mirrors) {
            if (stopped) throw CancellationException()
            val body = JSONObject().put("text", text).put("voice", voice).toString()
            var target = url
            for (hop in 0..2) {
            val request = Request.Builder().url(target)
                .post(body.toRequestBody("application/json".toMediaType())).build()
            val active = client.newCall(request)
            call = active
            if (stopped) throw CancellationException()
            try {
                var next: HttpUrl? = null
                active.execute().use { response ->
                    if (response.code == 307 || response.code == 308) {
                        next = response.header("Location")?.let { request.url.resolve(it) }
                        status("redirect " + next?.host + " " + next?.encodedPath)
                        return@use
                    }
                    status("HTTP " + response.code)
                    if (response.isSuccessful) {
                        status("formato " + response.header("Content-Type"))
                        val source = requireNotNull(response.body).source()
                        require(!source.request(2_000_000L))
                        return CapCutProtocol.audio(source.readUtf8())
                    }
                    errors.add("HTTP " + response.code)
                }
                val dest = next ?: break
                if (!dest.isHttps || dest.host !in setOf(request.url.host, "ottsy.weilbyte.dev", "www.gesserit.co")) {
                    errors.add("Redirección no admitida")
                    break
                }
                target = dest.toString()
            } catch (e: Exception) { errors.add(e.javaClass.simpleName); break }
            }
        }
        throw Failure("Voz no disponible · " + errors.joinToString(" / "))
    }

    override fun mp3(text: String, voice: String) = download(text, voice)
}

internal interface Mp3Speech {
    fun cancel()
    fun mp3(text: String, voice: String): ByteArray

    suspend fun stream(text: String, voice: String, emit: suspend (PcmBlock) -> Unit) {
        val bytes = mp3(text, voice)
        currentCoroutineContext().ensureActive()
        val source = object : MediaDataSource() {
            override fun getSize() = bytes.size.toLong()
            override fun close() {}
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (position < 0 || position >= bytes.size) return -1
                val start = position.toInt()
                val length = minOf(bytes.size - start, size)
                bytes.copyInto(buffer, offset, start, start + length)
                return length
            }
        }
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(source)
            val format = extractor.getTrackFormat(0)
            require(format.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_MPEG)
            extractor.selectTrack(0)
            val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_MPEG)
            try {
                decoder.configure(format, null, null, 0)
                decoder.start()
                val info = MediaCodec.BufferInfo()
                val output = ByteArrayOutputStream()
                var done = false
                var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val deadline = System.nanoTime() + 10_000_000_000L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    check(System.nanoTime() < deadline && output.size() < 8000000)
                    val input = if (done) -1 else decoder.dequeueInputBuffer(1000)
                    if (input >= 0) {
                        val size = extractor.readSampleData(decoder.getInputBuffer(input)!!, 0)
                        done = size < 0
                        decoder.queueInputBuffer(input, 0, maxOf(size, 0), maxOf(0L, extractor.sampleTime),
                            if (done) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        if (!done) extractor.advance()
                    }
                    val slot = decoder.dequeueOutputBuffer(info, 1000)
                    if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        rate = decoder.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = decoder.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    if (slot < 0) continue
                    if (info.size > 0) {
                        require(channels in 1..2)
                        val buffer = decoder.getOutputBuffer(slot)!!.order(ByteOrder.LITTLE_ENDIAN)
                        repeat(info.size / (2 * channels)) {
                            val sample = if (channels == 1) buffer.short.toInt() else (buffer.short + buffer.short) / 2
                            output.write(sample)
                            output.write(sample shr 8)
                        }
                    }
                    decoder.releaseOutputBuffer(slot, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
                require(output.size() > 0)
                emit(PcmBlock(output.toByteArray(), rate))
            } finally { decoder.release() }
        } finally { extractor.release() }
    }
}
