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
        val system = pkg == SYSTEM_UI || pkg == "android"
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && !system)
            trackForeground(pkg, e)
        if (pkg == packageName || (!system && isIme(pkg))) return
        if (e.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED && e.parcelableData is android.app.Notification) return
        val click = e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
        fun matches(s: CharSequence?): Boolean {
            if (s == null || s.length !in 4..100) return false
            val label = s.toString().trim().lowercase(Locale.ROOT).trimEnd('.', '!')
            return if (click) label in COPY_ACTIONS else COPY_NOTICE.matches(label)
        }
        if (!matches(e.contentDescription) && e.text.none { matches(it) }) return
        val fg = if (system) foregroundPkg ?: return else pkg
        if (click && !system) foregroundPkg = pkg
        trigger(fg)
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

    private fun trigger(fg: String) {
        if (!Prefs.isEnabled(this) || !Prefs.isAppEnabled(this, fg)) return
        val now = SystemClock.elapsedRealtime()
        if (lastTrigger != 0L && now - lastTrigger < 650) return
        lastTrigger = now

        val i = Intent(this, ClipReaderActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_NO_ANIMATION or
                Intent.FLAG_ACTIVITY_NO_HISTORY or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        )
        i.putExtra("source", fg)
        try {
            startActivity(i)
        } catch (_: Exception) {
        }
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
        val COPY_ACTIONS = setOf("copiar", "copiar texto", "copy", "copy text")
        val COPY_NOTICE = Regex("""(?:(?:se ha |se )?copiad[oa](?: el texto)?|(?:el )?(?:texto|enlace|contenido|publicación|comentario) (?:se ha |se )?copiad[oa])(?: (?:al|en el|en) portapapeles)?|(?:text |link |content )?copied(?: to (?:the )?clipboard)?""")
        const val SYSTEM_UI = "com.android.systemui"
    }
}
