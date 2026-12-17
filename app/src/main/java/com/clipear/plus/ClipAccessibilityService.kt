package com.clipear.plus

import android.accessibilityservice.AccessibilityService
import android.content.ClipboardManager
import android.content.SharedPreferences
import android.content.Context
import android.content.Intent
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

    private var dismissed = false
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pending: Runnable? = null
    private fun cancelPending() {
        pending?.let { handler.removeCallbacks(it) }
        pending = null
        bubble.cancelFocusRequest()
        ClipReaderActivity.invalidate()
    }
    private val clipboard by lazy { getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager }
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (ClipCleanup.isSelfClearing) return@OnPrimaryClipChangedListener
        val fg = foregroundPkg ?: return@OnPrimaryClipChangedListener
        if (!allowed(fg)) return@OnPrimaryClipChangedListener
        val current = runCatching { clipboard.primaryClip }.getOrNull()
        if (current != null && (current.itemCount == 0 || current.getItemAt(0).text.isNullOrBlank())) return@OnPrimaryClipChangedListener
        if (current == null && !runCatching { clipboard.hasPrimaryClip() }.getOrDefault(false)) return@OnPrimaryClipChangedListener
        copied(fg)
    }
    private val settings = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "enabled" || key == "apps") {
            if (!Prefs.isEnabled(this)) {
                dismissed = false
                cancelPending()
                bubble.hide()
                Playback.stop?.invoke()
            } else refreshBubble()
        }
    }

    internal fun dismissBubble() { dismissed = true; cancelPending() }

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
        Playback.onBubbleError = bubble::error
        Playback.listener = { bubble.playback(it) }
    }

    override fun onDestroy() {
        cancelPending()
        clipboard.removePrimaryClipChangedListener(clipListener)
        Prefs.observe(this, settings, false)
        Playback.onBubbleError = null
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
                cancelPending()
                foregroundPkg = null
                bubble.conceal()
            }
            return
        }
        val system = CopySignals.system(pkg)
        val className = e.className?.toString()
        if (system && CopySignals.panel(className)) return
        if (system && CopySignals.clipOverlay(className)) {
            foregroundPkg?.let { copied(it) }
            return
        }
        if (system && window && !e.text.any { COPY_NOTICE.matches(it.toString().trim().lowercase(Locale.ROOT)) }) return
        if (!system && isIme(pkg)) return
        val click = e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
        if (!system && (window || click) && foregroundPkg != pkg) {
            cancelPending()
            foregroundPkg = pkg
            dismissed = false
            refreshBubble()
        }
        val fg = foregroundPkg ?: return
        if (!system && pkg != fg) return

        val notice = (system && (e.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED ||
            e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)) ||
            e.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED ||
            e.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT
        fun matches(s: CharSequence?): Boolean {
            if (s == null || s.length !in 4..200) return false
            val label = s.toString().trim().lowercase(Locale.ROOT).trimEnd('.', '!')
            return when {
                click -> label in COPY_ACTIONS || CopySignals.copyButton(label)
                notice -> CopySignals.notice(label)
                else -> COPY_NOTICE.matches(label)
            }
        }
        if (!matches(e.contentDescription) && e.text.none { matches(it) }) return
        copied(fg)
    }

    private fun copied(fg: String) {
        if (dismissed || fg != foregroundPkg || !allowed(fg) || pending != null) return
        // Los dos detectores pueden avisar antes de que MIUI confirme la escritura.
        val action = Runnable {
            pending = null
            if (dismissed || fg != foregroundPkg || !allowed(fg)) return@Runnable
            bubble.show(fg)
            fun capture(): Boolean {
                if (dismissed || fg != foregroundPkg || !allowed(fg)) return true
                val clip = runCatching { clipboard.primaryClip }.getOrNull() ?: return false
                return ClipReaderActivity.dispatch(this, clip, false) { bubble.holdForCleanup() }
            }
            if (!capture()) bubble.requestClipboard(::capture) { read(fg, false) }
        }
        pending = action
        handler.postDelayed(action, CopySignals.SETTLE_MS)
    }

    private fun read(fg: String, tapped: Boolean) {
        if (fg != foregroundPkg || !allowed(fg)) return
        val i = Intent(this, ClipReaderActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_NO_ANIMATION or
                Intent.FLAG_ACTIVITY_NO_HISTORY or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        )
        i.putExtra("request", ClipReaderActivity.nextRequest())
        i.putExtra("source", fg).putExtra("tapped", tapped)
        try {
            startActivity(i)
        } catch (_: Exception) {
            Playback.report("No se pudo abrir el lector")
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
    }
}
