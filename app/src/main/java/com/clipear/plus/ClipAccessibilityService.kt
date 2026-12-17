package com.clipear.plus

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import java.util.Locale

/**
 * Detecta la app en primer plano y los avisos de "texto copiado".
 * Solo actúa si la app está en la lista blanca.
 */
class ClipAccessibilityService : AccessibilityService() {

    private var foregroundPkg: String? = null
    private var imePkgs: Set<String>? = null
    private var lastTrigger = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val pkg = e.packageName?.toString() ?: return
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> trackForeground(pkg, e)
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> onNotification(e)
        }
    }

    private fun trackForeground(pkg: String, e: AccessibilityEvent) {
        if (pkg == SYSTEM_UI || isIme(pkg)) return
        if (pkg == packageName) {
            // La Activity transparente de lectura no cuenta como "primer plano";
            // la pantalla de ajustes de ClipEar sí (desactiva la detección).
            if (e.className?.toString() != ClipReaderActivity::class.java.name) foregroundPkg = null
            return
        }
        foregroundPkg = pkg
    }

    private fun onNotification(e: AccessibilityEvent) {
        val fg = foregroundPkg ?: return
        if (!Prefs.isEnabled(this) || !Prefs.isAppEnabled(this, fg)) return
        val sb = StringBuilder()
        e.text?.forEach { sb.append(it).append(' ') }
        if (!looksLikeCopy(sb.toString())) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastTrigger < 1500) return
        lastTrigger = now

        val i = Intent(this, ClipReaderActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_NO_ANIMATION or
                Intent.FLAG_ACTIVITY_NO_HISTORY or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        )
        try {
            startActivity(i)
        } catch (_: Exception) {
        }
    }

    private fun looksLikeCopy(raw: String): Boolean {
        val t = raw.lowercase(Locale.ROOT)
        if (t.isBlank()) return false
        return t.contains("portapapeles") ||
            t.contains("clipboard") ||
            t.contains("área de transferencia") ||
            t.contains("area de transferencia") ||
            t.contains("texto copiado") ||
            t.contains("copiado") ||
            t.contains("copied") ||
            t.contains("copiada")
    }

    private fun isIme(pkg: String): Boolean {
        var s = imePkgs
        if (s == null) {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            s = imm.inputMethodList.map { it.packageName }.toSet()
            imePkgs = s
        }
        return s.contains(pkg)
    }

    override fun onInterrupt() {}

    private companion object {
        const val SYSTEM_UI = "com.android.systemui"
    }
}
