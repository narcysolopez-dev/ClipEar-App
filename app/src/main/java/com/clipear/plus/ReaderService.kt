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
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import android.media.AudioTrack
import android.media.AudioAttributes
import android.media.AudioFormat

/**
 * ForegroundService que lee el texto con TextToSpeech nativo.
 * Mantiene la sesión lista mientras el lector esté habilitado.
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

    private var fallback: Bubble? = null
    private val settings = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "enabled" && !Prefs.isEnabled(this)) finishNow()
        if (key?.startsWith("bubble_") == true) fallback?.refreshStyle()
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        Prefs.observe(this, settings, true)
    }

    private fun showFallback() {
        if (ClipAccessibilityService.connected != null || !android.provider.Settings.canDrawOverlays(this)) return
        val panel = fallback ?: Bubble(this) { _, _ ->
            runCatching {
                startActivity(Intent(this, ClipReaderActivity::class.java)
                    .putExtra("manual", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { Playback.report("No se pudo abrir el lector") }
        }.also { fallback = it }
        Playback.listener = panel::playback
        Playback.onBubbleError = panel::error
        panel.show(packageName)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_READY, null -> {
                if (!Prefs.isEnabled(this)) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                startFg()
                if (intent?.getBooleanExtra("show", false) == true) showFallback()
            }
            ACTION_STOP -> finishNow()
            ACTION_TOGGLE -> toggle()
            else -> {
                startFg()
                val text = cleanSpeechLines(intent?.getStringExtra(EXTRA_TEXT).orEmpty())
                if (text.isBlank()) finishNow() else startReading(text)
            }
        }
        return START_STICKY
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var streamJob: Job? = null
    private val requests = mutableSetOf<EdgeSpeech.Call>()
    private var track: AudioTrack? = null
    private var online = false
    private var preparing = false
    private var kokoro = false
    private val kokoroRequests = mutableSetOf<Kokoro>()
    private var capcut = false
    private val capRequests = mutableSetOf<CapCutStream>()
    private fun voiceLabel() = if (kokoro) "Kokoro · " + choice.removePrefix("em_") else if (capcut) "CapCut / TikTok" else "Edge · " + EdgeProtocol.name(choice)
    private var choice = ""

    private var translation: Job? = null
    private var translating = false

    private fun cancelAudio() {
        translation?.cancel()
        translation = null
        translating = false
        online = false
        preparing = false
        streamJob?.cancel()
        kokoro = false
        kokoroRequests.toList().forEach { runCatching { it.cancel() } }
        kokoroRequests.clear()
        capcut = false
        capRequests.toList().forEach { runCatching { it.cancel() } }
        capRequests.clear()
        requests.toList().forEach { runCatching { it.cancel() } }
        requests.clear()
        streamJob = null
        track?.let { audio ->
            runCatching { audio.pause(); audio.flush() }
            runCatching { audio.release() }
        }
        track = null
    }

    private fun startReading(text: String) {
        Playback.retry = null
        cancelAudio()
        Playback.replace = ::startReading
        Playback.stop = ::finishNow
        tts?.stop()
        val cleaned = cleanSpeechLines(text)
        if (cleaned.isBlank()) { finishNow(); return }
        val engine = Prefs.engine(this)
        gen++
        index = 0
        paused = false
        chunks = listOf(cleaned)
        translating = true
        updateNotification()
        translation = scope.launch {
            val result = try {
                withContext(Dispatchers.Default) { spanishSpeech(cleaned) }
            } catch (e: Exception) {
                ensureActive()
                cleaned
            }
            ensureActive()
            while (paused) delay(40)
            translating = false
            if (result.isBlank()) finishNow() else synthesize(result, engine)
        }
    }

    private fun synthesize(text: String, engine: Int) {
        kokoro = engine == Prefs.KOKORO
        capcut = engine == Prefs.CAPCUT
        online = engine != Prefs.LOCAL
        preparing = online
        choice = if (kokoro) Prefs.kokoroVoice(this) else if (capcut) Prefs.capcutVoice(this) else Prefs.edgeVoice(this)
        chunks = if (kokoro || capcut) CapCutProtocol.chunks(text) else if (online) speechChunks(text) else split(text, 3000)
        index = 0
        paused = false
        gen++
        updateNotification()
        if (chunks.isEmpty()) { finishNow(); return }
        when (engine) {
            Prefs.EDGE -> playStream()
            Prefs.CAPCUT, Prefs.KOKORO -> playStream()
            else -> local()
        }
    }

    // Cola acotada por fragmento. Los productores WebSocket nunca bloquean el hilo de la interfaz.
    private fun CoroutineScope.requestPart(position: Int): Channel<PcmBlock> {
        val pipe = Channel<PcmBlock>(8)
        val ko = if (kokoro) Kokoro().also { kokoroRequests.add(it) } else null
        val task = if (capcut || kokoro) null else EdgeSpeech.Call().also { requests.add(it) }
        val cap = if (capcut) CapCutStream().also { capRequests.add(it) } else null
        val text = chunks[position]
        val voice = choice
        launch {
            try {
                withContext(Dispatchers.IO) {
                    if (ko != null) pipe.send(ko.speak(text, voice))
                    else if (cap != null) cap.stream(text, voice) { pipe.send(it) }
                    else requireNotNull(task).stream(applicationContext, text, voice) { pipe.send(PcmBlock(it)) }
                }
                pipe.close()
            } catch (e: Exception) {
                pipe.close(e)
            } finally {
                task?.let { requests.remove(it) }
                ko?.let { kokoroRequests.remove(it) }
                cap?.let { capRequests.remove(it) }
            }
        }
        return pipe
    }

    private fun playStream() {
        streamJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                var pipe = requestPart(0)
                var initial: PcmBlock? = pipe.receive()
                val rate = requireNotNull(initial).rate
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
                    var next: Channel<PcmBlock>? = null
                    var first = true
                    while (true) {
                        // Si la cola se vacía, mantener la misma sesión hasta recibir más PCM.
                        val block = initial ?: run {
                        val readyBytes = pipe.tryReceive()
                        val packet = if (readyBytes.isSuccess || readyBytes.isClosed) readyBytes else {
                            val waiting = launch {
                                while (paused || audio.playbackHeadPosition.toLong() < frames) delay(25)
                                if (!preparing) {
                                    preparing = true
                                    updateNotification()
                                }
                            }
                            try { pipe.receiveCatching() } finally { waiting.cancel() }
                        }
                        packet.exceptionOrNull()?.let { throw it }
                        packet.getOrNull()
                        } ?: break
                        initial = null
                        check(block.rate == rate)
                        val bytes = block.bytes
                        var offset = 0
                        while (offset < bytes.size) {
                            ensureActive()
                            while (paused) delay(20)
                            val written = audio.write(bytes, offset, bytes.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                            check(written >= 0)
                            if (written == 0) { delay(8); continue }
                            offset += written
                            frames += written / 2
                            if (preparing) {
                                if (audio.playState != AudioTrack.PLAYSTATE_PLAYING) audio.play()
                                preparing = false
                                if ((capcut || kokoro) && position == 0 && first) runCatching {
                                    audio.playbackParams = android.media.PlaybackParams()
                                        .setSpeed(Prefs.rate(this@ReaderService)).setPitch(Prefs.pitch(this@ReaderService))
                                }
                                updateNotification()
                            }
                            if (first) {
                                first = false
                                if (position < chunks.lastIndex) next = requestPart(position + 1)
                            }
                        }
                    }
                    check(!first)
                    next?.let { pipe = it }
                }
                drain(audio, frames)
                finishNow()
            } catch (e: TimeoutCancellationException) {
                ensureActive()
                endWithError("Tiempo de espera agotado")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                endWithError(if (kokoro) {
                    android.util.Log.e("ClipEarKokoro", e.javaClass.simpleName + " " + (e as? Kokoro.Failure)?.message.orEmpty())
                    "Kokoro no disponible. Reintenta."
                } else when (e) {
                    is CapCutStream.Failure -> e.reason
                    is java.io.IOException -> if (capcut) "Error de conexión con CapCut (${e.javaClass.simpleName})" else e.message ?: "Error de conexión"
                    is android.media.MediaCodec.CodecException -> "Error de decodificación"
                    else -> if (capcut) "Audio de CapCut no disponible" else "Audio de Edge no disponible"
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

    private fun endWithError(reason: String) {
        android.util.Log.e(if (kokoro) "ClipEarKokoro" else if (capcut) "ClipEarCapCut" else "ClipEar", reason)
        val pendingText = chunks.drop(index).joinToString("\n")
        gen++
        cancelAudio()
        paused = false
        chunks = emptyList()
        Playback.retry = { startReading(pendingText) }
        Playback.update(0)
        runCatching { updateNotification() }
            .onFailure { android.util.Log.w("ClipEar", "No se pudo actualizar la notificación") }
        Playback.report(reason)
    }

    private fun local() {
        if (tts == null) {
            tts = TextToSpeech(this, this)
        } else if (ready) {
            if (applySettings() && !paused) speakFrom(index)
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
        if (applySettings() && !paused) speakFrom(index)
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

    private fun applySettings(): Boolean {
        if (tts?.configureVoice(this) == true) return true
        endWithError("No hay una voz del sistema compatible.")
        return false
    }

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
        if (chunks.isEmpty()) { Playback.retry?.invoke(); return }
        paused = !paused
        if (translating) { updateNotification(); return }
        if (online) {
            if (!preparing) {
                try {
                    if (paused) track?.pause() else track?.play()
                } catch (_: Exception) {
                    endWithError("Error de reproducción")
                    return
                }
            }
        } else if (ready) {
            gen++
            if (paused) tts?.stop() else speakFrom(index)
        }
        updateNotification()
    }

    private fun showError() {
        android.util.Log.w("ClipEar", "No se pudo iniciar la síntesis local")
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
        Playback.retry = null
        Playback.replace = null
        Playback.stop = null
        Playback.update(0)
        paused = false
        if (Prefs.isEnabled(this)) {
            startFg()
            return
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        Prefs.observe(this, settings, false)
        if (instance === this) {
            releaseFallback()
            instance = null
        }
        cancelAudio()
        scope.cancel()
        gen++
        tts?.stop()
        tts?.shutdown()
        tts = null
        Playback.retry = null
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
        val toggleLabel = if (Playback.retry != null) "Reintentar" else getString(if (paused) R.string.action_resume else R.string.action_pause)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(when {
                chunks.isEmpty() -> "Listo para leer"
                paused -> getString(R.string.notif_paused)
                translating || online && preparing -> "Preparando audio…"
                online -> voiceLabel()
                else -> "Voz del sistema · Español"
            })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .apply {
                if (chunks.isNotEmpty() || Playback.retry != null) {
                    addAction(action(toggleLabel, ACTION_TOGGLE, 1))
                    addAction(action(getString(R.string.action_stop), ACTION_STOP, 2))
                }
            }
            .build()
    }

    private fun action(label: String, act: String, code: Int): Notification.Action {
        val pi = PendingIntent.getService(
            this, code,
            Intent(this, ReaderService::class.java).setAction(act),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_notification), label, pi).build()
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
        Playback.update(if (chunks.isEmpty()) 0 else if (paused) 2 else if (translating || online && preparing) 3 else 1)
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
        private const val ACTION_READY = "com.clipear.plus.READY"
        private var instance: ReaderService? = null

        internal fun releaseFallback() {
            val reader = instance ?: return
            reader.fallback?.hide() ?: return
            reader.fallback = null
            Playback.listener = null
            Playback.onBubbleError = null
        }

        internal fun ensureActive(context: Context, show: Boolean = false) {
            if (!Prefs.isEnabled(context)) return
            if (show) ClipAccessibilityService.connected?.activate()
            instance?.let {
                if (show) it.showFallback()
                return
            }
            try {
                context.startForegroundService(Intent(context, ReaderService::class.java)
                    .setAction(ACTION_READY).putExtra("show", show))
            } catch (e: RuntimeException) {
                android.util.Log.w("ClipEar", "Inicio en primer plano", e)
            }
        }

        fun startReading(context: Context, cleaned: String): Boolean {
            if (cleaned.isBlank()) return false
            return Playback.replace?.let {
                it(cleaned)
                true
            } ?: run {
                val intent = Intent(context, ReaderService::class.java)
                    .setAction(ReaderService.ACTION_READ)
                    .putExtra(ReaderService.EXTRA_TEXT, cleaned)
                try {
                    val started = context.startForegroundService(intent) != null
                    if (started) Playback.update(3)
                    started
                } catch (e: RuntimeException) {
                    android.util.Log.w("ClipEar", "Inicio del lector: " + e.javaClass.simpleName)
                    false
                }
            }
        }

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

internal fun TextToSpeech.spanishVoices() = voices.orEmpty()
    .filter { it.locale.language == "es" && !it.pending() }
    .associateBy { it.name }

internal fun TextToSpeech.configureVoice(context: Context): Boolean {
    val available = spanishVoices()
    val options = systemVoices(available.keys)
    val saved = Prefs.voice(context)
    val selected = options.preferred(saved) ?: return false
    for (candidate in listOf(selected) + options.filterNot { it == selected }) {
        if (setVoice(available.getValue(candidate.name)) != TextToSpeech.SUCCESS) continue
        if (candidate.name != saved) Prefs.setVoice(context, candidate.name)
        setSpeechRate(systemSpeechRate(Prefs.rate(context)))
        setPitch(Prefs.pitch(context))
        return true
    }
    return false
}
