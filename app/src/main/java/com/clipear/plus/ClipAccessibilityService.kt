package com.clipear.plus

import android.accessibilityservice.AccessibilityService
import android.content.ClipboardManager
import android.content.SharedPreferences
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

    private var dismissed = false
    private var lastStamp = 0L
    private val clipboard by lazy { getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager }
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        val fg = foregroundPkg ?: return@OnPrimaryClipChangedListener
        if (!allowed(fg)) return@OnPrimaryClipChangedListener
        val clip = runCatching { clipboard.primaryClip }.getOrNull()
        if (clip != null) {
            if (clip.itemCount == 0 || clip.getItemAt(0).text.isNullOrBlank() ||
                clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true)
                return@OnPrimaryClipChangedListener
        }
        copied(fg, clip?.description?.timestamp ?: 0L)
    }
    private val settings = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "enabled" || key == "apps") {
            if (!Prefs.isEnabled(this)) {
                dismissed = false
                bubble.hide()
                Playback.stop?.invoke()
            } else refreshBubble()
        }
    }

    internal fun dismissBubble() { dismissed = true }

    private fun refreshBubble() {
        val pkg = foregroundPkg
        if (pkg != null && allowed(pkg) && !dismissed) bubble.show(pkg)
        else bubble.conceal()
    }

    private val bubble by lazy { Bubble(this, ::read) }

    override fun onServiceConnected() {
        super.onServiceConnected()
        clipboard.removePrimaryClipChangedListener(clipListener)
        clipboard.addPrimaryClipChangedListener(clipListener)
        Prefs.observe(this, settings, true)
        Playback.listener = { bubble.playback(it) }
    }

    override fun onDestroy() {
        clipboard.removePrimaryClipChangedListener(clipListener)
        Prefs.observe(this, settings, false)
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
            if (window && e.className?.toString() in setOf(MainActivity::class.java.name, AllowedAppsActivity::class.java.name)) {
                foregroundPkg = null
                bubble.conceal()
            }
            return
        }
        val system = pkg == SYSTEM_UI || pkg == "android" || pkg.startsWith("com.miui.")
        if (!system && isIme(pkg)) return
        val click = e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
        if (!system && (window || click) && foregroundPkg != pkg) {
            foregroundPkg = pkg
            dismissed = false
            lastTrigger = 0L
            refreshBubble()
        }
        val fg = foregroundPkg ?: return
        if (!system && pkg != fg) return
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED && !system) return
        val notice = (system && (e.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED ||
            e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)) ||
            e.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED ||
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
        copied(fg, 0L)
    }

    private fun copied(fg: String, stamp: Long) {
        if (fg != foregroundPkg || !allowed(fg)) return
        val now = SystemClock.elapsedRealtime()
        if (stamp != 0L && stamp == lastStamp) return
        val duplicate = now - lastTrigger < 650 && lastTrigger != 0L
        if (stamp != 0L) lastStamp = stamp
        if (duplicate) return
        lastTrigger = now
        dismissed = false
        Playback.stop?.invoke()
        bubble.show(fg)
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

    override fun onInterrupt() {}

    private companion object {
        val COPY_WORD = Regex("""\b(copiad[oa]s?|portapapeles|copied|clipboard)\b""")
        val COPY_ACTIONS = setOf("copiar", "copiar texto", "copy", "copy text")
        val COPY_NOTICE = Regex("""(?:(?:se ha |se )?copiad[oa](?: el texto)?|(?:el )?(?:texto|enlace|contenido|publicación|comentario) (?:se ha |se )?copiad[oa])(?: (?:al|en el|en) portapapeles)?|(?:text |link |content )?copied(?: to (?:the )?clipboard)?""")
        const val SYSTEM_UI = "com.android.systemui"
    }
}
