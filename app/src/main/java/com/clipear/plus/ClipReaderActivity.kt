package com.clipear.plus

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.os.SystemClock
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * Activity transparente: toma foco un instante para poder leer el portapapeles
 * (Android 10+ solo lo permite a la app con foco), pasa el texto al servicio y se cierra.
 */
class ClipReaderActivity : Activity() {

    private var done = false
    private val manual get() = intent.getBooleanExtra("manual", false)
    private var attempts = 0
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Si por algún motivo nunca recibe foco, se cierra sola.
        handler.postDelayed({ finishQuiet() }, 1200)
    }

    override fun onNewIntent(newIntent: Intent) {
        super.onNewIntent(newIntent)
        setIntent(newIntent)
        handler.removeCallbacksAndMessages(null)
        attempts = 0
        done = false
        handler.postDelayed({ finishQuiet() }, 1200)
        if (hasWindowFocus()) scheduleRead()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || done) return
        scheduleRead()
    }

    private fun scheduleRead() {
        done = true
        handler.post { readAndSpeak() }
    }

    private fun readAndSpeak() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val source = intent.getStringExtra("source")
        if (!manual && (source == null || !Prefs.isEnabled(this) || !Prefs.isAppEnabled(this, source))) {
            finishQuiet()
            return
        }
        val clip = try { cm.primaryClip } catch (_: SecurityException) { null }
        val tapped = intent.getBooleanExtra("tapped", false)
        if (!manual && intent.getLongExtra("request", -1L) != generation) {
            finishQuiet()
            return
        }
        var cleaning = false
        if (clip != null && dispatch(this, clip, manual || tapped, manual, { cleaning = true })) {
            if (cleaning) {
                handler.removeCallbacksAndMessages(null)
                handler.postDelayed({ finishQuiet() }, ClipCleanup.DELAY + 10L)
            } else finishQuiet()
            return
        }
        if (++attempts < 4 && hasWindowFocus()) handler.postDelayed({ readAndSpeak() }, 100)
        else {
            Playback.report("No se pudo leer el portapapeles")
            finishQuiet()
        }
    }

    private fun finishQuiet() {
        handler.removeCallbacksAndMessages(null)
        if (!isFinishing) {
            finish()
            overridePendingTransition(0, 0)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        private val recent = RecentCopy()
        private var generation = 0L
        fun nextRequest() = ++generation
        fun invalidate() { generation++ }

        // El servicio y la actividad pasan por la misma comparación en el hilo principal.
        fun dispatch(context: Context, clip: ClipData, explicit: Boolean, manual: Boolean = false, onCleanup: () -> Unit = {}): Boolean {
            if (clip.itemCount == 0) return false
            if (!manual && clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true) {
                if (explicit) android.widget.Toast.makeText(context, "Contenido protegido.", android.widget.Toast.LENGTH_SHORT).show()
                return true
            }
            val stamp = clip.description.timestamp
            if (!explicit && stamp > 0 && System.currentTimeMillis() - stamp !in 0L..3500L) return false
            val raw = clip.getItemAt(0).text?.toString() ?: return false
            if (raw.isBlank()) return false
            var submitted = false
            val handled = recent.accept(raw, stamp, SystemClock.elapsedRealtime(), explicit) { cleaned ->
                submitted = true
                val replace = Playback.replace
                if (replace != null) {
                    replace(cleaned)
                    true
                } else {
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
            if (handled && submitted && !manual) {
                ClipCleanup.schedule(context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager, clip)
                onCleanup()
            }
            return handled
        }
    }
}
