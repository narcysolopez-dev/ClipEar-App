package com.clipear.plus

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

internal class StreamElements : Mp3Speech {
    class Failure(message: String) : IOException(message)
    companion object {
        val voices = listOf("Miguel", "Enrique")
        private val client = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS).followSslRedirects(false).build()

        fun chunks(text: String): List<String> {
            val result = mutableListOf<String>()
            var start = 0
            while (start < text.length) {
                val limit = minOf(start + 280, text.length)
                var end = limit
                if (limit < text.length) {
                    end = (limit downTo start + 120).firstOrNull {
                        text[it - 1] in ".,;:\n"
                    } ?: (limit downTo start + 1).firstOrNull { text[it].isWhitespace() } ?: limit
                    if (text[end - 1].isHighSurrogate()) end--
                }
                text.substring(start, end).trim().takeIf { it.isNotEmpty() }?.let { result.add(it) }
                start = end
                while (start < text.length && text[start].isWhitespace()) start++
            }
            return result
        }

        fun request(text: String, voice: String): Request {
            require(voice in voices && text.length in 1..280)
            val url = "https://api.streamelements.com/kappa/v2/speech".toHttpUrl().newBuilder()
                .addQueryParameter("voice", voice).addQueryParameter("text", text).build()
            return Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36")
                .header("Accept", "audio/mpeg, */*").build()
        }
    }

    @Volatile private var cancelled = false
    @Volatile private var call: Call? = null
    override fun cancel() {
        cancelled = true
        call?.cancel()
    }

    override fun mp3(text: String, voice: String): ByteArray {
        val active = client.newCall(request(text, voice))
        call = active
        if (cancelled) throw CancellationException()
        active.execute().use { response ->
            if (response.code != 200) throw Failure("StreamElements · HTTP ${response.code}")
            val source = response.body?.source() ?: throw Failure("StreamElements sin audio")
            if (source.request(2_000_000L)) throw Failure("Audio demasiado grande")
            val bytes = source.readByteArray()
            if (bytes.size < 256 || !(String(bytes, 0, 3, Charsets.US_ASCII) == "ID3" ||
                (bytes[0].toInt() == -1 && bytes[1].toInt() and 224 == 224))) {
                throw Failure("StreamElements · MP3 inválido")
            }
            return bytes
        }
    }
}
