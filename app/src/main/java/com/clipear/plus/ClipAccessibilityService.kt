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
    private var verifyExit: Runnable? = null
    private fun cancelVerification() {
        verifyExit?.let { handler.removeCallbacks(it) }
        verifyExit = null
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
    private var enablingOnEntry = false
    private val settings = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.K_SERVICE) {
            clipboard.removePrimaryClipChangedListener(clipListener)
            if (Prefs.serviceEnabled(this)) {
                clipboard.addPrimaryClipChangedListener(clipListener)
            } else {
                session.enter(null)
                cancelVerification()
                cancelPending()
                bubble.hide()
            }
            return@OnSharedPreferenceChangeListener
        }
        if (!Prefs.serviceEnabled(this)) return@OnSharedPreferenceChangeListener
        if (key == Prefs.K_ENABLED && enablingOnEntry) return@OnSharedPreferenceChangeListener
        if (key?.startsWith("bubble_") == true) bubble.refreshStyle()
        if (key == Prefs.K_ENABLED || key == "apps") {
            if (!Prefs.isEnabled(this)) {
                session.reset()
                cancelVerification()
                cancelPending()
                bubble.hide()
                Playback.stop?.invoke()
            } else {
                if (key == Prefs.K_ENABLED) session.reset()
                enterApp(activePackage())
            }
        }
    }

    internal fun dismissBubble() {
        session.dismiss()
        cancelPending()
        cancelVerification()
        bubble.hide()
    }

    private fun enterApp(pkg: String?) {
        cancelVerification()
        if (foregroundPkg != pkg) cancelPending()
        session.enter(pkg)
        val visible = session.visiblePackage(::allowed)
        if (visible == null) {
            bubble.hide()
            return
        }
        bubble.show(visible)
        ReaderService.ensureActive(this)
    }

    private fun selected(pkg: String) = Prefs.isAppEnabled(this, pkg)

    private fun confirmedWindow(pkg: String) {
        // La cortina y los cambios internos de la misma app no son una nueva entrada.
        if (shouldWakeReader(foregroundPkg, pkg, Prefs.isEnabled(this), Prefs.serviceEnabled(this), ::selected)) {
            // apply() notifica en el hilo principal antes de que la raíz se actualice.
            enablingOnEntry = true
            try {
                Prefs.setEnabled(this, true)
            } finally {
                enablingOnEntry = false
            }
        }
        enterApp(pkg)
    }

    private fun windowChanged(pkg: String) {
        cancelVerification()
        if (!session.needsRoot(pkg, ::selected)) {
            confirmedWindow(pkg)
            return
        }
        // No retirar la ventana por anuncios ni por una raíz temporalmente nula.
        if (session.confirmsChange(pkg, activePackage(), ::selected)) {
            confirmedWindow(pkg)
            return
        }
        // Al salir, Android puede publicar el evento antes de actualizar la raíz.
        verifyExit = Runnable {
            verifyExit = null
            if (session.confirmsChange(pkg, activePackage(), ::selected)) confirmedWindow(pkg)
        }.also { handler.postDelayed(it, 160) }
    }

    private val bubble by lazy { Bubble(this, ::read) }

    override fun onServiceConnected() {
        super.onServiceConnected()
        connected?.takeIf { it !== this }?.disconnect()
        connected = this
        clipboard.removePrimaryClipChangedListener(clipListener)
        if (Prefs.serviceEnabled(this)) clipboard.addPrimaryClipChangedListener(clipListener)
        Prefs.observe(this, settings, true)
        Playback.onBubbleError = bubble::error
        Playback.listener = { bubble.playback(it) }
        if (Prefs.serviceEnabled(this)) enterApp(activePackage())
        if (Prefs.isEnabled(this)) ReaderService.ensureActive(this)
    }

    // Solo recuperar una app confirmada por la raíz, nunca una miniatura de Recientes.
    private fun restoreRoot() {
        if (!Prefs.isEnabled(this)) return
        val pkg = activePackage() ?: return
        if (selected(pkg) && (pkg != foregroundPkg || !dismissed)) enterApp(pkg)
    }

    private fun disconnect() {
        cancelVerification()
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
        if (!Prefs.serviceEnabled(this)) return
        val e = event ?: return
        if (e.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            // Los cambios de contenido, desplazamiento y tamaño no activan esta ruta.
            if (android.os.Build.VERSION.SDK_INT < 28) {
                if (foregroundPkg?.let(::selected) != true) restoreRoot()
            } else if ((e.windowChanges and (AccessibilityEvent.WINDOWS_CHANGE_ACTIVE or
                    AccessibilityEvent.WINDOWS_CHANGE_FOCUSED)) != 0) {
                restoreRoot()
            }
            return
        }
        val pkg = e.packageName?.toString()?.takeIf { it.isNotBlank() } ?: return
        val window = e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val system = CopySignals.system(pkg)
        val className = e.className?.toString()
        if (system && CopySignals.clipOverlay(className)) {
            foregroundPkg?.let { copied(it) }
            return
        }
        if (window) {
            if (CopySignals.homeOrRecents(pkg, className)) {
                // Recientes puede conservar la raíz de la app que se ve en la miniatura.
                if (className?.contains("Recents", true) == true ||
                    className?.contains("Overview", true) == true) enterApp(null)
                else windowChanged(pkg)
                return
            }
            if (isIme(pkg) || session.transientSystemWindow(pkg, className)) return
            if (pkg == packageName && className == ClipboardTrampolineActivity::class.java.name) return
            if (!session.acceptsWindow(pkg, className) && activePackage() != pkg) return
            windowChanged(pkg)
        }
        if (pkg == packageName || (!system && isIme(pkg))) return
        val click = e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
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
        private var connected: ClipAccessibilityService? = null
        internal fun syncControls(context: Context) {
            val service = connected
            if (!Prefs.isEnabled(context)) {
                service?.apply {
                    cancelVerification()
                    cancelPending()
                    bubble.hide()
                }
                return
            }
            ReaderService.ensureActive(context, refresh = true)
            service?.apply {
                session.reset()
                restoreRoot()
            }
        }

        internal fun restoreActiveWindow() {
            connected?.restoreRoot()
        }

        val COPY_NOTICE = Regex("""(?:(?:se ha |se )?copiad[oa](?: el texto)?|(?:el )?(?:texto|enlace|contenido|publicación|comentario) (?:se ha |se )?copiad[oa])(?: (?:al|en el|en) portapapeles)?|(?:text |link |content )?copied(?: to (?:the )?clipboard)?""")
    }
}

internal fun shouldWakeReader(previous: String?, next: String, enabled: Boolean,
                              serviceEnabled: Boolean, selected: (String) -> Boolean): Boolean =
    serviceEnabled && !enabled && previous != next && selected(next)
