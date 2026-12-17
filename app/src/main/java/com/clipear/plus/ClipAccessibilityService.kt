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

    private val bubble by lazy { Bubble(this, ::read) }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Playback.listener = { bubble.playback(it) }
    }

    override fun onDestroy() {
        Playback.listener = null
        bubble.hide()
        super.onDestroy()
    }

    private fun allowed(pkg: String) = Prefs.isEnabled(this) && Prefs.isAppEnabled(this, pkg)

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val pkg = e.packageName?.toString() ?: return
        val window = e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        if (pkg == packageName) {
            if (window && e.className?.toString() == MainActivity::class.java.name) {
                foregroundPkg = null
                bubble.hide()
            }
            return
        }
        val system = pkg == SYSTEM_UI || pkg == "android" || pkg.startsWith("com.miui.")
        if (!system && isIme(pkg)) return
        val click = e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
        if (!system && (window || click) && foregroundPkg != pkg) {
            foregroundPkg = pkg
            bubble.hide()
            if (allowed(pkg) && Prefs.pinned(this)) bubble.show(pkg, true)
        }
        val fg = foregroundPkg ?: return
        if (!system && pkg != fg) return
        val notice = e.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED ||
            e.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT
        fun matches(s: CharSequence?): Boolean {
            if (s == null || s.length !in 4..200) return false
            val label = s.toString().trim().lowercase(Locale.ROOT).trimEnd('.', '!')
            return when {
                click -> label in COPY_ACTIONS
                notice -> COPY_WORD.containsMatchIn(label)
                else -> COPY_NOTICE.matches(label)
            }
        }
        if (!matches(e.contentDescription) && e.text.none { matches(it) }) return
        if (!allowed(fg)) return
        val now = SystemClock.elapsedRealtime()
        if (lastTrigger != 0L && now - lastTrigger < 650) return
        lastTrigger = now
        Playback.stop?.invoke()
        bubble.show(fg, Prefs.pinned(this))
        if (Prefs.auto(this)) read(fg, false)
    }

    private fun read(fg: String, tapped: Boolean) {
        if (fg != foregroundPkg || !allowed(fg)) return
        val i = Intent(this, ClipReaderActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_NO_ANIMATION or
                Intent.FLAG_ACTIVITY_NO_HISTORY or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        )
        i.putExtra("source", fg).putExtra("tapped", tapped)
        try {
            startActivity(i)
        } catch (_: Exception) {
            android.widget.Toast.makeText(this, "No se pudo abrir el lector.", android.widget.Toast.LENGTH_SHORT).show()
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

    override fun onInterrupt() { bubble.hide() }

    private companion object {
        val COPY_WORD = Regex("""\b(copiad[oa]s?|portapapeles|copied|clipboard)\b""")
        val COPY_ACTIONS = setOf("copiar", "copiar texto", "copy", "copy text")
        val COPY_NOTICE = Regex("""(?:(?:se ha |se )?copiad[oa](?: el texto)?|(?:el )?(?:texto|enlace|contenido|publicación|comentario) (?:se ha |se )?copiad[oa])(?: (?:al|en el|en) portapapeles)?|(?:text |link |content )?copied(?: to (?:the )?clipboard)?""")
        const val SYSTEM_UI = "com.android.systemui"
    }
}
