package com.clipear.plus

import android.accessibilityservice.AccessibilityService
import android.content.ClipboardManager
import android.content.SharedPreferences
import android.content.Context
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import java.util.Locale
import kotlinx.coroutines.*

/**
 * Detecta la app en primer plano y los avisos de "texto copiado".
 * Solo actúa si la app está en la lista blanca.
 */
class ClipAccessibilityService : AccessibilityService() {

    private val session = BubbleSession()
    private val foregroundPkg get() = session.current
    private var overview = false
    private val verifyReturn = Runnable {
        val pkg = activePackage() ?: return@Runnable
        if (overview && allowed(pkg)) enterApp(pkg)
    }
    private var imePkgs: Set<String>? = null

    private val dismissed get() = session.dismissed
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pending: Runnable? = null
    private val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var screenJob: Job? = null

    internal fun readScreen() {
        val pkg = foregroundPkg ?: return
        if (dismissed || !allowed(pkg)) return
        cancelPending()
        screenJob = screenScope.launch {
            val text = try {
                withContext(Dispatchers.IO) {
                    rootInActiveWindow?.let { visibleText(it, pkg) }.orEmpty()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                ""
            }
            if (pkg != foregroundPkg || dismissed || !allowed(pkg)) return@launch
            if (text.isBlank()) bubble.error("Sin texto visible para leer")
            else if (!ReaderService.startReading(this@ClipAccessibilityService, text))
                bubble.error("No se pudo iniciar la lectura")
        }
    }

    private fun cancelPending() {
        screenJob?.cancel()
        pending?.let { handler.removeCallbacks(it) }
        pending = null
        ClipReaderActivity.invalidate()
    }
    private val clipboard by lazy { getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager }
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (ClipCleanup.isSelfClearing) return@OnPrimaryClipChangedListener
        val fg = foregroundPkg ?: return@OnPrimaryClipChangedListener
        if (!allowed(fg)) return@OnPrimaryClipChangedListener
        if (runCatching { clipboard.hasPrimaryClip() }.getOrNull() == false) return@OnPrimaryClipChangedListener
        copied(fg)
    }
    private val settings = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key?.startsWith("bubble_") == true) bubble.refreshStyle()
        if (key == "enabled" || key == "apps") {
            if (!Prefs.isEnabled(this)) {
                session.reset()
                cancelPending()
                bubble.hide()
                Playback.stop?.invoke()
            } else if (key == "enabled") activate()
            else refreshBubble()
        }
    }

    internal fun dismissBubble() { session.dismiss(); cancelPending() }

    internal fun activate() {
        session.reset()
        overview = false
        handler.removeCallbacks(verifyReturn)
        if (Prefs.isEnabled(this)) bubble.show(foregroundPkg ?: packageName)
    }

    private fun refreshBubble() {
        val pkg = foregroundPkg ?: return
        if (allowed(pkg) && !dismissed && !overview) bubble.show(pkg)
    }

    private fun enterApp(pkg: String) {
        handler.removeCallbacks(verifyReturn)
        overview = false
        if (foregroundPkg != pkg) cancelPending()
        session.enter(pkg)
        refreshBubble()
        if (allowed(pkg)) ReaderService.ensureActive(this)
    }

    private val bubble by lazy { Bubble(this, ::read) }

    override fun onServiceConnected() {
        super.onServiceConnected()
        connected?.takeIf { it !== this }?.disconnect()
        connected = this
        ReaderService.releaseFallback()
        clipboard.removePrimaryClipChangedListener(clipListener)
        clipboard.addPrimaryClipChangedListener(clipListener)
        Prefs.observe(this, settings, true)
        Playback.onBubbleError = bubble::error
        Playback.listener = { bubble.playback(it) }
        val active = activePackage()
        if (active != null && allowed(active)) enterApp(active)
        else if (active == packageName && Prefs.isEnabled(this)) activate()
        else if (active != null && CopySignals.homeOrRecents(active, null)) home()
        if (Prefs.isEnabled(this)) ReaderService.ensureActive(this)
    }

    private fun disconnect() {
        handler.removeCallbacks(verifyReturn)
        cancelPending()
        clipboard.removePrimaryClipChangedListener(clipListener)
        Prefs.observe(this, settings, false)
        if (connected === this) {
            connected = null
            Playback.onBubbleError = null
            Playback.listener = null
        }
        bubble.hide()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        screenScope.cancel()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun activePackage(): String? = runCatching {
        rootInActiveWindow?.let { root ->
            try { root.packageName?.toString() } finally { root.recycle() }
        }
    }.getOrNull()

    private fun allowed(pkg: String) = Prefs.isEnabled(this) && Prefs.isAppEnabled(this, pkg)

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val pkg = e.packageName?.toString() ?: return
        val window = e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        if (pkg == packageName) return
        val system = CopySignals.system(pkg)
        val className = e.className?.toString()
        if (window && !session.acceptsWindow(pkg, className)) return
        if (window && CopySignals.homeOrRecents(pkg, className)) {
            home()
            if (className?.contains("Recents", true) != true &&
                className?.contains("Overview", true) != true) {
                handler.postDelayed(verifyReturn, 300)
            }
            return
        }
        if (system && CopySignals.clipOverlay(className)) {
            foregroundPkg?.let { copied(it) }
            return
        }
        if (system && window && !e.text.any { COPY_NOTICE.matches(it.toString().trim().lowercase(Locale.ROOT)) }) return
        if (!system && isIme(pkg)) return
        val click = e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
        if (window && !system) {
            if (overview) {
                val root = activePackage()
                if (allowed(pkg) || root == pkg) enterApp(pkg)
                else if (root != null && allowed(root)) enterApp(root)
                else {
                    handler.removeCallbacks(verifyReturn)
                    handler.postDelayed(verifyReturn, 180)
                }
            } else enterApp(pkg)
        }
        val fg = foregroundPkg ?: return
        if ((!system && pkg != fg) || dismissed || !allowed(fg)) return

        val content = e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        val notification = e.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED
        fun matches(s: CharSequence?): Boolean {
            if (s == null || s.length < 4) return false
            val label = s.toString().trim()
            return when {
                click || notification -> CopySignals.trigger(label)
                content || e.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT ||
                    (system && e.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) ->
                    label.length <= 200 && CopySignals.notice(label)
                else -> COPY_NOTICE.matches(label.lowercase(Locale.ROOT))
            }
        }
        if (!matches(e.contentDescription) && e.text.none { matches(it) }) {
            if ((!click && !content && !notification) || system) return
            val node = e.source ?: return
            try {
                if (!matches(node.text) && !matches(node.contentDescription)) return
            } finally {
                @Suppress("DEPRECATION")
                node.recycle()
            }
        }
        copied(fg)
    }

    private fun home() {
        cancelPending()
        session.enter(null)
        overview = true
        bubble.conceal()
        handler.removeCallbacks(verifyReturn)
    }

    private fun copied(fg: String) {
        if (ClipCleanup.isSelfClearing || dismissed || fg != foregroundPkg || !allowed(fg)) return
        pending?.let { handler.removeCallbacks(it) }
        screenJob?.cancel()
        // Los dos detectores pueden avisar antes de que MIUI confirme la escritura.
        val action = Runnable {
            pending = null
            if (dismissed || fg != foregroundPkg || !allowed(fg)) return@Runnable
            if (activePackage() != fg) return@Runnable
            read(fg, false)
        }
        pending = action
        handler.postDelayed(action, CopySignals.SETTLE_MS)
    }

    private fun read(fg: String, tapped: Boolean) {
        if (tapped && (fg != foregroundPkg || !allowed(fg) || activePackage() != fg)) {
            runCatching {
                startActivity(Intent(this, ClipReaderActivity::class.java)
                    .putExtra("manual", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { Playback.report("No se pudo abrir el lector") }
            return
        }
        if (fg != foregroundPkg || !allowed(fg)) return
        val i = Intent(this, ClipboardTrampolineActivity::class.java).addFlags(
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

    companion object {
        internal var connected: ClipAccessibilityService? = null
            private set
        val COPY_NOTICE = Regex("""(?:(?:se ha |se )?copiad[oa](?: el texto)?|(?:el )?(?:texto|enlace|contenido|publicación|comentario) (?:se ha |se )?copiad[oa])(?: (?:al|en el|en) portapapeles)?|(?:text |link |content )?copied(?: to (?:the )?clipboard)?""")
    }
}
