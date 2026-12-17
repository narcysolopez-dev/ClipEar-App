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

    private fun load(text: String) {
        chunks = split(text, 3000)
        index = 0
        paused = false
        gen++
        updateNotification()
        if (tts == null) {
            tts = TextToSpeech(this, this)
        } else if (ready) {
            applySettings()
            speakFrom(0)
        }
    }

    override fun onInit(status: Int) {
        main.post { if (tts != null) initialized(status) }
    }

    private fun initialized(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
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
        applySettings()
        if (!paused) speakFrom(0)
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
        val t = tts ?: return
        if (!ready) return
        if (paused) {
            gen++
            speakFrom(index)
        } else {
            paused = true
            gen++
            t.stop()
            updateNotification()
        }
    }

    private fun showError() {
        android.widget.Toast.makeText(this, "No se pudo leer. Revisa el motor y los datos de voz.", android.widget.Toast.LENGTH_LONG).show()
    }

    private fun finishNow() {
        gen++
        tts?.let {
            it.stop()
            it.shutdown()
        }
        tts = null
        ready = false
        Playback.update(0)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        tts?.let {
            it.stop()
            it.shutdown()
        }
        tts = null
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
            .setContentText(getString(if (paused) R.string.notif_paused else R.string.notif_reading))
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
        Playback.update(if (paused) 2 else 1)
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

internal fun TextToSpeech.configureVoice(context: Context) {
    setSpeechRate(Prefs.rate(context))
    setPitch(Prefs.pitch(context))
    val key = Prefs.voice(context)
    if (key.startsWith("lang:")) {
        if (setLanguage(Locale.forLanguageTag(key.substring(5))) >= 0) return
    } else if (key.isNotEmpty()) {
        val selected = voices?.firstOrNull { it.name == key }
        if (selected != null && setVoice(selected) == TextToSpeech.SUCCESS && !selected.pending()) return
    }
    if (!Prefs.hasVoice(context) && setLanguage(Locale("es")) >= 0) return
    if (setLanguage(Locale.getDefault()) < 0 && setLanguage(Locale("es")) < 0)
        defaultVoice?.let { setVoice(it) }
}
