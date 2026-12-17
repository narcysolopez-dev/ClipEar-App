package com.clipear.plus

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal object CloudApi {
    private val client = OkHttpClient.Builder().followRedirects(false)
        .connectTimeout(6, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build()
    private class Failure(val reason: String) : IOException()
    fun reason(e: Exception) = (e as? Failure)?.reason ?: "Google Cloud no disponible. Revisa la conexión."

    private suspend fun request(c: Context, route: String, body: JSONObject? = null): JSONObject {
        val secret = Prefs.cipher(c) ?: throw Failure("Falta la API Key de Google Cloud")
        val key = try { CloudKey.decrypt(secret) } catch (_: Exception) {
            throw Failure("Vuelve a guardar la API Key de Google Cloud")
        }
        val url = "https://texttospeech.googleapis.com/v1/$route".toHttpUrl().newBuilder()
            .addQueryParameter("key", key).build()
        val builder = Request.Builder().url(url)
        if (body != null) builder.post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(builder.build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { continuation.resumeWithException(e) }
                override fun onResponse(call: Call, response: Response) {
                    val json = try {
                        response.use {
                            if (!it.isSuccessful) throw Failure(when (it.code) {
                                400, 401, 403 -> "Google Cloud rechazó la solicitud. Revisa la clave, la API y la voz."
                                429 -> "Cuota de Google Cloud agotada"
                                else -> "Error de Google Cloud (${it.code})"
                            })
                            JSONObject(requireNotNull(it.body).string())
                        }
                    } catch (e: Exception) {
                        continuation.resumeWithException(e)
                        return
                    }
                    continuation.resume(json)
                }
            })
        }
    }

    suspend fun voices(c: Context) = withContext(Dispatchers.IO) { CloudVoice.parse(request(c, "voices")) }
    suspend fun audio(c: Context, voice: CloudVoice, text: String): ByteArray {
        val body = voice.body(text, Prefs.rate(c), Prefs.pitch(c))
        return Base64.decode(request(c, "text:synthesize", body).getString("audioContent"), Base64.DEFAULT)
            .also { check(it.isNotEmpty()) }
    }
}