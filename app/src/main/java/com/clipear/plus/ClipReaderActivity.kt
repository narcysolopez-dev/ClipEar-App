package com.clipear.plus

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Activity transparente: toma foco un instante para poder leer el portapapeles
 * (Android 10+ solo lo permite a la app con foco), pasa el texto al servicio y se cierra.
 */
class ClipReaderActivity : Activity() {

    private var done = false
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
        readAndSpeak()
        finishQuiet()
    }

    private fun readAndSpeak() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = try {
            cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        } catch (_: Exception) {
            null
        }?.trim()
        if (text.isNullOrEmpty()) return

        // Debounce: no leer dos veces seguidas el mismo texto.
        val now = SystemClock.elapsedRealtime()
        if (text == lastText && now - lastTime < DEBOUNCE_MS) return
        lastText = text
        lastTime = now

        val i = Intent(this, ReaderService::class.java)
            .setAction(ReaderService.ACTION_READ)
            .putExtra(ReaderService.EXTRA_TEXT, text)
        try {
            startForegroundService(i)
        } catch (_: Exception) {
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

    private companion object {
        const val DEBOUNCE_MS = 15_000L
        var lastText: String? = null
        var lastTime = 0L
    }
}
