package com.clipear.plus

import android.content.Context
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
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build()
    }
    @Volatile private var call: Call? = null
    @Volatile private var cancelled = false
    fun cancel() {
        cancelled = true
        call?.cancel()
    }

    suspend fun stream(context: Context, text: String, voice: String, emit: suspend (PcmBlock) -> Unit) {
        val encrypted = Prefs.cipher(context) ?: throw Failure("Falta la clave de AI Studio")
        val token = GeminiKey.decrypt(encrypted)
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/${GeminiProtocol.MODEL}:generateContent")
            .header("x-goog-api-key", token)
            .header("Accept", "application/json")
            .post(GeminiProtocol.request(text, voice).toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        val active = http.newCall(request)
        call = active
        currentCoroutineContext().ensureActive()
        check(!cancelled)
        active.execute().use { response ->
            if (!response.isSuccessful) {
                val reason = when (response.code) {
                    400 -> "Solicitud inválida. Revisa la clave de AI Studio."
                    401, 403 -> "Clave sin acceso a Gemini."
                    429 -> "Cuota agotada. Intenta más tarde."
                    404 -> "Modelo no disponible."
                    else -> "Error de servicio."
                }
                throw Failure("HTTP ${response.code} · $reason")
            }
            val body = response.body?.string() ?: throw Failure("Respuesta vacía de Gemini")
            currentCoroutineContext().ensureActive()
            val pcm = try { GeminiProtocol.parse(body) } catch (e: Exception) {
                throw Failure("Audio no válido de Gemini (${e.javaClass.simpleName})")
            }
            emit(pcm)
        }
    }
}
