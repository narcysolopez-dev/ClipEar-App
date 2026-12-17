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
                val text = intent?.getStringExtra(EXTRA_TEXT)
                if (text.isNullOrBlank()) finishNow() else load(text)
            }
        }
        return START_NOT_STICKY
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var download: Job? = null
    private var queued: android.media.MediaPlayer? = null
    private var failedAhead = false
    private var call: Gemini.Call? = null
    private var player: android.media.MediaPlayer? = null
    private var online = false
    private var choice = ""

    private fun cancelAudio() {
        call?.cancel()
        call = null
        download?.cancel()
        download = null
        queued?.release()
        queued = null
        failedAhead = false
        player?.release()
        player = null
        online = false
    }

    private fun load(text: String) {
        cancelAudio()
        Playback.stop = ::finishNow
        tts?.stop()
        online = Prefs.online(this)
        choice = Prefs.gemini(this)
        chunks = if (online) speechChunks(text) else split(text, 3000)
        index = 0
        paused = false
        gen++
        updateNotification()
        if (chunks.isEmpty()) { finishNow(); return }
        if (!online) local()
        else if (Prefs.secret(this) == null) fallback("Falta la clave de Gemini")
        else fetch()
    }

    // Una sola petición en curso. La identidad de la llamada invalida respuestas tardías.
    private fun fetch(target: Int = index) {
        if (call != null || target !in chunks.indices || !online) return
        val task = Gemini.Call()
        call = task
        val text = chunks[target]
        val voice = choice
        download = scope.launch {
            var owned: android.media.MediaPlayer? = null
            try {
                withContext(Dispatchers.IO) {
                    owned = task.fetch(applicationContext, text, voice)
                }
                if (call !== task) return@launch
                call = null
                val mp = checkNotNull(owned)
                owned = null
                if (target == index) activate(mp) else queued = mp
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (call === task) {
                    call = null
                    if (target == index) fallback("Gemini no disponible")
                    else failedAhead = true
                }
            } finally {
                owned?.release()
            }
        }
    }

    private fun activate(mp: android.media.MediaPlayer) {
        player = mp
        mp.setOnErrorListener { source, _, _ ->
            if (source === player) fallback("Error de audio")
            true
        }
        mp.setOnCompletionListener { done ->
            if (done === player) {
                player = null
                done.release()
                index++
                val next = queued
                queued = null
                when {
                    index >= chunks.size -> finishNow()
                    failedAhead -> fallback("Gemini no disponible")
                    next != null -> activate(next)
                    else -> { updateNotification(); fetch() }
                }
            }
        }
        if (!paused) startPlayer(mp)
        if (online) {
            updateNotification()
            if (!paused) fetch(index + 1)
        }
    }

    private fun startPlayer(mp: android.media.MediaPlayer) {
        try {
            mp.start()
            runCatching {
                mp.playbackParams = android.media.PlaybackParams()
                    .setSpeed(Prefs.rate(this)).setPitch(Prefs.pitch(this))
            }
        } catch (_: Exception) {
            fallback("Error de reproducción")
        }
    }

    private fun fallback(reason: String) {
        cancelAudio()
        updateNotification()
        android.widget.Toast.makeText(this, "$reason. Usando voz local.", android.widget.Toast.LENGTH_SHORT).show()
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
            val mp = player
            if (mp != null) {
                if (paused) runCatching { mp.pause() }.onFailure { fallback("Error al pausar") }
                else {
                    startPlayer(mp)
                    if (queued == null && !failedAhead) fetch(index + 1)
                }
            } else if (!paused && call == null) fetch()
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
                online && player == null -> "Generando audio con Gemini…"
                else -> getString(R.string.notif_reading)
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
        Playback.update(if (paused) 2 else if (online && player == null) 3 else 1)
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
    .filter { it.locale.language == "es" && !it.isNetworkConnectionRequired && !it.pending() }
    .sortedWith(compareBy({ !it.locale.country.equals("US", true) }, { it.name }))

internal fun TextToSpeech.configureVoice(context: Context) {
    setSpeechRate(Prefs.rate(context))
    setPitch(Prefs.pitch(context))
    val saved = Prefs.voice(context)
    val list = offlineSpanish()
    val selected = list.firstOrNull { it.locale.country == "US" && it.name == saved }
    if (selected != null && setVoice(selected) == TextToSpeech.SUCCESS) return
    for (v in list) if (setVoice(v) == TextToSpeech.SUCCESS) return
    if (setLanguage(Locale("es", "US")) < 0 && setLanguage(Locale("es")) < 0)
        android.widget.Toast.makeText(context, "Instala una voz en español en Android.", android.widget.Toast.LENGTH_LONG).show()
}
