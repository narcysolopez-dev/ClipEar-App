package com.clipear.plus

import android.content.Context
import android.util.Base64
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class GeminiStream {
    class Failure(val reason: String) : IOException(reason)
    private companion object {
        val http = OkHttpClient.Builder().followRedirects(false)
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    }
    @Volatile private var call: Call? = null
    @Volatile private var cancelled = false
    fun cancel() {
        cancelled = true
        call?.cancel()
    }

    suspend fun stream(context: Context, text: String, voice: String, emit: suspend (ByteArray) -> Unit) {
        val encrypted = Prefs.cipher(context) ?: throw Failure("Falta la clave de AI Studio")
        val token = GeminiKey.decrypt(encrypted)
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/interactions")
            .header("x-goog-api-key", token)
            .header("Accept", "text/event-stream")
            .post(GeminiProtocol.request(text, voice).toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        val active = http.newCall(request)
        call = active
        currentCoroutineContext().ensureActive()
        check(!cancelled)
        active.execute().use { response ->
            if (!response.isSuccessful) throw Failure(when (response.code) {
                401, 403 -> "Revisa la clave y los permisos de AI Studio"
                429 -> "Cuota de Gemini agotada"
                else -> "Gemini HTTP ${response.code}"
            })
            val source = requireNotNull(response.body).source()
            var received = 0
            var carry: Byte? = null
            while (!cancelled) {
                currentCoroutineContext().ensureActive()
                val line = source.readUtf8Line() ?: break
                if (line.trim() == "data: [DONE]") break
                val encoded = GeminiProtocol.data(line) ?: continue
                val decoded = Base64.decode(encoded, Base64.DEFAULT)
                val pcm = carry?.let { byteArrayOf(it) + decoded } ?: decoded
                val even = pcm.size and -2
                carry = if (even == pcm.size) null else pcm.last()
                if (even > 0) {
                    received += even
                    check(received <= 6_000_000)
                    emit(if (even == pcm.size) pcm else pcm.copyOf(even))
                }
            }
            if (received == 0) throw Failure("Gemini no devolvió audio")
        }
    }
}