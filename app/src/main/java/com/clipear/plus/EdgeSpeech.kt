package com.clipear.plus

import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import okhttp3.*
import okio.ByteString
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

internal object EdgeSpeech {
    private const val URL = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"
    private const val TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private val client = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).build()
    private fun id() = UUID.randomUUID().toString().replace("-", "")
    private fun timestamp() = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())

    private fun request(): Request {
        val ticks = ((System.currentTimeMillis() / 1000 + 11644473600L) / 300) * 3000000000L
        val hash = EdgeVersion.header("$ticks$TOKEN".toByteArray())
        return Request.Builder().url("$URL?TrustedClientToken=$TOKEN&ConnectionId=${id()}" +
            "&Sec-MS-GEC=$hash&Sec-MS-GEC-Version=2-143.0.3650.75")
            .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0")
            .header("Cookie", "muid=${id().uppercase(Locale.US)};")
            .header("Accept-Language", "es-US,es;q=0.9").build()
    }

    internal fun catalog(): List<String> {
        val base = request()
        val url = base.url.newBuilder().encodedPath("/consumer/speech/synthesize/readaloud/voices/list")
            .removeAllQueryParameters("ConnectionId").build()
        client.newCall(base.newBuilder().url(url).build()).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val json = response.body?.string().orEmpty()
            return Regex("es-MX-[A-Za-z]+Neural").findAll(json).map { it.value }.distinct().toList()
        }
    }

    internal fun fullName(body: String, voice: String) = body.replaceFirst(
        "<voice name='$voice'>",
        "<voice name='Microsoft Server Speech Text to Speech Voice (${voice.take(5)}, ${voice.substring(6)})'>"
    )

    class Call {
        @Volatile private var alternate: Call? = null
        private val packets = Channel<ByteArray>(Channel.UNLIMITED)
        @Volatile private var socket: WebSocket? = null
        @Volatile private var cancelled = false

        fun cancel() {
            cancelled = true
            alternate?.cancel()
            socket?.cancel()
            packets.cancel()
        }

        suspend fun stream(c: Context, text: String, voice: String, emit: suspend (ByteArray) -> Unit) {
            check(!cancelled && Prefs.online(c))
            val body = EdgeProtocol.ssml(text, voice, Prefs.rate(c), Prefs.pitch(c))
            var started = false
            try {
                receive(body) { decode { started = true; emit(it) } }
            } catch (e: IOException) {
                if (started || cancelled || e.message != "Lectura incompleta") throw e
                currentCoroutineContext().ensureActive()
                val other = Call()
                alternate = other
                check(!cancelled && Prefs.online(c))
                try {
                    other.receive(fullName(body, voice)) { other.decode(emit) }
                } catch (failure: IOException) {
                    throw IOException("${EdgeProtocol.name(voice)} no disponible en Edge", failure)
                } finally {
                    alternate = null
                }
            }
        }

        internal suspend fun probe(body: String): ByteArray {
            val output = java.io.ByteArrayOutputStream()
            receive(body) {
                while (true) {
                    val packet = nextPacket() ?: break
                    output.write(packet)
                }
            }
            return output.toByteArray()
        }

        private suspend fun nextPacket(): ByteArray? {
            val result = withTimeoutOrNull(8000) { packets.receiveCatching() }
                ?: throw IOException("Tiempo de espera agotado")
            result.exceptionOrNull()?.let { throw it }
            return result.getOrNull()
        }

        private suspend fun receive(body: String, consume: suspend () -> Unit) {
            val listener = object : WebSocketListener() {
                private var size = 0
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val time = timestamp()
                    val config = """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"false"},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}"""
                    webSocket.send("X-Timestamp:$time\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n$config\r\n")
                    webSocket.send("X-RequestId:${id()}\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:${time}Z\r\nPath:ssml\r\n\r\n$body")
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.contains("Path:turn.end", true)) {
                        packets.close()
                        webSocket.close(1000, null)
                    }
                }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    try {
                        size += bytes.size
                        require(size <= 2000000)
                        val audio = EdgeProtocol.audio(bytes.toByteArray())
                        if (audio.isNotEmpty()) packets.trySend(audio)
                    } catch (e: Exception) {
                        packets.close(e)
                        webSocket.cancel()
                    }
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    packets.close(IOException(response?.let { "Edge HTTP ${it.code}" } ?: "Error de conexión", t))
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    packets.close(IOException("Lectura incompleta"))
                    webSocket.close(1000, null)
                }
            }
            try {
                socket = client.newWebSocket(request(), listener)
                check(!cancelled)
                consume()
            } finally {
                socket?.cancel()
                packets.cancel()
            }
        }

        private suspend fun decode(emit: suspend (ByteArray) -> Unit) {
            val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_MPEG)
            try {
                codec.configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_MPEG, 24000, 1), null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var samples = 0L
                var played = false
                suspend fun drain(wait: Long): Boolean {
                    val slot = codec.dequeueOutputBuffer(info, wait)
                    if (slot < 0) return false
                    val data = ByteArray(info.size)
                    if (data.isNotEmpty()) {
                        val out = requireNotNull(codec.getOutputBuffer(slot))
                        out.position(info.offset)
                        out.get(data)
                    }
                    codec.releaseOutputBuffer(slot, false)
                    if (data.isNotEmpty()) {
                        played = true
                        emit(data)
                    }
                    return (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                }
                suspend fun feed(frame: ByteArray?) {
                    var slot = codec.dequeueInputBuffer(1000)
                    var retries = 0
                    while (slot < 0) {
                        currentCoroutineContext().ensureActive()
                        check(++retries < 500)
                        drain(4000)
                        slot = codec.dequeueInputBuffer(1000)
                    }
                    if (frame != null) requireNotNull(codec.getInputBuffer(slot)).put(frame)
                    codec.queueInputBuffer(slot, 0, frame?.size ?: 0, samples * 1000000 / 24000,
                        if (frame == null) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    samples += 576
                    if (frame != null) drain(0)
                }
                val frames = EdgeProtocol.Frames()
                while (true) {
                    val data = nextPacket() ?: break
                    for (frame in frames.append(data)) feed(frame)
                }
                if (samples == 0L) throw IOException("Edge no devolvió audio MP3")
                feed(null)
                for (i in 0..300) {
                    currentCoroutineContext().ensureActive()
                    if (drain(5000)) break
                }
                check(played)
            } finally {
                codec.release()
            }
        }
    }
}
