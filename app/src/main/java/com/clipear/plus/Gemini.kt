package com.clipear.plus

import android.content.Context
import android.media.MediaPlayer
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import android.media.MediaDataSource
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object Gemini {
    val names = listOf("Orion (perfil de Orus)", "Puck", "Charon", "Kore", "Fenrir", "Aoede")
    private const val ALIAS = "clipear.gemini"
    private const val ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/interactions"

    @Synchronized private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return generator.generateKey()
    }

    fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    }

    private fun request(text: String, choice: String): String {
        val orion = choice == names.first()
        val style = if (orion) "Warm, steady, clear narration in US Spanish." else "Natural US Spanish."
        val part = JSONObject().put("type", "text").put("text", text)
            .put("annotations", JSONArray().put(JSONObject().put("type", "speech_metadata").put("style", style)))
        val user = JSONObject().put("type", "user_input").put("content", JSONArray().put(part))
        val speech = JSONObject().put("voice", if (orion) "Orus" else choice)
        return JSONObject().put("model", "gemini-3.8-flash-tts").put("store", false)
            .put("input", JSONArray().put(user))
            .put("response_format", JSONObject().put("type", "audio"))
            .put("generation_config", JSONObject().put("speech_config", JSONArray().put(speech))).toString()
    }

    private fun audio(response: String): ByteArray {
        val steps = JSONObject(response).getJSONArray("steps")
        for (i in steps.length() - 1 downTo 0) {
            val step = steps.getJSONObject(i)
            if (step.optString("type") != "model_output") continue
            val content = step.getJSONArray("content")
            for (j in 0 until content.length()) {
                val part = content.getJSONObject(j)
                if (part.optString("type") == "audio") return Base64.decode(part.getString("data"), Base64.DEFAULT)
            }
        }
        error("Sin audio")
    }

    class Call {
        @Volatile private var connection: HttpURLConnection? = null
        @Volatile private var cancelled = false
        fun cancel() {
            cancelled = true
            connection?.let { Thread { runCatching { it.disconnect() } }.start() }
        }

        fun fetch(c: Context, text: String, voice: String): MediaPlayer {
            check(!cancelled && Prefs.online(c))
            val token = decrypt(requireNotNull(Prefs.secret(c)))
            val http = URL(ENDPOINT).openConnection() as HttpURLConnection
            connection = http
            val wav = try {
                check(!cancelled)
                http.requestMethod = "POST"
                http.instanceFollowRedirects = false
                http.connectTimeout = 8000
                http.readTimeout = 30000
                http.doOutput = true
                http.setRequestProperty("Content-Type", "application/json")
                http.setRequestProperty("x-goog-api-key", token)
                http.outputStream.use { it.write(request(text, voice).toByteArray()) }
                check(http.responseCode in 200..299)
                val body = http.inputStream.bufferedReader().use { reader ->
                    val out = StringBuilder()
                    val buffer = CharArray(8192)
                    while (true) {
                        val n = reader.read(buffer)
                        if (n < 0) break
                        check(!cancelled && out.length + n <= 6_000_000)
                        out.append(buffer, 0, n)
                    }
                    out.toString()
                }
                audio(body)
            } finally {
                connection = null
                http.disconnect()
            }
            check(!cancelled && wav.size > 44)
            val player = MediaPlayer()
            try {
                player.setDataSource(object : MediaDataSource() {
                    override fun getSize() = wav.size.toLong()
                    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                        if (size == 0) return 0
                        if (position < 0 || position >= wav.size) return -1
                        val start = position.toInt()
                        val count = minOf(size, wav.size - start)
                        wav.copyInto(buffer, offset, start, start + count)
                        return count
                    }
                    override fun close() {}
                })
                player.prepare()
                check(!cancelled)
                return player
            } catch (e: Exception) {
                player.release()
                throw e
            }
        }
    }
}
