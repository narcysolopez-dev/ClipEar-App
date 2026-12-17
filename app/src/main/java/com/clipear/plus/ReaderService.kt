package com.clipear.plus

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import android.media.AudioTrack
import android.media.MediaPlayer
import java.io.File
import android.media.AudioAttributes
import android.media.AudioFormat

/**
 * ForegroundService que lee el texto con TextToSpeech nativo.
 * Vive solo mientras lee: al terminar (o al detener) se cierra con stopSelf().
 */
class ReaderService : Service(), TextToSpeech.OnInitListener {

    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var chunks: List<String> = emptyList()
    private var index = 0
    private var paused = false
    private var gen = 0 // invalida callbacks de lecturas anteriores

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> finishNow()
            ACTION_TOGGLE -> toggle()
            else -> {
                startFg()
                val text = cleanTextForSpeech(intent?.getStringExtra(EXTRA_TEXT).orEmpty())
                if (text.isBlank()) finishNow() else load(text)
            }
        }
        return START_NOT_STICKY
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var streamJob: Job? = null
    private val requests = mutableSetOf<EdgeSpeech.Call>()
    private var track: AudioTrack? = null
    private var online = false
    private var preparing = false
    private var google: CloudVoice? = null
    private var player: MediaPlayer? = null
    private var choice = ""

    private fun cancelAudio() {
        online = false
        preparing = false
        streamJob?.cancel()
        player?.release()
        player = null
        google = null
        requests.toList().forEach { it.cancel() }
        requests.clear()
        streamJob = null
        track?.let { audio ->
            runCatching { audio.pause(); audio.flush() }
            audio.release()
        }
        track = null
    }

    private fun load(text: String) {
        cancelAudio()
        Playback.replace = ::load
        Playback.stop = ::finishNow
        tts?.stop()
        val engine = Prefs.engine(this)
        google = if (engine == Prefs.GOOGLE) Prefs.googleVoice(this) else null
        online = engine != Prefs.LOCAL
        preparing = online
        choice = Prefs.edgeVoice(this)
        chunks = if (online) speechChunks(text) else split(text, 3000)
        index = 0
        paused = false
        gen++
        updateNotification()
        if (chunks.isEmpty()) { finishNow(); return }
        when (engine) {
            Prefs.EDGE -> playStream()
            Prefs.GOOGLE -> playGoogle(requireNotNull(google))
            else -> local()
        }
    }

    // Cola acotada por fragmento. Los productores WebSocket nunca bloquean el hilo de la interfaz.
    private fun CoroutineScope.requestPart(position: Int): Channel<ByteArray> {
        val pipe = Channel<ByteArray>(8)
        val task = EdgeSpeech.Call()
        requests.add(task)
        val text = chunks[position]
        val voice = choice
        launch {
            try {
                withContext(Dispatchers.IO) {
                    task.stream(applicationContext, text, voice) { pipe.send(it) }
                }
                pipe.close()
            } catch (e: Exception) {
                pipe.close(e)
            } finally {
                requests.remove(task)
            }
        }
        return pipe
    }

    // Solo se descarga un bloque adicional. El archivo se desvincula al abrir el descriptor.
    private fun playGoogle(voice: CloudVoice) {
        val parts = chunks
        streamJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                supervisorScope {
                    fun download(i: Int) = async(Dispatchers.IO) {
                        CloudApi.audio(applicationContext, voice, parts[i])
                    }
                    var pending = download(0)
                    for (i in parts.indices) {
                        ensureActive()
                        index = i
                        preparing = !pending.isCompleted
                        if (preparing) updateNotification()
                        val bytes = pending.await()
                        var owned: MediaPlayer? = null
                        try {
                            withContext(Dispatchers.IO) {
                                val tmp = File.createTempFile("clipear-", ".mp3", cacheDir)
                                try {
                                    tmp.writeBytes(bytes)
                                    ensureActive()
                                    val mp = MediaPlayer()
                                    owned = mp
                                    mp.setAudioAttributes(AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_MEDIA)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                                    tmp.inputStream().use { mp.setDataSource(it.fd) }
                                    mp.prepare()
                                } finally {
                                    tmp.delete()
                                }
                            }
                            val mp = checkNotNull(owned)
                            val done = CompletableDeferred<Unit>()
                            mp.setOnCompletionListener { done.complete(Unit) }
                            mp.setOnErrorListener { _, _, _ ->
                                done.completeExceptionally(java.io.IOException("MP3"))
                                true
                            }
                            player = mp
                            owned = null
                            preparing = false
                            if (!paused) mp.start()
                            updateNotification()
                            if (i < parts.lastIndex) pending = download(i + 1)
                            done.await()
                        } finally {
                            owned?.release()
                            if (isActive) {
                                player?.release()
                                player = null
                            }
                        }
                    }
                }
                finishNow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                fallback(CloudApi.reason(e))
            }
        }
        streamJob?.start()
    }

    private fun playStream() {
        streamJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                var pipe = requestPart(0)
                val rate = 24000
                val mono = AudioFormat.CHANNEL_OUT_MONO
                val pcm = AudioFormat.ENCODING_PCM_16BIT
                val audio = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(pcm).setChannelMask(mono)
                        .setSampleRate(rate).build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(maxOf(9600, AudioTrack.getMinBufferSize(rate, mono, pcm) * 3))
                    .build()
                track = audio
                var frames = 0L
                for (position in chunks.indices) {
                    index = position
                    var next: Channel<ByteArray>? = null
                    var first = true
                    for (bytes in pipe) {
                        var offset = 0
                        while (offset < bytes.size) {
                            ensureActive()
                            while (paused) delay(20)
                            val written = audio.write(bytes, offset, bytes.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                            check(written >= 0)
                            if (written == 0) { delay(8); continue }
                            offset += written
                            frames += written / 2
                            if (first) {
                                first = false
                                if (preparing) {
                                    audio.play()
                                    preparing = false
                                    android.widget.Toast.makeText(this@ReaderService,
                                        "Edge · " + EdgeProtocol.name(choice), android.widget.Toast.LENGTH_SHORT).show()
                                    updateNotification()
                                }
                                if (position < chunks.lastIndex) next = requestPart(position + 1)
                            }
                        }
                    }
                    check(!first)
                    next?.let { pipe = it }
                }
                drain(audio, frames)
                finishNow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                fallback(when (e) {
                    is java.io.IOException -> e.message ?: "Error de conexión"
                    is android.media.MediaCodec.CodecException -> "Error de decodificación"
                    else -> "Audio de Edge no disponible"
                })
            }
        }
        streamJob?.start()
    }

    private suspend fun drain(audio: AudioTrack, frames: Long) {
        var previous = -1
        var stalled = 0
        while (audio.playbackHeadPosition.toLong() < frames) {
            delay(12)
            val head = audio.playbackHeadPosition
            stalled = if (!paused && previous == head) stalled + 1 else 0
            if (stalled > 160) break
            previous = head
        }
    }

    private fun fallback(reason: String) {
        cancelAudio()
        updateNotification()
        android.widget.Toast.makeText(this, "Usando voz offline ($reason)", android.widget.Toast.LENGTH_SHORT).show()
        local()
    }

    private fun local() {
        if (tts == null) {
            tts = TextToSpeech(this, this)
        } else if (ready) {
            applySettings()
            if (!paused) speakFrom(index)
        }
    }

    override fun onInit(status: Int) {
        main.post { if (tts != null) initialized(status) }
    }

    private fun initialized(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            if (online) { tts?.shutdown(); tts = null; return }
            showError()
            finishNow()
            return
        }
        val t = tts ?: return
        ready = true
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val (g, i) = parse(utteranceId) ?: return
                main.post { if (g == gen) index = i }
            }

            override fun onDone(utteranceId: String?) = ended(utteranceId)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                val generation = parse(utteranceId)?.first ?: return
                main.post { if (gen == generation) { showError(); finishNow() } }
            }
        })
        if (online) return
        applySettings()
        if (!paused) speakFrom(index)
    }

    private fun ended(id: String?) {
        val (g, i) = parse(id) ?: return
        main.post { if (g == gen && i >= chunks.lastIndex && !paused) finishNow() }
    }

    private fun parse(id: String?): Pair<Int, Int>? {
        val p = id?.split(':') ?: return null
        if (p.size != 2) return null
        val g = p[0].toIntOrNull() ?: return null
        val i = p[1].toIntOrNull() ?: return null
        return g to i
    }

    private fun applySettings() { tts?.configureVoice(this) }

    private fun speakFrom(start: Int) {
        val t = tts ?: return
        if (start >= chunks.size) {
            finishNow()
            return
        }
        index = start
        paused = false
        for (i in start until chunks.size) {
            if (t.speak(
                chunks[i],
                if (i == start) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
                null,
                "$gen:$i"
            ) == TextToSpeech.ERROR) {
                showError()
                finishNow()
                return
            }
        }
        updateNotification()
    }

    private fun toggle() {
        if (chunks.isEmpty()) { finishNow(); return }
        paused = !paused
        if (online) {
            if (!preparing) {
                try {
                    if (google != null) {
                        if (paused) player?.pause() else player?.start()
                    } else if (paused) track?.pause() else track?.play()
                } catch (_: Exception) {
                    fallback("Error de reproducción")
                }
            }
        } else if (ready) {
            gen++
            if (paused) tts?.stop() else speakFrom(index)
        }
        updateNotification()
    }

    private fun showError() {
        android.widget.Toast.makeText(this, "No se pudo leer. Revisa el motor y los datos de voz.", android.widget.Toast.LENGTH_LONG).show()
    }

    private fun finishNow() {
        cancelAudio()
        chunks = emptyList()
        gen++
        tts?.let {
            it.stop()
            it.shutdown()
        }
        tts = null
        ready = false
        Playback.replace = null
        Playback.stop = null
        Playback.update(0)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        cancelAudio()
        scope.cancel()
        gen++
        tts?.stop()
        tts?.shutdown()
        tts = null
        Playback.replace = null
        Playback.stop = null
        Playback.update(0)
        super.onDestroy()
    }

    // ---- Notificación ----

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
            )
        }
        val toggleLabel = getString(if (paused) R.string.action_resume else R.string.action_pause)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(when {
                paused -> getString(R.string.notif_paused)
                online && preparing -> "Preparando audio…"
                google != null -> "Google Cloud · " + google?.name
                online -> "Edge · " + EdgeProtocol.name(choice)
                else -> "Voz offline · Español (EE. UU.)"
            })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .addAction(action(toggleLabel, ACTION_TOGGLE, 1))
            .addAction(action(getString(R.string.action_stop), ACTION_STOP, 2))
            .build()
    }

    private fun action(label: String, act: String, code: Int): Notification.Action {
        val pi = PendingIntent.getService(
            this, code,
            Intent(this, ReaderService::class.java).setAction(act),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat), label, pi).build()
    }

    private fun startFg() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun updateNotification() {
        Playback.update(if (paused) 2 else if (online && preparing) 3 else 1)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification())
    }

    /** Divide en trozos (por frases) para respetar el límite del motor TTS. */
    private fun split(text: String, max: Int): List<String> {
        val limit = minOf(max, TextToSpeech.getMaxSpeechInputLength() - 1)
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (s in text.split(Regex("(?<=[.!?…\\n])"))) {
            var part = s
            while (part.length > limit) {
                if (cur.isNotEmpty()) { out.add(cur.toString()); cur.setLength(0) }
                out.add(part.substring(0, limit))
                part = part.substring(limit)
            }
            if (cur.length + part.length > limit) {
                out.add(cur.toString())
                cur.setLength(0)
            }
            cur.append(part)
        }
        if (cur.isNotBlank()) out.add(cur.toString())
        return out.filter { it.isNotBlank() }
    }

    companion object {
        const val ACTION_READ = "com.clipear.plus.READ"
        const val ACTION_TOGGLE = "com.clipear.plus.TOGGLE"
        const val ACTION_STOP = "com.clipear.plus.STOP"
        const val EXTRA_TEXT = "text"
        private const val CHANNEL = "reading"
        private const val NOTIF_ID = 1
    }
}

internal fun android.speech.tts.Voice.pending() =
    features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true

internal fun TextToSpeech.offlineSpanish() = voices.orEmpty()
    .filter { it.locale.language == "es" && it.locale.country == "US" && !it.isNetworkConnectionRequired && !it.pending() }
    .sortedWith(compareBy({ !it.locale.country.equals("US", true) }, { it.name }))

internal fun TextToSpeech.configureVoice(context: Context) {
    setSpeechRate(Prefs.rate(context))
    setPitch(Prefs.pitch(context))
    val saved = Prefs.voice(context)
    val list = offlineSpanish()
    val selected = list.firstOrNull { it.locale.country == "US" && it.name == saved }
    if (selected != null && setVoice(selected) == TextToSpeech.SUCCESS) return
    for (v in list) if (setVoice(v) == TextToSpeech.SUCCESS) return
    if (setLanguage(Locale("es", "US")) < 0)
        android.widget.Toast.makeText(context, "Instala una voz en español de EE. UU. en Android.", android.widget.Toast.LENGTH_LONG).show()
}
