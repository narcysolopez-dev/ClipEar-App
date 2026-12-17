package com.clipear.plus

import android.app.Activity
import android.content.ClipboardManager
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

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || done) return
        done = true
        handler.postDelayed({ readAndSpeak() }, if (manual) 0L else 120L)
    }

    private fun readAndSpeak() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val source = intent.getStringExtra("source")
        if (!manual && (source == null || !Prefs.isEnabled(this) || !Prefs.isAppEnabled(this, source))) {
            finishQuiet()
            return
        }
        val clip = try { cm.primaryClip } catch (_: SecurityException) { null }
        val stamp = clip?.description?.timestamp ?: 0L
        val tapped = intent.getBooleanExtra("tapped", false)
        val sensitive = clip?.description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim()
        if (sensitive && !manual) {
            if (tapped) android.widget.Toast.makeText(this, "Contenido protegido.", android.widget.Toast.LENGTH_SHORT).show()
            finishQuiet()
            return
        }
        if (text.isNullOrEmpty() || (!manual && !tapped && System.currentTimeMillis() - stamp !in 0L..3500L)) {
            if (++attempts < 4 && hasWindowFocus()) handler.postDelayed({ readAndSpeak() }, 130)
            else {
                if (manual || tapped) android.widget.Toast.makeText(this, "No hay texto en el portapapeles.", android.widget.Toast.LENGTH_SHORT).show()
                finishQuiet()
            }
            return
        }
        if (!manual && !tapped && stamp == lastStamp) { finishQuiet(); return }
        val i = Intent(this, ReaderService::class.java)
            .setAction(ReaderService.ACTION_READ)
            .putExtra(ReaderService.EXTRA_TEXT, text)
        try {
            if (startForegroundService(i) != null) lastStamp = stamp
        } catch (_: Exception) {
            android.widget.Toast.makeText(this, "No se pudo iniciar la lectura.", android.widget.Toast.LENGTH_SHORT).show()
        }
        finishQuiet()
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

    private companion object {
        var lastStamp = 0L
    }
}
